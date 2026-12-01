package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.export.LedgerCsvExporter
import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.*
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AdvisorService
import com.samluiz.gyst.domain.service.AppUpdateService
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsSyncState
import com.samluiz.gyst.domain.service.LedgerExportResult
import com.samluiz.gyst.domain.service.LedgerExportService
import com.samluiz.gyst.domain.service.UnsupportedLedgerExportService
import com.samluiz.gyst.domain.usecase.*
import com.samluiz.gyst.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

private const val EXPENSES_PAGE_SIZE = 50L
private const val SLOW_QUERY_MS = 120L
private const val RETRO_BUDGET_FILL_MONTHS = 24
private const val EXPLICIT_BUDGET_KEY_PREFIX = "budget.explicit."
private const val BLOCKING_RESTORE_TOKEN = "sync.restore.applying"
private const val MAX_TEXT_FIELD_LENGTH = 120
private const val ERROR_REQUIRED_CATEGORY = "Categoria obrigatoria"
private const val ERROR_REQUIRED_DESCRIPTION = "Descricao obrigatoria"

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
) {
    private companion object {
        const val TAG = "MainStore"
        const val KEY_LEDGER_MODE = "app.ledger_mode"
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
    private val dismissedInstallmentKeys = mutableSetOf<String>()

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
                    refreshInternal(showSkeleton = false)
                    val sheets = googleSheetsSyncService
                    if (
                        sheets != null &&
                        googleAuthSyncService.state.value.isSignedIn &&
                        sheets.state.value.autoSyncEnabled
                    ) {
                        val lang = _state.value.language.takeIf { it == "pt" || it == "en" } ?: "pt"
                        runCatching { sheets.syncNow(languageCode = lang, interactive = false) }
                    }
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
            AppLogger.i(TAG, "Bootstrap started")
            val theme = normalizeThemeMode(settingsRepository.getString("app.theme") ?: _state.value.themeMode)
            val language = settingsRepository.getString("app.language") ?: _state.value.language
            val ledgerMode = parseLedgerMode(settingsRepository.getString(KEY_LEDGER_MODE))
            _state.update { it.copy(themeMode = theme, language = language, ledgerMode = ledgerMode, isLoading = true) }
            seedDataInitializer.ensureSeedData()
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val month = YearMonth.fromDate(now)
            _state.update { it.copy(currentMonth = month) }
            handleMonthRolloverUseCase(
                targetMonth = month,
                materializeRecurringExpenses = ledgerMode != LedgerMode.OPEN_FINANCE,
            )
            ensureFutureSchedulesFrom(month, 24)
            refreshInternal(showSkeleton = true)
            scope.launch {
                runCatching { persistentRuntimeCoordinator.initializeAll() }
                    .onFailure { AppLogger.e(TAG, "Persistent runtime initialization failed", it) }
            }
            scope.launch {
                runCatching { googleAuthSyncService.initialize() }
                    .onFailure { AppLogger.e(TAG, "Google sync initialization failed", it) }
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
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val target = YearMonth.fromDate(now)
            _state.update { it.copy(currentMonth = target) }
            refreshInternal(showSkeleton = true)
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
                    expenseRepository.byMonthPaged(
                        yearMonth = snapshot.currentMonth,
                        limit = EXPENSES_PAGE_SIZE,
                        offset = nextPage * EXPENSES_PAGE_SIZE,
                    )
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

    fun configureAdvisor(
        config: AdvisorConfig,
        apiKey: String?,
    ) {
        scope.launchSafely(serialized = false) { advisorActions.configure(config, apiKey) }
    }

    fun askAdvisor(
        prompt: String,
        languageCode: String,
    ) {
        scope.launchSafely(serialized = false) { advisorActions.ask(prompt, languageCode) }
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
                    createdAt = Clock.System.now(),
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
            markSchedulePaidUseCase(
                scheduleItemId = item.id,
                categoryId = item.categoryId,
            )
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
    ) {
        scope.launchSafely {
            expenseActions.addSubscription(
                draft =
                    SubscriptionDraft(
                        name = name,
                        amountCents = amountCents,
                        billingDay = billingDay,
                        categoryId = categoryId,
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
    ) {
        scope.launchSafely {
            expenseActions.addInstallment(
                draft =
                    InstallmentDraft(
                        name = name,
                        amountCents = amountCents,
                        totalInstallments = totalInstallments,
                        categoryId = categoryId,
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
    ) {
        scope.launchSafely {
            expenseActions.updateSubscription(subscriptionId, name, amountCents, billingDay, categoryId)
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
    ) {
        scope.launchSafely {
            expenseActions.updateInstallment(installmentId, name, amountCents, totalInstallments, categoryId)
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
        val now = profiled("now_date") { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
        val data =
            coroutineScope {
                val summaryDeferred = async { profiled("compute_monthly_summary") { computeMonthlySummaryUseCase(currentMonth) } }
                val forecastDeferred =
                    async {
                        profiled(
                            "compute_forecast",
                        ) { computeCashFlowForecastUseCase(LocalDate(currentMonth.year, currentMonth.month, 1), 12) }
                    }
                val categoriesDeferred = async { profiled("list_categories") { categoryRepository.list() } }
                val monthBudgetDeferred = async { profiled("find_budget_month") { budgetRepository.findByYearMonth(currentMonth) } }
                val expensesDeferred =
                    async { profiled("list_expenses_page_1") { expenseRepository.byMonthPaged(currentMonth, EXPENSES_PAGE_SIZE, 0) } }
                val incomesDeferred =
                    async { profiled("list_incomes") { incomeRepository.byMonth(currentMonth) } }
                val creditCardsDeferred =
                    async { profiled("list_credit_cards") { creditCardRepository.listActive() } }
                val duesDeferred =
                    async { profiled("list_dues_14d") { scheduleRepository.byDateRange(now, now.plus(DatePeriod(days = 14))) } }
                val subsDeferred = async { profiled("list_subscriptions") { subscriptionRepository.list() } }
                val installmentsDeferred = async { profiled("list_installments") { installmentRepository.list() } }
                val languageDeferred = async { profiled("load_language") { settingsRepository.getString("app.language") ?: "system" } }
                val themeModeDeferred = async { profiled("load_theme") { normalizeThemeMode(settingsRepository.getString("app.theme")) } }
                val historyDeferred =
                    async { profiled("list_history_months") { budgetRepository.listMonths().ifEmpty { listOf(currentMonth) } } }
                RefreshBundle(
                    summary = summaryDeferred.await(),
                    forecast = forecastDeferred.await(),
                    categories = categoriesDeferred.await(),
                    monthBudget = monthBudgetDeferred.await(),
                    expenses = expensesDeferred.await(),
                    incomes = incomesDeferred.await(),
                    creditCards = creditCardsDeferred.await(),
                    dues = duesDeferred.await(),
                    subscriptions = subsDeferred.await(),
                    installments = installmentsDeferred.await(),
                    language = languageDeferred.await(),
                    themeMode = themeModeDeferred.await(),
                    history = historyDeferred.await(),
                )
            }
        val summary = data.summary
        val forecast = data.forecast
        val categories = data.categories
        val monthBudget = data.monthBudget
        val expenses = data.expenses
        val dues = data.dues
        val subs = data.subscriptions
        val installments = data.installments
        val language = data.language
        val themeMode = data.themeMode
        val history = data.history
        val allocations = profiled("list_allocations") { monthBudget?.let { budgetRepository.allocationsByBudgetMonth(it.id) }.orEmpty() }
        val previousMonth = currentMonth.plusMonths(-1)
        val trailingMonths = listOf(currentMonth.plusMonths(-1), currentMonth.plusMonths(-2), currentMonth.plusMonths(-3))
        val trailingData =
            coroutineScope {
                val currentMonthAllDeferred = async { expenseRepository.byMonth(currentMonth) }
                val trailingExpensesDeferred = trailingMonths.map { ym -> async { expenseRepository.byMonth(ym) } }
                val trailingSummariesDeferred = trailingMonths.map { ym -> async { computeMonthlySummaryUseCase(ym) } }
                Triple(
                    currentMonthAllDeferred.await(),
                    trailingExpensesDeferred.map { it.await() },
                    trailingSummariesDeferred.map { it.await() },
                )
            }
        val currentMonthAllExpenses = trailingData.first
        val trailingExpensesList = trailingData.second
        val trailingSummariesList = trailingData.third
        val previousSummary = trailingSummariesList.first()
        val comparison =
            MonthComparison(
                previousMonth = previousMonth,
                spentDeltaCents = summary.spentTotalCents - previousSummary.spentTotalCents,
                commitmentsDeltaCents = summary.commitmentsCents - previousSummary.commitmentsCents,
            )
        val categoryDrifts = FinancialAnalytics.computeCategoryDrift(currentMonthAllExpenses, trailingExpensesList)
        val dailyBurnSeries =
            FinancialAnalytics.computeDailyBurnSeries(
                yearMonth = currentMonth,
                today = now,
                monthlyTargetCents = (summary.totalIncomeCents - summary.commitmentsCents).coerceAtLeast(0L),
                currentMonthExpenses = currentMonthAllExpenses,
                trailingMonthsExpenses = trailingExpensesList,
            )
        val recentExpensesForCards = currentMonthAllExpenses + trailingExpensesList.firstOrNull().orEmpty()
        val openFinanceSnapshot = openFinanceSyncService?.state?.value ?: _state.value.openFinance
        val openCardBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = data.creditCards,
                expenses = recentExpensesForCards,
                openFinanceAccounts = openFinanceSnapshot.accounts,
                today = now,
            )
        val detectedInstallments =
            FinancialAnalytics.detectOpenFinanceInstallments(
                recentExpenses = recentExpensesForCards,
                existingPlans = installments,
                currentMonth = currentMonth,
            ).filterNot { it.key in dismissedInstallmentKeys }
        val persistedLedgerMode =
            StoreOpenFinanceActions.parseLedgerMode(
                settingsRepository.getString(StoreOpenFinanceActions.KEY_LEDGER_MODE),
            )
        val slowQueries =
            perf
                .filter { it.second >= SLOW_QUERY_MS }
                .sortedByDescending { it.second }
                .map { "${it.first}: ${it.second}ms" }
        if (slowQueries.isNotEmpty()) {
            AppLogger.w("Perf", "Slow queries ($currentMonth): ${slowQueries.joinToString(" | ")}")
        }

        _state.update { previous ->
            MainState(
                currentMonth = currentMonth,
                summary = summary,
                forecast = forecast,
                categories = categories,
                allocations = allocations,
                expenses = expenses,
                incomes = data.incomes,
                creditCards = data.creditCards,
                upcomingDues = dues,
                subscriptions = subs,
                installments = installments,
                monthHistory = history,
                comparison = comparison,
                categoryDrifts = categoryDrifts,
                dailyBurnSeries = dailyBurnSeries,
                detectedInstallments = detectedInstallments,
                openCardBills = openCardBills,
                recentHistorySummaries = trailingSummariesList.reversed(),
                bulkRecategorizePrompt = previous.bulkRecategorizePrompt,
                expensesPage = 0,
                hasMoreExpenses = expenses.size.toLong() == EXPENSES_PAGE_SIZE,
                isLoadingMoreExpenses = false,
                language = language,
                themeMode = themeMode,
                ledgerMode = persistedLedgerMode,
                googleSync = googleAuthSyncService.state.value,
                googleSheets = googleSheetsSyncService?.state?.value ?: GoogleSheetsSyncState(),
                openFinance = openFinanceSnapshot,
                appUpdate = appUpdateService.state.value,
                advisor = advisorService.state.value,
                errorMessage = previous.errorMessage,
                blockingMessage = previous.blockingMessage,
                infoMessage = previous.infoMessage,
                isLoading = false,
            )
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

    private fun sanitizeOptionalNote(value: String?): String? {
        return value?.trim()?.takeIf { it.isNotBlank() }?.take(MAX_TEXT_FIELD_LENGTH)
    }
}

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
