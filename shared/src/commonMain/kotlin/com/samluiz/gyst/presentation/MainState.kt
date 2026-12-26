package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncState
import com.samluiz.gyst.domain.service.AdvisorState
import com.samluiz.gyst.domain.service.AppUpdateState
import com.samluiz.gyst.domain.service.GoogleSheetsSyncState
import com.samluiz.gyst.domain.service.GoogleSyncState
import com.samluiz.gyst.domain.service.NotificationPreferences
import com.samluiz.gyst.domain.usecase.CategoryDrift
import com.samluiz.gyst.domain.usecase.CategoryInstallmentSplit
import com.samluiz.gyst.domain.usecase.CycleCashFlowSnapshot
import com.samluiz.gyst.domain.usecase.CycleSpendBreakdown
import com.samluiz.gyst.domain.usecase.DailyBurnSample
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import com.samluiz.gyst.domain.usecase.DetectedRecurringBill
import com.samluiz.gyst.domain.usecase.GoalProgressSummary
import com.samluiz.gyst.domain.usecase.NextCycleCardBillsPreview
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import com.samluiz.gyst.domain.usecase.ReconciledPlannedIncome

data class BulkRecategorizePrompt(
    val merchantDisplay: String,
    val normalizedMerchant: String,
    val newCategoryId: String,
    val matchingCount: Int,
)

internal fun normalizeThemeMode(mode: String?): String =
    when (mode?.lowercase()) {
        "obsidian_brass", "dark", "system" -> "obsidian_brass"
        "paper_editorial", "light" -> "paper_editorial"
        "midnight_slate" -> "midnight_slate"
        "matcha_sage" -> "matcha_sage"
        "nordic_espresso" -> "nordic_espresso"
        "oled_pitch", "amoled" -> "oled_pitch"
        else -> "obsidian_brass"
    }

data class MainState(
    val currentMonth: YearMonth = YearMonth(2026, 1),
    val cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    val summary: MonthlySummary? = null,
    val forecast: List<ForecastMonth> = emptyList(),
    val categories: List<Category> = emptyList(),
    val allocations: List<BudgetAllocation> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val incomes: List<IncomeEntry> = emptyList(),
    val creditCards: List<CreditCard> = emptyList(),
    val upcomingDues: List<PaymentScheduleItem> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val installments: List<InstallmentPlan> = emptyList(),
    val plannedExpenses: List<PlannedExpense> = emptyList(),
    val plannedIncomes: List<PlannedIncome> = emptyList(),
    val selectedMonthSchedules: List<PaymentScheduleItem> = emptyList(),
    val savingsReserves: List<SavingsReserve> = emptyList(),
    val savingsGoals: List<SavingsGoal> = emptyList(),
    val goalProgress: List<GoalProgressSummary> = emptyList(),
    val totalSavedCents: Long = 0L,
    val totalGoalAllocationPercentBps: Int = 0,
    val totalGoalAllocationCents: Long = 0L,
    val variableSpendBaselineCents: Long = 0L,
    val variableBudgetTargetCents: Long? = null,
    val monthHistory: List<YearMonth> = emptyList(),
    val comparison: MonthComparison? = null,
    val categoryDrifts: Map<String, CategoryDrift> = emptyMap(),
    val dailyBurnSeries: List<DailyBurnSample> = emptyList(),
    val detectedInstallments: List<DetectedOpenFinanceInstallment> = emptyList(),
    val detectedRecurringBills: List<DetectedRecurringBill> = emptyList(),
    val predictedUpcomingBills: List<DetectedRecurringBill> = emptyList(),
    val openCardBills: List<OpenCardBillSummary> = emptyList(),
    val nextCycleCardBillsPreview: NextCycleCardBillsPreview? = null,
    val entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    val recentHistorySummaries: List<MonthlySummary> = emptyList(),
    val bulkRecategorizePrompt: BulkRecategorizePrompt? = null,
    val expensesPage: Long = 0,
    val hasMoreExpenses: Boolean = false,
    val isLoadingMoreExpenses: Boolean = false,
    val language: String = "system",
    val themeMode: String = "obsidian_brass",
    val summaryLayout: SummaryLayoutConfig = SummaryLayoutConfig.DEFAULT,
    val ledgerMode: LedgerMode = LedgerMode.MANUAL,
    val includeRefundsAsIncome: Boolean = true,
    val notificationPreferences: NotificationPreferences = NotificationPreferences(),
    val notificationsSupported: Boolean = false,
    val cycleSpendBreakdown: CycleSpendBreakdown = CycleSpendBreakdown(0L, 0L),
    val categoryInstallmentSplits: Map<String, CategoryInstallmentSplit> = emptyMap(),
    val reconciledPlannedIncomes: List<ReconciledPlannedIncome> = emptyList(),
    val cycleCashFlow: CycleCashFlowSnapshot? = null,
    val googleSync: GoogleSyncState =
        GoogleSyncState(
            isAvailable = false,
            isSignedIn = false,
        ),
    val encryptedConfigBackupEnabled: Boolean = false,
    val isEncryptedConfigBackupInProgress: Boolean = false,
    val encryptedConfigBackupStatus: String? = null,
    val encryptedConfigBackupError: String? = null,
    val googleSheets: GoogleSheetsSyncState = GoogleSheetsSyncState(),
    val openFinance: OpenFinanceSyncState = OpenFinanceSyncState(),
    val appUpdate: AppUpdateState =
        AppUpdateState(
            isAvailable = false,
        ),
    val advisor: AdvisorState = AdvisorState(),
    val blockingMessage: String? = null,
    val infoMessage: String? = null,
    val errorMessage: String? = null,
    val showOnboarding: Boolean = false,
    val isLoading: Boolean = true,
) {
    fun metadataFor(
        kind: OpenFinanceEntityKind,
        entityId: String,
    ): OpenFinanceEntityMetadata? = entityMetadata["${kind.name}:$entityId"]
}
