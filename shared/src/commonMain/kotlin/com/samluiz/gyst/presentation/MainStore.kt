package com.samluiz.gyst.presentation

import com.samluiz.gyst.data.sync.EncryptedConfigBackupManager
import com.samluiz.gyst.data.sync.InvalidPassphraseOrCorruptBackupException
import com.samluiz.gyst.domain.export.LedgerCsvExporter
import com.samluiz.gyst.domain.importer.MerchantCategoryMatcher
import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.openfinance.BrazilianMerchantBrain
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.MerchantCleaner
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import com.samluiz.gyst.domain.repository.*
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AdvisorService
import com.samluiz.gyst.domain.service.AppUpdateService
import com.samluiz.gyst.domain.service.FinancialReminderDispatcher
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsSyncState
import com.samluiz.gyst.domain.service.LedgerExportResult
import com.samluiz.gyst.domain.service.LedgerExportService
import com.samluiz.gyst.domain.service.NotificationPreferences
import com.samluiz.gyst.domain.service.NotificationPreferencesStore
import com.samluiz.gyst.domain.service.UnsupportedFinancialReminderDispatcher
import com.samluiz.gyst.domain.service.UnsupportedLedgerExportService
import com.samluiz.gyst.domain.usecase.*
import com.samluiz.gyst.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant

private const val EXPENSES_PAGE_SIZE = 50L
private const val SLOW_QUERY_MS = 120L
private const val RETRO_BUDGET_FILL_MONTHS = 24
private const val EXPLICIT_BUDGET_KEY_PREFIX = "budget.explicit."
private const val BLOCKING_RESTORE_TOKEN = "sync.restore.applying"
private const val MAX_TEXT_FIELD_LENGTH = 120
private const val ERROR_REQUIRED_CATEGORY = "Categoria obrigatoria"
private const val ERROR_REQUIRED_DESCRIPTION = "Descricao obrigatoria"
private const val KEY_VARIABLE_BUDGET_TARGET = "planning.variable_budget_target_cents"
internal const val KEY_ONBOARDING_COMPLETED = "app.onboarding_completed"

class MainStore(
    private val seedDataInitializer: SeedDataInitializer,
    private val categoryRepository: CategoryRepository,
    private val budgetRepository: BudgetRepository,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val creditCardRepository: CreditCardRepository,
    private val recurringExpenseRepository: RecurringExpenseRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val installmentRepository: InstallmentRepository,
    private val scheduleRepository: ScheduleRepository,
    private val settingsRepository: SettingsRepository,
    private val googleAuthSyncService: GoogleAuthSyncService,
    private val googleSheetsSyncService: GoogleSheetsSyncService? = null,
    private val openFinanceSyncService: OpenFinanceSyncService? = null,
    private val appUpdateService: AppUpdateService,
    private val advisorService: AdvisorService,
    private val ledgerExportService: LedgerExportService = UnsupportedLedgerExportService(),
    private val persistentRuntimeCoordinator: PersistentRuntimeCoordinator,
    private val createBudgetMonthUseCase: CreateBudgetMonthUseCase,
    private val setBudgetAllocationsUseCase: SetBudgetAllocationsUseCase,
    private val addOrUpdateExpenseUseCase: AddOrUpdateExpenseUseCase,
    private val deleteExpenseUseCase: DeleteExpenseUseCase,
    private val upsertSubscriptionUseCase: UpsertSubscriptionUseCase,
    private val createInstallmentPlanUseCase: CreateInstallmentPlanUseCase,
    private val markSchedulePaidUseCase: MarkSchedulePaidUseCase,
    private val computeMonthlySummaryUseCase: ComputeMonthlySummaryUseCase,
    private val computeCashFlowForecastUseCase: ComputeCashFlowForecastUseCase,
    private val handleMonthRolloverUseCase: HandleMonthRolloverUseCase,
    private val savingsRepository: SavingsRepository? = null,
    private val openFinanceRepository: OpenFinanceRepository? = null,
    private val plannedExpenseRepository: PlannedExpenseRepository? = null,
    private val plannedIncomeRepository: PlannedIncomeRepository? = null,
    private val encryptedConfigBackupManager: EncryptedConfigBackupManager? = null,
    private val reminderDispatcher: FinancialReminderDispatcher = UnsupportedFinancialReminderDispatcher(),
    private val nowProvider: () -> Instant = { Clock.System.now() },
) {
    private companion object {
        const val TAG = "MainStore"
        const val KEY_LEDGER_MODE = "app.ledger_mode"
        const val KEY_SAVED_CYCLE_SNAPSHOTS = "finance.saved_cycle_snapshots"
        const val OPEN_FINANCE_LIVE_POLL_MS = 3L * 60_000L
        const val OPEN_FINANCE_LIVE_MIN_INTERVAL_SEC = 180L
    }

    private fun parseLedgerMode(raw: String?): LedgerMode =
        when (raw?.uppercase()) {
            LedgerMode.OPEN_FINANCE.name -> LedgerMode.OPEN_FINANCE
            else -> LedgerMode.MANUAL
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val actionMutex = Mutex()
    private var openFinanceLiveSyncJob: Job? = null

    private val _state = MutableStateFlow(MainState())
    val state: StateFlow<MainState> = _state.asStateFlow()
    private val syncActions =
        StoreSyncActions(
            googleAuthSyncService = googleAuthSyncService,
            appUpdateService = appUpdateService,
            seedDataInitializer = seedDataInitializer,
            persistentRuntimeCoordinator = persistentRuntimeCoordinator,
            updateState = { transform -> _state.update(transform) },
            refresh = { showSkeleton -> refreshInternal(showSkeleton) },
        )
    private val expenseActions =
        StoreExpenseActions(
            expenseRepository = expenseRepository,
            subscriptionRepository = subscriptionRepository,
            installmentRepository = installmentRepository,
            recurringExpenseRepository = recurringExpenseRepository,
            scheduleRepository = scheduleRepository,
            addOrUpdateExpenseUseCase = addOrUpdateExpenseUseCase,
            deleteExpenseUseCase = deleteExpenseUseCase,
            upsertSubscriptionUseCase = upsertSubscriptionUseCase,
            createInstallmentPlanUseCase = createInstallmentPlanUseCase,
            getState = { _state.value },
            refresh = { showSkeleton -> refreshInternal(showSkeleton) },
        )
    private val categoryActions =
        StoreCategoryActions(
            categoryRepository = categoryRepository,
            refresh = { showSkeleton -> refreshInternal(showSkeleton) },
        )
    private val advisorActions = StoreAdvisorActions(advisorService, getState = { _state.value })
    private val openFinanceActions =
        StoreOpenFinanceActions(
            openFinanceSyncService = openFinanceSyncService,
            settingsRepository = settingsRepository,
            expenseRepository = expenseRepository,
            createInstallmentPlanUseCase = createInstallmentPlanUseCase,
            updateState = { transform -> _state.update(transform) },
            refresh = { showSkeleton -> refreshInternal(showSkeleton) },
        )
    private val savingsActions =
        StoreSavingsActions(
            savingsRepository = savingsRepository,
            settingsRepository = settingsRepository,
            openFinanceSyncService = openFinanceSyncService,
            upsertSubscriptionUseCase = upsertSubscriptionUseCase,
            createInstallmentPlanUseCase = createInstallmentPlanUseCase,
            getState = { _state.value },
            updateState = { transform -> _state.update(transform) },
            refresh = { showSkeleton -> refreshInternal(showSkeleton) },
        )
    private val dismissedInstallmentKeys = mutableSetOf<String>()
    private val dismissedRecurringKeys = mutableSetOf<String>()
    private var driveAutoSyncJob: Job? = null

    init {
        scope.launch {
            googleAuthSyncService.state.collectLatest { google ->
                _state.update { it.copy(googleSync = google) }
            }
        }
        googleSheetsSyncService?.let { sheetsService ->
            scope.launch {
                sheetsService.state.collectLatest { sheets ->
                    _state.update { it.copy(googleSheets = sheets) }
                }
            }
        }
        openFinanceSyncService?.let { ofService ->
            scope.launch {
                ofService.state.collectLatest { openFinance ->
                    _state.update { it.copy(openFinance = openFinance) }
                    updateOpenFinanceLiveSyncLoop(
                        enabled = openFinance.config.isConfigured && openFinance.config.liveAutoSyncEnabled,
                    )
                }
            }
            scope.launch {
                ofService.importRevision.drop(1).collectLatest {
                    actionMutex.withLock {
                        refreshInternal(showSkeleton = false)
                    }
                    val sheets = googleSheetsSyncService
                    if (
                        sheets != null &&
                        googleAuthSyncService.state.value.isSignedIn &&
                        sheets.state.value.autoSyncEnabled
                    ) {
                        val lang = _state.value.language.takeIf { it == "pt" || it == "en" } ?: "pt"
                        runCatching { sheets.syncNow(languageCode = lang, interactive = false) }
                    }
                    scheduleDriveAutoSync(delayMs = 5_000L, forceCheckRemote = false)
                }
            }
        }
        scope.launch {
            appUpdateService.state.collectLatest { update ->
                _state.update { it.copy(appUpdate = update) }
            }
        }
        scope.launch {
            advisorService.state.collectLatest { advisor ->
                _state.update { it.copy(advisor = advisor) }
            }
        }
    }

    fun bootstrap() {
        scope.launchSafely {
            bootstrapCore()
            scope.launch {
                runCatching { persistentRuntimeCoordinator.initializeAll() }
                    .onFailure { AppLogger.e(TAG, "Persistent runtime initialization failed", it) }
            }
            scope.launch {
                runCatching { googleAuthSyncService.initialize() }
                    .onFailure { AppLogger.e(TAG, "Google sync initialization failed", it) }
                scheduleDriveAutoSync(delayMs = 1_500L, forceCheckRemote = true)
            }
            scope.launch {
                runCatching { googleSheetsSyncService?.initialize() }
                    .onFailure { AppLogger.e(TAG, "Google Sheets initialization failed", it) }
            }
            scope.launch {
                runCatching {
                    openFinanceSyncService?.initialize()
                    openFinanceSyncService?.syncIfLiveEnabled()
                }.onFailure { AppLogger.e(TAG, "Open Finance initialization failed", it) }
            }
            scope.launch {
                runCatching { appUpdateService.checkForUpdates(silent = true) }
                    .onFailure { AppLogger.e(TAG, "Silent update check failed", it) }
            }
            AppLogger.i(TAG, "Bootstrap finished")
        }
    }

    private suspend fun bootstrapCore() {
        AppLogger.i(TAG, "Bootstrap started")
        val theme = normalizeThemeMode(settingsRepository.getString("app.theme") ?: _state.value.themeMode)
        val language = settingsRepository.getString("app.language") ?: _state.value.language
        val summaryLayout = SummaryLayoutConfig.parse(settingsRepository.getString(SummaryLayoutConfig.SETTINGS_KEY))
        val ledgerMode = parseLedgerMode(settingsRepository.getString(KEY_LEDGER_MODE))
        val cycleConfig = savingsActions.loadCycleConfig()
        val shouldShowOnboarding = resolveFirstLaunchOnboarding(cycleConfig, ledgerMode)
        _state.update {
            it.copy(
                themeMode = theme,
                language = language,
                summaryLayout = summaryLayout,
                ledgerMode = ledgerMode,
                cycleConfig = cycleConfig,
                showOnboarding = shouldShowOnboarding,
                isLoading = true,
            )
        }
        seedDataInitializer.ensureSeedData()
        upgradeFallbackCategorizationIfNeeded()
        val now = nowProvider().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val month = FinancialCycle.cycleMonthForDate(now, cycleConfig)
        _state.update { it.copy(currentMonth = month) }
        handleMonthRolloverUseCase(
            targetMonth = month,
            materializeRecurringExpenses = ledgerMode != LedgerMode.OPEN_FINANCE,
        )
        ensureFutureSchedulesFrom(month, 24)
        refreshInternal(showSkeleton = true)
    }

    internal suspend fun bootstrapAndAwait(): MainState =
        actionMutex.withLock {
            bootstrapCore()
            _state.value
        }

    internal suspend fun selectMonthAndAwait(targetMonth: YearMonth): MainState =
        actionMutex.withLock {
            _state.update { it.copy(currentMonth = targetMonth) }
            refreshInternal(showSkeleton = false)
            _state.value
        }

    internal suspend fun refreshAndAwait(): MainState =
        actionMutex.withLock {
            refreshInternal(showSkeleton = false)
            _state.value
        }

    internal suspend fun setVariableBudgetTargetAndAwait(amountCents: Long?): MainState =
        actionMutex.withLock {
            val normalized = amountCents?.takeIf { it > 0L }
            settingsRepository.setString(KEY_VARIABLE_BUDGET_TARGET, normalized?.toString().orEmpty())
            refreshInternal(showSkeleton = false)
            _state.value
        }

    internal fun close() {
        openFinanceLiveSyncJob?.cancel()
        scope.cancel()
    }

    fun refresh() {
        scope.launchSafely {
            refreshInternal(showSkeleton = true)
        }
    }

    fun goToPreviousMonth() {
        scope.launchSafely {
            val target = _state.value.currentMonth.plusMonths(-1)
            _state.update { it.copy(currentMonth = target) }
            refreshInternal(showSkeleton = true)
        }
    }

    fun goToNextMonth() {
        scope.launchSafely {
            val target = _state.value.currentMonth.plusMonths(1)
            _state.update { it.copy(currentMonth = target) }
            refreshInternal(showSkeleton = true)
        }
    }

    fun goToCurrentMonth() {
        scope.launchSafely {
            val now = nowProvider().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val target = FinancialCycle.cycleMonthForDate(now, _state.value.cycleConfig)
            _state.update { it.copy(currentMonth = target) }
            refreshInternal(showSkeleton = true)
        }
    }

    fun selectMonth(targetMonth: YearMonth) {
        scope.launchSafely {
            if (_state.value.currentMonth != targetMonth) {
                _state.update { it.copy(currentMonth = targetMonth) }
                refreshInternal(showSkeleton = false)
            }
        }
    }

    fun loadMoreExpenses() {
        scope.launchSafely {
            val snapshot = _state.value
            if (snapshot.isLoadingMoreExpenses || !snapshot.hasMoreExpenses) return@launchSafely
            _state.update { it.copy(isLoadingMoreExpenses = true) }
            try {
                val nextPage = snapshot.expensesPage + 1
                val batch =
                    if (snapshot.cycleConfig.isCustomCycle) {
                        val (from, to) = FinancialCycle.bounds(snapshot.currentMonth, snapshot.cycleConfig)
                        expenseRepository.byDateRangePaged(
                            from = from,
                            to = to,
                            limit = EXPENSES_PAGE_SIZE,
                            offset = nextPage * EXPENSES_PAGE_SIZE,
                        )
                    } else {
                        expenseRepository.byMonthPaged(
                            yearMonth = snapshot.currentMonth,
                            limit = EXPENSES_PAGE_SIZE,
                            offset = nextPage * EXPENSES_PAGE_SIZE,
                        )
                    }
                val merged = (snapshot.expenses + batch).distinctBy { it.id }
                _state.update {
                    it.copy(
                        expenses = merged,
                        expensesPage = nextPage,
                        hasMoreExpenses = batch.size.toLong() == EXPENSES_PAGE_SIZE,
                    )
                }
            } finally {
                _state.update { it.copy(isLoadingMoreExpenses = false) }
            }
        }
    }

    fun setLanguage(language: String) {
        scope.launchSafely {
            if (_state.value.language == language) return@launchSafely
            settingsRepository.setString("app.language", language)
            refreshInternal()
        }
    }

    fun setThemeMode(mode: String) {
        scope.launchSafely {
            val normalized = normalizeThemeMode(mode)
            if (_state.value.themeMode == normalized) return@launchSafely
            settingsRepository.setString("app.theme", normalized)
            refreshInternal()
        }
    }

    fun updateSummaryLayout(layout: SummaryLayoutConfig) {
        val normalized = layout.normalized()
        _state.update { it.copy(summaryLayout = normalized) }
        scope.launchSafely(serialized = false) {
            settingsRepository.setString(SummaryLayoutConfig.SETTINGS_KEY, normalized.serialize())
            scheduleDriveAutoSync(delayMs = 25_000L, forceCheckRemote = false)
        }
    }

    fun setFinancialCycle(
        mode: BudgetCycleMode,
        customDay: Int = 1,
        confirmationMessage: String? = null,
    ) {
        scope.launchSafely {
            savingsActions.setCycleConfig(
                mode = mode,
                customDay = customDay,
                confirmationMessage = confirmationMessage,
            )
        }
    }

    fun setIncludeRefundsAsIncome(enabled: Boolean) {
        scope.launchSafely {
            settingsRepository.setString(
                StoreSavingsActions.KEY_INCLUDE_REFUNDS_AS_INCOME,
                enabled.toString(),
            )
            _state.update { it.copy(includeRefundsAsIncome = enabled) }
            refreshInternal(showSkeleton = false)
        }
    }

    fun updateNotificationPreferences(preferences: NotificationPreferences) {
        scope.launchSafely {
            NotificationPreferencesStore.save(settingsRepository, preferences)
            _state.update { it.copy(notificationPreferences = preferences) }
            if (preferences.anyReminderEnabled) {
                reminderDispatcher.scheduleBackgroundChecks()
            }
        }
    }

    fun sendTestNotification(
        title: String,
        body: String,
        successMessage: String,
        failureMessage: String,
    ) {
        scope.launchSafely {
            val sent = runCatching { reminderDispatcher.sendTestNotification(title, body) }.getOrDefault(false)
            _state.update {
                if (sent) {
                    it.copy(infoMessage = successMessage, errorMessage = null)
                } else {
                    it.copy(errorMessage = failureMessage)
                }
            }
        }
    }

    fun completeOnboarding(
        mode: BudgetCycleMode,
        customDay: Int,
        ledgerMode: LedgerMode,
    ) {
        scope.launchSafely {
            settingsRepository.setString(KEY_ONBOARDING_COMPLETED, "true")
            settingsRepository.setString(KEY_LEDGER_MODE, ledgerMode.name)
            val safeDay = customDay.coerceIn(1, 31)
            settingsRepository.setString(StoreSavingsActions.KEY_CYCLE_MODE, mode.id)
            settingsRepository.setString(StoreSavingsActions.KEY_CYCLE_CUSTOM_DAY, safeDay.toString())
            val config = FinancialCycleConfig(mode = mode, customDay = safeDay)
            val today = nowProvider().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val targetCycle = FinancialCycle.cycleMonthForDate(today, config)
            _state.update {
                it.copy(
                    cycleConfig = config,
                    ledgerMode = ledgerMode,
                    currentMonth = targetCycle,
                    showOnboarding = false,
                )
            }
            refreshInternal(showSkeleton = false)
        }
    }

    fun dismissOnboarding() {
        scope.launchSafely {
            settingsRepository.setString(KEY_ONBOARDING_COMPLETED, "true")
            _state.update { it.copy(showOnboarding = false) }
        }
    }

    fun reopenOnboarding() {
        _state.update { it.copy(showOnboarding = true) }
    }

    private suspend fun resolveFirstLaunchOnboarding(
        cycleConfig: FinancialCycleConfig,
        ledgerMode: LedgerMode,
    ): Boolean {
        if (settingsRepository.getString(KEY_ONBOARDING_COMPLETED) == "true") return false
        val hasExistingUsage =
            cycleConfig.isCustomCycle ||
                ledgerMode == LedgerMode.OPEN_FINANCE ||
                !settingsRepository.getString(EncryptedConfigBackupManager.KEY_PLUGGY_CLIENT_ID).isNullOrBlank() ||
                expenseRepository.listAll().isNotEmpty() ||
                incomeRepository.listAll().isNotEmpty() ||
                budgetRepository.listMonths().size > 1
        if (hasExistingUsage) {
            settingsRepository.setString(KEY_ONBOARDING_COMPLETED, "true")
            return false
        }
        return true
    }

    fun saveManualReserve(
        existingId: String?,
        name: String,
        kind: ReserveKind,
        balanceCents: Long,
        institutionName: String?,
        linkedGoalId: String?,
        note: String?,
    ) {
        scope.launchSafely {
            savingsActions.upsertManualReserve(
                existingId = existingId,
                name = name,
                kind = kind,
                balanceCents = balanceCents,
                institutionName = institutionName,
                linkedGoalId = linkedGoalId,
                note = note,
            )
        }
    }

    fun linkReserveToGoal(
        reserveId: String,
        goalId: String?,
    ) {
        scope.launchSafely {
            savingsActions.linkReserveToGoal(reserveId = reserveId, goalId = goalId)
        }
    }

    fun deleteReserve(id: String) {
        scope.launchSafely {
            savingsActions.deleteReserve(id)
        }
    }

    fun saveGoal(
        existingId: String?,
        name: String,
        category: GoalCategory,
        targetAmountCents: Long,
        allocatedCents: Long,
        monthlyAllocationPercentBps: Int,
        targetMonth: YearMonth?,
    ) {
        scope.launchSafely {
            savingsActions.upsertGoal(
                existingId = existingId,
                name = name,
                category = category,
                targetAmountCents = targetAmountCents,
                allocatedCents = allocatedCents,
                monthlyAllocationPercentBps = monthlyAllocationPercentBps,
                targetMonth = targetMonth,
            )
        }
    }

    fun contributeToGoal(
        goalId: String,
        deltaCents: Long,
    ) {
        scope.launchSafely {
            savingsActions.contributeToGoal(goalId = goalId, deltaCents = deltaCents)
        }
    }

    fun deleteGoal(id: String) {
        scope.launchSafely {
            savingsActions.deleteGoal(id)
        }
    }

    fun acceptDetectedRecurringBill(
        bill: DetectedRecurringBill,
        successMessage: String,
    ) {
        scope.launchSafely {
            dismissedRecurringKeys += bill.key
            savingsActions.acceptRecurringBill(bill = bill, successMessage = successMessage)
        }
    }

    fun dismissDetectedRecurringBill(key: String) {
        dismissedRecurringKeys += key
        _state.update { it.copy(detectedRecurringBills = it.detectedRecurringBills.filterNot { b -> b.key == key }) }
    }

    fun acceptAllDetectedInstallments(successMessageTemplate: String) {
        scope.launchSafely {
            val candidates = _state.value.detectedInstallments
            candidates.forEach { dismissedInstallmentKeys += it.key }
            savingsActions.acceptAllDetectedInstallments(
                candidates = candidates,
                successMessageTemplate = successMessageTemplate,
            )
        }
    }

    fun setOpenFinanceItemBrand(
        itemId: String,
        label: String?,
        brandId: String?,
    ) {
        scope.launchSafely {
            savingsActions.setItemBrandOverride(itemId = itemId, label = label, brandId = brandId)
        }
    }

    fun quickChangeExpenseCategory(
        expenseId: String,
        newCategoryId: String,
    ) {
        scope.launchSafely {
            val existing = expenseRepository.getById(expenseId) ?: return@launchSafely
            if (existing.categoryId == newCategoryId) return@launchSafely
            expenseRepository.upsert(existing.copy(categoryId = newCategoryId))
            val display = existing.displayDescription().orEmpty()
            val normalized = normalizeTransactionText(display)
            if (normalized.isNotBlank()) {
                val otherCount = expenseRepository.countByNormalizedMerchant(normalized, excludingExpenseId = expenseId)
                if (otherCount > 0) {
                    _state.update {
                        it.copy(
                            bulkRecategorizePrompt =
                                BulkRecategorizePrompt(
                                    merchantDisplay = MerchantCleaner.cleanDisplayTitle(display).ifBlank { display },
                                    normalizedMerchant = normalized,
                                    newCategoryId = newCategoryId,
                                    matchingCount = otherCount,
                                ),
                        )
                    }
                }
            }
            refreshInternal(showSkeleton = false)
        }
    }

    fun reclassifyHistoricalExpenses(doneMessageTemplate: String) {
        scope.launchSafely {
            var categories = categoryRepository.list()
            if (categories.isEmpty()) return@launchSafely
            val language = settingsRepository.getString("app.language") ?: "pt"
            val missingCategories = DefaultCategoryCatalog.missingRecommendedCategories(categories, language)
            if (missingCategories.isNotEmpty()) {
                missingCategories.forEach { cat -> runCatching { categoryRepository.upsert(cat) } }
                categories = categoryRepository.list()
            }
            if (!BrazilianMerchantBrain.hasDedicatedFallbackCategory(categories)) {
                runCatching {
                    categoryRepository.upsert(Category(id = "cat_outros", name = "Outros", type = CategoryType.VARIABLE))
                }
                categories = categoryRepository.list()
            }
            // Remove legacy checking-balance `Reserva automática` entries immediately too
            savingsRepository
                ?.listReserves()
                .orEmpty()
                .filter { it.externalId?.startsWith("pluggy:autoinv:") == true }
                .forEach { stale -> runCatching { savingsRepository?.deleteReserve(stale.id) } }

            val allExpenses = expenseRepository.listAll()
            val allIncomes = incomeRepository.listAll()
            val allMeta =
                openFinanceRepository?.listAllEntityMetadata().orEmpty()
                    .associateBy { "${it.entityKind.name}:${it.entityId}" }
            val connectedAccounts = openFinanceSyncService?.state?.value?.accounts.orEmpty()
            val fallbackCatId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
            val firstCatId = categories.firstOrNull()?.id
            var updatedCount = 0

            val removedExpenseIds = mutableSetOf<String>()
            val removedIncomeIds = mutableSetOf<String>()
            val remainingIncomes = allIncomes.toMutableList()

            // 1. Dynamically remove internal transfers between connected accounts (owner match or cross-account Pix pairs)
            allExpenses.forEach { expense ->
                if (expense.paymentMethod == PaymentMethod.CREDIT) return@forEach
                val meta = allMeta["${OpenFinanceEntityKind.EXPENSE.name}:${expense.id}"]
                val rawDesc = meta?.descriptionRaw ?: expense.displayDescription().orEmpty()
                val isOwnerSelfTransfer =
                    OpenFinanceTransactionMapper.isConnectedOwnerTransfer(
                        description = rawDesc,
                        counterpartyName = meta?.counterpartyName,
                        counterpartyDocument = meta?.counterpartyDocument,
                        operationType = meta?.operationType,
                        connectedAccounts = connectedAccounts,
                    )
                if (isOwnerSelfTransfer) {
                    expenseRepository.delete(expense.id)
                    removedExpenseIds += expense.id
                    updatedCount++
                    // Also remove a paired incoming transfer if present in incomes
                    val pairIdx =
                        remainingIncomes.indexOfFirst { inc ->
                            inc.amountCents == expense.amountCents &&
                                abs((inc.receivedAt.toEpochDays() - expense.occurredAt.toEpochDays()).toInt()) <= 2
                        }
                    if (pairIdx >= 0) {
                        val paired = remainingIncomes.removeAt(pairIdx)
                        incomeRepository.delete(paired.id)
                        removedIncomeIds += paired.id
                    }
                    return@forEach
                }
                val isPixOrTransfer =
                    expense.paymentMethod == PaymentMethod.PIX ||
                        expense.paymentMethod == PaymentMethod.TRANSFER ||
                        meta?.operationType.equals("PIX", ignoreCase = true) ||
                        normalizeTransactionText(rawDesc).contains("pix")
                if (isPixOrTransfer && meta?.institutionName != null) {
                    val pairIdx =
                        remainingIncomes.indexOfFirst { inc ->
                            val incMeta = allMeta["${OpenFinanceEntityKind.INCOME.name}:${inc.id}"]
                            inc.amountCents == expense.amountCents &&
                                abs((inc.receivedAt.toEpochDays() - expense.occurredAt.toEpochDays()).toInt()) <= 2 &&
                                incMeta?.institutionName != null &&
                                !incMeta.institutionName.equals(meta.institutionName, ignoreCase = true) &&
                                (
                                    incMeta.operationType.equals("PIX", ignoreCase = true) ||
                                        normalizeTransactionText(inc.description).contains("pix")
                                )
                        }
                    if (pairIdx >= 0) {
                        val paired = remainingIncomes.removeAt(pairIdx)
                        expenseRepository.delete(expense.id)
                        incomeRepository.delete(paired.id)
                        removedExpenseIds += expense.id
                        removedIncomeIds += paired.id
                        updatedCount++
                    }
                }
            }

            // 2. Clean titles & reclassify remaining expenses via Brand + IBGE CNAE + Pluggy providerCategory + learned history
            val remainingExpenses = allExpenses.filterNot { it.id in removedExpenseIds }
            val matcher = MerchantCategoryMatcher(remainingExpenses, categories)
            remainingExpenses
                .forEach { expense ->
                    val meta = allMeta["${OpenFinanceEntityKind.EXPENSE.name}:${expense.id}"]
                    val rawDesc = meta?.descriptionRaw ?: expense.displayDescription().orEmpty()
                    val cleanedTitle =
                        MerchantCleaner.cleanDisplayTitle(
                            rawDescription = rawDesc,
                            merchantName = meta?.merchantName,
                            counterpartyName = meta?.counterpartyName,
                            merchantBusinessName = meta?.merchantBusinessName,
                        ).ifBlank { expense.displayDescription().orEmpty() }
                    val learnedCat = matcher.matchLearnedCategoryId(cleanedTitle)
                    val resolvedCat =
                        BrazilianMerchantBrain.resolveBestCategoryId(
                            description = "$rawDesc $cleanedTitle",
                            merchantName = meta?.merchantName,
                            businessName = meta?.merchantBusinessName,
                            counterpartyName = meta?.counterpartyName,
                            cnae = meta?.merchantCnae,
                            providerCategory = meta?.providerCategory,
                            categories = categories,
                            payeeMcc = meta?.payeeMcc,
                        )
                    val suggestedCat =
                        resolvedCat?.takeUnless { it == fallbackCatId && learnedCat != null }
                            ?: learnedCat
                    val targetCatId =
                        when {
                            suggestedCat != null -> suggestedCat
                            firstCatId != null &&
                                fallbackCatId != null &&
                                firstCatId != fallbackCatId &&
                                expense.categoryId == firstCatId -> fallbackCatId
                            else -> expense.categoryId
                        }
                    val titleChanged = cleanedTitle.isNotBlank() && cleanedTitle != expense.note
                    val catChanged = targetCatId != expense.categoryId
                    if (titleChanged || catChanged) {
                        expenseRepository.upsert(
                            expense.copy(
                                categoryId = targetCatId,
                                note = cleanedTitle.ifBlank { expense.note },
                                merchant = cleanedTitle.ifBlank { expense.merchant },
                            ),
                        )
                        updatedCount++
                    }
                }
            _state.update {
                it.copy(infoMessage = doneMessageTemplate.replace("{count}", updatedCount.toString()))
            }
            refreshInternal(showSkeleton = false)
        }
    }

    /**
     * One-time non-destructive upgrade pass executed right after the expanded default category
     * catalog is seeded on existing installs. Reclassifies ONLY expenses currently sitting in the
     * generic fallback category (`Outros`/`Other`), preserving every manual user categorization.
     */
    private suspend fun upgradeFallbackCategorizationIfNeeded() {
        if (settingsRepository.getString(SeedDataInitializer.KEY_PENDING_FALLBACK_RECLASSIFY) != "true") {
            return
        }
        val categories = categoryRepository.list()
        val fallbackCatId =
            if (BrazilianMerchantBrain.hasDedicatedFallbackCategory(categories)) {
                BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
            } else {
                null
            }
        if (fallbackCatId != null) {
            val allExpenses = expenseRepository.listAll()
            val allMeta =
                openFinanceRepository?.listAllEntityMetadata().orEmpty()
                    .associateBy { "${it.entityKind.name}:${it.entityId}" }
            val matcher = MerchantCategoryMatcher(allExpenses, categories)
            allExpenses
                .filter { it.categoryId == fallbackCatId }
                .forEach { expense ->
                    val meta = allMeta["${OpenFinanceEntityKind.EXPENSE.name}:${expense.id}"]
                    val rawDesc = meta?.descriptionRaw ?: expense.displayDescription().orEmpty()
                    val displayDesc = expense.displayDescription().orEmpty()
                    val learnedCat = matcher.matchLearnedCategoryId(displayDesc)
                    val resolvedCat =
                        BrazilianMerchantBrain.resolveBestCategoryId(
                            description = "$rawDesc $displayDesc",
                            merchantName = meta?.merchantName,
                            businessName = meta?.merchantBusinessName,
                            counterpartyName = meta?.counterpartyName,
                            cnae = meta?.merchantCnae,
                            providerCategory = meta?.providerCategory,
                            categories = categories,
                            payeeMcc = meta?.payeeMcc,
                        )
                    val targetCat =
                        resolvedCat?.takeUnless { it == fallbackCatId }
                            ?: learnedCat?.takeUnless { it == fallbackCatId }
                    if (targetCat != null && targetCat != expense.categoryId) {
                        expenseRepository.upsert(expense.copy(categoryId = targetCat))
                    }
                }
        }
        settingsRepository.setString(SeedDataInitializer.KEY_PENDING_FALLBACK_RECLASSIFY, "false")
    }

    fun toggleExpenseAsFixedRecurring(
        expenseId: String,
        addedMessage: String,
        removedMessage: String,
    ) {
        scope.launchSafely {
            val expense = expenseRepository.getById(expenseId) ?: return@launchSafely
            val meta = openFinanceRepository?.findEntityMetadata(OpenFinanceEntityKind.EXPENSE, expenseId)
            val cleanName =
                MerchantCleaner.cleanDisplayTitle(
                    rawDescription = meta?.descriptionRaw ?: expense.displayDescription().orEmpty(),
                    merchantName = meta?.merchantName,
                    counterpartyName = meta?.counterpartyName,
                    merchantBusinessName = meta?.merchantBusinessName,
                ).ifBlank { expense.displayDescription().orEmpty().ifBlank { "Conta fixa" } }.take(80)
            val normName = normalizeTransactionText(cleanName)
            val existingSub =
                subscriptionRepository.listActive().firstOrNull { sub ->
                    val candidates = listOfNotNull(sub.name, sub.matchKeyword).map(::normalizeTransactionText)
                    candidates.any { subNorm ->
                        subNorm == normName || (normName.length >= 4 && (subNorm.contains(normName) || normName.contains(subNorm)))
                    }
                }
            if (existingSub != null) {
                scheduleRepository.deleteByRefAndKindFromDate(
                    refId = existingSub.id,
                    kind = ScheduleKind.SUBSCRIPTION,
                    fromDateInclusive = LocalDate(1900, 1, 1),
                )
                subscriptionRepository.deactivate(existingSub.id)
                _state.update { it.copy(infoMessage = removedMessage) }
            } else {
                val subId = id("sub")
                val cycleConfig = _state.value.cycleConfig
                val txCycleMonth = FinancialCycle.cycleMonthForDate(expense.occurredAt, cycleConfig)
                val matchKeyword =
                    meta?.counterpartyName?.takeIf(String::isNotBlank)
                        ?: meta?.merchantName?.takeIf(String::isNotBlank)
                        ?: cleanName
                val newSubscription =
                    Subscription(
                        id = subId,
                        name = cleanName,
                        amountCents = expense.amountCents,
                        billingDay = expense.occurredAt.day.coerceIn(1, 28),
                        categoryId = expense.categoryId,
                        startYearMonth = txCycleMonth,
                        active = true,
                        matchKeyword = matchKeyword.take(80),
                    )
                upsertSubscriptionUseCase(
                    subscription = newSubscription,
                    monthsAhead = 12,
                    scheduleStartYearMonth = minOf(_state.value.currentMonth, txCycleMonth),
                    persistSubscription = true,
                )
                reconcileNewSubscriptionAcrossOpenCycles(
                    subscription = newSubscription,
                    txCycleMonth = txCycleMonth,
                    cycleConfig = cycleConfig,
                )
                _state.update { it.copy(infoMessage = addedMessage) }
            }
            refreshInternal(showSkeleton = false)
        }
    }

    private suspend fun reconcileNewSubscriptionAcrossOpenCycles(
        subscription: Subscription,
        txCycleMonth: YearMonth,
        cycleConfig: FinancialCycleConfig,
    ) {
        val paidAtIso = nowProvider().toString()
        val (txStart, txEnd) = monthBounds(txCycleMonth)
        scheduleRepository
            .byDateRange(txStart, txEnd)
            .firstOrNull { it.refId == subscription.id && it.kind == ScheduleKind.SUBSCRIPTION }
            ?.let { sched ->
                scheduleRepository.markStatus(sched.id, ScheduleStatus.PAID, paidAtIso)
            }
        val today = nowProvider().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val activeCycleMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
        listOf(activeCycleMonth, activeCycleMonth.plusMonths(1))
            .distinct()
            .filter { it != txCycleMonth }
            .forEach { targetCycle ->
                val (cStart, cEnd) = FinancialCycle.bounds(targetCycle, cycleConfig)
                val cycleExpenses =
                    if (cycleConfig.isCustomCycle) {
                        expenseRepository.byDateRange(cStart, cEnd)
                    } else {
                        expenseRepository.byMonth(targetCycle)
                    }
                if (cycleExpenses.isEmpty()) return@forEach
                val (mStart, mEnd) = monthBounds(targetCycle)
                scheduleRepository
                    .byDateRange(mStart, mEnd)
                    .filter {
                        it.refId == subscription.id &&
                            it.kind == ScheduleKind.SUBSCRIPTION &&
                            it.status == ScheduleStatus.DUE
                    }
                    .forEach { sched ->
                        val alreadyPosted =
                            cycleExpenses.any { exp ->
                                FinancialAnalytics.expenseMatchesSubscription(
                                    expense = exp,
                                    subscription = subscription,
                                    scheduledAmountCents = sched.amountCents,
                                )
                            }
                        if (alreadyPosted) {
                            scheduleRepository.markStatus(sched.id, ScheduleStatus.PAID, paidAtIso)
                        }
                    }
            }
    }

    fun setVariableBudgetTarget(amountCents: Long?) {
        scope.launchSafely {
            val normalized = amountCents?.takeIf { it > 0L }
            settingsRepository.setString(KEY_VARIABLE_BUDGET_TARGET, normalized?.toString().orEmpty())
            refreshInternal(showSkeleton = false)
        }
    }

    fun hideSyncedReserve(
        reserveId: String,
        doneMessage: String,
    ) {
        scope.launchSafely {
            val repo = savingsRepository ?: return@launchSafely
            val reserve = repo.listReserves().firstOrNull { it.id == reserveId } ?: return@launchSafely
            val extId = reserve.externalId
            if (!extId.isNullOrBlank()) {
                openFinanceSyncService?.hideSyncedReserve(extId)
            }
            repo.deleteReserve(reserveId)
            _state.update { it.copy(infoMessage = doneMessage) }
            refreshInternal(showSkeleton = false)
        }
    }

    fun ignoreIncome(
        incomeId: String,
        infoMessage: String,
    ) {
        scope.launchSafely {
            incomeRepository.delete(incomeId)
            _state.update { it.copy(infoMessage = infoMessage) }
            refreshInternal(showSkeleton = false)
        }
    }

    fun configureAdvisor(
        config: AdvisorConfig,
        apiKey: String?,
    ) {
        scope.launchSafely(serialized = false) { advisorActions.configure(config, apiKey) }
    }

    fun switchAdvisorProfile(profileId: String) {
        scope.launchSafely(serialized = false) { advisorActions.switchProfile(profileId) }
    }

    fun fetchAdvisorModels(
        baseUrl: String,
        apiKey: String?,
        providerId: String,
        profileId: String? = null,
    ) {
        scope.launchSafely(serialized = false) {
            advisorActions.fetchAvailableModels(baseUrl, apiKey, providerId, profileId)
        }
    }

    fun applyAdvisorAction(proposal: com.samluiz.gyst.domain.service.AdvisorActionProposal) {
        when (proposal) {
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.AddPlannedIncome ->
                addPlannedIncome(
                    name = proposal.name,
                    amountCents = proposal.amountCents,
                    recurringMonthly = proposal.recurringMonthly,
                    expectedDay = proposal.expectedDay,
                    startYearMonth = proposal.startYearMonth,
                    endYearMonth = proposal.endYearMonth,
                    note = proposal.note,
                )
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.AddPlannedExpense -> {
                val categories = _state.value.categories
                val matchedCatId =
                    proposal.categoryName?.let { target ->
                        categories.firstOrNull { it.name.equals(target, ignoreCase = true) }?.id
                            ?: categories.firstOrNull { it.name.contains(target, ignoreCase = true) }?.id
                    } ?: categories.firstOrNull()?.id.orEmpty()
                if (matchedCatId.isNotBlank()) {
                    addPlannedExpense(
                        name = proposal.name,
                        amountCents = proposal.amountCents,
                        dueDate = proposal.dueDate,
                        categoryId = matchedCatId,
                        note = proposal.note,
                        creditCardId = null,
                    )
                }
            }
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.CreateSavingsGoal ->
                saveGoal(
                    existingId = null,
                    name = proposal.name,
                    category = com.samluiz.gyst.domain.model.GoalCategory.CUSTOM,
                    targetAmountCents = proposal.targetCents,
                    allocatedCents = 0L,
                    monthlyAllocationPercentBps = proposal.monthlyAllocationPercentBps,
                    targetMonth = proposal.targetMonth,
                )
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.AddInstallment -> {
                val categories = _state.value.categories
                val matchedCatId =
                    proposal.categoryName?.let { target ->
                        categories.firstOrNull { it.name.equals(target, ignoreCase = true) }?.id
                            ?: categories.firstOrNull { it.name.contains(target, ignoreCase = true) }?.id
                    } ?: categories.firstOrNull()?.id.orEmpty()
                if (matchedCatId.isNotBlank()) {
                    addInstallment(
                        name = proposal.name,
                        amountCents = proposal.totalAmountCents,
                        totalInstallments = proposal.totalInstallments,
                        categoryId = matchedCatId,
                        creditCardId = null,
                    )
                }
            }
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.SetVariableBudgetCap ->
                setVariableBudgetTarget(proposal.monthlyCapCents)
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.MoveIncomeToCycle -> {
                val target =
                    _state.value.incomes.firstOrNull {
                        it.description.equals(proposal.incomeDescription, ignoreCase = true)
                    } ?: _state.value.incomes.firstOrNull {
                        it.description.contains(proposal.incomeDescription, ignoreCase = true)
                    }
                if (target != null) {
                    updateIncomeEntry(
                        incomeId = target.id,
                        description = target.description,
                        amountCents = target.amountCents,
                        receivedAt = target.receivedAt,
                        kind = target.kind,
                        cycleYearMonth = proposal.targetMonth,
                    )
                }
            }
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.RecategorizeMerchant -> {
                val categories = _state.value.categories
                val matchedCatId =
                    categories.firstOrNull { it.name.equals(proposal.categoryName, ignoreCase = true) }?.id
                        ?: categories.firstOrNull { it.name.contains(proposal.categoryName, ignoreCase = true) }?.id
                val normalized = normalizeTransactionText(proposal.merchantKeyword)
                if (matchedCatId != null && normalized.isNotBlank()) {
                    scope.launchSafely {
                        expenseRepository.updateCategoryForNormalizedMerchant(
                            normalizedMerchant = normalized,
                            categoryId = matchedCatId,
                        )
                        refreshInternal(showSkeleton = false)
                    }
                }
            }
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.MarkBillPaid -> {
                val snapshot = _state.value
                val cardsById = snapshot.creditCards.associateBy { it.id }
                val matchedCard =
                    snapshot.creditCards.firstOrNull { it.name.equals(proposal.cardName, ignoreCase = true) }
                        ?: snapshot.creditCards.firstOrNull { it.name.contains(proposal.cardName, ignoreCase = true) }
                val dueSchedule =
                    snapshot.selectedMonthSchedules.firstOrNull { item ->
                        if (item.status != ScheduleStatus.DUE) return@firstOrNull false
                        val cardId =
                            when (item.kind) {
                                ScheduleKind.SUBSCRIPTION -> snapshot.subscriptions.firstOrNull { it.id == item.refId }?.creditCardId
                                ScheduleKind.INSTALLMENT -> snapshot.installments.firstOrNull { it.id == item.refId }?.creditCardId
                                ScheduleKind.PLANNED -> snapshot.plannedExpenses.firstOrNull { it.id == item.refId }?.creditCardId
                            }
                        if (matchedCard != null && cardId == matchedCard.id) {
                            true
                        } else {
                            val cardName = cardId?.let { cardsById[it]?.name }.orEmpty()
                            cardName.contains(proposal.cardName, ignoreCase = true)
                        }
                    }
                if (dueSchedule != null) {
                    markSchedulePaid(dueSchedule.id)
                }
            }
            is com.samluiz.gyst.domain.service.AdvisorActionProposal.UpdateSubscriptionAmount -> {
                val matched =
                    _state.value.subscriptions.firstOrNull {
                        it.active && it.name.equals(proposal.subscriptionName, ignoreCase = true)
                    } ?: _state.value.subscriptions.firstOrNull {
                        it.active && it.name.contains(proposal.subscriptionName, ignoreCase = true)
                    }
                if (matched != null) {
                    updateSubscription(
                        subscriptionId = matched.id,
                        name = matched.name,
                        amountCents = proposal.newAmountCents,
                        billingDay = matched.billingDay,
                        categoryId = matched.categoryId,
                        endYearMonth = matched.endYearMonth,
                        matchKeyword = matched.matchKeyword,
                        billingMode = matched.billingMode,
                        creditCardId = matched.creditCardId,
                    )
                }
            }
        }
    }

    fun askAdvisor(
        prompt: String,
        languageCode: String,
        attachments: List<com.samluiz.gyst.domain.service.AdvisorAttachment> = emptyList(),
    ) {
        scope.launchSafely(serialized = false) { advisorActions.ask(prompt, languageCode, attachments) }
    }

    fun ensureAdvisorOverview(
        force: Boolean = false,
        languageCode: String,
    ) {
        scope.launchSafely(serialized = false) { advisorActions.ensureOverview(force, languageCode) }
    }

    fun createAdvisorConversation(title: String? = null) {
        scope.launchSafely(serialized = false) { advisorActions.createConversation(title) }
    }

    fun selectAdvisorConversation(conversationId: String) {
        scope.launchSafely(serialized = false) { advisorActions.selectConversation(conversationId) }
    }

    fun renameAdvisorConversation(
        conversationId: String,
        title: String,
    ) {
        scope.launchSafely(serialized = false) { advisorActions.renameConversation(conversationId, title) }
    }

    fun deleteAdvisorConversation(conversationId: String) {
        scope.launchSafely(serialized = false) { advisorActions.deleteConversation(conversationId) }
    }

    fun retryAdvisorMessage(
        messageId: String,
        languageCode: String,
    ) {
        scope.launchSafely(serialized = false) { advisorActions.retryMessage(messageId, languageCode) }
    }

    fun cancelAdvisorResponse() {
        scope.launchSafely(serialized = false) { advisorActions.cancelResponse() }
    }

    fun disconnectAdvisor() {
        scope.launchSafely(serialized = false) { advisorActions.disconnect() }
    }

    fun signInGoogle() {
        scope.launchSafely {
            syncActions.signInGoogle()
        }
    }

    fun signOutGoogle() {
        scope.launchSafely {
            syncActions.signOutGoogle()
        }
    }

    fun checkForUpdates() {
        scope.launchSafely {
            syncActions.checkForUpdates()
        }
    }

    fun startUpdate() {
        scope.launchSafely {
            syncActions.startUpdate()
        }
    }

    fun syncGoogleDrive() {
        scope.launchSafely(allowDuringBlocking = true) {
            syncActions.syncGoogleDrive()
            val sheets = googleSheetsSyncService
            val driveError = googleAuthSyncService.state.value.lastErrorCode
            if (sheets != null && driveError == null && sheets.state.value.autoSyncEnabled) {
                val lang = _state.value.language.takeIf { it == "pt" || it == "en" } ?: "pt"
                sheets.syncNow(languageCode = lang, interactive = false)
            }
        }
    }

    fun setGoogleDriveAutoSync(enabled: Boolean) {
        scope.launchSafely(serialized = false) {
            syncActions.setGoogleDriveAutoSync(enabled)
            if (enabled) {
                scheduleDriveAutoSync(delayMs = 2_000L, forceCheckRemote = true)
            } else {
                driveAutoSyncJob?.cancel()
                driveAutoSyncJob = null
            }
        }
    }

    fun resolveGoogleDriveConflict(resolution: com.samluiz.gyst.domain.service.SyncConflictResolution) {
        scope.launchSafely(allowDuringBlocking = true) {
            syncActions.resolveGoogleDriveConflict(
                resolution = resolution,
                blockingRestoreToken = BLOCKING_RESTORE_TOKEN,
            )
        }
    }

    private fun scheduleDriveAutoSync(
        delayMs: Long = 25_000L,
        forceCheckRemote: Boolean = false,
    ) {
        val google = googleAuthSyncService.state.value
        if (!google.isSignedIn || !google.autoSyncEnabled || google.pendingConflict) return
        driveAutoSyncJob?.cancel()
        driveAutoSyncJob =
            scope.launch {
                delay(delayMs)
                runCatching {
                    syncActions.syncGoogleDriveAuto(forceCheckRemote = forceCheckRemote)
                }.onFailure { error ->
                    AppLogger.w(TAG, "Auto Google Drive sync skipped: ${error.message}")
                }
            }
    }

    fun syncGoogleSheets(
        languageCode: String,
        successMessage: String,
    ) {
        scope.launchSafely(serialized = false) {
            val sheets = googleSheetsSyncService ?: return@launchSafely
            val ok = sheets.syncNow(languageCode = languageCode, interactive = true)
            if (ok) {
                _state.update { it.copy(infoMessage = successMessage) }
            }
        }
    }

    fun setGoogleSheetsAutoSync(enabled: Boolean) {
        scope.launchSafely(serialized = false) {
            googleSheetsSyncService?.setAutoSyncEnabled(enabled)
        }
    }

    fun setLedgerMode(mode: LedgerMode) {
        scope.launchSafely(serialized = false) {
            openFinanceActions.setLedgerMode(mode)
        }
    }

    fun rebuildLedgerFromOpenFinance(successMessage: String) {
        scope.launchSafely(serialized = false) {
            openFinanceActions.rebuildLedgerFromOpenFinance(successMessage)
        }
    }

    fun syncOpenFinance(
        forceRefreshUpstream: Boolean = false,
        fullHistory: Boolean = false,
        successMessage: String? = null,
    ) {
        scope.launchSafely(serialized = false) {
            openFinanceActions.syncOpenFinance(
                forceRefreshUpstream = forceRefreshUpstream,
                fullHistory = fullHistory,
                successMessage = successMessage,
            )
        }
    }

    fun setOpenFinanceAutoImport(enabled: Boolean) {
        scope.launchSafely(serialized = false) {
            openFinanceActions.setAutoImport(enabled)
        }
    }

    fun setOpenFinanceLiveAutoSync(enabled: Boolean) {
        scope.launchSafely(serialized = false) {
            openFinanceActions.setLiveAutoSync(enabled)
        }
    }

    fun applyBulkRecategorization(successTemplate: String) {
        val prompt = _state.value.bulkRecategorizePrompt ?: return
        scope.launchSafely {
            openFinanceActions.applyBulkRecategorization(prompt, successTemplate)
        }
    }

    fun dismissBulkRecategorization() {
        _state.update { it.copy(bulkRecategorizePrompt = null) }
    }

    fun acceptDetectedInstallment(
        detected: DetectedOpenFinanceInstallment,
        successMessage: String,
    ) {
        scope.launchSafely {
            dismissedInstallmentKeys += detected.key
            openFinanceActions.acceptDetectedInstallment(detected, successMessage)
        }
    }

    fun dismissDetectedInstallment(key: String) {
        dismissedInstallmentKeys += key
        _state.update { current ->
            current.copy(detectedInstallments = current.detectedInstallments.filterNot { it.key == key })
        }
    }

    fun ignoreExpense(
        expenseId: String,
        infoMessage: String,
    ) {
        scope.launchSafely {
            expenseActions.deleteExpense(expenseId)
            _state.update { it.copy(infoMessage = infoMessage) }
        }
    }

    private fun updateOpenFinanceLiveSyncLoop(enabled: Boolean) {
        if (!enabled) {
            openFinanceLiveSyncJob?.cancel()
            openFinanceLiveSyncJob = null
            return
        }
        if (openFinanceLiveSyncJob?.isActive == true) return
        val service = openFinanceSyncService ?: return
        openFinanceLiveSyncJob =
            scope.launch {
                while (isActive) {
                    delay(OPEN_FINANCE_LIVE_POLL_MS)
                    runCatching { service.syncIfLiveEnabled(minIntervalSeconds = OPEN_FINANCE_LIVE_MIN_INTERVAL_SEC) }
                        .onFailure { AppLogger.w(TAG, "Live Open Finance poll skipped: ${it.message}") }
                }
            }
    }

    fun restoreFromGoogleDrive(overwriteLocal: Boolean) {
        scope.launchSafely(allowDuringBlocking = true) {
            syncActions.restoreFromGoogleDrive(
                overwriteLocal = overwriteLocal,
                blockingRestoreToken = BLOCKING_RESTORE_TOKEN,
            )
        }
    }

    fun setEncryptedConfigBackupEnabled(enabled: Boolean) {
        scope.launchSafely {
            encryptedConfigBackupManager?.setEnabled(enabled)
            _state.update {
                it.copy(
                    encryptedConfigBackupEnabled = enabled,
                    encryptedConfigBackupStatus = null,
                    encryptedConfigBackupError = null,
                )
            }
        }
    }

    fun backupEncryptedConfig(
        passphrase: String,
        successMessage: String,
        errorMessage: String,
    ) {
        val manager = encryptedConfigBackupManager ?: return
        scope.launchSafely {
            _state.update {
                it.copy(
                    isEncryptedConfigBackupInProgress = true,
                    encryptedConfigBackupStatus = null,
                    encryptedConfigBackupError = null,
                )
            }
            val encryptedResult = runCatching { manager.encryptCurrentConfig(passphrase) }
            val encryptedBytes =
                encryptedResult.getOrElse { error ->
                    _state.update {
                        it.copy(
                            isEncryptedConfigBackupInProgress = false,
                            encryptedConfigBackupError = error.message ?: errorMessage,
                        )
                    }
                    return@launchSafely
                }
            val uploadResult =
                try {
                    googleAuthSyncService.uploadEncryptedConfig(encryptedBytes)
                } finally {
                    encryptedBytes.fill(0)
                }
            uploadResult
                .onSuccess {
                    manager.setEnabled(true)
                    _state.update {
                        it.copy(
                            encryptedConfigBackupEnabled = true,
                            isEncryptedConfigBackupInProgress = false,
                            encryptedConfigBackupStatus = successMessage,
                            encryptedConfigBackupError = null,
                        )
                    }
                }.onFailure { error ->
                    _state.update {
                        it.copy(
                            isEncryptedConfigBackupInProgress = false,
                            encryptedConfigBackupError = error.message ?: errorMessage,
                        )
                    }
                }
        }
    }

    fun restoreEncryptedConfig(
        passphrase: String,
        successMessage: String,
        wrongPassphraseMessage: String,
        notFoundMessage: String,
        errorMessage: String,
    ) {
        val manager = encryptedConfigBackupManager ?: return
        scope.launchSafely {
            _state.update {
                it.copy(
                    isEncryptedConfigBackupInProgress = true,
                    encryptedConfigBackupStatus = null,
                    encryptedConfigBackupError = null,
                )
            }
            val downloadResult = googleAuthSyncService.downloadEncryptedConfig()
            val encryptedBytes =
                downloadResult.getOrElse { error ->
                    _state.update {
                        it.copy(
                            isEncryptedConfigBackupInProgress = false,
                            encryptedConfigBackupError = error.message ?: errorMessage,
                        )
                    }
                    return@launchSafely
                }
            if (encryptedBytes == null) {
                _state.update {
                    it.copy(
                        isEncryptedConfigBackupInProgress = false,
                        encryptedConfigBackupError = notFoundMessage,
                    )
                }
                return@launchSafely
            }
            try {
                manager.decryptAndRestore(encryptedBytes, passphrase)
                openFinanceSyncService?.initialize()
                advisorService.initialize()
                refreshInternal(showSkeleton = false)
                _state.update {
                    it.copy(
                        isEncryptedConfigBackupInProgress = false,
                        encryptedConfigBackupStatus = successMessage,
                        encryptedConfigBackupError = null,
                    )
                }
            } catch (_: InvalidPassphraseOrCorruptBackupException) {
                _state.update {
                    it.copy(
                        isEncryptedConfigBackupInProgress = false,
                        encryptedConfigBackupError = wrongPassphraseMessage,
                    )
                }
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        isEncryptedConfigBackupInProgress = false,
                        encryptedConfigBackupError = error.message ?: errorMessage,
                    )
                }
            } finally {
                encryptedBytes.fill(0)
            }
        }
    }

    fun resetLocalData() {
        scope.launchSafely {
            _state.update { it.copy(isLoading = true) }
            persistentRuntimeCoordinator.resetLocalData()
            googleAuthSyncService.initialize()
            openFinanceSyncService?.clearCredentials()
            refreshInternal(showSkeleton = true)
        }
    }

    fun exportCurrentMonthCsv(successMessage: String) {
        scope.launchSafely {
            val month = _state.value.currentMonth
            val expenses = expenseRepository.byMonth(month)
            val incomes = incomeRepository.byMonth(month)
            val categories = categoryRepository.list()
            val cards = creditCardRepository.listActive()
            val csv = LedgerCsvExporter.formatCsv(expenses, incomes, categories, cards)
            when (val result = ledgerExportService.exportCsv("gyst-$month.csv", csv)) {
                is LedgerExportResult.Exported ->
                    _state.update { it.copy(infoMessage = successMessage) }
                LedgerExportResult.Cancelled -> Unit
                is LedgerExportResult.Failed ->
                    _state.update { it.copy(errorMessage = result.message) }
            }
        }
    }

    fun saveIncome(
        cents: Long,
        applyForward: Boolean = false,
    ) {
        scope.launchSafely {
            val currentMonth = _state.value.currentMonth
            if (applyForward) {
                saveIncomeForwardFrom(currentMonth, cents)
            } else {
                createBudgetMonthUseCase(currentMonth, cents)
                markExplicitBudgetMonth(currentMonth)
            }
            refreshInternal()
        }
    }

    fun saveAllocations(values: Map<String, Long>) {
        scope.launchSafely {
            val currentMonth = _state.value.currentMonth
            val month =
                budgetRepository.findByYearMonth(currentMonth)
                    ?: createBudgetMonthUseCase(currentMonth, 0)
            val allocations =
                values.map { (categoryId, amount) ->
                    BudgetAllocation(id("alloc"), month.id, categoryId, amount)
                }
            setBudgetAllocationsUseCase(month.id, allocations)
            refreshInternal()
        }
    }

    fun addExpense(
        amountCents: Long,
        categoryId: String,
        note: String?,
        recurringMonthly: Boolean,
        occurredAt: LocalDate? = null,
        paymentMethod: PaymentMethod = PaymentMethod.DEBIT,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            expenseActions.addExpense(
                draft =
                    ExpenseDraft(
                        amountCents = amountCents,
                        categoryId = categoryId,
                        note = note,
                        recurringMonthly = recurringMonthly,
                        occurredAt = occurredAt,
                        paymentMethod = paymentMethod,
                        creditCardId = creditCardId,
                    ),
                sanitizeNote = ::sanitizeOptionalNote,
                requireCategoryId = ::requireCategoryId,
            )
        }
    }

    fun addIncomeEntry(
        description: String,
        amountCents: Long,
        receivedAt: LocalDate,
        kind: IncomeKind = IncomeKind.INCOME,
        cycleYearMonth: YearMonth? = null,
    ) {
        scope.launchSafely {
            requireNonNegative(amountCents)
            val safeDescription = requireName(description)
            incomeRepository.upsert(
                IncomeEntry(
                    id = id("inc"),
                    receivedAt = receivedAt,
                    amountCents = amountCents,
                    description = safeDescription,
                    kind = kind,
                    createdAt = nowProvider(),
                    cycleYearMonth = cycleYearMonth,
                ),
            )
            refreshInternal()
        }
    }

    fun updateIncomeEntry(
        incomeId: String,
        description: String,
        amountCents: Long,
        receivedAt: LocalDate,
        kind: IncomeKind = IncomeKind.INCOME,
        cycleYearMonth: YearMonth? = null,
    ) {
        scope.launchSafely {
            requireNonNegative(amountCents)
            val safeDescription = requireName(description)
            val existing = incomeRepository.getById(incomeId) ?: return@launchSafely
            incomeRepository.upsert(
                existing.copy(
                    receivedAt = receivedAt,
                    amountCents = amountCents,
                    description = safeDescription,
                    kind = kind,
                    cycleYearMonth = cycleYearMonth,
                ),
            )
            refreshInternal()
        }
    }

    fun deleteIncomeEntry(incomeId: String) {
        scope.launchSafely {
            incomeRepository.delete(incomeId)
            refreshInternal()
        }
    }

    fun addCreditCard(
        name: String,
        closingDay: Int,
        dueDay: Int,
        onCreated: ((String) -> Unit)? = null,
    ) {
        scope.launchSafely {
            val safeName = requireName(name)
            val cardId = id("card")
            creditCardRepository.upsert(
                CreditCard(
                    id = cardId,
                    name = safeName,
                    closingDay = closingDay.coerceIn(1, 31),
                    dueDay = dueDay.coerceIn(1, 31),
                    active = true,
                ),
            )
            onCreated?.let { callback ->
                kotlinx.coroutines.withContext(Dispatchers.Main.immediate) { callback(cardId) }
            }
            refreshInternal()
        }
    }

    fun deleteCreditCard(cardId: String) {
        scope.launchSafely {
            creditCardRepository.deactivate(cardId)
            refreshInternal()
        }
    }

    fun markSchedulePaid(scheduleItemId: String) {
        scope.launchSafely {
            val item = scheduleRepository.findById(scheduleItemId) ?: return@launchSafely
            if (item.status != ScheduleStatus.DUE) return@launchSafely
            if (_state.value.ledgerMode == LedgerMode.OPEN_FINANCE) {
                scheduleRepository.markStatus(
                    id = item.id,
                    status = ScheduleStatus.PAID,
                    paidAtIso = Clock.System.now().toString(),
                )
            } else {
                markSchedulePaidUseCase(
                    scheduleItemId = item.id,
                    categoryId = item.categoryId,
                )
            }
            refreshInternal()
        }
    }

    fun addPlannedExpense(
        name: String,
        amountCents: Long,
        dueDate: LocalDate,
        categoryId: String,
        note: String? = null,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            val repo = plannedExpenseRepository ?: return@launchSafely
            val safeName = name.trim().take(MAX_TEXT_FIELD_LENGTH)
            require(safeName.isNotBlank()) { ERROR_REQUIRED_DESCRIPTION }
            require(amountCents > 0L) { "Valor deve ser maior que zero" }
            require(categoryId.isNotBlank()) { ERROR_REQUIRED_CATEGORY }
            val now = Clock.System.now()
            val plannedId = id("plan")
            val planned =
                PlannedExpense(
                    id = plannedId,
                    name = safeName,
                    amountCents = amountCents,
                    dueDate = dueDate,
                    categoryId = categoryId,
                    note = sanitizeOptionalNote(note),
                    active = true,
                    createdAt = now,
                    creditCardId = creditCardId?.takeIf(String::isNotBlank),
                    isCardBillPartial = false,
                )
            repo.upsert(planned)
            scheduleRepository.upsert(
                PaymentScheduleItem(
                    id = id("sch"),
                    kind = ScheduleKind.PLANNED,
                    refId = plannedId,
                    categoryId = categoryId,
                    dueDate = dueDate,
                    amountCents = amountCents,
                    status = ScheduleStatus.DUE,
                ),
            )
            refreshInternal()
        }
    }

    fun addPlannedIncome(
        name: String,
        amountCents: Long,
        recurringMonthly: Boolean,
        expectedDay: Int,
        startYearMonth: YearMonth,
        endYearMonth: YearMonth? = null,
        note: String? = null,
    ) {
        scope.launchSafely {
            val repo = plannedIncomeRepository ?: return@launchSafely
            val safeName = name.trim().take(MAX_TEXT_FIELD_LENGTH)
            require(safeName.isNotBlank()) { ERROR_REQUIRED_DESCRIPTION }
            require(amountCents > 0L) { "Valor deve ser maior que zero" }
            val safeEnd = endYearMonth?.takeIf { recurringMonthly && it >= startYearMonth }
            repo.upsert(
                PlannedIncome(
                    id = id("pinc"),
                    name = safeName,
                    amountCents = amountCents,
                    recurringMonthly = recurringMonthly,
                    expectedDay = expectedDay.coerceIn(1, 31),
                    startYearMonth = startYearMonth,
                    endYearMonth = safeEnd,
                    note = sanitizeOptionalNote(note),
                    active = true,
                    createdAt = Clock.System.now(),
                ),
            )
            refreshInternal()
        }
    }

    fun updatePlannedIncome(
        plannedIncomeId: String,
        name: String,
        amountCents: Long,
        recurringMonthly: Boolean,
        expectedDay: Int,
        startYearMonth: YearMonth,
        endYearMonth: YearMonth? = null,
        note: String? = null,
    ) {
        scope.launchSafely {
            val repo = plannedIncomeRepository ?: return@launchSafely
            val current = repo.findById(plannedIncomeId) ?: return@launchSafely
            val safeName = name.trim().take(MAX_TEXT_FIELD_LENGTH)
            require(safeName.isNotBlank()) { ERROR_REQUIRED_DESCRIPTION }
            require(amountCents > 0L) { "Valor deve ser maior que zero" }
            val safeEnd = endYearMonth?.takeIf { recurringMonthly && it >= startYearMonth }
            repo.upsert(
                current.copy(
                    name = safeName,
                    amountCents = amountCents,
                    recurringMonthly = recurringMonthly,
                    expectedDay = expectedDay.coerceIn(1, 31),
                    startYearMonth = startYearMonth,
                    endYearMonth = safeEnd,
                    monthAmountOverrides = emptyMap(),
                    note = sanitizeOptionalNote(note),
                ),
            )
            refreshInternal()
        }
    }

    fun updatePlannedIncomeForCycle(
        plannedIncomeId: String,
        yearMonth: YearMonth,
        amountCents: Long,
    ) {
        scope.launchSafely {
            val repo = plannedIncomeRepository ?: return@launchSafely
            val current = repo.findById(plannedIncomeId) ?: return@launchSafely
            require(amountCents > 0L) { "Valor deve ser maior que zero" }
            val updatedOverrides =
                if (amountCents == current.amountCents) {
                    current.monthAmountOverrides - yearMonth
                } else {
                    current.monthAmountOverrides + (yearMonth to amountCents)
                }
            repo.upsert(current.copy(monthAmountOverrides = updatedOverrides))
            refreshInternal()
        }
    }

    fun markPlannedIncomeReceived(
        plannedIncomeId: String,
        yearMonth: YearMonth,
    ) {
        scope.launchSafely {
            val repo = plannedIncomeRepository ?: return@launchSafely
            val current = repo.findById(plannedIncomeId) ?: return@launchSafely
            if (current.isReceivedForMonth(yearMonth)) return@launchSafely
            repo.upsert(current.copy(receivedYearMonths = current.receivedYearMonths + yearMonth))
            if (_state.value.ledgerMode != LedgerMode.OPEN_FINANCE) {
                incomeRepository.upsert(
                    IncomeEntry(
                        id = id("inc"),
                        receivedAt = current.expectedDateForMonth(yearMonth),
                        amountCents = current.amountForMonth(yearMonth),
                        description = current.name,
                        kind = IncomeKind.INCOME,
                        createdAt = Clock.System.now(),
                    ),
                )
            }
            refreshInternal()
        }
    }

    fun deletePlannedIncome(plannedIncomeId: String) {
        scope.launchSafely {
            plannedIncomeRepository?.delete(plannedIncomeId)
            refreshInternal()
        }
    }

    fun setCardBillPartial(
        cardId: String,
        yearMonth: YearMonth,
        totalPartialAmountCents: Long?,
    ) {
        scope.launchSafely {
            val repo = plannedExpenseRepository ?: return@launchSafely
            val card = creditCardRepository.list().firstOrNull { it.id == cardId } ?: return@launchSafely
            val existing =
                repo.list().firstOrNull {
                    it.isCardBillPartial &&
                        it.creditCardId == cardId &&
                        YearMonth.fromDate(it.dueDate) == yearMonth
                }
            if (totalPartialAmountCents == null || totalPartialAmountCents <= 0L) {
                existing?.let { repo.delete(it.id) }
                refreshInternal()
                return@launchSafely
            }

            val snapshot = _state.value
            val matchingSummary =
                if (snapshot.currentMonth == yearMonth) {
                    snapshot.openCardBills.firstOrNull { it.cardId == cardId }
                } else {
                    null
                }
            val alreadyAccountedCents =
                matchingSummary?.accountedBeforePartialCents ?: run {
                    val (cycleStart, cycleEnd) = FinancialCycle.bounds(yearMonth, snapshot.cycleConfig)
                    expenseRepository
                        .byDateRange(cycleStart, cycleEnd)
                        .filter { it.creditCardId == cardId && it.paymentMethod == PaymentMethod.CREDIT }
                        .sumOf { it.amountCents }
                }
            val residualCents = (totalPartialAmountCents - alreadyAccountedCents).coerceAtLeast(0L)
            if (residualCents <= 0L) {
                existing?.let { repo.delete(it.id) }
                refreshInternal()
                return@launchSafely
            }

            val categories = categoryRepository.list()
            val categoryId =
                BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
                    ?: categories.firstOrNull()?.id
                    ?: return@launchSafely
            val dueDay = (matchingSummary?.dueDay ?: card.dueDay).coerceIn(1, 31)
            val dueDate = OpenFinanceTransactionMapper.dateForMonthDay(yearMonth, dueDay)
            val now = Clock.System.now()
            val plannedId = existing?.id ?: id("plan")
            val labelPrefix = if (snapshot.language.equals("pt", ignoreCase = true)) "Parcial fatura" else "Open bill partial"
            repo.upsert(
                PlannedExpense(
                    id = plannedId,
                    name = "$labelPrefix • ${card.name}".take(MAX_TEXT_FIELD_LENGTH),
                    amountCents = totalPartialAmountCents,
                    dueDate = dueDate,
                    categoryId = categoryId,
                    note = null,
                    active = true,
                    createdAt = existing?.createdAt ?: now,
                    creditCardId = cardId,
                    isCardBillPartial = true,
                ),
            )
            val (monthStart, monthEnd) = monthBounds(yearMonth)
            val existingSchedule =
                scheduleRepository
                    .byDateRange(monthStart, monthEnd)
                    .firstOrNull { it.kind == ScheduleKind.PLANNED && it.refId == plannedId }
            scheduleRepository.upsert(
                PaymentScheduleItem(
                    id = existingSchedule?.id ?: id("sch"),
                    kind = ScheduleKind.PLANNED,
                    refId = plannedId,
                    categoryId = categoryId,
                    dueDate = dueDate,
                    amountCents = residualCents,
                    status = ScheduleStatus.DUE,
                    paidAt = null,
                ),
            )
            refreshInternal()
        }
    }

    fun deletePlannedExpense(plannedExpenseId: String) {
        scope.launchSafely {
            val repo = plannedExpenseRepository ?: return@launchSafely
            repo.delete(plannedExpenseId)
            refreshInternal()
        }
    }

    fun addCategory(
        name: String,
        onCreated: ((String) -> Unit)? = null,
    ) {
        scope.launchSafely {
            categoryActions.add(name, onCreated)
        }
    }

    fun updateCategoryName(
        categoryId: String,
        name: String,
        onDone: ((Boolean) -> Unit)? = null,
    ) {
        scope.launchSafely {
            categoryActions.rename(categoryId, name, onDone)
        }
    }

    fun deleteCategory(
        categoryId: String,
        onDone: ((Boolean, Long) -> Unit)? = null,
    ) {
        scope.launchSafely {
            categoryActions.delete(categoryId, onDone)
        }
    }

    fun addSubscription(
        name: String,
        amountCents: Long,
        billingDay: Int,
        categoryId: String,
        endYearMonth: YearMonth? = null,
        matchKeyword: String? = null,
        billingMode: SubscriptionBillingMode = SubscriptionBillingMode.AUTO,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            expenseActions.addSubscription(
                draft =
                    SubscriptionDraft(
                        name = name,
                        amountCents = amountCents,
                        billingDay = billingDay,
                        categoryId = categoryId,
                        endYearMonth = endYearMonth,
                        matchKeyword = matchKeyword,
                        billingMode = billingMode,
                        creditCardId = creditCardId,
                    ),
                requireCategoryId = ::requireCategoryId,
                requireName = ::requireName,
            )
        }
    }

    fun addInstallment(
        name: String,
        amountCents: Long,
        totalInstallments: Int,
        categoryId: String,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            expenseActions.addInstallment(
                draft =
                    InstallmentDraft(
                        name = name,
                        amountCents = amountCents,
                        totalInstallments = totalInstallments,
                        categoryId = categoryId,
                        creditCardId = creditCardId,
                    ),
                requireCategoryId = ::requireCategoryId,
                requireName = ::requireName,
            )
        }
    }

    fun updateExpense(
        expenseId: String,
        amountCents: Long,
        categoryId: String,
        description: String?,
        recurringMonthly: Boolean,
        occurredAt: LocalDate? = null,
        paymentMethod: PaymentMethod? = null,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            val before = expenseRepository.getById(expenseId)
            expenseActions.updateExpense(
                expenseId = expenseId,
                amountCents = amountCents,
                categoryId = categoryId,
                description = description,
                recurringMonthly = recurringMonthly,
                occurredAt = occurredAt,
                paymentMethod = paymentMethod,
                creditCardId = creditCardId,
            )
            val categoryChanged = before != null && before.categoryId != categoryId
            val displayDesc = (description?.takeIf(String::isNotBlank) ?: before?.displayDescription()).orEmpty()
            val normalizedMerchant = normalizeTransactionText(displayDesc)
            if (categoryChanged && normalizedMerchant.length >= 3) {
                val otherCount =
                    expenseRepository.countByNormalizedMerchant(
                        normalizedMerchant = normalizedMerchant,
                        excludingExpenseId = expenseId,
                    )
                if (otherCount > 0) {
                    _state.update {
                        it.copy(
                            bulkRecategorizePrompt =
                                BulkRecategorizePrompt(
                                    merchantDisplay = displayDesc,
                                    normalizedMerchant = normalizedMerchant,
                                    newCategoryId = categoryId,
                                    matchingCount = otherCount,
                                ),
                        )
                    }
                }
            }
        }
    }

    fun deleteExpense(expenseId: String) {
        scope.launchSafely {
            expenseActions.deleteExpense(expenseId)
        }
    }

    fun updateSubscription(
        subscriptionId: String,
        name: String,
        amountCents: Long,
        billingDay: Int,
        categoryId: String,
        endYearMonth: YearMonth? = null,
        matchKeyword: String? = null,
        billingMode: SubscriptionBillingMode = SubscriptionBillingMode.AUTO,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            expenseActions.updateSubscription(
                subscriptionId = subscriptionId,
                name = name,
                amountCents = amountCents,
                billingDay = billingDay,
                categoryId = categoryId,
                endYearMonth = endYearMonth,
                matchKeyword = matchKeyword,
                billingMode = billingMode,
                creditCardId = creditCardId,
            )
        }
    }

    fun deleteSubscription(subscriptionId: String) {
        scope.launchSafely {
            expenseActions.deleteSubscription(subscriptionId)
        }
    }

    fun updateInstallment(
        installmentId: String,
        name: String,
        amountCents: Long,
        totalInstallments: Int,
        categoryId: String,
        creditCardId: String? = null,
    ) {
        scope.launchSafely {
            expenseActions.updateInstallment(
                installmentId = installmentId,
                name = name,
                amountCents = amountCents,
                totalInstallments = totalInstallments,
                categoryId = categoryId,
                creditCardId = creditCardId,
            )
        }
    }

    fun deleteInstallment(installmentId: String) {
        scope.launchSafely {
            expenseActions.deleteInstallment(installmentId)
        }
    }

    fun duplicateExpense(expenseId: String) {
        scope.launchSafely {
            expenseActions.duplicateExpense(expenseId)
        }
    }

    fun duplicateSubscription(subscriptionId: String) {
        scope.launchSafely {
            expenseActions.duplicateSubscription(subscriptionId)
        }
    }

    fun duplicateInstallment(installmentId: String) {
        scope.launchSafely {
            expenseActions.duplicateInstallment(installmentId)
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun clearInfo() {
        _state.update { it.copy(infoMessage = null) }
    }

    private fun CoroutineScope.launchSafely(
        allowDuringBlocking: Boolean = false,
        serialized: Boolean = true,
        block: suspend () -> Unit,
    ) {
        launch {
            if (!allowDuringBlocking && _state.value.blockingMessage != null) {
                return@launch
            }
            runCatching {
                suspend fun execute() {
                    _state.update { it.copy(errorMessage = null) }
                    block()
                }
                if (serialized) actionMutex.withLock { execute() } else execute()
            }
                .onFailure {
                    AppLogger.e(TAG, "Unhandled store error", it)
                    _state.update { state -> state.copy(errorMessage = it.message ?: "Erro inesperado") }
                }
        }
    }

    private suspend fun refreshInternal(showSkeleton: Boolean = false) {
        if (showSkeleton) {
            _state.update { it.copy(isLoading = true) }
        }
        val perf = mutableListOf<Pair<String, Long>>()

        suspend fun <T> profiled(
            name: String,
            block: suspend () -> T,
        ): T {
            val started = Clock.System.now()
            val value = block()
            val elapsed = (Clock.System.now() - started).inWholeMilliseconds
            perf += name to elapsed
            return value
        }
        val currentMonth = _state.value.currentMonth
        val now = profiled("now_date") { nowProvider().toLocalDateTime(TimeZone.currentSystemDefault()).date }
        val cycleConfig = profiled("load_cycle_config") { savingsActions.loadCycleConfig() }
        val persistedLedgerMode =
            StoreOpenFinanceActions.parseLedgerMode(
                settingsRepository.getString(StoreOpenFinanceActions.KEY_LEDGER_MODE),
            )
        val includeRefundsAsIncome =
            settingsRepository.getString(StoreSavingsActions.KEY_INCLUDE_REFUNDS_AS_INCOME)?.let { it != "false" } ?: true
        val encryptedConfigBackupEnabled = encryptedConfigBackupManager?.isEnabled() ?: false
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(currentMonth, cycleConfig)
        val reservesAndGoals =
            coroutineScope {
                val resDeferred = async { savingsRepository?.listReserves().orEmpty() }
                val goalsDeferred = async { savingsRepository?.listGoals().orEmpty() }
                resDeferred.await() to goalsDeferred.await()
            }
        val savingsReserves = reservesAndGoals.first
        val savingsGoals = reservesAndGoals.second
        val totalGoalAllocationBps =
            savingsGoals
                .filter { it.active }
                .sumOf { it.monthlyAllocationPercentBps }
                .coerceIn(0, 10_000)

        val trailingMonths = listOf(currentMonth.plusMonths(-1), currentMonth.plusMonths(-2), currentMonth.plusMonths(-3))
        val trailingBounds = trailingMonths.map { ym -> FinancialCycle.bounds(ym, cycleConfig) }
        val activeCycleMonth = FinancialCycle.cycleMonthForDate(now, cycleConfig)
        val isFutureSelectedMonth = currentMonth > activeCycleMonth
        val baselineAnchorMonth = if (isFutureSelectedMonth) activeCycleMonth else currentMonth
        val baselineTrailingMonths =
            if (isFutureSelectedMonth) {
                listOf(
                    baselineAnchorMonth.plusMonths(-1),
                    baselineAnchorMonth.plusMonths(-2),
                    baselineAnchorMonth.plusMonths(-3),
                )
            } else {
                trailingMonths
            }
        val baselineTrailingBounds = baselineTrailingMonths.map { ym -> FinancialCycle.bounds(ym, cycleConfig) }
        val (activeCycleStart, activeCycleEnd) = FinancialCycle.bounds(activeCycleMonth, cycleConfig)
        val trailingBaseData =
            coroutineScope {
                val currentAllDeferred =
                    async {
                        if (cycleConfig.isCustomCycle) {
                            expenseRepository.byDateRange(cycleStart, cycleEnd)
                        } else {
                            expenseRepository.byMonth(currentMonth)
                        }
                    }
                val trailingExpDeferred =
                    trailingMonths.mapIndexed { idx, ym ->
                        val (s, e) = trailingBounds[idx]
                        async {
                            if (cycleConfig.isCustomCycle) {
                                expenseRepository.byDateRange(s, e)
                            } else {
                                expenseRepository.byMonth(ym)
                            }
                        }
                    }
                val baselineExpDeferred =
                    if (isFutureSelectedMonth) {
                        baselineTrailingMonths.mapIndexed { idx, ym ->
                            val (s, e) = baselineTrailingBounds[idx]
                            async {
                                if (cycleConfig.isCustomCycle) {
                                    expenseRepository.byDateRange(s, e)
                                } else {
                                    expenseRepository.byMonth(ym)
                                }
                            }
                        }
                    } else {
                        null
                    }
                val baselineIncDeferred =
                    baselineTrailingMonths.map { ym ->
                        async {
                            incomeRepository.recurringTotalByCycle(ym, cycleConfig)
                        }
                    }
                val activeCycleIncDeferred =
                    async {
                        incomeRepository.recurringTotalByCycle(activeCycleMonth, cycleConfig)
                    }
                val activeCycleBudgetDeferred = async { budgetRepository.findByYearMonth(activeCycleMonth)?.totalIncomeCents ?: 0L }
                val categoriesDeferred = async { profiled("list_categories") { categoryRepository.list() } }
                val subsDeferred = async { profiled("list_subscriptions") { subscriptionRepository.list() } }
                val installmentsDeferred = async { profiled("list_installments") { installmentRepository.list() } }
                val plannedDeferred = async { profiled("list_planned_expenses") { plannedExpenseRepository?.listActive().orEmpty() } }
                val plannedIncomesDeferred =
                    async { profiled("list_planned_incomes") { plannedIncomeRepository?.listActive().orEmpty() } }
                val metadataDeferred =
                    async {
                        openFinanceRepository?.listAllEntityMetadata().orEmpty()
                            .associateBy { "${it.entityKind.name}:${it.entityId}" }
                    }
                val futureSchedulesDeferred =
                    async {
                        scheduleRepository.listForCycle(currentMonth, cycleConfig)
                    }
                val cardLookupExpensesDeferred =
                    async {
                        if (isFutureSelectedMonth) {
                            expenseRepository.byDateRange(
                                from = now.minus(DatePeriod(days = 90)),
                                to = now.plus(DatePeriod(days = 45)),
                            )
                        } else {
                            emptyList()
                        }
                    }
                val resolvedTrailingExpenses = trailingExpDeferred.map { it.await() }
                PreRefreshBundle(
                    currentMonthAllExpenses = currentAllDeferred.await(),
                    trailingExpenses = resolvedTrailingExpenses,
                    baselineTrailingExpenses = baselineExpDeferred?.map { it.await() } ?: resolvedTrailingExpenses,
                    baselineTrailingIncomes = baselineIncDeferred.map { it.await() },
                    activeCycleRecurringIncomeCents = activeCycleIncDeferred.await(),
                    activeCyclePlannedIncomeCents = activeCycleBudgetDeferred.await(),
                    categories = categoriesDeferred.await(),
                    subscriptions = subsDeferred.await(),
                    installments = installmentsDeferred.await(),
                    plannedExpenses = plannedDeferred.await(),
                    plannedIncomes = plannedIncomesDeferred.await(),
                    entityMetadata = metadataDeferred.await(),
                    selectedMonthSchedules = futureSchedulesDeferred.await(),
                    recentCardLookupExpenses = cardLookupExpensesDeferred.await(),
                )
            }
        val currentMonthAllExpenses = trailingBaseData.currentMonthAllExpenses
        val trailingExpensesList = trailingBaseData.trailingExpenses
        val baselineTrailingExpenses = trailingBaseData.baselineTrailingExpenses
        val baselineTrailingIncomes = trailingBaseData.baselineTrailingIncomes
        val activeCycleRecurringIncomeCents = trailingBaseData.activeCycleRecurringIncomeCents
        val activeCyclePlannedIncomeCents = trailingBaseData.activeCyclePlannedIncomeCents
        val categories = trailingBaseData.categories
        val subs = trailingBaseData.subscriptions
        val installments = trailingBaseData.installments
        val plannedExpenses = trailingBaseData.plannedExpenses
        val plannedIncomes = trailingBaseData.plannedIncomes
        val rawEntityMetadataMap = trailingBaseData.entityMetadata
        val rawSelectedMonthSchedules = trailingBaseData.selectedMonthSchedules
        val recentExpensesForCards = currentMonthAllExpenses + trailingExpensesList.firstOrNull().orEmpty()
        val openFinanceSnapshot = openFinanceSyncService?.state?.value ?: _state.value.openFinance
        val detectedFromLedger =
            FinancialAnalytics.detectOpenFinanceInstallments(
                recentExpenses = recentExpensesForCards,
                existingPlans = installments,
                currentMonth = currentMonth,
                entityMetadata = rawEntityMetadataMap,
                cycleConfig = cycleConfig,
            )
        val rawDetectedInstallments =
            (openFinanceSnapshot.detectedInstallments + detectedFromLedger)
                .distinctBy { it.key }
                .filterNot { it.key in dismissedInstallmentKeys }
        val isAutoOpenFinance =
            persistedLedgerMode == LedgerMode.OPEN_FINANCE && openFinanceSnapshot.config.autoImportWithoutReview
        var createdAutoPlan = false
        if (isAutoOpenFinance && rawDetectedInstallments.isNotEmpty()) {
            val paidAtIso = nowProvider().toString()
            rawDetectedInstallments.forEach { candidate ->
                runCatching {
                    val planId = id("inst")
                    val plan =
                        InstallmentPlan(
                            id = planId,
                            name = candidate.name.take(80),
                            totalInstallments = candidate.totalInstallments,
                            totalAmountCents = candidate.monthlyAmountCents * candidate.totalInstallments.toLong(),
                            monthlyAmountCents = candidate.monthlyAmountCents,
                            startYearMonth = candidate.startYearMonth,
                            endYearMonth = candidate.endYearMonth,
                            categoryId = candidate.categoryId,
                            active = true,
                            creditCardId = candidate.creditCardId,
                        )
                    createInstallmentPlanUseCase(plan)
                    createdAutoPlan = true
                    // Mark past & already-billed cycles PAID so auto-tracked plans never double-count in Commitments
                    val (startD, _) = monthBounds(plan.startYearMonth)
                    val (_, endD) = monthBounds(plan.endYearMonth)
                    scheduleRepository.byDateRange(startD, endD)
                        .filter { it.refId == planId && it.kind == ScheduleKind.INSTALLMENT && it.status == ScheduleStatus.DUE }
                        .forEach { sched ->
                            val schedYm = YearMonth.fromDate(sched.dueDate)
                            val alreadyBilled =
                                schedYm < activeCycleMonth ||
                                    (
                                        schedYm == currentMonth &&
                                            currentMonthAllExpenses.any { exp ->
                                                exp.paymentMethod == PaymentMethod.CREDIT &&
                                                    kotlin.math.abs(exp.amountCents - sched.amountCents) <= 200L &&
                                                    normalizeTransactionText(exp.displayDescription().orEmpty())
                                                        .contains(normalizeTransactionText(candidate.name))
                                            }
                                    )
                            if (alreadyBilled) {
                                scheduleRepository.markStatus(sched.id, ScheduleStatus.PAID, paidAtIso)
                            }
                        }
                    val sourceExp =
                        candidate.sourceExternalId?.let { extId ->
                            recentExpensesForCards.firstOrNull { exp ->
                                rawEntityMetadataMap["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"]?.externalId == extId
                            }
                        } ?: recentExpensesForCards.firstOrNull { exp ->
                            val expMeta = rawEntityMetadataMap["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"]
                            exp.paymentMethod == PaymentMethod.CREDIT &&
                                kotlin.math.abs(exp.amountCents - candidate.monthlyAmountCents) <=
                                maxOf(200L, (candidate.monthlyAmountCents * 2L) / 100L) &&
                                (
                                    (
                                        !candidate.installmentGroupKey.isNullOrBlank() &&
                                            candidate.installmentGroupKey == expMeta?.installmentGroupKey
                                    ) ||
                                        normalizeTransactionText(exp.displayDescription().orEmpty())
                                            .contains(normalizeTransactionText(candidate.name))
                                )
                        }
                    val sourceMeta = sourceExp?.let { rawEntityMetadataMap["${OpenFinanceEntityKind.EXPENSE.name}:${it.id}"] }
                    if (sourceMeta != null) {
                        openFinanceRepository?.upsertEntityMetadata(
                            sourceMeta.copy(
                                entityKind = OpenFinanceEntityKind.INSTALLMENT,
                                entityId = planId,
                                installmentGroupKey = candidate.installmentGroupKey ?: sourceMeta.installmentGroupKey,
                            ),
                        )
                    }
                }
            }
        }
        val effectiveInstallments =
            if (createdAutoPlan) installmentRepository.list() else installments
        val selectedMonthSchedules =
            if (createdAutoPlan) scheduleRepository.listForCycle(currentMonth, cycleConfig) else rawSelectedMonthSchedules
        val entityMetadataMap =
            if (createdAutoPlan) {
                openFinanceRepository?.listAllEntityMetadata().orEmpty()
                    .associateBy { "${it.entityKind.name}:${it.entityId}" }
            } else {
                rawEntityMetadataMap
            }
        val detectedInstallments = if (isAutoOpenFinance) emptyList() else rawDetectedInstallments
        val variableSpendBaselineCents =
            FinancialAnalytics.computeVariableSpendBaselineCents(
                trailingCyclesExpenses = baselineTrailingExpenses,
                subscriptions = subs,
                installments = effectiveInstallments,
                categories = categories,
                entityMetadata = entityMetadataMap,
            )
        val variableBudgetTargetCents =
            settingsRepository
                .getString(KEY_VARIABLE_BUDGET_TARGET)
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        val forecastVariableCents = variableBudgetTargetCents ?: variableSpendBaselineCents
        val currentCycleFallbackIncomeCents =
            FinancialAnalytics.computeTrailingMedianIncomeCents(
                trailingCyclesIncomes = baselineTrailingIncomes,
                referenceCycleIncomeCents = maxOf(activeCycleRecurringIncomeCents, activeCyclePlannedIncomeCents),
            )
        val futureCycleFallbackIncomeCents =
            FinancialAnalytics.computeFutureMonthIncomeFallbackCents(
                trailingCyclesIncomes = baselineTrailingIncomes,
                activeCycleRecurringIncomeCents = activeCycleRecurringIncomeCents,
                activeCyclePlannedIncomeCents = activeCyclePlannedIncomeCents,
            )
        val fallbackIncomeCents =
            when {
                isFutureSelectedMonth -> futureCycleFallbackIncomeCents
                currentMonth == activeCycleMonth -> currentCycleFallbackIncomeCents
                else -> FinancialAnalytics.computeTrailingMedianIncomeCents(baselineTrailingIncomes)
            }

        val data =
            coroutineScope {
                val summaryDeferred =
                    async {
                        profiled("compute_monthly_summary") {
                            computeMonthlySummaryUseCase(
                                yearMonth = currentMonth,
                                cycleConfig = cycleConfig,
                                goalAllocationPercentBps = totalGoalAllocationBps,
                                fallbackIncomeCents = fallbackIncomeCents,
                                includeRefundsAsIncome = includeRefundsAsIncome,
                            )
                        }
                    }
                val forecastDeferred =
                    async {
                        profiled("compute_forecast") {
                            computeCashFlowForecastUseCase(
                                fromDate = cycleStart,
                                monthsAhead = 12,
                                cycleConfig = cycleConfig,
                                variableBaselineCents = forecastVariableCents,
                                goalAllocationPercentBps = totalGoalAllocationBps,
                                fallbackIncomeCents = fallbackIncomeCents,
                                includeRecurringExpenses = persistedLedgerMode != LedgerMode.OPEN_FINANCE,
                                includeRefundsAsIncome = includeRefundsAsIncome,
                            )
                        }
                    }
                val monthBudgetDeferred = async { profiled("find_budget_month") { budgetRepository.findByYearMonth(currentMonth) } }
                val incomesDeferred =
                    async {
                        profiled("list_incomes") {
                            incomeRepository.byCycle(currentMonth, cycleConfig)
                        }
                    }
                val creditCardsDeferred =
                    async { profiled("list_credit_cards") { creditCardRepository.listActive() } }
                val duesDeferred =
                    async { profiled("list_dues_14d") { scheduleRepository.byDateRange(now, now.plus(DatePeriod(days = 14))) } }
                val languageDeferred = async { profiled("load_language") { settingsRepository.getString("app.language") ?: "system" } }
                val themeModeDeferred = async { profiled("load_theme") { normalizeThemeMode(settingsRepository.getString("app.theme")) } }
                val historyDeferred =
                    async { profiled("list_history_months") { budgetRepository.listMonths().ifEmpty { listOf(currentMonth) } } }
                RefreshBundle(
                    summary = summaryDeferred.await(),
                    forecast = forecastDeferred.await(),
                    categories = categories,
                    monthBudget = monthBudgetDeferred.await(),
                    expenses = currentMonthAllExpenses,
                    incomes = incomesDeferred.await(),
                    creditCards = creditCardsDeferred.await(),
                    dues = duesDeferred.await(),
                    subscriptions = subs,
                    installments = effectiveInstallments,
                    language = languageDeferred.await(),
                    themeMode = themeModeDeferred.await(),
                    history = historyDeferred.await(),
                )
            }
        val summary = data.summary
        val forecast = data.forecast
        val monthBudget = data.monthBudget
        val expenses = data.expenses
        val dues = data.dues
        val language = data.language
        val themeMode = data.themeMode
        val history = data.history
        val allocations = profiled("list_allocations") { monthBudget?.let { budgetRepository.allocationsByBudgetMonth(it.id) }.orEmpty() }
        val previousMonth = currentMonth.plusMonths(-1)
        val trailingSummariesList =
            coroutineScope {
                trailingMonths.map { ym ->
                    async {
                        computeMonthlySummaryUseCase(
                            yearMonth = ym,
                            cycleConfig = cycleConfig,
                            goalAllocationPercentBps = totalGoalAllocationBps,
                            fallbackIncomeCents = if (ym > activeCycleMonth) futureCycleFallbackIncomeCents else 0L,
                            includeRefundsAsIncome = includeRefundsAsIncome,
                        )
                    }
                }.map { it.await() }
            }
        val previousSummary = trailingSummariesList.first()
        val isActiveCycle = currentMonth == activeCycleMonth
        val (elapsedCycleDays, _) = FinancialCycle.elapsedAndTotalDays(currentMonth, now, cycleConfig)
        val (previousStart, previousEnd) = trailingBounds.first()
        val previousMonthIncomes = incomeRepository.byCycle(previousMonth, cycleConfig)
        val categoryDrifts =
            FinancialAnalytics.computeCategoryDrift(
                currentMonthExpenses = currentMonthAllExpenses,
                trailingMonthsExpenses = trailingExpensesList,
                currentCycleStart = cycleStart,
                trailingCycleStarts = trailingBounds.map { it.first },
                elapsedCycleDays = if (isActiveCycle) elapsedCycleDays else null,
            )
        val dailyBurnSeries =
            FinancialAnalytics.computeDailyBurnSeries(
                yearMonth = currentMonth,
                today = now,
                monthlyTargetCents = (summary.totalIncomeCents - summary.commitmentsCents - summary.goalAllocationCents).coerceAtLeast(0L),
                currentMonthExpenses = currentMonthAllExpenses,
                trailingMonthsExpenses = trailingExpensesList,
                cycleConfig = cycleConfig,
            )
        val cardLookupExpenses =
            if (isFutureSelectedMonth) {
                (currentMonthAllExpenses + trailingBaseData.recentCardLookupExpenses).distinctBy { it.id }
            } else {
                recentExpensesForCards
            }
        val openCardBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = data.creditCards,
                expenses = currentMonthAllExpenses,
                openFinanceAccounts = openFinanceSnapshot.accounts,
                today = now,
                creditBills = openFinanceSnapshot.creditBills,
                selectedMonth = currentMonth,
                cycleConfig = cycleConfig,
                selectedMonthSchedules = selectedMonthSchedules,
                installments = effectiveInstallments,
                subscriptions = subs,
                entityMetadata = entityMetadataMap,
                cardLookupExpenses = cardLookupExpenses,
                plannedExpenses = plannedExpenses,
            )
        val previousOpenCardBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = data.creditCards,
                expenses = trailingExpensesList.firstOrNull().orEmpty(),
                openFinanceAccounts = openFinanceSnapshot.accounts,
                today = now,
                creditBills = openFinanceSnapshot.creditBills,
                selectedMonth = previousMonth,
                cycleConfig = cycleConfig,
                selectedMonthSchedules = emptyList(),
                installments = effectiveInstallments,
                subscriptions = subs,
                entityMetadata = entityMetadataMap,
                cardLookupExpenses = trailingExpensesList.firstOrNull().orEmpty(),
                plannedExpenses = emptyList(),
            )
        val nextCycleCardBillsPreview =
            if (currentMonth == activeCycleMonth && data.creditCards.isNotEmpty()) {
                val nextMonth = currentMonth.plusMonths(1)
                val (nextStart, nextEnd) = FinancialCycle.bounds(nextMonth, cycleConfig)
                val nextMonthExpenses = expenseRepository.byDateRange(nextStart, nextEnd)
                val nextMonthSchedules = scheduleRepository.listForCycle(nextMonth, cycleConfig)
                val nextMonthBills =
                    FinancialAnalytics.computeOpenCardBills(
                        cards = data.creditCards,
                        expenses = nextMonthExpenses,
                        openFinanceAccounts = openFinanceSnapshot.accounts,
                        today = now,
                        creditBills = openFinanceSnapshot.creditBills,
                        selectedMonth = nextMonth,
                        cycleConfig = cycleConfig,
                        selectedMonthSchedules = nextMonthSchedules,
                        installments = effectiveInstallments,
                        subscriptions = subs,
                        entityMetadata = entityMetadataMap,
                        cardLookupExpenses = (nextMonthExpenses + currentMonthAllExpenses).distinctBy { it.id },
                        plannedExpenses = plannedExpenses,
                    )
                NextCycleCardBillsPreview.fromBills(nextMonth, nextMonthBills)
            } else {
                null
            }
        val detectedRecurringBills =
            FinancialAnalytics.detectRecurringBills(
                trailingCyclesExpenses = listOf(currentMonthAllExpenses) + trailingExpensesList,
                existingSubscriptions = subs,
                existingInstallments = effectiveInstallments,
                entityMetadata = entityMetadataMap,
            ).filterNot { it.key in dismissedRecurringKeys }
        val currentCycleMerchantNorms =
            currentMonthAllExpenses
                .map { normalizeTransactionText(it.displayDescription().orEmpty()) }
                .filter(String::isNotBlank)
                .toSet()
        val predictedUpcomingBills =
            detectedRecurringBills.filter { bill ->
                val normBill = normalizeTransactionText(bill.name)
                normBill.isNotBlank() &&
                    currentCycleMerchantNorms.none { cur -> cur == normBill || cur.contains(normBill) || normBill.contains(cur) }
            }
        val visibleReserves = savingsReserves.filterNot { it.externalId?.startsWith("pluggy:autoinv:") == true }
        val goalProgress =
            FinancialAnalytics.computeGoalProgress(
                goals = savingsGoals,
                reserves = visibleReserves,
                monthlyIncomeCents = summary.totalIncomeCents,
                currentCycleMonth = currentMonth,
            )
        val totalSavedCents =
            visibleReserves.filter { it.active }.sumOf { it.balanceCents.coerceAtLeast(0L) } +
                savingsGoals.filter { it.active }.sumOf { it.allocatedCents.coerceAtLeast(0L) }
        val savedSnapshots = loadSavedCycleSnapshots().toMutableMap()
        val activeMonthKey = activeCycleMonth.toString()
        if (totalSavedCents > 0L && savedSnapshots[activeMonthKey] != totalSavedCents) {
            savedSnapshots[activeMonthKey] = totalSavedCents
            persistSavedCycleSnapshots(savedSnapshots)
        }
        val currentSavedForComparison =
            if (currentMonth == activeCycleMonth) {
                totalSavedCents
            } else {
                savedSnapshots[currentMonth.toString()] ?: totalSavedCents
            }
        val previousSavedForComparison = savedSnapshots[previousMonth.toString()]
        val comparison =
            FinancialAnalytics.computePaceAdjustedComparison(
                previousMonth = previousMonth,
                currentCycleExpenses = currentMonthAllExpenses,
                previousCycleExpenses = trailingExpensesList.firstOrNull().orEmpty(),
                currentCycleStart = cycleStart,
                previousCycleStart = previousStart,
                elapsedCycleDays = elapsedCycleDays,
                isActiveCycle = isActiveCycle,
                currentCommitmentsCents = summary.commitmentsCents,
                previousCommitmentsCents = previousSummary.commitmentsCents,
                currentCycleIncomes = data.incomes,
                previousCycleIncomes = previousMonthIncomes,
                currentIncomeFallbackCents = summary.totalIncomeCents,
                previousIncomeFallbackCents = previousSummary.totalIncomeCents,
                includeRefundsAsIncome = includeRefundsAsIncome,
                currentCardBillsCents = openCardBills.sumOf { it.displayAmountCents },
                previousCardBillsCents = previousOpenCardBills.sumOf { it.displayAmountCents },
                currentSavedCents = currentSavedForComparison,
                previousSavedCents = previousSavedForComparison,
            )
        val incomeReconciliation =
            FinancialAnalytics.reconcilePlannedIncomes(
                yearMonth = currentMonth,
                cycleStart = cycleStart,
                cycleEnd = cycleEnd,
                today = now,
                plannedIncomes = plannedIncomes,
                cycleIncomes = data.incomes,
                includeRefundsAsIncome = includeRefundsAsIncome,
            )
        val bankAccountBalances =
            FinancialAnalytics.computeBankAccountBalances(
                accounts = openFinanceSnapshot.accounts,
                items = openFinanceSnapshot.items,
            )
        val cycleCashFlow =
            FinancialAnalytics.computeCycleCashFlowSnapshot(
                receivedIncomeCents = summary.loggedIncomeCents,
                recordedExpensesCents = summary.spentTotalCents,
                pendingIncomeCents = summary.pendingIncomeCents,
                pendingCommitmentsCents = summary.commitmentsCents,
                openCardBills = openCardBills,
                cycleExpenses = currentMonthAllExpenses,
                bankAccountBalances = bankAccountBalances,
            )
        val slowQueries =
            perf
                .filter { it.second >= SLOW_QUERY_MS }
                .sortedByDescending { it.second }
                .map { "${it.first}: ${it.second}ms" }
        if (slowQueries.isNotEmpty()) {
            AppLogger.w("Perf", "Slow queries ($currentMonth): ${slowQueries.joinToString(" | ")}")
        }

        val notificationPrefs = NotificationPreferencesStore.load(settingsRepository)
        val cycleSpendBreakdown =
            FinancialAnalytics.computeCycleSpendBreakdown(
                expenses = currentMonthAllExpenses,
                subscriptions = subs,
                installments = effectiveInstallments,
                categories = categories,
                entityMetadata = entityMetadataMap,
            )
        val categoryInstallmentSplits =
            FinancialAnalytics.computeCategoryInstallmentSplit(
                expenses = currentMonthAllExpenses,
                installments = effectiveInstallments,
                entityMetadata = entityMetadataMap,
            )

        _state.update { previous ->
            MainState(
                currentMonth = currentMonth,
                cycleConfig = cycleConfig,
                summary = summary,
                forecast = forecast,
                categories = categories,
                allocations = allocations,
                expenses = expenses,
                incomes = data.incomes,
                creditCards = data.creditCards,
                upcomingDues = dues,
                subscriptions = subs,
                installments = effectiveInstallments,
                plannedExpenses = plannedExpenses,
                plannedIncomes = plannedIncomes,
                selectedMonthSchedules = selectedMonthSchedules,
                savingsReserves = visibleReserves,
                savingsGoals = savingsGoals,
                goalProgress = goalProgress,
                totalSavedCents = totalSavedCents,
                totalGoalAllocationPercentBps = totalGoalAllocationBps,
                totalGoalAllocationCents = summary.goalAllocationCents,
                variableSpendBaselineCents = variableSpendBaselineCents,
                variableBudgetTargetCents = variableBudgetTargetCents,
                monthHistory = history,
                comparison = comparison,
                categoryDrifts = categoryDrifts,
                dailyBurnSeries = dailyBurnSeries,
                detectedInstallments = detectedInstallments,
                detectedRecurringBills = detectedRecurringBills,
                predictedUpcomingBills = predictedUpcomingBills,
                openCardBills = openCardBills,
                nextCycleCardBillsPreview = nextCycleCardBillsPreview,
                entityMetadata = entityMetadataMap,
                recentHistorySummaries = trailingSummariesList.reversed(),
                bulkRecategorizePrompt = previous.bulkRecategorizePrompt,
                expensesPage = 0,
                hasMoreExpenses = false,
                isLoadingMoreExpenses = false,
                language = language,
                themeMode = themeMode,
                summaryLayout = SummaryLayoutConfig.parse(settingsRepository.getString(SummaryLayoutConfig.SETTINGS_KEY)),
                ledgerMode = persistedLedgerMode,
                includeRefundsAsIncome = includeRefundsAsIncome,
                notificationPreferences = notificationPrefs,
                notificationsSupported = reminderDispatcher.isSupported,
                cycleSpendBreakdown = cycleSpendBreakdown,
                categoryInstallmentSplits = categoryInstallmentSplits,
                reconciledPlannedIncomes = incomeReconciliation.items,
                cycleCashFlow = cycleCashFlow,
                googleSync = googleAuthSyncService.state.value,
                encryptedConfigBackupEnabled = encryptedConfigBackupEnabled,
                isEncryptedConfigBackupInProgress = previous.isEncryptedConfigBackupInProgress,
                encryptedConfigBackupStatus = previous.encryptedConfigBackupStatus,
                encryptedConfigBackupError = previous.encryptedConfigBackupError,
                googleSheets = googleSheetsSyncService?.state?.value ?: GoogleSheetsSyncState(),
                openFinance = openFinanceSnapshot,
                appUpdate = appUpdateService.state.value,
                advisor = advisorService.state.value,
                errorMessage = previous.errorMessage,
                blockingMessage = previous.blockingMessage,
                infoMessage = previous.infoMessage,
                showOnboarding = previous.showOnboarding,
                isLoading = false,
            )
        }
        if (!showSkeleton) {
            scheduleDriveAutoSync(delayMs = 25_000L, forceCheckRemote = false)
        }
    }

    private suspend fun ensureFutureSchedulesFrom(
        startMonth: YearMonth,
        monthsAhead: Int,
    ) {
        subscriptionRepository.listActive().forEach { sub ->
            upsertSubscriptionUseCase(
                sub,
                monthsAhead = monthsAhead,
                scheduleStartYearMonth = startMonth,
                persistSubscription = false,
            )
        }
    }

    private suspend fun saveIncomeForwardFrom(
        startMonth: YearMonth,
        cents: Long,
    ) {
        createBudgetMonthUseCase(startMonth, cents)
        markExplicitBudgetMonth(startMonth)
        var cursor = startMonth.plusMonths(1)
        var filled = 0
        while (filled < RETRO_BUDGET_FILL_MONTHS) {
            if (isExplicitBudgetMonth(cursor)) {
                break
            }
            budgetRepository.createOrUpdateMonth(cursor, cents)
            cursor = cursor.plusMonths(1)
            filled++
        }
    }

    private suspend fun markExplicitBudgetMonth(month: YearMonth) {
        settingsRepository.setString("$EXPLICIT_BUDGET_KEY_PREFIX$month", "1")
    }

    private suspend fun isExplicitBudgetMonth(month: YearMonth): Boolean {
        return settingsRepository.getString("$EXPLICIT_BUDGET_KEY_PREFIX$month") == "1"
    }

    private fun requireCategoryId(categoryId: String) {
        require(categoryId.isNotBlank()) { ERROR_REQUIRED_CATEGORY }
    }

    private fun requireName(name: String): String {
        val safeName = name.trim().take(MAX_TEXT_FIELD_LENGTH)
        require(safeName.isNotBlank()) { ERROR_REQUIRED_DESCRIPTION }
        return safeName
    }

    private suspend fun loadSavedCycleSnapshots(): Map<String, Long> {
        val raw = settingsRepository.getString(KEY_SAVED_CYCLE_SNAPSHOTS)?.trim().orEmpty()
        if (raw.isBlank()) return emptyMap()
        return buildMap {
            raw.split(';').forEach { token ->
                val parts = token.split('=')
                if (parts.size == 2) {
                    val key = parts[0].trim()
                    val cents = parts[1].trim().toLongOrNull()
                    if (key.length == 7 && cents != null && cents >= 0L) {
                        put(key, cents)
                    }
                }
            }
        }
    }

    private suspend fun persistSavedCycleSnapshots(snapshots: Map<String, Long>) {
        val serialized =
            snapshots.entries
                .sortedByDescending { it.key }
                .take(36)
                .joinToString(";") { (monthKey, cents) -> "$monthKey=$cents" }
        settingsRepository.setString(KEY_SAVED_CYCLE_SNAPSHOTS, serialized)
    }

    private fun sanitizeOptionalNote(value: String?): String? {
        return value?.trim()?.takeIf { it.isNotBlank() }?.take(MAX_TEXT_FIELD_LENGTH)
    }
}

private data class PreRefreshBundle(
    val currentMonthAllExpenses: List<Expense>,
    val trailingExpenses: List<List<Expense>>,
    val baselineTrailingExpenses: List<List<Expense>>,
    val baselineTrailingIncomes: List<Long>,
    val activeCycleRecurringIncomeCents: Long,
    val activeCyclePlannedIncomeCents: Long,
    val categories: List<Category>,
    val subscriptions: List<Subscription>,
    val installments: List<InstallmentPlan>,
    val plannedExpenses: List<PlannedExpense>,
    val plannedIncomes: List<PlannedIncome>,
    val entityMetadata: Map<String, OpenFinanceEntityMetadata>,
    val selectedMonthSchedules: List<PaymentScheduleItem>,
    val recentCardLookupExpenses: List<Expense>,
)

private data class RefreshBundle(
    val summary: MonthlySummary,
    val forecast: List<ForecastMonth>,
    val categories: List<Category>,
    val monthBudget: BudgetMonth?,
    val expenses: List<Expense>,
    val incomes: List<IncomeEntry>,
    val creditCards: List<CreditCard>,
    val dues: List<PaymentScheduleItem>,
    val subscriptions: List<Subscription>,
    val installments: List<InstallmentPlan>,
    val language: String,
    val themeMode: String,
    val history: List<YearMonth>,
)
