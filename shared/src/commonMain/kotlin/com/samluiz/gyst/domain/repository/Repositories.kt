package com.samluiz.gyst.domain.repository

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.usecase.monthBounds
import kotlinx.datetime.LocalDate

interface CategoryRepository {
    suspend fun list(): List<Category>

    suspend fun upsert(category: Category)

    suspend fun delete(id: String)

    suspend fun usageCount(id: String): Long
}

interface BudgetRepository {
    suspend fun createOrUpdateMonth(
        yearMonth: YearMonth,
        incomeCents: Long,
    ): BudgetMonth

    suspend fun findByYearMonth(yearMonth: YearMonth): BudgetMonth?

    suspend fun setAllocations(
        budgetMonthId: String,
        allocations: List<BudgetAllocation>,
    )

    suspend fun allocationsByBudgetMonth(budgetMonthId: String): List<BudgetAllocation>

    suspend fun listMonths(): List<YearMonth>
}

interface ExpenseRepository {
    suspend fun upsert(expense: Expense)

    suspend fun delete(id: String)

    suspend fun getById(id: String): Expense?

    suspend fun listAll(): List<Expense> = emptyList()

    suspend fun byMonth(yearMonth: YearMonth): List<Expense>

    suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<Expense> = byMonth(YearMonth.fromDate(from))

    suspend fun byMonthPaged(
        yearMonth: YearMonth,
        limit: Long,
        offset: Long,
    ): List<Expense>

    suspend fun byDateRangePaged(
        from: LocalDate,
        to: LocalDate,
        limit: Long,
        offset: Long,
    ): List<Expense> = byMonthPaged(YearMonth.fromDate(from), limit, offset)

    suspend fun search(
        yearMonth: YearMonth,
        categoryId: String?,
        query: String?,
    ): List<Expense>

    suspend fun deleteFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
    )

    suspend fun deleteRecurringFromOccurrence(
        expenseId: String,
        occurrenceDate: LocalDate,
        seriesId: String,
        lastActiveMonth: YearMonth,
    )

    suspend fun updateFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
        newTemplate: Expense,
    )

    suspend fun monthlySpentByCategory(yearMonth: YearMonth): Map<String, Long>

    suspend fun spentByCategoryInDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Map<String, Long> = monthlySpentByCategory(YearMonth.fromDate(from))

    suspend fun monthlyTotal(yearMonth: YearMonth): Long

    suspend fun totalByDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Long = monthlyTotal(YearMonth.fromDate(from))

    suspend fun countByNormalizedMerchant(
        normalizedMerchant: String,
        excludingExpenseId: String? = null,
    ): Int = 0

    suspend fun updateCategoryForNormalizedMerchant(
        normalizedMerchant: String,
        categoryId: String,
    ): Int = 0
}

interface RecurringExpenseRepository {
    suspend fun upsert(series: RecurringExpenseSeries)

    suspend fun findById(id: String): RecurringExpenseSeries?

    suspend fun activeForMonth(yearMonth: YearMonth): List<RecurringExpenseSeries>

    suspend fun endBefore(
        id: String,
        lastActiveMonth: YearMonth,
    )
}

interface SubscriptionRepository {
    suspend fun upsert(subscription: Subscription)

    suspend fun deactivate(id: String)

    suspend fun list(): List<Subscription>

    suspend fun listActive(): List<Subscription>
}

interface InstallmentRepository {
    suspend fun upsert(plan: InstallmentPlan)

    suspend fun deactivate(id: String)

    suspend fun list(): List<InstallmentPlan>

    suspend fun listActive(): List<InstallmentPlan>
}

interface PlannedExpenseRepository {
    suspend fun upsert(item: PlannedExpense)

    suspend fun delete(id: String)

    suspend fun findById(id: String): PlannedExpense?

    suspend fun list(): List<PlannedExpense>

    suspend fun listActive(): List<PlannedExpense>
}

interface PlannedIncomeRepository {
    suspend fun upsert(item: PlannedIncome)

    suspend fun delete(id: String)

    suspend fun findById(id: String): PlannedIncome?

    suspend fun list(): List<PlannedIncome>

    suspend fun listActive(): List<PlannedIncome>
}

interface ScheduleRepository {
    suspend fun upsert(item: PaymentScheduleItem)

    suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<PaymentScheduleItem>

    suspend fun findByRefAndDate(
        refId: String,
        dueDate: LocalDate,
    ): PaymentScheduleItem?

    suspend fun findById(id: String): PaymentScheduleItem?

    suspend fun deleteByRefAndKindFromDate(
        refId: String,
        kind: ScheduleKind,
        fromDateInclusive: LocalDate,
    )

    suspend fun deleteOrphanDue() {}

    suspend fun markStatus(
        id: String,
        status: ScheduleStatus,
        paidAtIso: String?,
    )

    suspend fun commitmentsForMonth(yearMonth: YearMonth): Long

    suspend fun commitmentsForDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Long = commitmentsForMonth(YearMonth.fromDate(from))
}

/**
 * Resolves all schedule items belonging to a financial cycle:
 * - [ScheduleKind.SUBSCRIPTION] and [ScheduleKind.INSTALLMENT] generate 1 logical entry per
 *   calendar [YearMonth], so they are queried on [monthBounds] to avoid 0x/2x sawtooth jumps
 *   when payday cycle boundaries shift across days 26..30.
 * - [ScheduleKind.PLANNED] items have a concrete user-chosen [PaymentScheduleItem.dueDate] and
 *   follow the exact [FinancialCycle.bounds] of the cycle (matching effective expenses/incomes).
 */
suspend fun ScheduleRepository.listForCycle(
    yearMonth: YearMonth,
    cycleConfig: FinancialCycleConfig,
): List<PaymentScheduleItem> {
    val (monthStart, monthEnd) = monthBounds(yearMonth)
    if (!cycleConfig.isCustomCycle) {
        return byDateRange(monthStart, monthEnd)
    }
    val (cycleStart, cycleEnd) = FinancialCycle.bounds(yearMonth, cycleConfig)
    val recurringItems = byDateRange(monthStart, monthEnd).filter { it.kind != ScheduleKind.PLANNED }
    val plannedItems = byDateRange(cycleStart, cycleEnd).filter { it.kind == ScheduleKind.PLANNED }
    return (recurringItems + plannedItems)
        .distinctBy { it.id }
        .sortedBy { it.dueDate }
}

suspend fun ScheduleRepository.dueItemsForCycle(
    yearMonth: YearMonth,
    cycleConfig: FinancialCycleConfig,
): List<PaymentScheduleItem> = listForCycle(yearMonth, cycleConfig).filter { it.status == ScheduleStatus.DUE }

interface SettingsRepository {
    suspend fun getString(key: String): String?

    suspend fun setString(
        key: String,
        value: String,
    )
}

interface CommitmentPaymentRepository {
    suspend fun markSchedulePaidAndCreateExpense(
        scheduleItemId: String,
        categoryId: String,
        paymentMethod: PaymentMethod,
        note: String? = null,
    )
}

interface LocalDataMaintenanceRepository {
    suspend fun resetLocalData()
}

interface IncomeRepository {
    suspend fun upsert(entry: IncomeEntry)

    suspend fun delete(id: String)

    suspend fun getById(id: String): IncomeEntry?

    suspend fun listAll(): List<IncomeEntry> = emptyList()

    suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry>

    suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<IncomeEntry> = byMonth(YearMonth.fromDate(from))

    suspend fun monthlyTotal(yearMonth: YearMonth): Long

    suspend fun totalByDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Long = monthlyTotal(YearMonth.fromDate(from))

    /** Sums non-refund inflows (`kind != REFUND`) for the month (used for recurring baselines & forecasts). */
    suspend fun recurringMonthlyTotal(yearMonth: YearMonth): Long =
        byMonth(yearMonth).filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }

    /** Sums non-refund inflows (`kind != REFUND`) in `from..to` (used for recurring baselines, forecasts, and goal % allocation). */
    suspend fun recurringTotalByDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Long = byDateRange(from, to).filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }

    /**
     * Returns all inflows belonging to [yearMonth] under [cycleConfig], respecting explicit
     * [IncomeEntry.cycleYearMonth] overrides (e.g., an early payday received before cycle rollover).
     */
    suspend fun byCycle(
        yearMonth: YearMonth,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): List<IncomeEntry> {
        val all = listAll()
        if (all.isNotEmpty()) {
            return all
                .filter { it.effectiveCycleMonth(cycleConfig) == yearMonth }
                .sortedWith(compareByDescending<IncomeEntry> { it.receivedAt }.thenByDescending { it.createdAt })
        }
        val (from, to) = FinancialCycle.bounds(yearMonth, cycleConfig)
        return byDateRange(from, to).filter { it.cycleYearMonth == null || it.cycleYearMonth == yearMonth }
    }

    suspend fun totalByCycle(
        yearMonth: YearMonth,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): Long {
        val entries = byCycle(yearMonth, cycleConfig)
        if (entries.isNotEmpty()) return entries.sumOf { it.amountCents }
        val (from, to) = FinancialCycle.bounds(yearMonth, cycleConfig)
        return if (cycleConfig.isCustomCycle) totalByDateRange(from, to) else monthlyTotal(yearMonth)
    }

    suspend fun recurringTotalByCycle(
        yearMonth: YearMonth,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): Long {
        val entries = byCycle(yearMonth, cycleConfig)
        if (entries.isNotEmpty()) return entries.filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }
        val (from, to) = FinancialCycle.bounds(yearMonth, cycleConfig)
        return if (cycleConfig.isCustomCycle) recurringTotalByDateRange(from, to) else recurringMonthlyTotal(yearMonth)
    }
}

interface CreditCardRepository {
    suspend fun upsert(card: CreditCard)

    suspend fun deactivate(id: String)

    suspend fun list(): List<CreditCard>

    suspend fun listActive(): List<CreditCard>
}

interface SavingsRepository {
    suspend fun listReserves(): List<SavingsReserve>

    suspend fun upsertReserve(reserve: SavingsReserve)

    suspend fun deleteReserve(id: String)

    suspend fun findReserveByExternalId(externalId: String): SavingsReserve?

    suspend fun listGoals(): List<SavingsGoal>

    suspend fun upsertGoal(goal: SavingsGoal)

    suspend fun deleteGoal(id: String)
}

interface MerchantRuleRepository {
    suspend fun list(): List<MerchantRule>

    suspend fun listActive(): List<MerchantRule>

    suspend fun upsert(rule: MerchantRule)

    suspend fun delete(id: String)
}

interface NetWorthSnapshotRepository {
    suspend fun list(): List<NetWorthSnapshot>

    suspend fun getByYearMonth(yearMonth: YearMonth): NetWorthSnapshot?

    suspend fun upsert(snapshot: NetWorthSnapshot)

    suspend fun delete(yearMonth: YearMonth)
}
