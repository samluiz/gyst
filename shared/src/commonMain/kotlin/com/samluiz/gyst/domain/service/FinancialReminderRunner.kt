package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import com.samluiz.gyst.domain.repository.PlannedIncomeRepository
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.repository.listForCycle
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

class FinancialReminderRunner(
    private val settingsRepository: SettingsRepository,
    private val expenseRepository: ExpenseRepository,
    private val categoryRepository: CategoryRepository,
    private val creditCardRepository: CreditCardRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val installmentRepository: InstallmentRepository,
    private val scheduleRepository: ScheduleRepository,
    private val plannedExpenseRepository: PlannedExpenseRepository,
    private val plannedIncomeRepository: PlannedIncomeRepository,
    private val savingsRepository: SavingsRepository,
    private val openFinanceRepository: OpenFinanceRepository,
    private val openFinanceSyncService: OpenFinanceSyncService?,
    private val computeMonthlySummaryUseCase: ComputeMonthlySummaryUseCase,
    private val dispatcher: FinancialReminderDispatcher,
    private val nowProvider: () -> Instant = { Clock.System.now() },
) {
    suspend fun evaluateAndDispatch(languageCode: String = "pt"): Int {
        if (!dispatcher.isSupported) return 0
        val prefs = NotificationPreferencesStore.load(settingsRepository)
        if (!prefs.anyReminderEnabled) return 0

        val nowLocal = nowProvider().toLocalDateTime(TimeZone.currentSystemDefault())
        val today = nowLocal.date
        val cycleMode = BudgetCycleMode.fromId(settingsRepository.getString(FinanceSettingKeys.CYCLE_MODE))
        val cycleCustomDay =
            settingsRepository.getString(FinanceSettingKeys.CYCLE_CUSTOM_DAY)?.toIntOrNull()?.coerceIn(1, 28) ?: 1
        val cycleConfig = FinancialCycleConfig(mode = cycleMode, customDay = cycleCustomDay)
        val activeCycleMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(activeCycleMonth, cycleConfig)

        val includeRefunds =
            settingsRepository.getString(FinanceSettingKeys.INCLUDE_REFUNDS_AS_INCOME) != "false"
        val variableCapCents =
            settingsRepository.getString("planning.variable_budget_target_cents")
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        val goals = savingsRepository.listGoals()
        val goalBps = goals.filter { it.active }.sumOf { it.monthlyAllocationPercentBps }.coerceIn(0, 10_000)

        val summary =
            computeMonthlySummaryUseCase(
                yearMonth = activeCycleMonth,
                cycleConfig = cycleConfig,
                goalAllocationPercentBps = goalBps,
                includeRefundsAsIncome = includeRefunds,
            )
        val previousSummary =
            if (today == cycleStart) {
                computeMonthlySummaryUseCase(
                    yearMonth = activeCycleMonth.plusMonths(-1),
                    cycleConfig = cycleConfig,
                    goalAllocationPercentBps = goalBps,
                    includeRefundsAsIncome = includeRefunds,
                )
            } else {
                null
            }

        val cycleExpenses = expenseRepository.byDateRange(cycleStart, cycleEnd)
        val weeklyExpenses = expenseRepository.byDateRange(today.minus(DatePeriod(days = 6)), today)
        val categories = categoryRepository.list()
        val subscriptions = subscriptionRepository.listActive()
        val installments = installmentRepository.listActive()
        val plannedExpenses = plannedExpenseRepository.listActive()
        val plannedIncomes = plannedIncomeRepository.listActive()
        val cards = creditCardRepository.list()
        val metadata =
            openFinanceRepository.listAllEntityMetadata()
                .associateBy { "${it.entityKind.name}:${it.entityId}" }

        val spendBreakdown =
            FinancialAnalytics.computeCycleSpendBreakdown(
                expenses = cycleExpenses,
                subscriptions = subscriptions,
                installments = installments,
                categories = categories,
                entityMetadata = metadata,
            )

        val dueSchedules = scheduleRepository.listForCycle(activeCycleMonth, cycleConfig)
        val ofState = openFinanceSyncService?.state?.value
        val openCardBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = cycleExpenses,
                openFinanceAccounts = ofState?.accounts.orEmpty(),
                today = today,
                creditBills = ofState?.creditBills.orEmpty(),
                selectedMonth = activeCycleMonth,
                cycleConfig = cycleConfig,
                selectedMonthSchedules = dueSchedules,
                installments = installments,
                subscriptions = subscriptions,
                entityMetadata = metadata,
                plannedExpenses = plannedExpenses,
            )

        val prevCycleMonth = activeCycleMonth.plusMonths(-1)
        val endedPlans = installments.filter { it.endYearMonth == prevCycleMonth }
        val freedThisCycleCents = endedPlans.sumOf { it.monthlyAmountCents }

        val alreadySent = NotificationPreferencesStore.readSentKeys(settingsRepository)
        val candidates =
            FinancialReminderEvaluator.evaluate(
                FinancialReminderEvaluationInput(
                    today = today,
                    currentHour = nowLocal.hour,
                    activeCycleMonth = activeCycleMonth,
                    cycleStart = cycleStart,
                    cycleEnd = cycleEnd,
                    cycleConfig = cycleConfig,
                    preferences = prefs,
                    alreadySentKeys = alreadySent,
                    languageCode = languageCode,
                    summary = summary,
                    previousCycleSummary = previousSummary,
                    discretionarySpendCents = spendBreakdown.discretionaryCents,
                    variableBudgetTargetCents = variableCapCents,
                    weeklySpendCents = weeklyExpenses.sumOf { it.amountCents },
                    openCardBills = openCardBills,
                    dueSchedules = dueSchedules,
                    subscriptionsById = subscriptions.associateBy { it.id },
                    plannedExpensesById = plannedExpenses.associateBy { it.id },
                    plannedIncomes = plannedIncomes,
                    freedThisCycleCents = freedThisCycleCents,
                    endedInstallmentsCount = endedPlans.size,
                ),
            )
        if (candidates.isEmpty()) return 0

        val dispatched = dispatcher.dispatch(candidates)
        if (dispatched > 0) {
            NotificationPreferencesStore.recordSentKeys(
                settingsRepository = settingsRepository,
                newKeys = candidates.map { it.dedupKey },
            )
        }
        return dispatched
    }
}
