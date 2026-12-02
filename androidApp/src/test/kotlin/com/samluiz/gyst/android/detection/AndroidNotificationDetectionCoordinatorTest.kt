package com.samluiz.gyst.android.detection

import com.samluiz.gyst.domain.model.CandidateSource
import com.samluiz.gyst.domain.model.CandidateStatus
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.MonitoredApplication
import com.samluiz.gyst.domain.model.MonitoredApplicationPolicy
import com.samluiz.gyst.domain.model.NotificationIngestion
import com.samluiz.gyst.domain.model.NotificationProcessingStatus
import com.samluiz.gyst.domain.model.TransactionCandidate
import com.samluiz.gyst.domain.repository.ApproveExpenseCandidateCommand
import com.samluiz.gyst.domain.repository.CandidateApprovalFailure
import com.samluiz.gyst.domain.repository.CandidateApprovalRepository
import com.samluiz.gyst.domain.repository.CandidateApprovalResult
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.MonitoredApplicationRepository
import com.samluiz.gyst.domain.repository.NotificationIngestionRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.TransactionCandidateRepository
import com.samluiz.gyst.domain.service.AutomaticDetectionSettingKeys
import com.samluiz.gyst.domain.service.DetectionPermissionState
import com.samluiz.gyst.domain.service.DetectionServiceError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidNotificationDetectionCoordinatorTest {
    @Test
    fun `feature is disabled by default and blocks collection`() =
        runTest {
            val fixture = createFixture(this)
            fixture.coordinator.initialize()

            val state = fixture.coordinator.state.value
            assertTrue(state.isSupported)
            assertTrue(state.initialized)
            assertFalse(state.enabled)
            assertFalse(fixture.coordinator.shouldCollect(BANK_PACKAGE))
        }

    @Test
    fun `rule-based ingestion creates categorized review suggestion and notifies once`() =
        runTest {
            val fixture = createFixture(this)
            fixture.enableBankDetection()

            fixture.coordinator.onPosted(bankPurchaseEnvelope())
            advanceUntilIdle()

            val pending = fixture.coordinator.state.value.pendingSuggestions
            assertEquals(1, pending.size)
            val suggestion = pending.single()
            assertEquals(CandidateStatus.NEEDS_REVIEW, suggestion.status)
            assertEquals(4_290L, suggestion.amountCents)
            assertEquals("BRL", suggestion.currency)
            assertEquals("cat-market", suggestion.suggestedCategoryId)
            assertEquals(BANK_PACKAGE, suggestion.sourcePage)
            assertNull(suggestion.supportingText)
            assertEquals(1, fixture.notifier.notified.size)

            // Re-initializing must not send a duplicate notification for the same pending suggestion.
            fixture.coordinator.initialize()
            assertEquals(1, fixture.notifier.notified.size)
            assertEquals(
                suggestion.id,
                fixture.settings.getString(AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS),
            )
        }

    @Test
    fun `blocked application and otp messages are ignored before creating suggestions`() =
        runTest {
            val fixture = createFixture(this)
            fixture.enableBankDetection()

            assertFalse(fixture.coordinator.shouldCollect("com.blocked.chat"))
            fixture.coordinator.onPosted(
                bankPurchaseEnvelope(
                    sourcePackage = "com.blocked.chat",
                    key = "blocked-key",
                ),
            )
            fixture.coordinator.onPosted(
                bankPurchaseEnvelope(
                    key = "otp-key",
                    title = "Código de verificação",
                    text = "Seu código OTP é 482910 para confirmar R$ 42,90",
                ),
            )
            advanceUntilIdle()

            assertTrue(fixture.coordinator.state.value.pendingSuggestions.isEmpty())
            assertTrue(fixture.notifier.notified.isEmpty())
        }

    @Test
    fun `approving suggestion closes notification and prunes delivered tracking`() =
        runTest {
            val fixture = createFixture(this)
            fixture.enableBankDetection()

            fixture.coordinator.onPosted(bankPurchaseEnvelope())
            advanceUntilIdle()
            val suggestion = fixture.coordinator.state.value.pendingSuggestions.single()

            val result = fixture.coordinator.approveSuggestion(suggestion.id)

            assertTrue(result is CandidateApprovalResult.Approved)
            assertTrue(fixture.coordinator.state.value.pendingSuggestions.isEmpty())
            assertEquals(listOf(suggestion.id), fixture.notifier.cancelled)
            assertEquals("", fixture.settings.getString(AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS))
        }

    @Test
    fun `rejecting and deleting suggestions clear notification and queue`() =
        runTest {
            val fixture = createFixture(this)
            fixture.enableBankDetection()

            fixture.coordinator.onPosted(bankPurchaseEnvelope(key = "k1", notificationId = 1))
            fixture.coordinator.onPosted(
                bankPurchaseEnvelope(
                    key = "k2",
                    notificationId = 2,
                    text = "Compra aprovada no PIX de R$ 19,90 em Uber *Trip",
                ),
            )
            advanceUntilIdle()
            val pending = fixture.coordinator.state.value.pendingSuggestions
            assertEquals(2, pending.size)

            assertTrue(fixture.coordinator.rejectSuggestion(pending[0].id))
            assertTrue(fixture.coordinator.deleteSuggestion(pending[1].id))
            assertTrue(fixture.coordinator.state.value.pendingSuggestions.isEmpty())
            assertEquals(2, fixture.notifier.cancelled.size)
        }

    @Test
    fun `permission denial retains in-app suggestion and records error`() =
        runTest {
            val fixture = createFixture(this)
            fixture.notifier.deliveryResult = DetectionNotificationDelivery.PERMISSION_DENIED
            fixture.enableBankDetection()

            fixture.coordinator.onPosted(bankPurchaseEnvelope())
            advanceUntilIdle()

            assertEquals(1, fixture.coordinator.state.value.pendingSuggestions.size)
            assertEquals(
                DetectionServiceError.APPLICATION_NOTIFICATION_PERMISSION_DENIED,
                fixture.coordinator.state.value.lastError,
            )
        }

    @Test
    fun `deleteNotificationDerivedData cancels alerts and wipes ingestions`() =
        runTest {
            val fixture = createFixture(this)
            fixture.enableBankDetection()
            fixture.coordinator.onPosted(bankPurchaseEnvelope())
            advanceUntilIdle()

            fixture.coordinator.deleteNotificationDerivedData()

            assertTrue(fixture.ingestions.records.isEmpty())
            assertTrue(fixture.notifier.cancelled.isNotEmpty())
            assertEquals("", fixture.settings.getString(AutomaticDetectionSettingKeys.DELIVERED_SUGGESTION_IDS))
        }

    @Test
    fun `suspendProcessingForDatabaseReplacement blocks collection until reinitialized`() =
        runTest {
            val fixture = createFixture(this)
            fixture.enableBankDetection()
            assertTrue(fixture.coordinator.shouldCollect(BANK_PACKAGE))

            fixture.coordinator.suspendProcessingForDatabaseReplacement()
            assertFalse(fixture.coordinator.shouldCollect(BANK_PACKAGE))

            fixture.coordinator.initialize()
            assertTrue(fixture.coordinator.shouldCollect(BANK_PACKAGE))
        }

    @Test
    fun `application notification permission request updates permission state`() =
        runTest {
            val fixture = createFixture(this)
            fixture.permissions.applicationPermission = ApplicationNotificationPermissionState.DENIED_CAN_REQUEST
            fixture.coordinator.initialize()
            var requestedPermission: String? = null
            fixture.coordinator.bindApplicationNotificationPermissionRequester(
                requester = { requestedPermission = it },
                shouldShowRationale = { false },
            )
            advanceUntilIdle()

            assertEquals(
                DetectionPermissionState.DENIED_CAN_REQUEST,
                fixture.coordinator.state.value.applicationNotificationPermission,
            )
            assertTrue(fixture.coordinator.requestApplicationNotificationPermission())
            assertNotNull(requestedPermission)
        }

    @Test
    fun `open finance mode suppresses legacy suggestions cancels stale alerts and triggers realtime sync`() =
        runTest {
            var realtimeTriggerCount = 0
            val fixture =
                createFixture(
                    scope = this,
                    onOpenFinanceRealtimeSignal = { realtimeTriggerCount++ },
                )
            fixture.enableBankDetection()

            // First create a legacy suggestion while still in MANUAL mode
            fixture.coordinator.onPosted(bankPurchaseEnvelope(key = "manual-1", notificationId = 1))
            advanceUntilIdle()
            assertEquals(1, fixture.notifier.notified.size)
            val legacyId = fixture.coordinator.state.value.pendingSuggestions.single().id

            // Switch to Open Finance mode -> refreshes cancel legacy alerts
            fixture.settings.setString("app.ledger_mode", "OPEN_FINANCE")
            fixture.coordinator.refresh()
            assertTrue(legacyId in fixture.notifier.cancelled)

            // Subsequent bank notification must NOT create a suggestion or notify legacy review,
            // and MUST fire the Open Finance realtime refresh hook instead.
            fixture.coordinator.onPosted(
                bankPurchaseEnvelope(
                    key = "of-live-2",
                    notificationId = 2,
                    text = "Compra aprovada no PIX de R$ 85,00 em Restaurante Novo",
                ),
            )
            advanceUntilIdle()

            assertEquals(1, fixture.coordinator.state.value.pendingSuggestions.size)
            assertEquals(1, fixture.notifier.notified.size)
            assertEquals(1, realtimeTriggerCount)
        }

    private fun createFixture(
        scope: TestScope,
        onOpenFinanceRealtimeSignal: (suspend () -> Unit)? = null,
    ): CoordinatorFixture {
        val settings = InMemorySettingsRepository()
        val monitored = InMemoryMonitoredApplicationRepository()
        val candidates = InMemoryCandidateRepository()
        val ingestions = InMemoryIngestionRepository(candidates)
        val approvals = FakeCandidateApprovalRepository(candidates)
        val categories =
            InMemoryCategoryRepository(
                listOf(
                    Category("cat-market", "Mercado", CategoryType.ESSENTIAL),
                    Category("cat-transport", "Transporte", CategoryType.VARIABLE),
                ),
            )
        val permissions = FakePermissionGateway()
        val catalog =
            InstalledApplicationSource {
                listOf(InstalledApplicationDescriptor(BANK_PACKAGE, "NuBank"))
            }
        val notifier = RecordingNotifier()
        val coordinator =
            AndroidNotificationDetectionCoordinator(
                settingsRepository = settings,
                monitoredApplicationRepository = monitored,
                ingestionRepository = ingestions,
                candidateRepository = candidates,
                candidateApprovalRepository = approvals,
                categoryRepository = categories,
                permissionGateway = permissions,
                applicationCatalog = catalog,
                notifier = notifier,
                onOpenFinanceRealtimeSignal = onOpenFinanceRealtimeSignal,
                candidateFactory = NotificationCandidateFactory(TimeZone.UTC),
                scope = scope,
            )
        return CoordinatorFixture(
            coordinator = coordinator,
            settings = settings,
            monitored = monitored,
            ingestions = ingestions,
            candidates = candidates,
            permissions = permissions,
            notifier = notifier,
        )
    }

    private suspend fun CoordinatorFixture.enableBankDetection() {
        coordinator.initialize()
        coordinator.setApplicationPolicy(
            packageName = BANK_PACKAGE,
            displayName = "NuBank",
            policy = MonitoredApplicationPolicy.ALLOW,
            enabled = true,
        )
        coordinator.setEnabled(true)
    }

    private fun bankPurchaseEnvelope(
        sourcePackage: String = BANK_PACKAGE,
        key: String = "0|$sourcePackage|1|null|1000",
        notificationId: Int = 1,
        title: String = "Compra aprovada",
        text: String = "Compra aprovada no PIX de R$ 42,90 em Supermercado Central",
    ) = AndroidNotificationEnvelope(
        identity =
            AndroidNotificationIdentity(
                sourcePackage = sourcePackage,
                notificationKey = key,
                notificationId = notificationId,
                notificationTag = null,
            ),
        postedAtEpochMillis = Instant.parse("2026-07-14T15:30:00Z").toEpochMilliseconds(),
        title = title,
        text = text,
        expandedText = null,
        category = null,
        channelId = "transactions",
        isOngoing = false,
    )

    private companion object {
        const val BANK_PACKAGE = "com.nu.production"
    }
}

private data class CoordinatorFixture(
    val coordinator: AndroidNotificationDetectionCoordinator,
    val settings: InMemorySettingsRepository,
    val monitored: InMemoryMonitoredApplicationRepository,
    val ingestions: InMemoryIngestionRepository,
    val candidates: InMemoryCandidateRepository,
    val permissions: FakePermissionGateway,
    val notifier: RecordingNotifier,
)

private class InMemorySettingsRepository : SettingsRepository {
    private val values = mutableMapOf<String, String>()

    override suspend fun getString(key: String): String? = values[key]

    override suspend fun setString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }
}

private class InMemoryMonitoredApplicationRepository : MonitoredApplicationRepository {
    private val items = linkedMapOf<String, MonitoredApplication>()

    override suspend fun list(): List<MonitoredApplication> = items.values.toList()

    override suspend fun get(packageName: String): MonitoredApplication? = items[packageName]

    override suspend fun upsert(application: MonitoredApplication) {
        items[application.packageName] = application
    }

    override suspend fun delete(packageName: String) {
        items.remove(packageName)
    }
}

private class InMemoryCategoryRepository(
    initial: List<Category>,
) : CategoryRepository {
    private val items = initial.associateBy(Category::id).toMutableMap()

    override suspend fun list(): List<Category> = items.values.toList()

    override suspend fun upsert(category: Category) {
        items[category.id] = category
    }

    override suspend fun delete(id: String) {
        items.remove(id)
    }

    override suspend fun usageCount(id: String): Long = 0L
}

private class InMemoryCandidateRepository : TransactionCandidateRepository {
    val items = linkedMapOf<String, TransactionCandidate>()

    override suspend fun get(id: String): TransactionCandidate? = items[id]

    override suspend fun getByIdempotencyKey(idempotencyKey: String): TransactionCandidate? =
        items.values.firstOrNull { it.idempotencyKey == idempotencyKey }

    override suspend fun byImportSession(sessionId: String): List<TransactionCandidate> =
        items.values.filter { it.importSessionId == sessionId }

    override suspend fun pendingReview(): List<TransactionCandidate> {
        return items.values.filter { it.status == CandidateStatus.NEEDS_REVIEW }
    }

    override suspend fun duplicatesByFingerprint(
        fingerprint: String,
        excludingCandidateId: String,
    ): List<TransactionCandidate> {
        return items.values.filter { it.fingerprint == fingerprint && it.id != excludingCandidateId }
    }

    override suspend fun potentialExistingExpenseIds(candidate: TransactionCandidate): List<String> = emptyList()

    override suspend fun insert(candidate: TransactionCandidate): TransactionCandidate {
        items[candidate.id] = candidate
        return candidate
    }

    override suspend fun insertAllAtomically(candidates: List<TransactionCandidate>): List<TransactionCandidate> {
        candidates.forEach { items[it.id] = it }
        return candidates
    }

    override suspend fun update(candidate: TransactionCandidate) {
        items[candidate.id] = candidate
    }

    override suspend fun updateAllAtomically(candidates: List<TransactionCandidate>) {
        candidates.forEach { items[it.id] = it }
    }

    override suspend fun updateStatus(
        id: String,
        status: CandidateStatus,
        retryCount: Long,
        errorType: String?,
        safeErrorMessage: String?,
        updatedAt: Instant,
    ) {
        val existing = items[id] ?: return
        items[id] =
            existing.copy(
                status = status,
                retryCount = retryCount,
                errorType = errorType,
                errorMessage = safeErrorMessage,
                updatedAt = updatedAt,
            )
    }

    override suspend fun transitionStatus(
        id: String,
        expectedStatus: CandidateStatus,
        status: CandidateStatus,
        retryCount: Long,
        errorType: String?,
        safeErrorMessage: String?,
        updatedAt: Instant,
    ): Boolean {
        val existing = items[id]
        val canTransition = existing != null && existing.status == expectedStatus
        if (canTransition) {
            items[id] =
                existing.copy(
                    status = status,
                    retryCount = retryCount,
                    errorType = errorType,
                    errorMessage = safeErrorMessage,
                    updatedAt = updatedAt,
                )
        }
        return canTransition
    }

    override suspend fun deleteUnapproved(id: String) {
        val existing = items[id] ?: return
        if (existing.status != CandidateStatus.APPROVED) items.remove(id)
    }
}

private class InMemoryIngestionRepository(
    private val candidateRepository: InMemoryCandidateRepository,
) : NotificationIngestionRepository {
    val records = linkedMapOf<String, NotificationIngestion>()

    override suspend fun get(id: String): NotificationIngestion? = records[id]

    override suspend fun getByFingerprint(fingerprint: String): NotificationIngestion? =
        records.values.firstOrNull { it.notificationFingerprint == fingerprint }

    override suspend fun queuedForProcessing(): List<NotificationIngestion> = emptyList()

    override suspend fun insertIdempotently(ingestion: NotificationIngestion): NotificationIngestion {
        val existing = getByFingerprint(ingestion.notificationFingerprint)
        if (existing != null) return existing
        records[ingestion.id] = ingestion
        return ingestion
    }

    override suspend fun updateStatus(
        id: String,
        status: NotificationProcessingStatus,
        candidateId: String?,
        retryCount: Long,
        errorType: String?,
        safeErrorMessage: String?,
        updatedAt: Instant,
    ) {
        val existing = records[id] ?: return
        records[id] =
            existing.copy(
                processingStatus = status,
                candidateId = candidateId,
                retryCount = retryCount,
                errorType = errorType,
                errorMessage = safeErrorMessage,
                updatedAt = updatedAt,
            )
    }

    override suspend fun redactContent(
        id: String,
        redactedAt: Instant,
    ) {
        val existing = records[id] ?: return
        records[id] = existing.copy(normalizedText = null, contentRedactedAt = redactedAt)
    }

    override suspend fun storeSuggestionAndRedact(
        ingestionId: String,
        candidate: TransactionCandidate,
        updatedAt: Instant,
    ): TransactionCandidate {
        val stored =
            candidateRepository.getByIdempotencyKey(candidate.idempotencyKey) ?: candidate.also {
                candidateRepository.insert(it)
            }
        val existing = records[ingestionId]
        if (existing != null) {
            records[ingestionId] =
                existing.copy(
                    processingStatus = NotificationProcessingStatus.COMPLETED,
                    candidateId = stored.id,
                    normalizedText = null,
                    contentRedactedAt = updatedAt,
                    updatedAt = updatedAt,
                )
        }
        return stored
    }

    override suspend fun recoverInterruptedProcessing(updatedAt: Instant) = Unit

    override suspend fun deleteAll() {
        records.clear()
        candidateRepository.items.values
            .filter { it.source == CandidateSource.ANDROID_NOTIFICATION && it.status != CandidateStatus.APPROVED }
            .map { it.id }
            .forEach { candidateRepository.items.remove(it) }
    }
}

private class FakeCandidateApprovalRepository(
    private val candidates: InMemoryCandidateRepository,
) : CandidateApprovalRepository {
    override suspend fun approve(command: ApproveExpenseCandidateCommand): CandidateApprovalResult {
        val candidate =
            candidates.get(command.candidateId)
                ?: return CandidateApprovalResult.Rejected(CandidateApprovalFailure.CANDIDATE_NOT_FOUND)
        candidates.update(candidate.copy(status = CandidateStatus.APPROVED, linkedExpenseId = command.expenseId))
        return CandidateApprovalResult.Approved(expenseId = command.expenseId)
    }

    override suspend fun approveImportAtomically(
        importSessionId: String,
        commands: List<ApproveExpenseCandidateCommand>,
        completedAt: Instant,
    ): List<CandidateApprovalResult> = throw UnsupportedOperationException()
}

private class FakePermissionGateway : DetectionPermissionController {
    var listenerAccessGranted: Boolean = true
    var applicationNotificationsEnabled: Boolean = true
    var applicationPermission: ApplicationNotificationPermissionState = ApplicationNotificationPermissionState.GRANTED
    var rebindRequests: Int = 0

    override fun snapshot(
        permissionWasRequestedBefore: Boolean,
        shouldShowRationale: Boolean?,
    ): DetectionPermissionSnapshot =
        DetectionPermissionSnapshot(
            notificationListenerAccessGranted = listenerAccessGranted,
            applicationNotificationsEnabled = applicationNotificationsEnabled,
            applicationNotificationPermission = applicationPermission,
        )

    override fun openNotificationListenerSettings(): Boolean = true

    override fun openApplicationNotificationSettings(): Boolean = true

    override fun requestListenerRebind() {
        rebindRequests += 1
    }
}

private class RecordingNotifier : DetectedTransactionNotificationSink {
    var deliveryResult: DetectionNotificationDelivery = DetectionNotificationDelivery.SENT
    val notified = mutableListOf<DetectedTransactionNotification>()
    val cancelled = mutableListOf<String>()

    override fun notify(request: DetectedTransactionNotification): DetectionNotificationDelivery {
        notified += request
        return deliveryResult
    }

    override fun cancel(suggestionId: String) {
        cancelled += suggestionId
    }
}
