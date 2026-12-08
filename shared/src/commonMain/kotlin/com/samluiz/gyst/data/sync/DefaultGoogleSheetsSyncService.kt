package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.export.GoogleSheetsSnapshotBuilder
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.BudgetRepository
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsErrorCode
import com.samluiz.gyst.domain.service.GoogleSheetsSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsSyncState
import com.samluiz.gyst.domain.usecase.ComputeCashFlowForecastUseCase
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.monthBounds
import com.samluiz.gyst.logging.AppLogger
import com.samluiz.gyst.presentation.StoreOpenFinanceActions
import com.samluiz.gyst.presentation.StoreSavingsActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

class DefaultGoogleSheetsSyncService(
    private val googleAuthSyncService: GoogleAuthSyncService,
    private val settingsRepository: SettingsRepository,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val categoryRepository: CategoryRepository,
    private val creditCardRepository: CreditCardRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val installmentRepository: InstallmentRepository,
    private val budgetRepository: BudgetRepository,
    private val computeMonthlySummaryUseCase: ComputeMonthlySummaryUseCase,
    private val computeCashFlowForecastUseCase: ComputeCashFlowForecastUseCase,
    private val openFinanceSyncService: OpenFinanceSyncService? = null,
    private val savingsRepository: SavingsRepository? = null,
    private val scheduleRepository: ScheduleRepository? = null,
    private val plannedExpenseRepository: PlannedExpenseRepository? = null,
    private val sheetsClient: GoogleSheetsWorkbookTransport = GoogleSheetsClient(),
    private val now: () -> Instant = { Clock.System.now() },
) : GoogleSheetsSyncService {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(GoogleSheetsSyncState())
    override val state: StateFlow<GoogleSheetsSyncState> = mutableState.asStateFlow()

    override suspend fun initialize() {
        mutex.withLock {
            val spreadsheetId = settingsRepository.getString(KEY_SPREADSHEET_ID)?.takeIf(String::isNotBlank)
            val spreadsheetUrl = settingsRepository.getString(KEY_SPREADSHEET_URL)?.takeIf(String::isNotBlank)
            val lastSyncedAt = settingsRepository.getString(KEY_LAST_SYNCED_AT)?.takeIf(String::isNotBlank)
            val autoSync = settingsRepository.getString(KEY_AUTO_SYNC) == "true"
            mutableState.value =
                GoogleSheetsSyncState(
                    isSyncing = false,
                    spreadsheetId = spreadsheetId,
                    spreadsheetUrl = spreadsheetUrl,
                    lastSyncedAtIso = lastSyncedAt,
                    autoSyncEnabled = autoSync,
                )
        }
    }

    override suspend fun setAutoSyncEnabled(enabled: Boolean) {
        mutex.withLock {
            settingsRepository.setString(KEY_AUTO_SYNC, enabled.toString())
            mutableState.update { it.copy(autoSyncEnabled = enabled) }
        }
    }

    override suspend fun syncNow(
        languageCode: String,
        interactive: Boolean,
    ): Boolean =
        mutex.withLock {
            val token = googleAuthSyncService.getAccessToken(interactive = interactive)
            if (token.isNullOrBlank()) {
                mutableState.update {
                    it.copy(
                        isSyncing = false,
                        lastErrorCode = GoogleSheetsErrorCode.NOT_SIGNED_IN,
                        lastError = null,
                    )
                }
                return@withLock false
            }

            mutableState.update { it.copy(isSyncing = true, lastErrorCode = null, lastError = null) }
            try {
                val expenses = expenseRepository.listAll()
                val incomes = incomeRepository.listAll()
                val categories = categoryRepository.list()
                val cards = creditCardRepository.list()
                val subscriptions = subscriptionRepository.list()
                val installments = installmentRepository.list()
                val nowLocal = now().toLocalDateTime(TimeZone.currentSystemDefault())
                val today = nowLocal.date
                val cycleMode = BudgetCycleMode.fromId(settingsRepository.getString(StoreSavingsActions.KEY_CYCLE_MODE))
                val cycleDay = settingsRepository.getString(StoreSavingsActions.KEY_CYCLE_CUSTOM_DAY)?.toIntOrNull() ?: 1
                val cycleConfig = FinancialCycleConfig(mode = cycleMode, customDay = cycleDay)
                val ledgerMode =
                    StoreOpenFinanceActions.parseLedgerMode(
                        settingsRepository.getString(StoreOpenFinanceActions.KEY_LEDGER_MODE),
                    )
                val includeRefundsAsIncome =
                    settingsRepository
                        .getString(StoreSavingsActions.KEY_INCLUDE_REFUNDS_AS_INCOME)
                        ?.let { it != "false" } ?: true
                val currentMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
                val goalAllocationBps =
                    savingsRepository?.listGoals().orEmpty()
                        .filter { it.active }
                        .sumOf { it.monthlyAllocationPercentBps }
                        .coerceIn(0, 10_000)
                val generatedAtLabel =
                    "$today ${nowLocal.hour.toString().padStart(2, '0')}:" +
                        nowLocal.minute.toString().padStart(2, '0')

                val allMonths =
                    buildSet {
                        add(currentMonth)
                        addAll(budgetRepository.listMonths())
                        expenses.forEach { add(FinancialCycle.cycleMonthForDate(it.occurredAt, cycleConfig)) }
                        incomes.forEach { add(FinancialCycle.cycleMonthForDate(it.receivedAt, cycleConfig)) }
                    }.sortedByDescending { it.year * 100 + it.month }

                val activeCycleRecurringIncome =
                    recurringIncomeForCycle(currentMonth, cycleConfig)
                val activeCyclePlannedIncome =
                    budgetRepository.findByYearMonth(currentMonth)?.totalIncomeCents ?: 0L
                val trailingCyclesIncomes =
                    listOf(currentMonth.plusMonths(-1), currentMonth.plusMonths(-2), currentMonth.plusMonths(-3))
                        .map { ym -> recurringIncomeForCycle(ym, cycleConfig) }
                val currentCycleIncomeFallback =
                    FinancialAnalytics.computeTrailingMedianIncomeCents(
                        trailingCyclesIncomes = trailingCyclesIncomes,
                        referenceCycleIncomeCents = maxOf(activeCycleRecurringIncome, activeCyclePlannedIncome),
                    )
                val futureCycleIncomeFallback =
                    FinancialAnalytics.computeFutureMonthIncomeFallbackCents(
                        trailingCyclesIncomes = trailingCyclesIncomes,
                        activeCycleRecurringIncomeCents = activeCycleRecurringIncome,
                        activeCyclePlannedIncomeCents = activeCyclePlannedIncome,
                    )

                val summaries =
                    allMonths.map { month ->
                        computeMonthlySummaryUseCase(
                            yearMonth = month,
                            cycleConfig = cycleConfig,
                            goalAllocationPercentBps = goalAllocationBps,
                            fallbackIncomeCents =
                                when {
                                    month > currentMonth -> futureCycleIncomeFallback
                                    month == currentMonth -> currentCycleIncomeFallback
                                    else -> 0L
                                },
                            includeRefundsAsIncome = includeRefundsAsIncome,
                        )
                    }
                val (cycleStart, cycleEnd) = FinancialCycle.bounds(currentMonth, cycleConfig)
                val currentCycleExpenses = expenses.filter { it.occurredAt >= cycleStart && it.occurredAt <= cycleEnd }
                val openFinanceSnapshot = openFinanceSyncService?.state?.value
                val (monthStart, monthEnd) = monthBounds(currentMonth)
                val currentMonthSchedules = scheduleRepository?.byDateRange(monthStart, monthEnd).orEmpty()
                val plannedExpenses = plannedExpenseRepository?.listActive().orEmpty()
                val openCardBills =
                    FinancialAnalytics.computeOpenCardBills(
                        cards = cards,
                        expenses = currentCycleExpenses,
                        openFinanceAccounts = openFinanceSnapshot?.accounts.orEmpty(),
                        today = today,
                        creditBills = openFinanceSnapshot?.creditBills.orEmpty(),
                        selectedMonth = currentMonth,
                        cycleConfig = cycleConfig,
                        selectedMonthSchedules = currentMonthSchedules,
                        installments = installments,
                        subscriptions = subscriptions,
                        plannedExpenses = plannedExpenses,
                    )
                val forecast =
                    computeCashFlowForecastUseCase(
                        fromDate = cycleStart,
                        monthsAhead = 12,
                        cycleConfig = cycleConfig,
                        goalAllocationPercentBps = goalAllocationBps,
                        fallbackIncomeCents = currentCycleIncomeFallback,
                        includeRecurringExpenses = ledgerMode != LedgerMode.OPEN_FINANCE,
                        includeRefundsAsIncome = includeRefundsAsIncome,
                    )
                val workbook =
                    GoogleSheetsSnapshotBuilder.build(
                        expenses = expenses,
                        incomes = incomes,
                        categories = categories,
                        creditCards = cards,
                        subscriptions = subscriptions,
                        installments = installments,
                        monthlySummaries = summaries,
                        forecast = forecast,
                        currentMonth = currentMonth,
                        generatedAtLabel = generatedAtLabel,
                        languageCode = languageCode,
                        openFinanceAccounts = openFinanceSnapshot?.accounts.orEmpty(),
                        cycleConfig = cycleConfig,
                        openCardBills = openCardBills,
                    )

                val existingId =
                    mutableState.value.spreadsheetId
                        ?: settingsRepository.getString(KEY_SPREADSHEET_ID)?.takeIf(String::isNotBlank)
                val synced =
                    sheetsClient.syncWorkbook(
                        accessToken = token,
                        existingSpreadsheetId = existingId,
                        workbook = workbook,
                    )
                val syncedAt = now().toString()
                settingsRepository.setString(KEY_SPREADSHEET_ID, synced.spreadsheetId)
                settingsRepository.setString(KEY_SPREADSHEET_URL, synced.spreadsheetUrl)
                settingsRepository.setString(KEY_LAST_SYNCED_AT, syncedAt)

                mutableState.update {
                    it.copy(
                        isSyncing = false,
                        spreadsheetId = synced.spreadsheetId,
                        spreadsheetUrl = synced.spreadsheetUrl,
                        lastSyncedAtIso = syncedAt,
                        lastErrorCode = null,
                        lastError = null,
                    )
                }
                true
            } catch (error: GoogleSheetsApiException) {
                AppLogger.e(TAG, "Google Sheets sync failed (${error.code})", error)
                mutableState.update {
                    it.copy(isSyncing = false, lastErrorCode = error.code, lastError = error.message)
                }
                false
            } catch (error: Throwable) {
                AppLogger.e(TAG, "Google Sheets sync unexpected failure", error)
                mutableState.update {
                    it.copy(
                        isSyncing = false,
                        lastErrorCode = GoogleSheetsErrorCode.NETWORK,
                        lastError = error.message,
                    )
                }
                false
            }
        }

    private suspend fun recurringIncomeForCycle(
        yearMonth: YearMonth,
        cycleConfig: FinancialCycleConfig,
    ): Long {
        val (start, end) = FinancialCycle.bounds(yearMonth, cycleConfig)
        return if (cycleConfig.isCustomCycle) {
            incomeRepository.recurringTotalByDateRange(start, end)
        } else {
            incomeRepository.recurringMonthlyTotal(yearMonth)
        }
    }

    private companion object {
        const val TAG = "GoogleSheetsSync"
        const val KEY_SPREADSHEET_ID = "sheets.spreadsheet_id"
        const val KEY_SPREADSHEET_URL = "sheets.spreadsheet_url"
        const val KEY_LAST_SYNCED_AT = "sheets.last_synced_at"
        const val KEY_AUTO_SYNC = "sheets.auto_sync"
    }
}
