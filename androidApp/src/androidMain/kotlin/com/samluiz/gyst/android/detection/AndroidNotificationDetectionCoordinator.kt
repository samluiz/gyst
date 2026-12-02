package com.samluiz.gyst.android.detection

import com.samluiz.gyst.domain.model.CandidateSource
import com.samluiz.gyst.domain.model.CandidateStatus
import com.samluiz.gyst.domain.model.MonitoredApplication
import com.samluiz.gyst.domain.model.MonitoredApplicationPolicy
import com.samluiz.gyst.domain.model.NotificationIngestion
import com.samluiz.gyst.domain.model.NotificationProcessingStatus
import com.samluiz.gyst.domain.model.TransactionCandidate
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.transactionFingerprint
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceSettingKeys
import com.samluiz.gyst.domain.repository.ApproveExpenseCandidateCommand
import com.samluiz.gyst.domain.repository.CandidateApprovalFailure
import com.samluiz.gyst.domain.repository.CandidateApprovalRepository
import com.samluiz.gyst.domain.repository.CandidateApprovalResult
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.MonitoredApplicationRepository
import com.samluiz.gyst.domain.repository.NotificationIngestionRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.TransactionCandidateRepository
import com.samluiz.gyst.domain.service.AutomaticDetectionSettingKeys
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionState
import com.samluiz.gyst.domain.service.DetectionApplication
import com.samluiz.gyst.domain.service.DetectionPermissionState
import com.samluiz.gyst.domain.service.DetectionServiceError
import com.samluiz.gyst.domain.service.FinancialNotificationRuleEngine
import com.samluiz.gyst.domain.service.FinancialNotificationRuleResult
import com.samluiz.gyst.domain.service.FinancialNotificationText
import com.samluiz.gyst.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock

/**
 * Owns Android framework notification ingestion using the local rule engine and shared domain
 * candidate pipeline. Raw notification bodies never leave the device and are redacted immediately.
 */
class AndroidNotificationDetectionCoordinator(
    private val settingsRepository: SettingsRepository,
    private val monitoredApplicationRepository: MonitoredApplicationRepository,
    private val ingestionRepository: NotificationIngestionRepository,
    private val candidateRepository: TransactionCandidateRepository,
    private val candidateApprovalRepository: CandidateApprovalRepository,
    private val categoryRepository: CategoryRepository,
    private val permissionGateway: DetectionPermissionController,
    private val applicationCatalog: InstalledApplicationSource,
    private val notifier: DetectedTransactionNotificationSink,
    private val expenseRepository: ExpenseRepository? = null,
    private val onOpenFinanceRealtimeSignal: (suspend () -> Unit)? = null,
    private val ruleEngine: FinancialNotificationRuleEngine = FinancialNotificationRuleEngine(),
    private val candidateFactory: NotificationCandidateFactory = NotificationCandidateFactory(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AutomaticTransactionDetectionService,
    NotificationIngress,
    NotificationListenerLifecycleObserver {
    private val mutableState = MutableStateFlow(AutomaticTransactionDetectionState())
    override val state: StateFlow<AutomaticTransactionDetectionState> = mutableState.asStateFlow()

    private val initializationMutex = Mutex()
    private val ingestionMutex = Mutex()
    private val notificationDeliveryMutex = Mutex()
    private val initializationReplayRequested = AtomicBoolean(false)

    @Volatile
    private var runtimePolicy = RuntimePolicy()

    @Volatile
    private var listenerConnected = false

    @Volatile
    private var databaseReplacementSuspended = false

    @Volatile
    private var applicationNotificationPermissionRequester: ((String) -> Unit)? = null

    @Volatile
    private var applicationNotificationShouldShowRationale: (() -> Boolean)? = null

    fun install() {
        AndroidDetectionRuntime.install(
            AndroidDetectionBindings(
                ingress = this,
                lifecycleObserver = this,
            ),
        )
        scope.launch { initialize() }
    }

    override suspend fun initialize() {
        initializationMutex.withLock {
            databaseReplacementSuspended = false
            initializationReplayRequested.set(false)
            refreshState()
            requestPostInitializationReplay()
            deliverPendingNotifications()
        }
    }

    override suspend fun suspendProcessingForDatabaseReplacement() {
        databaseReplacementSuspended = true
        runtimePolicy = runtimePolicy.copy(enabled = false)
        ingestionMutex.withLock { Unit }
    }

    override suspend fun refresh() {
        refreshState()
    }

    override suspend fun installedApplications(): List<DetectionApplication> =
        withContext(Dispatchers.IO) {
            val policies = monitoredApplicationRepository.list().associateBy(MonitoredApplication::packageName)
            applicationCatalog.listLaunchableApplications().map { application ->
                val stored = policies[application.packageName]
                DetectionApplication(
                    packageName = application.packageName,
                    displayName = application.displayName,
                    policy = stored?.policy ?: MonitoredApplicationPolicy.BLOCK,
                    enabled = stored?.enabled == true,
                )
            }
        }

    override suspend fun setEnabled(enabled: Boolean) {
        if (!enabled) runtimePolicy = runtimePolicy.copy(enabled = false)
        settingsRepository.setString(AutomaticDetectionSettingKeys.ENABLED, enabled.toString())
        if (enabled) {
            permissionGateway.requestListenerRebind()
        } else {
            suppressPendingNotifications()
        }
        refreshState()
        if (enabled) deliverPendingNotifications()
    }

    override suspend fun setUserNotificationsEnabled(enabled: Boolean) {
        settingsRepository.setString(AutomaticDetectionSettingKeys.USER_NOTIFICATIONS_ENABLED, enabled.toString())
        if (!enabled) suppressPendingNotifications()
        refreshState()
        if (enabled) deliverPendingNotifications()
    }

    override suspend fun setApplicationPolicy(
        packageName: String,
        displayName: String,
        policy: MonitoredApplicationPolicy,
        enabled: Boolean,
    ) {
        require(PACKAGE_NAME_PATTERN.matches(packageName)) { "Invalid Android package name" }
        val now = Clock.System.now()
        val existing = monitoredApplicationRepository.get(packageName)
        monitoredApplicationRepository.upsert(
            MonitoredApplication(
                packageName = packageName,
                displayName = displayName.trim().take(MAX_APPLICATION_NAME_LENGTH).ifBlank { packageName },
                policy = policy,
                enabled = enabled,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
        refreshState()
        if (runtimePolicy.enabled) permissionGateway.requestListenerRebind()
    }

    override suspend fun updateSuggestion(candidate: TransactionCandidate) {
        require(candidate.source == CandidateSource.ANDROID_NOTIFICATION)
        val fingerprint =
            transactionFingerprint(
                date = candidate.occurredDate,
                amountCents = candidate.amountCents,
                currency = candidate.currency,
                description = candidate.description,
                account = candidate.accountOrPaymentMethod,
                type = candidate.transactionType,
            )
        val updated = decorateDuplicates(candidate.copy(fingerprint = fingerprint, updatedAt = Clock.System.now()))
        candidateRepository.update(updated)
        updateDeliveredNotification(updated)
        refreshState()
    }

    override suspend fun suggestion(id: String): TransactionCandidate? =
        candidateRepository.get(id)?.takeIf { it.source == CandidateSource.ANDROID_NOTIFICATION }

    override suspend fun approveSuggestion(candidateId: String): CandidateApprovalResult {
        val candidate =
            candidateRepository.get(candidateId)
                ?: return CandidateApprovalResult.Rejected(CandidateApprovalFailure.CANDIDATE_NOT_FOUND)
        if (candidate.source != CandidateSource.ANDROID_NOTIFICATION) {
            return CandidateApprovalResult.Rejected(CandidateApprovalFailure.INVALID_CANDIDATE)
        }
        val now = Clock.System.now()
        val result =
            candidateApprovalRepository.approve(
                ApproveExpenseCandidateCommand(
                    candidateId = candidateId,
                    expenseId = "expense-${UUID.randomUUID()}",
                    originId = "origin-${UUID.randomUUID()}",
                    createdAt = now,
                ),
            )
        if (result is CandidateApprovalResult.Approved || result is CandidateApprovalResult.AlreadyApproved) {
            closeDetectionNotification(candidateId)
            AppLogger.i(TAG, "A notification-derived suggestion was approved")
        }
        refreshState()
        return result
    }

    override suspend fun rejectSuggestion(candidateId: String): Boolean {
        val candidate = candidateRepository.get(candidateId) ?: return false
        if (candidate.source != CandidateSource.ANDROID_NOTIFICATION) return false
        val changed =
            candidateRepository.transitionStatus(
                id = candidateId,
                expectedStatus = CandidateStatus.NEEDS_REVIEW,
                status = CandidateStatus.REJECTED,
                retryCount = candidate.retryCount,
                errorType = null,
                safeErrorMessage = null,
                updatedAt = Clock.System.now(),
            )
        if (changed) {
            closeDetectionNotification(candidateId)
            AppLogger.i(TAG, "A notification-derived suggestion was rejected")
        }
        refreshState()
        return changed
    }

    override suspend fun deleteSuggestion(candidateId: String): Boolean {
        val candidate = candidateRepository.get(candidateId) ?: return true
        if (candidate.source != CandidateSource.ANDROID_NOTIFICATION || candidate.status == CandidateStatus.APPROVED) {
            return false
        }
        candidateRepository.deleteUnapproved(candidateId)
        closeDetectionNotification(candidateId)
        refreshState()
        return candidateRepository.get(candidateId) == null
    }

    override suspend fun deleteNotificationDerivedData() {
        candidateRepository.pendingReview()
            .filter { it.source == CandidateSource.ANDROID_NOTIFICATION }
            .forEach { notifier.cancel(it.id) }
        notificationDeliveryMutex.withLock {
            settingsRepository.setString(AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS, "")
        }
        ingestionRepository.deleteAll()
        refreshState()
    }

    override fun bindApplicationNotificationPermissionRequester(
        requester: ((String) -> Unit)?,
        shouldShowRationale: (() -> Boolean)?,
    ) {
        applicationNotificationPermissionRequester = requester
        applicationNotificationShouldShowRationale = shouldShowRationale
        scope.launch { refreshState() }
    }

    override fun requestApplicationNotificationPermission(): Boolean {
        if (
            mutableState.value.applicationNotificationPermission !=
            DetectionPermissionState.DENIED_CAN_REQUEST
        ) {
            return false
        }
        val requester = applicationNotificationPermissionRequester ?: return false
        scope.launch {
            settingsRepository.setString(
                AutomaticDetectionSettingKeys.POST_NOTIFICATIONS_REQUESTED,
                true.toString(),
            )
        }
        requester(AndroidDetectionPermissionGateway.POST_NOTIFICATIONS_PERMISSION)
        return true
    }

    override fun onApplicationNotificationPermissionResult(granted: Boolean) {
        scope.launch {
            settingsRepository.setString(
                AutomaticDetectionSettingKeys.POST_NOTIFICATIONS_REQUESTED,
                true.toString(),
            )
            refreshState()
            if (granted) deliverPendingNotifications()
        }
    }

    override fun openNotificationAccessSettings(): Boolean = permissionGateway.openNotificationListenerSettings()

    override fun openApplicationNotificationSettings(): Boolean = permissionGateway.openApplicationNotificationSettings()

    override fun shouldCollect(sourcePackage: String): Boolean = runtimePolicy.canCollect(sourcePackage)

    override fun onPosted(envelope: AndroidNotificationEnvelope) {
        scope.launch {
            try {
                processPostedNotification(envelope)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                AppLogger.e(TAG, "Notification ingestion failed")
            }
        }
    }

    override fun onRemoved(identity: AndroidNotificationIdentity) {
        // A dismissed source notification must not delete a durable suggestion awaiting review.
    }

    override fun onListenerConnected() {
        listenerConnected = true
        scope.launch {
            refreshState()
            requestPostInitializationReplay()
        }
    }

    override fun onListenerDisconnected() {
        listenerConnected = false
        if (runtimePolicy.enabled && runtimePolicy.listenerAccessGranted) {
            permissionGateway.requestListenerRebind()
        }
        scope.launch { refreshState() }
    }

    private suspend fun processPostedNotification(envelope: AndroidNotificationEnvelope) {
        ingestionMutex.withLock {
            if (!shouldCollect(envelope.identity.sourcePackage)) return
            val ruleResult =
                ruleEngine.evaluate(
                    FinancialNotificationText(
                        sourcePackage = envelope.identity.sourcePackage,
                        title = envelope.title,
                        text = envelope.text,
                        expandedText = envelope.expandedText,
                        category = envelope.category,
                        channelId = envelope.channelId,
                    ),
                )
            if (ruleResult !is FinancialNotificationRuleResult.Candidate) return

            // When Open Finance is the active source of truth, never create redundant manual review
            // suggestions or "tap to review and add" notifications; instead use the bank push as a
            // real-time hint to refresh Open Finance in the background.
            if (isOpenFinanceModeActive()) {
                suppressPendingNotifications()
                runCatching { onOpenFinanceRealtimeSignal?.invoke() }
                    .onFailure { AppLogger.w(TAG, "Open Finance realtime sync trigger skipped") }
                return
            }

            val fingerprint = AndroidNotificationFingerprint.create(envelope)
            val existing = ingestionRepository.getByFingerprint(fingerprint)
            if (existing != null) {
                if (existing.candidateId == null && existing.processingStatus in RULE_REPLAYABLE_STATUSES) {
                    completeRuleSuggestion(existing, ruleResult)
                }
                return
            }

            val now = Clock.System.now()
            val postedAt = kotlin.time.Instant.fromEpochMilliseconds(envelope.postedAtEpochMillis)
            val ingestion =
                NotificationIngestion(
                    id = "notif-${UUID.randomUUID()}",
                    sourcePackage = envelope.identity.sourcePackage,
                    notificationId = envelope.identity.notificationId.toLong(),
                    notificationKey = envelope.identity.notificationKey,
                    notificationFingerprint = fingerprint,
                    postedAt = postedAt,
                    title = null,
                    mainText = null,
                    expandedText = null,
                    channelId = envelope.channelId,
                    category = envelope.category,
                    normalizedText = null,
                    processingStatus = NotificationProcessingStatus.RECEIVED,
                    candidateId = null,
                    retryCount = 0,
                    errorType = null,
                    errorMessage = null,
                    contentRedactedAt = now,
                    createdAt = now,
                    updatedAt = now,
                )
            val persisted = ingestionRepository.insertIdempotently(ingestion)
            if (persisted.id != ingestion.id) return
            completeRuleSuggestion(persisted, ruleResult)
        }
    }

    private suspend fun completeRuleSuggestion(
        ingestion: NotificationIngestion,
        ruleResult: FinancialNotificationRuleResult.Candidate,
    ) {
        val postedMonth = YearMonth.fromDate(ingestion.postedAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)
        val recentExpenses =
            expenseRepository?.let { repo ->
                runCatching { repo.byMonth(postedMonth) + repo.byMonth(postedMonth.plusMonths(-1)) }
                    .getOrDefault(emptyList())
            }.orEmpty()
        val candidate =
            candidateFactory.create(
                input =
                    NotificationCandidateInput(
                        sourcePackage = ingestion.sourcePackage,
                        notificationFingerprint = ingestion.notificationFingerprint,
                        postedAt = ingestion.postedAt,
                        extraction = ruleResult.extraction,
                    ),
                categories = categoryRepository.list(),
                now = Clock.System.now(),
                recentExpenses = recentExpenses,
            )
        completeWithSuggestion(ingestion, candidate)
    }

    private suspend fun completeWithSuggestion(
        ingestion: NotificationIngestion,
        candidate: TransactionCandidate,
    ) {
        val existing = candidateRepository.getByIdempotencyKey(candidate.idempotencyKey)
        val reviewable = existing ?: decorateDuplicates(candidate)
        val stored = ingestionRepository.storeSuggestionAndRedact(ingestion.id, reviewable, Clock.System.now())
        refreshState()
        if (existing == null) {
            deliverNotificationIfNeeded(stored)
        } else {
            AppLogger.i(TAG, "duplicate_suggestion_suppressed source=ANDROID_NOTIFICATION")
        }
    }

    private suspend fun decorateDuplicates(candidate: TransactionCandidate): TransactionCandidate {
        val duplicateCandidate =
            candidate.fingerprint?.let { fingerprint ->
                candidateRepository.duplicatesByFingerprint(fingerprint, candidate.id).firstOrNull()
            }
        val duplicateExpense =
            candidateRepository.potentialExistingExpenseIds(candidate).firstOrNull()
        val warnings =
            if (duplicateCandidate != null || duplicateExpense != null) {
                (candidate.warnings + POSSIBLE_DUPLICATE_WARNING).distinct()
            } else {
                candidate.warnings.filterNot { it == POSSIBLE_DUPLICATE_WARNING }
            }
        return candidate.copy(
            duplicateCandidateId = duplicateCandidate?.id,
            duplicateExpenseId = duplicateExpense,
            warnings = warnings,
        )
    }

    private suspend fun refreshState() {
        try {
            val enabled = settingsRepository.getString(AutomaticDetectionSettingKeys.ENABLED) == true.toString()
            val openFinanceModeActive = isOpenFinanceModeActive()
            val userNotifications =
                settingsRepository.getString(AutomaticDetectionSettingKeys.USER_NOTIFICATIONS_ENABLED) != false.toString()
            val permissionPreviouslyRequested =
                settingsRepository.getString(AutomaticDetectionSettingKeys.POST_NOTIFICATIONS_REQUESTED) == true.toString()
            val permissions =
                permissionGateway.snapshot(
                    permissionWasRequestedBefore = permissionPreviouslyRequested,
                    shouldShowRationale = applicationNotificationShouldShowRationale?.invoke() ?: false,
                )
            val monitored = monitoredApplicationRepository.list()
            val pending =
                candidateRepository.pendingReview()
                    .filter { it.source == CandidateSource.ANDROID_NOTIFICATION }
            val allowedPackages =
                monitored
                    .filter { it.enabled && it.policy == MonitoredApplicationPolicy.ALLOW }
                    .mapTo(mutableSetOf()) { it.packageName }
            val previousState = mutableState.value
            runtimePolicy =
                RuntimePolicy(
                    enabled = enabled && !databaseReplacementSuspended,
                    listenerAccessGranted = permissions.notificationListenerAccessGranted,
                    userNotificationsEnabled = userNotifications,
                    openFinanceModeActive = openFinanceModeActive,
                    allowedPackages = allowedPackages,
                )
            if (openFinanceModeActive) {
                suppressPendingNotifications()
            }
            if (
                previousState.initialized &&
                previousState.applicationNotificationPermission != permissions.applicationNotificationPermission.toDomain()
            ) {
                AppLogger.i(
                    TAG,
                    "application_notification_permission_changed state=${permissions.applicationNotificationPermission.name}",
                )
            }
            mutableState.value =
                AutomaticTransactionDetectionState(
                    isSupported = true,
                    initialized = true,
                    enabled = enabled,
                    userNotificationsEnabled = userNotifications,
                    notificationListenerAccessGranted = permissions.notificationListenerAccessGranted,
                    applicationNotificationsEnabled = permissions.applicationNotificationsEnabled,
                    applicationNotificationPermission = permissions.applicationNotificationPermission.toDomain(),
                    listenerConnected = listenerConnected,
                    monitoredApplications = monitored.map(MonitoredApplication::toDetectionApplication),
                    pendingSuggestions = pending,
                    lastError = null,
                )
            pruneDeliveredSuggestionIds(pending.mapTo(mutableSetOf()) { it.id })
        } catch (_: Throwable) {
            mutableState.value = mutableState.value.copy(initialized = true, lastError = DetectionServiceError.DATABASE)
            AppLogger.e(TAG, "Automatic transaction detection state refresh failed")
        }
    }

    private suspend fun isOpenFinanceModeActive(): Boolean =
        settingsRepository
            .getString(OpenFinanceSettingKeys.LEDGER_MODE)
            .equals(LedgerMode.OPEN_FINANCE.name, ignoreCase = true)

    private suspend fun deliverPendingNotifications() {
        if (!runtimePolicy.enabled || !runtimePolicy.userNotificationsEnabled || runtimePolicy.openFinanceModeActive) return
        candidateRepository.pendingReview()
            .filter { it.source == CandidateSource.ANDROID_NOTIFICATION }
            .forEach { deliverNotificationIfNeeded(it) }
    }

    private suspend fun suppressPendingNotifications() {
        notificationDeliveryMutex.withLock {
            candidateRepository.pendingReview()
                .filter { it.source == CandidateSource.ANDROID_NOTIFICATION }
                .forEach { candidate -> notifier.cancel(candidate.id) }
            settingsRepository.setString(AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS, "")
        }
    }

    private suspend fun deliverNotificationIfNeeded(candidate: TransactionCandidate) {
        notificationDeliveryMutex.withLock {
            if (!runtimePolicy.enabled || !runtimePolicy.userNotificationsEnabled || runtimePolicy.openFinanceModeActive) {
                return@withLock
            }
            val delivered = readDeliveredSuggestionIds()
            if (candidate.id in delivered) return@withLock
            val delivery =
                notifier.notify(
                    DetectedTransactionNotification(
                        suggestionId = candidate.id,
                        formattedAmount = candidate.formattedAmount(),
                        merchantOrDescription = candidate.description,
                    ),
                )
            when (delivery) {
                DetectionNotificationDelivery.SENT -> {
                    delivered += candidate.id
                    writeDeliveredSuggestionIds(delivered)
                }
                DetectionNotificationDelivery.PERMISSION_DENIED,
                DetectionNotificationDelivery.APP_NOTIFICATIONS_DISABLED,
                -> {
                    mutableState.value =
                        mutableState.value.copy(lastError = DetectionServiceError.APPLICATION_NOTIFICATION_PERMISSION_DENIED)
                }
                DetectionNotificationDelivery.DELIVERY_FAILED -> {
                    AppLogger.w(TAG, "Detected-transaction notification delivery failed")
                }
                DetectionNotificationDelivery.INVALID_SUGGESTION_ID -> {
                    AppLogger.e(TAG, "Detected-transaction notification had an invalid local identifier")
                }
            }
        }
    }

    private suspend fun updateDeliveredNotification(candidate: TransactionCandidate) {
        notificationDeliveryMutex.withLock {
            if (!runtimePolicy.enabled || !runtimePolicy.userNotificationsEnabled) return@withLock
            if (candidate.id !in readDeliveredSuggestionIds()) return@withLock
            notifier.notify(
                DetectedTransactionNotification(
                    suggestionId = candidate.id,
                    formattedAmount = candidate.formattedAmount(),
                    merchantOrDescription = candidate.description,
                ),
            )
        }
    }

    private suspend fun closeDetectionNotification(candidateId: String) {
        notificationDeliveryMutex.withLock {
            notifier.cancel(candidateId)
            val delivered = readDeliveredSuggestionIds()
            if (delivered.remove(candidateId)) {
                writeDeliveredSuggestionIds(delivered)
            }
        }
    }

    private suspend fun pruneDeliveredSuggestionIds(activePendingIds: Set<String>) {
        notificationDeliveryMutex.withLock {
            val delivered = readDeliveredSuggestionIds()
            if (delivered.retainAll(activePendingIds)) {
                writeDeliveredSuggestionIds(delivered)
            }
        }
    }

    private suspend fun readDeliveredSuggestionIds(): MutableSet<String> =
        settingsRepository.getString(AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS)
            .orEmpty()
            .split(',')
            .map(String::trim)
            .filterTo(mutableSetOf(), String::isNotEmpty)

    private suspend fun writeDeliveredSuggestionIds(ids: Set<String>) {
        settingsRepository.setString(
            AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS,
            ids.sorted().joinToString(","),
        )
    }

    private fun requestPostInitializationReplay() {
        if (!runtimePolicy.enabled || !runtimePolicy.listenerAccessGranted) return
        if (initializationReplayRequested.compareAndSet(false, true)) {
            permissionGateway.requestListenerRebind()
        }
    }

    private data class RuntimePolicy(
        val enabled: Boolean = false,
        val listenerAccessGranted: Boolean = false,
        val userNotificationsEnabled: Boolean = true,
        val openFinanceModeActive: Boolean = false,
        val allowedPackages: Set<String> = emptySet(),
    ) {
        fun canCollect(sourcePackage: String): Boolean = enabled && listenerAccessGranted && sourcePackage in allowedPackages
    }

    private companion object {
        const val TAG = "AndroidDetection"
        const val MAX_APPLICATION_NAME_LENGTH = 120
        const val POSSIBLE_DUPLICATE_WARNING = "possible_duplicate"
        val PACKAGE_NAME_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
        val RULE_REPLAYABLE_STATUSES =
            setOf(
                NotificationProcessingStatus.RECEIVED,
                NotificationProcessingStatus.QUEUED,
                NotificationProcessingStatus.PROCESSING,
                NotificationProcessingStatus.FAILED,
                NotificationProcessingStatus.CANCELLED,
            )
    }
}

private fun MonitoredApplication.toDetectionApplication(): DetectionApplication =
    DetectionApplication(
        packageName = packageName,
        displayName = displayName,
        policy = policy,
        enabled = enabled,
    )

private fun ApplicationNotificationPermissionState.toDomain(): DetectionPermissionState =
    when (this) {
        ApplicationNotificationPermissionState.NOT_REQUIRED -> DetectionPermissionState.NOT_REQUIRED
        ApplicationNotificationPermissionState.GRANTED -> DetectionPermissionState.GRANTED
        ApplicationNotificationPermissionState.DENIED_CAN_REQUEST -> DetectionPermissionState.DENIED_CAN_REQUEST
        ApplicationNotificationPermissionState.DENIED_PERMANENTLY -> DetectionPermissionState.DENIED_PERMANENTLY
    }

private fun TransactionCandidate.formattedAmount(): String? {
    val cents = amountCents ?: return null
    val currencyCode = currency?.uppercase()?.takeIf { it.length == 3 } ?: "BRL"
    val locale = if (currencyCode == "BRL") Locale.forLanguageTag("pt-BR") else Locale.getDefault()
    return runCatching {
        NumberFormat.getCurrencyInstance(locale).apply {
            currency = Currency.getInstance(currencyCode)
        }.format(BigDecimal.valueOf(cents, 2))
    }.getOrNull()
}
