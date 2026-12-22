package com.samluiz.gyst.data.advisor

import com.samluiz.gyst.domain.model.ConversationMessage
import com.samluiz.gyst.domain.model.ConversationMessageRole
import com.samluiz.gyst.domain.model.ConversationMessageStatus
import com.samluiz.gyst.domain.model.StartConversationExchange
import com.samluiz.gyst.domain.repository.CompleteConversationMessage
import com.samluiz.gyst.domain.repository.ConversationRepository
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentKind
import com.samluiz.gyst.domain.service.AdvisorBackgroundKeepAlive
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AiCapability
import com.samluiz.gyst.domain.service.AiFileInput
import com.samluiz.gyst.domain.service.AiImageInput
import com.samluiz.gyst.domain.service.AiMessage
import com.samluiz.gyst.domain.service.AiMessageRole
import com.samluiz.gyst.domain.service.AiProviderClient
import com.samluiz.gyst.domain.service.AiProviderException
import com.samluiz.gyst.domain.service.AiProviderFailureCode
import com.samluiz.gyst.domain.service.AiStreamEvent
import com.samluiz.gyst.domain.service.AiTokenUsage
import com.samluiz.gyst.domain.service.prepareAttachmentTextContext
import com.samluiz.gyst.domain.service.supports
import com.samluiz.gyst.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private const val STREAM_PERSISTENCE_CHARACTER_BATCH = 512
private val STREAM_PERSISTENCE_INTERVAL = 250.milliseconds

data class AdvisorGenerationCommand(
    val exchange: StartConversationExchange,
    val config: AdvisorConfig,
    val apiKey: String,
    val instructions: String,
    val attachments: List<AdvisorAttachment> = emptyList(),
)

sealed interface AdvisorGenerationOutcome {
    data class Completed(val messageId: String) : AdvisorGenerationOutcome

    data class Failed(
        val messageId: String,
        val code: AiProviderFailureCode,
        val detail: String? = null,
    ) : AdvisorGenerationOutcome

    data class Cancelled(val messageId: String) : AdvisorGenerationOutcome

    data class AlreadyRunning(val messageId: String) : AdvisorGenerationOutcome

    /** The provider result is unknown or persisted state could not be refreshed safely. */
    data class PersistenceFailed(val messageId: String) : AdvisorGenerationOutcome
}

class AdvisorConversationOrchestrator(
    private val conversationRepository: ConversationRepository,
    private val providerClient: AiProviderClient,
    private val fallbackModelsResolver: (
        suspend (AdvisorConfig, String) -> List<com.samluiz.gyst.domain.service.AdvisorModelOption>
    )? = null,
    private val backgroundKeepAlive: AdvisorBackgroundKeepAlive = AdvisorBackgroundKeepAlive.NoOp,
) {
    private val activeMutex = Mutex()
    private val activeByConversation = mutableMapOf<String, ActiveGeneration>()

    suspend fun generate(
        command: AdvisorGenerationCommand,
        onPersistedChange: suspend () -> Unit = {},
    ): AdvisorGenerationOutcome =
        runWithGenerationSlot(
            conversationId = command.exchange.conversationId,
            proposedMessageId = command.exchange.assistantMessageId,
            onPersistedChange = onPersistedChange,
        ) { active ->
            val exchange = persist { conversationRepository.startExchange(command.exchange) }
            active.messageId = exchange.assistant.id
            active.messagePersisted = true
            when (exchange.assistant.status) {
                ConversationMessageStatus.COMPLETED -> {
                    return@runWithGenerationSlot AdvisorGenerationOutcome.Completed(exchange.assistant.id)
                }
                ConversationMessageStatus.FAILED,
                ConversationMessageStatus.CANCELLED,
                -> {
                    persist {
                        conversationRepository.retry(
                            exchange.assistant.id,
                            command.config.providerId,
                            command.config.model,
                            Clock.System.now(),
                        )
                    }
                }
                ConversationMessageStatus.PENDING,
                ConversationMessageStatus.STREAMING,
                -> Unit
            }
            performGeneration(
                conversationId = command.exchange.conversationId,
                active = active,
                config = command.config,
                apiKey = command.apiKey,
                instructions = command.instructions,
                attachments = command.attachments,
                onPersistedChange = onPersistedChange,
            )
        }

    suspend fun retry(
        conversationId: String,
        assistantMessageId: String,
        config: AdvisorConfig,
        apiKey: String,
        instructions: String,
        onPersistedChange: suspend () -> Unit = {},
    ): AdvisorGenerationOutcome {
        // If an earlier backgrounded request left a stale/hung slot for this conversation while the
        // target message is already FAILED/CANCELLED, cancel the stale slot so explicit retry works.
        cancel(conversationId)
        return runWithGenerationSlot(
            conversationId = conversationId,
            proposedMessageId = assistantMessageId,
            onPersistedChange = onPersistedChange,
        ) { active ->
            persist {
                conversationRepository.retry(assistantMessageId, config.providerId, config.model, Clock.System.now())
            }
            active.messagePersisted = true
            persist { onPersistedChange() }
            performGeneration(
                conversationId = conversationId,
                active = active,
                config = config,
                apiKey = apiKey,
                instructions = instructions,
                onPersistedChange = onPersistedChange,
            )
        }
    }

    suspend fun hasActiveGenerations(): Boolean = activeMutex.withLock { activeByConversation.isNotEmpty() }

    suspend fun cancel(conversationId: String): Boolean {
        val active = activeMutex.withLock { activeByConversation[conversationId] } ?: return false
        active.job?.cancel(CancellationException("Cancelled by user"))
        active.slotCompleted.await()
        return true
    }

    suspend fun cancelAll() {
        val actives = activeMutex.withLock { activeByConversation.values.toList() }
        actives.forEach { active -> active.job?.cancel(CancellationException("Database replacement requested")) }
        actives.forEach { active -> active.slotCompleted.await() }
    }

    private suspend fun runWithGenerationSlot(
        conversationId: String,
        proposedMessageId: String,
        onPersistedChange: suspend () -> Unit,
        generation: suspend (ActiveGeneration) -> AdvisorGenerationOutcome,
    ): AdvisorGenerationOutcome =
        supervisorScope {
            val active = ActiveGeneration(messageId = proposedMessageId)
            val request = async(start = CoroutineStart.LAZY) { generation(active) }
            active.job = request
            val registered =
                activeMutex.withLock {
                    if (activeByConversation.containsKey(conversationId)) {
                        false
                    } else {
                        activeByConversation[conversationId] = active
                        true
                    }
                }
            if (!registered) {
                request.cancel()
                return@supervisorScope AdvisorGenerationOutcome.AlreadyRunning(proposedMessageId)
            }

            backgroundKeepAlive.acquire()
            request.start()
            try {
                request.await()
            } catch (cancelled: CancellationException) {
                val persistenceFailed =
                    active.messagePersisted &&
                        persistTerminalState {
                            conversationRepository.cancel(active.messageId, active.partialContent(), Clock.System.now())
                            onPersistedChange()
                        }
                if (persistenceFailed) {
                    AdvisorGenerationOutcome.PersistenceFailed(active.messageId)
                } else {
                    AdvisorGenerationOutcome.Cancelled(active.messageId)
                }
            } catch (_: ConversationPersistenceException) {
                if (active.messagePersisted && !active.terminalPersisted) {
                    persistTerminalState {
                        conversationRepository.fail(
                            messageId = active.messageId,
                            partialContent = active.partialContent(),
                            errorType = PERSISTENCE_ERROR_TYPE,
                            safeErrorMessage = PERSISTENCE_SAFE_MESSAGE,
                            updatedAt = Clock.System.now(),
                        )
                        onPersistedChange()
                    }
                }
                AdvisorGenerationOutcome.PersistenceFailed(active.messageId)
            } catch (error: Throwable) {
                val failure = error as? AiProviderException
                val code = failure?.code ?: AiProviderFailureCode.REQUEST_FAILED
                val safeDetail =
                    if (failure != null) {
                        buildString {
                            failure.httpStatusCode?.let { append("HTTP ").append(it) }
                            failure.providerErrorCode?.takeIf(String::isNotBlank)?.let {
                                if (isNotEmpty()) append(" • ")
                                append(it)
                            }
                            failure.message?.takeIf(String::isNotBlank)?.let { msg ->
                                if (isNotEmpty()) append(": ")
                                append(msg)
                            }
                            failure.retryAfterSeconds?.let { secs ->
                                append(" (${secs}s)")
                            }
                        }.takeIf(String::isNotBlank)?.take(220)
                    } else {
                        error.message?.takeIf(String::isNotBlank)?.take(180)
                    }
                AppLogger.w("AdvisorOrchestrator", "Generation failed ($code): ${safeDetail ?: "-"}")
                val persistenceFailed =
                    active.messagePersisted &&
                        persistTerminalState {
                            conversationRepository.fail(
                                messageId = active.messageId,
                                partialContent = active.partialContent(),
                                errorType = code.name,
                                safeErrorMessage = safeDetail ?: code.safeStoredMessage(),
                                updatedAt = Clock.System.now(),
                            )
                            onPersistedChange()
                        }
                if (persistenceFailed) {
                    AdvisorGenerationOutcome.PersistenceFailed(active.messageId)
                } else {
                    AdvisorGenerationOutcome.Failed(active.messageId, code, safeDetail)
                }
            } finally {
                backgroundKeepAlive.release()
                withContext(NonCancellable) {
                    activeMutex.withLock {
                        if (activeByConversation[conversationId] === active) activeByConversation.remove(conversationId)
                    }
                    active.slotCompleted.complete(Unit)
                }
            }
        }

    private suspend fun performGeneration(
        conversationId: String,
        active: ActiveGeneration,
        config: AdvisorConfig,
        apiKey: String,
        instructions: String,
        attachments: List<AdvisorAttachment> = emptyList(),
        onPersistedChange: suspend () -> Unit,
    ): AdvisorGenerationOutcome {
        val persistedMessages = persist { conversationRepository.messages(conversationId) }
        val assistantSequence = messageSequence(persistedMessages, active.messageId)
        val rawContextMessages =
            persistedMessages
                .filter { message ->
                    message.sequence < assistantSequence && message.status == ConversationMessageStatus.COMPLETED
                }.mapNotNull(ConversationMessage::toAiMessage)
        val contextMessages =
            if (attachments.isEmpty() || rawContextMessages.isEmpty()) {
                rawContextMessages
            } else {
                val lastUserIdx = rawContextMessages.indexOfLast { it.role == AiMessageRole.USER }
                if (lastUserIdx < 0) {
                    rawContextMessages
                } else {
                    val images =
                        attachments
                            .filter { it.kind == AdvisorAttachmentKind.IMAGE }
                            .map { AiImageInput(sourceId = it.id, mimeType = it.mimeType, bytes = it.bytes) }
                    val files =
                        attachments
                            .filter { it.kind == AdvisorAttachmentKind.PDF }
                            .map { AiFileInput(fileName = it.fileName, mimeType = it.mimeType, bytes = it.bytes) }
                    val textBlocks = attachments.mapNotNull(::prepareAttachmentTextContext)
                    rawContextMessages.mapIndexed { idx, msg ->
                        if (idx == lastUserIdx) {
                            val enrichedContent =
                                if (textBlocks.isEmpty()) {
                                    msg.content
                                } else {
                                    "${msg.content}\n\n${textBlocks.joinToString("\n\n---\n\n")}"
                                }
                            msg.copy(content = enrichedContent, images = images, files = files)
                        } else {
                            msg
                        }
                    }
                }
            }
        val requireVision = attachments.any { it.kind == AdvisorAttachmentKind.IMAGE }
        try {
            return executeForConfig(
                active = active,
                config = config,
                apiKey = apiKey,
                instructions = instructions,
                messages = contextMessages,
                onPersistedChange = onPersistedChange,
            )
        } catch (primaryError: AiProviderException) {
            if (active.partialLength == 0 && primaryError.code == AiProviderFailureCode.NETWORK) {
                kotlinx.coroutines.delay(1_500L)
                return executeForConfig(
                    active = active,
                    config = config,
                    apiKey = apiKey,
                    instructions = instructions,
                    messages = contextMessages,
                    onPersistedChange = onPersistedChange,
                )
            }
            if (active.partialLength > 0 || !isFallbackEligible(primaryError)) {
                throw primaryError
            }
            val liveCatalog =
                runCatching { fallbackModelsResolver?.invoke(config, apiKey).orEmpty() }
                    .getOrDefault(emptyList())
            val fallbackModels =
                com.samluiz.gyst.domain.service.resolveFallbackModels(
                    availableModels = liveCatalog,
                    providerId = config.providerId,
                    primaryModel = config.model,
                    requireVision = requireVision,
                )
            if (fallbackModels.isEmpty()) throw primaryError

            var lastError: AiProviderException = primaryError
            fallbackModels.forEach { fallbackModel ->
                AppLogger.w(
                    "AdvisorOrchestrator",
                    "Model ${config.model} unavailable (${lastError.httpStatusCode ?: lastError.code}); " +
                        "falling back to $fallbackModel from live catalog",
                )
                persist {
                    conversationRepository.updateModel(active.messageId, fallbackModel, Clock.System.now())
                }
                persist { onPersistedChange() }
                try {
                    return executeForConfig(
                        active = active,
                        config = config.copy(model = fallbackModel),
                        apiKey = apiKey,
                        instructions = instructions,
                        messages = contextMessages,
                        onPersistedChange = onPersistedChange,
                    )
                } catch (fallbackError: AiProviderException) {
                    lastError = fallbackError
                    val isAuthFailure =
                        fallbackError.code == AiProviderFailureCode.AUTHENTICATION ||
                            fallbackError.httpStatusCode in setOf(401, 403)
                    if (active.partialLength > 0 || isAuthFailure) {
                        throw fallbackError
                    }
                    AppLogger.w(
                        "AdvisorOrchestrator",
                        "Fallback model $fallbackModel failed (${fallbackError.httpStatusCode ?: fallbackError.code}); trying next",
                    )
                }
            }
            throw primaryError
        }
    }

    private suspend fun executeForConfig(
        active: ActiveGeneration,
        config: AdvisorConfig,
        apiKey: String,
        instructions: String,
        messages: List<AiMessage>,
        onPersistedChange: suspend () -> Unit,
    ): AdvisorGenerationOutcome {
        if (config.supports(AiCapability.STREAMING)) {
            return generateStreaming(
                active = active,
                config = config,
                apiKey = apiKey,
                instructions = instructions,
                messages = messages,
                onPersistedChange = onPersistedChange,
            )
        }
        val response = providerClient.generateText(config, apiKey, instructions, messages)
        active.setPartialContent(response.content)
        persist {
            conversationRepository.complete(
                CompleteConversationMessage(
                    messageId = active.messageId,
                    content = response.content,
                    providerMessageId = response.providerMessageId,
                    inputTokens = response.tokenUsage?.promptTokens,
                    outputTokens = response.tokenUsage?.completionTokens,
                    updatedAt = Clock.System.now(),
                ),
            )
        }
        active.terminalPersisted = true
        persist { onPersistedChange() }
        return AdvisorGenerationOutcome.Completed(active.messageId)
    }

    private fun isFallbackEligible(error: AiProviderException): Boolean =
        error.code == AiProviderFailureCode.RATE_LIMITED ||
            error.httpStatusCode in setOf(429, 502, 503, 504)

    private suspend fun generateStreaming(
        active: ActiveGeneration,
        config: AdvisorConfig,
        apiKey: String,
        instructions: String,
        messages: List<AiMessage>,
        onPersistedChange: suspend () -> Unit,
    ): AdvisorGenerationOutcome {
        persist { conversationRepository.updateStreamingContent(active.messageId, "", Clock.System.now()) }
        persist { onPersistedChange() }
        var persistedLength = 0
        var lastPersistence = TimeSource.Monotonic.markNow()
        var providerMessageId: String? = null
        var usage: AiTokenUsage? = null
        providerClient.streamText(config, apiKey, instructions, messages).collect { event ->
            when (event) {
                is AiStreamEvent.Started -> providerMessageId = event.providerMessageId ?: providerMessageId
                is AiStreamEvent.ContentDelta -> {
                    active.appendContent(event.content)
                    val currentLength = active.partialLength
                    val shouldPersist =
                        currentLength - persistedLength >= STREAM_PERSISTENCE_CHARACTER_BATCH ||
                            lastPersistence.elapsedNow() >= STREAM_PERSISTENCE_INTERVAL
                    if (shouldPersist) {
                        val snapshot = active.partialContent()
                        persist {
                            conversationRepository.updateStreamingContent(active.messageId, snapshot, Clock.System.now())
                        }
                        persistedLength = currentLength
                        lastPersistence = TimeSource.Monotonic.markNow()
                        persist { onPersistedChange() }
                    }
                }
                is AiStreamEvent.Completed -> {
                    providerMessageId = event.providerMessageId ?: providerMessageId
                    usage = event.tokenUsage ?: usage
                }
            }
        }
        persist {
            conversationRepository.complete(
                CompleteConversationMessage(
                    messageId = active.messageId,
                    content = active.partialContent(),
                    providerMessageId = providerMessageId,
                    inputTokens = usage?.promptTokens,
                    outputTokens = usage?.completionTokens,
                    updatedAt = Clock.System.now(),
                ),
            )
        }
        active.terminalPersisted = true
        persist { onPersistedChange() }
        return AdvisorGenerationOutcome.Completed(active.messageId)
    }

    private suspend fun persistTerminalState(block: suspend () -> Unit): Boolean =
        withContext(NonCancellable) {
            try {
                persist { block() }
                false
            } catch (_: ConversationPersistenceException) {
                true
            }
        }

    private suspend fun <T> persist(block: suspend () -> T): T =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ConversationPersistenceException) {
            throw failure
        } catch (failure: Throwable) {
            AppLogger.e(LOG_TAG, "conversation_persistence_failed type=${failure::class.simpleName}")
            throw ConversationPersistenceException(failure)
        }
}

private class ActiveGeneration(
    var messageId: String,
    var messagePersisted: Boolean = false,
    var terminalPersisted: Boolean = false,
    var job: Job? = null,
    val slotCompleted: CompletableDeferred<Unit> = CompletableDeferred(),
) {
    private val partialContentBuffer = StringBuilder()

    val partialLength: Int
        get() = partialContentBuffer.length

    fun appendContent(delta: String) {
        partialContentBuffer.append(delta)
    }

    fun setPartialContent(content: String) {
        partialContentBuffer.clear()
        partialContentBuffer.append(content)
    }

    fun partialContent(): String = partialContentBuffer.toString()
}

private class ConversationPersistenceException(
    cause: Throwable,
) : Exception("Conversation persistence failed", cause)

private const val PERSISTENCE_ERROR_TYPE = "DATABASE"
private const val PERSISTENCE_SAFE_MESSAGE = "Conversation persistence failed."
private const val LOG_TAG = "AdvisorConversation"

private fun messageSequence(
    messages: List<ConversationMessage>,
    messageId: String,
): Long = messages.firstOrNull { it.id == messageId }?.sequence ?: Long.MAX_VALUE

private fun ConversationMessage.toAiMessage(): AiMessage? {
    val aiRole =
        when (role) {
            ConversationMessageRole.SYSTEM -> AiMessageRole.SYSTEM
            ConversationMessageRole.USER -> AiMessageRole.USER
            ConversationMessageRole.ASSISTANT -> AiMessageRole.ASSISTANT
            ConversationMessageRole.TOOL -> AiMessageRole.TOOL
        }
    return content.takeIf(String::isNotBlank)?.let { AiMessage(aiRole, it) }
}

private fun AiProviderFailureCode.safeStoredMessage(): String =
    when (this) {
        AiProviderFailureCode.AUTHENTICATION -> "Provider authentication failed."
        AiProviderFailureCode.RATE_LIMITED -> "Provider rate limit reached."
        AiProviderFailureCode.NETWORK -> "Network request failed."
        AiProviderFailureCode.TIMEOUT -> "Provider request timed out."
        AiProviderFailureCode.INVALID_RESPONSE -> "Provider returned an invalid response."
        AiProviderFailureCode.UNSUPPORTED_CAPABILITY -> "The selected model does not support this operation."
        AiProviderFailureCode.CANCELLED -> "Request was cancelled."
        AiProviderFailureCode.REQUEST_FAILED -> "Provider request failed."
    }
