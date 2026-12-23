package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samluiz.gyst.domain.model.AdvisorConversation
import com.samluiz.gyst.domain.model.ConversationMessageStatus
import com.samluiz.gyst.domain.model.ProviderProfile
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.service.AdvisorActionProposal
import com.samluiz.gyst.domain.service.AdvisorApiFormat
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickResult
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AdvisorFailure
import com.samluiz.gyst.domain.service.AdvisorFailureCode
import com.samluiz.gyst.domain.service.AdvisorMessage
import com.samluiz.gyst.domain.service.AdvisorModelOption
import com.samluiz.gyst.domain.service.AdvisorProviderPreset
import com.samluiz.gyst.domain.service.AdvisorProviderPresetId
import com.samluiz.gyst.domain.service.AdvisorRole
import com.samluiz.gyst.domain.service.AdvisorState
import com.samluiz.gyst.domain.service.AiCapability
import com.samluiz.gyst.domain.service.parseAdvisorMessage
import com.samluiz.gyst.domain.service.selectDefaultNewestFreeModel
import com.samluiz.gyst.presentation.MainState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun AdvisorPlanningContent(
    s: AppStrings,
    state: MainState,
    onConfigure: (AdvisorConfig, String?) -> Unit,
    onAsk: (String, String) -> Unit,
    onEnsureOverview: (Boolean, String) -> Unit,
    onCreateConversation: (String?) -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onRetryMessage: (String, String) -> Unit,
    onCancelResponse: () -> Unit,
    onDisconnect: () -> Unit,
    onSwitchProfile: (String) -> Unit = {},
    onApplyAction: (AdvisorActionProposal) -> Unit = {},
    onFetchModels: (String, String?, String, String?) -> Unit = { _, _, _, _ -> },
    onAskWithAttachments: ((String, String, List<AdvisorAttachment>) -> Unit)? = null,
    canAttachFiles: Boolean = false,
    onPickAttachment: (suspend () -> AdvisorAttachmentPickResult)? = null,
    autoPromptConfig: Boolean = true,
) {
    val advisor = state.advisor
    val scope = rememberCoroutineScope()
    var showConfig by remember(advisor.isConfigured, autoPromptConfig) {
        mutableStateOf(autoPromptConfig && !advisor.isConfigured)
    }
    var showConversationList by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<AdvisorAttachment>>(emptyList()) }
    var pendingConfig by remember { mutableStateOf<AdvisorConfig?>(null) }
    var pendingOpenId by remember { mutableStateOf<String?>(null) }
    var createBaseline by remember { mutableStateOf<Pair<String?, Int>?>(null) }
    var appliedActionKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var renameTarget by remember { mutableStateOf<AdvisorConversation?>(null) }
    var deleteTarget by remember { mutableStateOf<AdvisorConversation?>(null) }

    LaunchedEffect(advisor.config, advisor.hasApiKey, pendingConfig) {
        if (advisor.hasApiKey && pendingConfig == advisor.config) {
            pendingConfig = null
            showConfig = false
        }
    }

    LaunchedEffect(advisor.selectedConversationId, advisor.conversations.size, pendingOpenId, createBaseline) {
        val target = pendingOpenId
        if (target != null && advisor.selectedConversationId == target) {
            pendingOpenId = null
            showConversationList = false
        }
        val baseline = createBaseline
        if (baseline != null &&
            (advisor.selectedConversationId != baseline.first || advisor.conversations.size > baseline.second)
        ) {
            createBaseline = null
            showConversationList = false
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 760.dp
        val palette = LocalGystPalette.current
        if (isWide) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier =
                        Modifier
                            .width(248.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(14.dp))
                            .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = s.advisorConversations,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconCompactButton(
                            onClick = { onCreateConversation(null) },
                            icon = Icons.Default.Add,
                            contentDescription = s.advisorNewConversation,
                            compact = true,
                            subtle = true,
                            enabled = !advisor.isLoading && !advisor.isOverviewLoading,
                        )
                    }
                    HorizontalDivider(color = palette.hairline)
                    if (advisor.conversations.isEmpty()) {
                        Text(
                            text = s.advisorNoConversationsBody,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            itemsIndexed(advisor.conversations, key = { _, c -> c.id }) { _, conversation ->
                                ConversationListRow(
                                    s = s,
                                    conversation = conversation,
                                    selected = conversation.id == advisor.selectedConversationId,
                                    enabled = !advisor.isConversationListLoading,
                                    onOpen = { onSelectConversation(conversation.id) },
                                    onRename = { renameTarget = conversation },
                                    onDelete = { deleteTarget = conversation },
                                    compact = true,
                                )
                            }
                        }
                    }
                }
                VerticalDivider(color = palette.hairline.copy(alpha = 0.5f))
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AdvisorConversationContent(
                        s = s,
                        state = state,
                        advisor = advisor,
                        prompt = prompt,
                        onPromptChange = { prompt = it },
                        showConversationsButton = false,
                        onShowConversations = {},
                        onCreateConversation = { onCreateConversation(null) },
                        onShowConfig = { showConfig = true },
                        onSwitchProfile = onSwitchProfile,
                        onAsk = {
                            val files = pendingAttachments
                            if (onAskWithAttachments != null && files.isNotEmpty()) {
                                onAskWithAttachments(prompt, s.languageCode, files)
                            } else {
                                onAsk(prompt, s.languageCode)
                            }
                            prompt = ""
                            pendingAttachments = emptyList()
                        },
                        pendingAttachments = pendingAttachments,
                        canAttachFiles = canAttachFiles && onPickAttachment != null,
                        onPickAttachment = {
                            val picker = onPickAttachment ?: return@AdvisorConversationContent
                            scope.launch {
                                when (val picked = picker()) {
                                    is AdvisorAttachmentPickResult.Selected -> {
                                        if (pendingAttachments.size < 4) {
                                            pendingAttachments = pendingAttachments + picked.attachment
                                        }
                                    }
                                    AdvisorAttachmentPickResult.Cancelled,
                                    is AdvisorAttachmentPickResult.Failed,
                                    -> Unit
                                }
                            }
                        },
                        onRemoveAttachment = { id ->
                            pendingAttachments = pendingAttachments.filterNot { it.id == id }
                        },
                        onQuickAsk = { quick ->
                            onAsk(quick, s.languageCode)
                        },
                        onRefreshOverview = { onEnsureOverview(true, s.languageCode) },
                        onRetryMessage = { onRetryMessage(it, s.languageCode) },
                        onCancelResponse = onCancelResponse,
                        appliedActionKeys = appliedActionKeys,
                        onApplyAction = { actionKey, proposal ->
                            if (actionKey !in appliedActionKeys) {
                                appliedActionKeys = appliedActionKeys + actionKey
                                onApplyAction(proposal)
                            }
                        },
                        modifier = Modifier.fillMaxHeight().widthIn(max = 820.dp).fillMaxWidth(),
                    )
                }
            }
        } else if (showConversationList) {
            AdvisorConversationList(
                s = s,
                conversations = advisor.conversations,
                selectedConversationId = advisor.selectedConversationId,
                isLoading = advisor.isConversationListLoading,
                failure = advisor.lastError,
                onBack = { showConversationList = false },
                onCreate = {
                    createBaseline = advisor.selectedConversationId to advisor.conversations.size
                    onCreateConversation(null)
                },
                onOpen = { conversationId ->
                    if (advisor.selectedConversationId == conversationId) {
                        showConversationList = false
                    } else {
                        pendingOpenId = conversationId
                        onSelectConversation(conversationId)
                    }
                },
                onRename = onRenameConversation,
                onDelete = onDeleteConversation,
            )
        } else {
            AdvisorConversationContent(
                s = s,
                state = state,
                advisor = advisor,
                prompt = prompt,
                onPromptChange = { prompt = it },
                showConversationsButton = true,
                onShowConversations = { showConversationList = true },
                onCreateConversation = { onCreateConversation(null) },
                onShowConfig = { showConfig = true },
                onSwitchProfile = onSwitchProfile,
                onAsk = {
                    val files = pendingAttachments
                    if (onAskWithAttachments != null && files.isNotEmpty()) {
                        onAskWithAttachments(prompt, s.languageCode, files)
                    } else {
                        onAsk(prompt, s.languageCode)
                    }
                    prompt = ""
                    pendingAttachments = emptyList()
                },
                pendingAttachments = pendingAttachments,
                canAttachFiles = canAttachFiles && onPickAttachment != null,
                onPickAttachment = {
                    val picker = onPickAttachment ?: return@AdvisorConversationContent
                    scope.launch {
                        when (val picked = picker()) {
                            is AdvisorAttachmentPickResult.Selected -> {
                                if (pendingAttachments.size < 4) {
                                    pendingAttachments = pendingAttachments + picked.attachment
                                }
                            }
                            AdvisorAttachmentPickResult.Cancelled,
                            is AdvisorAttachmentPickResult.Failed,
                            -> Unit
                        }
                    }
                },
                onRemoveAttachment = { id ->
                    pendingAttachments = pendingAttachments.filterNot { it.id == id }
                },
                onQuickAsk = { quick ->
                    onAsk(quick, s.languageCode)
                },
                onRefreshOverview = { onEnsureOverview(true, s.languageCode) },
                onRetryMessage = { onRetryMessage(it, s.languageCode) },
                onCancelResponse = onCancelResponse,
                appliedActionKeys = appliedActionKeys,
                onApplyAction = { actionKey, proposal ->
                    if (actionKey !in appliedActionKeys) {
                        appliedActionKeys = appliedActionKeys + actionKey
                        onApplyAction(proposal)
                    }
                },
            )
        }
    }

    renameTarget?.let { conversation ->
        RenameConversationDialog(
            s = s,
            conversation = conversation,
            onClose = { renameTarget = null },
            onRename = { title ->
                onRenameConversation(conversation.id, title)
                renameTarget = null
            },
        )
    }
    deleteTarget?.let { conversation ->
        DeleteConversationDialog(
            s = s,
            onClose = { deleteTarget = null },
            onDelete = {
                onDeleteConversation(conversation.id)
                deleteTarget = null
            },
        )
    }

    if (showConfig) {
        AdvisorConfigDialog(
            s = s,
            currentConfig = advisor.config,
            hasKey = advisor.hasApiKey,
            configuredProfileIds = advisor.configuredProfileIds,
            availableModels = advisor.availableModels,
            isLoadingModels = advisor.isLoadingModels,
            modelsFromApi = advisor.modelsFromApi,
            isSaving = advisor.isConfiguring,
            failure = advisor.lastError,
            onClose = { showConfig = false },
            onDisconnect = onDisconnect,
            onRefreshOverview = {
                showConfig = false
                onEnsureOverview(true, s.languageCode)
            },
            onFetchModels = onFetchModels,
            onSave = { config, key ->
                pendingConfig = config
                onConfigure(config, key)
            },
        )
    }
}

@Composable
private fun AdvisorConversationContent(
    s: AppStrings,
    state: MainState,
    advisor: AdvisorState,
    prompt: String,
    onPromptChange: (String) -> Unit,
    showConversationsButton: Boolean,
    onShowConversations: () -> Unit,
    onCreateConversation: () -> Unit,
    onShowConfig: () -> Unit,
    onSwitchProfile: (String) -> Unit,
    onAsk: () -> Unit,
    onQuickAsk: (String) -> Unit,
    onRefreshOverview: () -> Unit,
    onRetryMessage: (String) -> Unit,
    onCancelResponse: () -> Unit,
    appliedActionKeys: Set<String>,
    onApplyAction: (String, AdvisorActionProposal) -> Unit,
    pendingAttachments: List<AdvisorAttachment> = emptyList(),
    canAttachFiles: Boolean = false,
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val selectedConversation = advisor.conversations.firstOrNull { it.id == advisor.selectedConversationId }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val lastMessage = advisor.messages.lastOrNull()
    var briefingExpanded by remember(advisor.selectedConversationId) {
        mutableStateOf(advisor.messages.isEmpty())
    }
    val quickPrompts =
        remember(state.currentMonth, state.categoryDrifts, state.openCardBills, state.installments, s.languageCode) {
            buildAdvisorQuickPrompts(state, s)
        }
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total == 0 || lastVisible >= total - 2
        }
    }
    var hasInitialScrolled by remember(advisor.selectedConversationId) { mutableStateOf(false) }

    suspend fun scrollToVeryBottom() {
        val total = listState.layoutInfo.totalItemsCount
        val targetIndex = (total - 1).coerceAtLeast(advisor.messages.lastIndex).coerceAtLeast(0)
        listState.scrollToItem(targetIndex)
        val info = listState.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()
        if (lastVisible != null) {
            val overflow = (lastVisible.offset + lastVisible.size) - info.viewportEndOffset
            if (overflow > 0) {
                listState.scrollBy(overflow.toFloat())
            }
        }
    }

    // Always jump to the bottom once when opening/returning to a conversation with messages
    LaunchedEffect(advisor.selectedConversationId, advisor.messages.isNotEmpty()) {
        if (!hasInitialScrolled && advisor.messages.isNotEmpty()) {
            scrollToVeryBottom()
            hasInitialScrolled = true
        }
    }

    // Follow new messages and streaming chunks without yanking the user if they scrolled up to read
    LaunchedEffect(
        advisor.messages.size,
        lastMessage?.content,
        lastMessage?.status,
    ) {
        if (advisor.messages.isEmpty()) return@LaunchedEffect
        val shouldForce =
            lastMessage?.role == AdvisorRole.USER ||
                lastMessage?.status == ConversationMessageStatus.PENDING
        if (shouldForce || isNearBottom) {
            scrollToVeryBottom()
        }
    }

    val lastCompletedAssistantId =
        remember(advisor.messages) {
            advisor.messages.lastOrNull {
                it.role == AdvisorRole.ADVISOR && it.status == ConversationMessageStatus.COMPLETED
            }?.id
        }

    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AdvisorConversationHeader(
            s = s,
            conversation = selectedConversation,
            model = advisor.config.model.takeIf { advisor.isConfigured },
            activeProfileId = advisor.config.profileId,
            configuredProfiles = advisor.providerProfiles.filter { it.id in advisor.configuredProfileIds },
            interactionEnabled = !advisor.isLoading && !advisor.isOverviewLoading,
            showConversationsButton = showConversationsButton,
            onShowConversations = onShowConversations,
            onCreateConversation = onCreateConversation,
            onSwitchProfile = onSwitchProfile,
            onShowConfig = onShowConfig,
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!advisor.isConfigured) {
                    item(key = "advisor-disconnected") {
                        PanelCard(
                            title = s.advisorDisconnectedTitle,
                            icon = Icons.Default.Key,
                        ) {
                            Text(
                                text = s.advisorDisconnectedBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            CompactPrimaryButton(
                                text = s.advisorConnectCta,
                                squared = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onShowConfig,
                            )
                        }
                    }
                }
                if (advisor.isOverviewLoading || advisor.overview != null) {
                    item(key = "advisor-welcome") {
                        AdvisorBriefingCard(
                            s = s,
                            state = state,
                            advisor = advisor,
                            expanded = briefingExpanded,
                            onToggleExpanded = { briefingExpanded = !briefingExpanded },
                            onRefresh = onRefreshOverview,
                        )
                    }
                }
                if (advisor.isConfigured && advisor.messages.isEmpty() && !advisor.isLoading) {
                    item(key = "advisor-suggestions") {
                        AdvisorSuggestionChipsRow(
                            prompts = quickPrompts,
                            onSelectPrompt = onQuickAsk,
                        )
                    }
                }
                itemsIndexed(
                    items = advisor.messages,
                    key = { index, message -> message.id.ifBlank { "${message.role}-$index" } },
                ) { _, message ->
                    AdvisorMessageBubble(
                        message = message,
                        currentMonth = state.currentMonth,
                        s = s,
                        canRegenerate = !advisor.isLoading && message.id.isNotBlank() && message.id == lastCompletedAssistantId,
                        onRetry = { onRetryMessage(message.id) },
                        appliedActionKeys = appliedActionKeys,
                        onApplyAction = onApplyAction,
                    )
                }
            }

            if (!isNearBottom && advisor.messages.isNotEmpty()) {
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 6.dp, bottom = 6.dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(1.dp, LocalGystPalette.current.hairline, CircleShape)
                            .clickable {
                                coroutineScope.launch {
                                    val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(lastIdx)
                                }
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowDownward,
                        contentDescription = s.v38.advisorScrollToBottom,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        val lastMessage = advisor.messages.lastOrNull()
        val hasInlineFailedTurn = lastMessage?.status == ConversationMessageStatus.FAILED
        val showBottomError =
            advisor.lastError != null &&
                (!hasInlineFailedTurn || advisor.lastError.detail != lastMessage?.errorDetail)
        if (showBottomError) {
            advisor.lastError?.let { failure ->
                Text(
                    advisorErrorText(failure, s),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        AdvisorEditorialComposer(
            s = s,
            prompt = prompt,
            onPromptChange = onPromptChange,
            isConfigured = advisor.isConfigured,
            isLoading = advisor.isLoading,
            isOverviewLoading = advisor.isOverviewLoading,
            pendingAttachments = pendingAttachments,
            canAttachFiles = canAttachFiles,
            onPickAttachment = onPickAttachment,
            onRemoveAttachment = onRemoveAttachment,
            onAsk = onAsk,
            onCancelResponse = onCancelResponse,
            onShowConfig = onShowConfig,
        )
    }
}

@Composable
private fun AdvisorConversationHeader(
    s: AppStrings,
    conversation: AdvisorConversation?,
    model: String?,
    activeProfileId: String,
    configuredProfiles: List<ProviderProfile>,
    interactionEnabled: Boolean,
    showConversationsButton: Boolean,
    onShowConversations: () -> Unit,
    onCreateConversation: () -> Unit,
    onSwitchProfile: (String) -> Unit,
    onShowConfig: () -> Unit,
) {
    var modelMenuExpanded by remember { mutableStateOf(false) }
    val palette = LocalGystPalette.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                displayConversationTitle(conversation?.title, s.advisorUntitledConversation),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (model != null) {
                Box {
                    Row(
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, palette.hairline, RoundedCornerShape(6.dp))
                                .clickable(enabled = interactionEnabled) { modelMenuExpanded = true }
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(palette.positive),
                        )
                        Text(
                            text = model,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Default.ExpandMore,
                            contentDescription = s.v38.advisorSwitchModelHint,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false },
                    ) {
                        configuredProfiles.forEach { profile ->
                            val isActive = profile.id == activeProfileId
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${profile.displayName} • ${profile.model}",
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                trailingIcon =
                                    if (isActive) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onClick = {
                                    modelMenuExpanded = false
                                    if (!isActive) onSwitchProfile(profile.id)
                                },
                            )
                        }
                        if (configuredProfiles.isNotEmpty()) {
                            HorizontalDivider()
                        }
                        DropdownMenuItem(
                            text = { Text(s.v38.advisorConfigureNewModel) },
                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                modelMenuExpanded = false
                                onShowConfig()
                            },
                        )
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showConversationsButton) {
                IconButton(enabled = interactionEnabled, onClick = onShowConversations) {
                    Icon(
                        Icons.Default.ChatBubbleOutline,
                        contentDescription = s.advisorManageConversations,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(enabled = interactionEnabled, onClick = onCreateConversation) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = s.advisorNewConversation,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(enabled = interactionEnabled, onClick = onShowConfig) {
                Icon(
                    if (model != null) Icons.Default.Settings else Icons.Default.Key,
                    contentDescription = s.advisorSetupTitle,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AdvisorConversationList(
    s: AppStrings,
    conversations: List<AdvisorConversation>,
    selectedConversationId: String?,
    isLoading: Boolean,
    failure: AdvisorFailure?,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var renameTarget by remember { mutableStateOf<AdvisorConversation?>(null) }
    var deleteTarget by remember { mutableStateOf<AdvisorConversation?>(null) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.advisorBackToConversation)
            }
            Text(
                s.advisorConversations,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            CompactPrimaryButton(
                text = s.advisorNewConversation,
                enabled = !isLoading,
                leadingContent = {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                onClick = onCreate,
            )
        }

        when {
            isLoading && conversations.isEmpty() -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        s.advisorLoadingConversations,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            conversations.isEmpty() -> {
                AdvisorConversationEmptyState(s = s, onCreate = onCreate)
            }
            else -> {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    itemsIndexed(conversations, key = { _, conversation -> conversation.id }) { index, conversation ->
                        ConversationListRow(
                            s = s,
                            conversation = conversation,
                            selected = conversation.id == selectedConversationId,
                            enabled = !isLoading,
                            onOpen = { onOpen(conversation.id) },
                            onRename = { renameTarget = conversation },
                            onDelete = { deleteTarget = conversation },
                        )
                        if (index < conversations.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
                        }
                    }
                }
            }
        }

        failure?.let {
            Text(
                advisorErrorText(it, s),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    renameTarget?.let { conversation ->
        RenameConversationDialog(
            s = s,
            conversation = conversation,
            onClose = { renameTarget = null },
            onRename = { title ->
                onRename(conversation.id, title)
                renameTarget = null
            },
        )
    }
    deleteTarget?.let { conversation ->
        DeleteConversationDialog(
            s = s,
            onClose = { deleteTarget = null },
            onDelete = {
                onDelete(conversation.id)
                deleteTarget = null
            },
        )
    }
}

@Composable
private fun AdvisorConversationEmptyState(
    s: AppStrings,
    onCreate: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 34.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(s.advisorNoConversationsTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            s.advisorNoConversationsBody,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(4.dp))
        CompactPrimaryButton(
            text = s.advisorNewConversation,
            leadingContent = {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            onClick = onCreate,
        )
    }
}

@Composable
private fun ConversationListRow(
    s: AppStrings,
    conversation: AdvisorConversation,
    selected: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    compact: Boolean = false,
) {
    var menuExpanded by remember(conversation.id) { mutableStateOf(false) }
    val title = displayConversationTitle(conversation.title, s.advisorUntitledConversation)
    val rowDescription =
        if (selected) {
            "${s.advisorOpenConversation}: $title. ${s.advisorCurrentConversation}"
        } else {
            "${s.advisorOpenConversation}: $title"
        }
    val rowBg =
        if (compact && selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        } else {
            Color.Transparent
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(if (compact) 8.dp else 0.dp))
                .background(rowBg)
                .clickable(enabled = enabled, onClick = onOpen)
                .semantics {
                    this.selected = selected
                    role = Role.Button
                    contentDescription = rowDescription
                }
                .padding(vertical = if (compact) 8.dp else 13.dp, horizontal = if (compact) 8.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (compact && selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected && !compact) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        s.advisorCurrentConversation,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            conversation.lastMessagePreview?.takeIf(String::isNotBlank)?.let { preview ->
                Text(
                    preview,
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(enabled = enabled, onClick = { menuExpanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = s.advisorConversationOptions)
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(s.advisorRenameConversation) },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(s.delete) },
                    leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun RenameConversationDialog(
    s: AppStrings,
    conversation: AdvisorConversation,
    onClose: () -> Unit,
    onRename: (String) -> Unit,
) {
    var title by remember(conversation.id) {
        mutableStateOf(displayConversationTitle(conversation.title, s.advisorUntitledConversation))
    }
    AppDialog(
        title = s.advisorRenameConversation,
        onClose = onClose,
        closeLabel = s.close,
        onDismissRequest = onClose,
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it.take(80) },
            label = { Text(s.advisorConversationName) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        CompactPrimaryButton(
            text = s.save,
            enabled = title.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = { onRename(title.trim()) },
        )
    }
}

@Composable
private fun DeleteConversationDialog(
    s: AppStrings,
    onClose: () -> Unit,
    onDelete: () -> Unit,
) {
    AppDialog(
        title = s.advisorDeleteConversationTitle,
        onClose = onClose,
        closeLabel = s.close,
        onDismissRequest = onClose,
    ) {
        Text(
            s.advisorDeleteConversationBody,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CompactPrimaryButton(
            text = s.delete,
            danger = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onDelete,
        )
    }
}

internal fun displayConversationTitle(
    title: String?,
    fallback: String,
): String = title?.trim()?.takeIf(String::isNotBlank) ?: fallback

internal fun advisorProviderGuideText(
    presetId: AdvisorProviderPresetId,
    s: AppStrings,
): String =
    when (presetId) {
        AdvisorProviderPresetId.OPENAI -> s.advisorProviderGuideOpenAi
        AdvisorProviderPresetId.ANTHROPIC -> s.advisorProviderGuideAnthropic
        AdvisorProviderPresetId.GEMINI -> s.advisorProviderGuideGemini
        AdvisorProviderPresetId.XAI -> s.advisorProviderGuideXai
        AdvisorProviderPresetId.DEEPSEEK -> s.advisorProviderGuideDeepSeek
        AdvisorProviderPresetId.OPENROUTER -> s.advisorProviderGuideOpenRouter
        AdvisorProviderPresetId.GROQ -> s.advisorProviderGuideGroq
        AdvisorProviderPresetId.OPENCODE_ZEN -> s.advisorProviderGuideOpenCodeZen
        AdvisorProviderPresetId.CUSTOM -> s.advisorProviderGuideCustom
    }

@Composable
private fun AdvisorConfigDialog(
    s: AppStrings,
    currentConfig: AdvisorConfig,
    hasKey: Boolean,
    configuredProfileIds: Set<String>,
    availableModels: List<AdvisorModelOption>,
    isLoadingModels: Boolean,
    modelsFromApi: Boolean,
    isSaving: Boolean,
    failure: AdvisorFailure?,
    onClose: () -> Unit,
    onDisconnect: () -> Unit,
    onRefreshOverview: () -> Unit,
    onFetchModels: (String, String?, String, String?) -> Unit,
    onSave: (AdvisorConfig, String?) -> Unit,
) {
    val initialPreset =
        remember(currentConfig) {
            AdvisorProviderPreset.matching(currentConfig)
                ?: if (currentConfig.model.isBlank()) {
                    AdvisorProviderPreset.entries.first { it.id == AdvisorProviderPresetId.GEMINI }
                } else {
                    AdvisorProviderPreset.entries.first { it.id == AdvisorProviderPresetId.CUSTOM }
                }
        }
    val initialConfig = initialPreset.config ?: currentConfig
    var selectedPresetId by remember { mutableStateOf(initialPreset.id) }
    var baseUrl by remember { mutableStateOf(initialConfig.baseUrl) }
    var model by remember { mutableStateOf(initialConfig.model) }
    var userEditedModel by remember { mutableStateOf(currentConfig.model.isNotBlank()) }
    var apiFormat by remember { mutableStateOf(initialConfig.apiFormat) }
    var providerId by remember { mutableStateOf(initialConfig.providerId) }
    var profileId by remember { mutableStateOf(initialConfig.profileId) }
    var capabilities by remember { mutableStateOf(initialConfig.capabilities) }
    var showAdvanced by remember { mutableStateOf(initialPreset.id == AdvisorProviderPresetId.CUSTOM) }
    var apiKey by remember { mutableStateOf("") }
    val selectedPreset = AdvisorProviderPreset.entries.first { it.id == selectedPresetId }
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(selectedPresetId, baseUrl, providerId) {
        if (baseUrl.startsWith("https://") || baseUrl.startsWith("http://localhost")) {
            onFetchModels(baseUrl, apiKey.takeIf(String::isNotBlank), providerId, profileId)
        }
    }

    LaunchedEffect(availableModels, userEditedModel) {
        if (!userEditedModel && availableModels.isNotEmpty()) {
            selectDefaultNewestFreeModel(availableModels)?.let { best ->
                model = best.id
                if (best.supportsVision) {
                    capabilities = capabilities + AiCapability.VISION_INPUT
                }
            }
        }
    }

    val normalizedDraft =
        AdvisorConfig(
            baseUrl = baseUrl.trim().trimEnd('/'),
            model = model.trim(),
            apiFormat = apiFormat,
            providerId = providerId,
            profileId = profileId,
            capabilities = capabilities + AiCapability.TEXT_GENERATION,
        )
    val canReuseExistingKey = normalizedDraft.profileId in configuredProfileIds || (hasKey && normalizedDraft == currentConfig)
    AppDialog(s.advisorSetupTitle, onClose, s.close, onDismissRequest = onClose, maxWidth = 480.dp) {
        Text(s.advisorSetupBody, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(s.advisorProvider, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val providerRows = remember { AdvisorProviderPreset.entries.chunked(3) }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            providerRows.forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowPresets.forEach { preset ->
                        val selected = selectedPresetId == preset.id
                        val label =
                            if (preset.id == AdvisorProviderPresetId.CUSTOM) {
                                s.advisorCustomProvider
                            } else {
                                preset.displayName
                            }
                        Box(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                        },
                                    )
                                    .border(
                                        width = if (selected) 1.2.dp else 1.dp,
                                        color =
                                            if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                                            },
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .clickable {
                                        selectedPresetId = preset.id
                                        userEditedModel = false
                                        preset.config?.let {
                                            baseUrl = it.baseUrl
                                            model = it.model
                                            apiFormat = it.apiFormat
                                            providerId = it.providerId
                                            profileId = it.profileId
                                            capabilities = it.capabilities
                                            showAdvanced = false
                                        } ?: run {
                                            providerId = "custom"
                                            profileId = "custom-default"
                                            capabilities = setOf(AiCapability.TEXT_GENERATION)
                                            showAdvanced = true
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, letterSpacing = 0.sp),
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color =
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(3 - rowPresets.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Text(
            text = advisorProviderGuideText(selectedPresetId, s),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AdvisorModelSelectorSection(
            s = s,
            selectedModelId = model,
            models = availableModels,
            isLoading = isLoadingModels,
            isFromApi = modelsFromApi,
            onRefresh = {
                onFetchModels(baseUrl, apiKey.takeIf(String::isNotBlank), providerId, profileId)
            },
            onSelectModel = { option ->
                model = option.id
                userEditedModel = true
                if (option.supportsVision) {
                    capabilities = capabilities + AiCapability.VISION_INPUT
                }
            },
        )
        selectedPreset.apiKeyUrl?.let { apiKeyUrl ->
            Row(
                modifier =
                    Modifier.clickable { uriHandler.openUri(apiKeyUrl) }
                        .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    s.advisorGetApiKey.replace("{provider}", selectedPreset.displayName),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        if (selectedPresetId != AdvisorProviderPresetId.CUSTOM) {
            Text(
                s.advisorAdvancedSettings,
                modifier = Modifier.clickable { showAdvanced = !showAdvanced },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (showAdvanced) {
            CompactInput(baseUrl, { baseUrl = it }, s.advisorBaseUrl)
            CompactInput(model, { model = it }, s.advisorModel)
            Text(s.advisorApiFormat, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppToggleChip(
                    selected = apiFormat == AdvisorApiFormat.CHAT_COMPLETIONS,
                    onClick = { apiFormat = AdvisorApiFormat.CHAT_COMPLETIONS },
                    text = s.advisorChatCompletions,
                )
                AppToggleChip(
                    selected = apiFormat == AdvisorApiFormat.RESPONSES,
                    onClick = { apiFormat = AdvisorApiFormat.RESPONSES },
                    text = s.advisorResponses,
                )
            }
            Text(
                s.advisorCapabilities,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CapabilityToggle(
                    label = s.advisorVisionInput,
                    capability = AiCapability.VISION_INPUT,
                    capabilities = capabilities,
                    onChange = { capabilities = it },
                )
                CapabilityToggle(
                    label = s.advisorStructuredOutput,
                    capability = AiCapability.STRUCTURED_OUTPUT,
                    capabilities = capabilities,
                    onChange = { capabilities = it },
                )
                CapabilityToggle(
                    label = s.advisorStreaming,
                    capability = AiCapability.STREAMING,
                    capabilities = capabilities,
                    onChange = { capabilities = it },
                )
            }
            Text(
                s.advisorCapabilitiesHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text(if (canReuseExistingKey) s.advisorReplaceKeyHint else s.advisorApiKey) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(s.advisorPrivacy, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        failure?.let {
            Text(advisorErrorText(it, s), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            CompactPrimaryButton(
                s.advisorSaveConnection,
                enabled = !isSaving && baseUrl.isNotBlank() && model.isNotBlank() && (canReuseExistingKey || apiKey.isNotBlank()),
                modifier = Modifier.fillMaxWidth(),
                squared = true,
                onClick = { onSave(normalizedDraft, apiKey.takeIf(String::isNotBlank)) },
            )
            if (hasKey) {
                CompactPrimaryButton(
                    s.advisorRefreshOverview,
                    compact = true,
                    subtle = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onRefreshOverview,
                )
                CompactPrimaryButton(
                    s.advisorDisconnect,
                    compact = true,
                    subtle = true,
                    danger = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDisconnect,
                )
            }
        }
    }
}

@Composable
private fun CapabilityToggle(
    label: String,
    capability: AiCapability,
    capabilities: Set<AiCapability>,
    onChange: (Set<AiCapability>) -> Unit,
) {
    val selected = capability in capabilities
    AppToggleChip(
        selected = selected,
        onClick = {
            onChange(if (selected) capabilities - capability else capabilities + capability)
        },
        text = label,
    )
}

internal fun advisorErrorText(
    failure: AdvisorFailure,
    s: AppStrings,
): String {
    val message =
        when (failure.code) {
            AdvisorFailureCode.INVALID_BASE_URL -> s.advisorInvalidBaseUrl
            AdvisorFailureCode.MODEL_REQUIRED -> s.advisorModelRequired
            AdvisorFailureCode.API_KEY_REQUIRED -> s.advisorKeyRequired
            AdvisorFailureCode.NOT_CONFIGURED -> s.advisorNotConfigured
            AdvisorFailureCode.SECURE_STORAGE -> s.advisorSecureStorageError
            AdvisorFailureCode.AUTHENTICATION -> s.v38.advisorErrorAuth
            AdvisorFailureCode.RATE_LIMITED -> s.v38.advisorErrorRateLimited
            AdvisorFailureCode.TIMEOUT -> s.v38.advisorErrorTimeout
            AdvisorFailureCode.NETWORK -> s.v38.advisorErrorNetwork
            AdvisorFailureCode.INVALID_RESPONSE -> s.v38.advisorErrorInvalidResponse
            AdvisorFailureCode.UNSUPPORTED_CAPABILITY -> s.v38.advisorErrorUnsupported
            AdvisorFailureCode.CANCELLED -> s.advisorMessageCancelled
            AdvisorFailureCode.DATABASE,
            AdvisorFailureCode.REQUEST_FAILED,
            -> s.advisorRequestFailed
        }
    return failure.detail?.takeIf(String::isNotBlank)?.let { "$message\n$it" } ?: message
}

@Composable
private fun AdvisorMessageBubble(
    message: AdvisorMessage,
    currentMonth: YearMonth,
    s: AppStrings,
    canRegenerate: Boolean,
    onRetry: () -> Unit,
    appliedActionKeys: Set<String>,
    onApplyAction: (String, AdvisorActionProposal) -> Unit,
    showRetryForFailure: Boolean = true,
) {
    val advisor = message.role == AdvisorRole.ADVISOR
    val palette = LocalGystPalette.current

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember(message.id) { mutableStateOf(false) }

    val parsed =
        remember(message.content, currentMonth, advisor) {
            if (advisor) {
                parseAdvisorMessage(message.content, currentMonth)
            } else {
                null
            }
        }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (advisor) Arrangement.Start else Arrangement.End) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth(if (advisor) 1f else 0.84f)
                    .then(
                        if (!advisor) {
                            Modifier
                                .clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                    RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                                )
                                .padding(horizontal = 13.dp, vertical = 10.dp)
                        } else {
                            Modifier.padding(vertical = 2.dp)
                        },
                    )
                    .semantics {
                        if (message.status in setOf(ConversationMessageStatus.PENDING, ConversationMessageStatus.STREAMING)) {
                            liveRegion = LiveRegionMode.Polite
                        }
                    },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (advisor) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GystBrandMark(size = 18.dp)
                    Text(
                        text = s.planningAdvisor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    message.modelId?.takeIf(String::isNotBlank)?.let { modelId ->
                        Text(
                            text = "• $modelId",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (advisor && parsed != null) {
                if (parsed.markdownContent.isNotBlank()) {
                    AdvisorMarkdown(
                        content = parsed.markdownContent,
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                }
                parsed.actions.forEach { proposal ->
                    val actionKey = "${message.id}:${proposal.key}"
                    AdvisorActionProposalCard(
                        s = s,
                        proposal = proposal,
                        applied = actionKey in appliedActionKeys,
                        onApply = { onApplyAction(actionKey, proposal) },
                    )
                }
            } else if (message.content.isNotBlank()) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            when (message.status) {
                ConversationMessageStatus.PENDING -> {
                    AdvisorPulsingIndicator(label = s.v38.advisorThinkingStatus)
                }
                ConversationMessageStatus.STREAMING -> {
                    AdvisorPulsingIndicator(label = s.v38.advisorWritingStatus)
                }
                ConversationMessageStatus.FAILED,
                ConversationMessageStatus.CANCELLED,
                -> {
                    val failed = message.status == ConversationMessageStatus.FAILED
                    val resolvedErrorLabel =
                        if (failed) {
                            val parsedCode =
                                message.errorCode?.let { raw ->
                                    runCatching { AdvisorFailureCode.valueOf(raw) }.getOrNull()
                                }
                            if (parsedCode != null) {
                                advisorErrorText(AdvisorFailure(parsedCode, message.errorDetail), s)
                            } else {
                                message.errorDetail?.takeIf(String::isNotBlank) ?: s.advisorMessageFailed
                            }
                        } else {
                            s.advisorMessageCancelled
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (failed) Icons.Default.ErrorOutline else Icons.Default.Cancel,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            resolvedErrorLabel,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (showRetryForFailure && message.id.isNotBlank()) {
                            CompactPrimaryButton(
                                text = s.advisorRetry,
                                compact = true,
                                subtle = true,
                                leadingContent = {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                },
                                onClick = onRetry,
                            )
                        }
                    }
                }
                ConversationMessageStatus.COMPLETED -> {
                    if (advisor && parsed != null && parsed.markdownContent.isNotBlank()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            clipboard.setText(AnnotatedString(parsed.markdownContent))
                                            copied = true
                                            scope.launch {
                                                delay(1800)
                                                copied = false
                                            }
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = s.v38.advisorCopyAction,
                                    modifier = Modifier.size(13.dp),
                                    tint = if (copied) palette.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (copied) s.v38.advisorCopiedFeedback else s.v38.advisorCopyAction,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (copied) palette.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (canRegenerate) {
                                Row(
                                    modifier =
                                        Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(onClick = onRetry)
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = s.v38.advisorRegenerateAction,
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = s.v38.advisorRegenerateAction,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
