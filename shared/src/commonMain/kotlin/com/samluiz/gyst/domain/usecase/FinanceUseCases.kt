package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.repository.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class CreateBudgetMonthUseCase(private val budgetRepository: BudgetRepository) {
    suspend operator fun invoke(
        yearMonth: YearMonth,
        incomeCents: Long,
    ): BudgetMonth {
        requireNonNegative(incomeCents)
        return budgetRepository.createOrUpdateMonth(yearMonth, incomeCents)
    }
}

class SetBudgetAllocationsUseCase(private val budgetRepository: BudgetRepository) {
    suspend operator fun invoke(
        budgetMonthId: String,
        allocations: List<BudgetAllocation>,
    ) {
        allocations.forEach { requireNonNegative(it.plannedCents) }
        budgetRepository.setAllocations(budgetMonthId, allocations)
    }
}

class AddOrUpdateExpenseUseCase(private val expenseRepository: ExpenseRepository) {
    suspend operator fun invoke(expense: Expense) {
        requireNonNegative(expense.amountCents)
        expenseRepository.upsert(expense)
    }
}

class DeleteExpenseUseCase(private val expenseRepository: ExpenseRepository) {
    suspend operator fun invoke(expenseId: String) {
        expenseRepository.delete(expenseId)
    }
}

class ComputeMonthlySummaryUseCase(
    private val budgetRepository: BudgetRepository,
    private val expenseRepository: ExpenseRepository,
    private val scheduleRepository: ScheduleRepository,
    private val incomeRepository: IncomeRepository? = null,
    private val now: () -> Instant = { Clock.System.now() },
    private val plannedIncomeRepository: PlannedIncomeRepository? = null,
) {
    suspend operator fun invoke(
        yearMonth: YearMonth,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        goalAllocationPercentBps: Int = 0,
        fallbackIncomeCents: Long = 0L,
        includeRefundsAsIncome: Boolean = true,
    ): MonthlySummary {
        val budget = budgetRepository.findByYearMonth(yearMonth)
        val plannedIncomesForMonth =
            plannedIncomeRepository
                ?.listActive()
                .orEmpty()
                .filter { it.appliesToMonth(yearMonth) }
                .sumOf { it.amountCents }
        val plannedIncomeCents =
            if (plannedIncomesForMonth > 0L) {
                plannedIncomesForMonth
            } else {
                budget?.totalIncomeCents ?: 0L
            }
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(yearMonth, cycleConfig)
        val loggedIncomeCents =
            if (cycleConfig.isCustomCycle) {
                incomeRepository?.totalByDateRange(cycleStart, cycleEnd) ?: 0L
            } else {
                incomeRepository?.monthlyTotal(yearMonth) ?: 0L
            }
        val loggedRecurringIncomeCents =
            if (cycleConfig.isCustomCycle) {
                incomeRepository?.recurringTotalByDateRange(cycleStart, cycleEnd) ?: 0L
            } else {
                incomeRepository?.recurringMonthlyTotal(yearMonth) ?: 0L
            }
        val activeLoggedIncomeCents =
            if (includeRefundsAsIncome) loggedIncomeCents else loggedRecurringIncomeCents
        val today = now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val todayCycleMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
        val cycleLifecycle =
            when {
                yearMonth < todayCycleMonth -> CycleLifecycle.CLOSED
                yearMonth > todayCycleMonth -> CycleLifecycle.FUTURE
                else -> CycleLifecycle.ACTIVE
            }
        val explicitPlannedIncome = plannedIncomeCents.takeIf { it > 0L }
        val baselinePlannedIncome = explicitPlannedIncome ?: fallbackIncomeCents
        val effectiveIncomeCents =
            when {
                yearMonth > todayCycleMonth && baselinePlannedIncome > 0L ->
                    maxOf(loggedRecurringIncomeCents, baselinePlannedIncome)
                yearMonth == todayCycleMonth && baselinePlannedIncome > 0L ->
                    maxOf(activeLoggedIncomeCents, baselinePlannedIncome)
                activeLoggedIncomeCents > 0L -> activeLoggedIncomeCents
                else -> baselinePlannedIncome
            }
        val recurringIncomeBaseCents =
            when {
                yearMonth >= todayCycleMonth && baselinePlannedIncome > 0L ->
                    maxOf(loggedRecurringIncomeCents, baselinePlannedIncome)
                loggedRecurringIncomeCents > 0L -> loggedRecurringIncomeCents
                else -> baselinePlannedIncome
            }
        val allocations = budget?.let { budgetRepository.allocationsByBudgetMonth(it.id) }.orEmpty()
        val spentMap =
            if (cycleConfig.isCustomCycle) {
                expenseRepository.spentByCategoryInDateRange(cycleStart, cycleEnd)
            } else {
                expenseRepository.monthlySpentByCategory(yearMonth)
            }
        // Each active subscription/installment generates exactly one schedule entry per logical YearMonth.
        // Querying by calendar monthBounds(yearMonth) guarantees every commitment is counted 1x per cycle
        // instead of 0x or 2x when payday cycle bounds shift across days 26..30.
        val (monthStart, monthEnd) = monthBounds(yearMonth)
        val monthScheduleItems =
            scheduleRepository
                .byDateRange(monthStart, monthEnd)
                .filter { it.status == ScheduleStatus.DUE }

        val plannedTotal = allocations.sumOf { it.plannedCents }
        val spentTotal =
            if (cycleConfig.isCustomCycle) {
                expenseRepository.totalByDateRange(cycleStart, cycleEnd)
            } else {
                expenseRepository.monthlyTotal(yearMonth)
            }
        val commitments = scheduleRepository.commitmentsForMonth(yearMonth)
        val goalAllocationCents =
            if (yearMonth >= todayCycleMonth && goalAllocationPercentBps > 0 && recurringIncomeBaseCents > 0L) {
                (recurringIncomeBaseCents * goalAllocationPercentBps.coerceIn(0, 10_000).toLong()) / 10_000L
            } else {
                0L
            }
        val commitmentsByCategory = mutableMapOf<String, Long>()
        monthScheduleItems.forEach { item ->
            commitmentsByCategory[item.categoryId] =
                (commitmentsByCategory[item.categoryId] ?: 0L) + item.amountCents
        }

        val plannedByCategory = allocations.associate { it.categoryId to it.plannedCents }
        val categoryIds =
            buildSet {
                addAll(plannedByCategory.keys)
                addAll(spentMap.keys)
                addAll(commitmentsByCategory.keys)
            }
        val categories =
            categoryIds.map { categoryId ->
                val planned = plannedByCategory[categoryId] ?: 0L
                val spent = (spentMap[categoryId] ?: 0L) + (commitmentsByCategory[categoryId] ?: 0L)
                val remaining = planned - spent
                val percent = if (planned == 0L) 0.0 else (spent.toDouble() / planned.toDouble())
                CategorySummary(categoryId, planned, spent, remaining, percent)
            }

        return MonthlySummary(
            yearMonth = yearMonth,
            totalIncomeCents = effectiveIncomeCents,
            plannedTotalCents = plannedTotal,
            spentTotalCents = spentTotal,
            remainingTotalCents = effectiveIncomeCents - spentTotal - commitments - goalAllocationCents,
            commitmentsCents = commitments,
            perCategory = categories,
            loggedIncomeCents = if (yearMonth > todayCycleMonth) loggedRecurringIncomeCents else activeLoggedIncomeCents,
            plannedIncomeCents = baselinePlannedIncome,
            goalAllocationCents = goalAllocationCents,
            cycleStartDate = cycleStart,
            cycleEndDate = cycleEnd,
            cycleLifecycle = cycleLifecycle,
            explicitPlannedIncomeCents = explicitPlannedIncome,
            receivedIncomeExcludingRefundsCents = loggedRecurringIncomeCents,
        )
    }
}

class ComputeCashFlowForecastUseCase(
    private val budgetRepository: BudgetRepository,
    private val scheduleRepository: ScheduleRepository,
    private val recurringExpenseRepository: RecurringExpenseRepository,
    private val expenseRepository: ExpenseRepository? = null,
    private val incomeRepository: IncomeRepository? = null,
    private val plannedIncomeRepository: PlannedIncomeRepository? = null,
) {
    suspend operator fun invoke(
        fromDate: LocalDate,
        monthsAhead: Int,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        variableBaselineCents: Long = 0L,
        goalAllocationPercentBps: Int = 0,
        fallbackIncomeCents: Long = 0L,
        includeRecurringExpenses: Boolean = true,
        includeRefundsAsIncome: Boolean = true,
    ): List<ForecastMonth> {
        val start = FinancialCycle.cycleMonthForDate(fromDate, cycleConfig)
        val startBudget = budgetRepository.findByYearMonth(start)
        val activePlannedIncomes = plannedIncomeRepository?.listActive().orEmpty()
        val startPlannedFixedIncome =
            activePlannedIncomes.filter { it.recurringMonthly && it.appliesToMonth(start) }.sumOf { it.amountCents }
        val (startFrom, startTo) = FinancialCycle.bounds(start, cycleConfig)
        val startLoggedTotalIncome =
            if (cycleConfig.isCustomCycle) {
                incomeRepository?.totalByDateRange(startFrom, startTo) ?: 0L
            } else {
                incomeRepository?.monthlyTotal(start) ?: 0L
            }
        // Exclude one-off REFUND entries from carried-forward recurring income so refunds in the
        // current cycle never inflate projected income for the next 11 future months.
        val startLoggedRecurringIncome =
            if (cycleConfig.isCustomCycle) {
                incomeRepository?.recurringTotalByDateRange(startFrom, startTo) ?: 0L
            } else {
                incomeRepository?.recurringMonthlyTotal(start) ?: 0L
            }
        var carryIncome =
            if (startPlannedFixedIncome > 0L) {
                startPlannedFixedIncome
            } else {
                maxOf(startLoggedRecurringIncome, startBudget?.totalIncomeCents ?: 0L, fallbackIncomeCents)
            }
        var carryPlanned =
            startBudget
                ?.let { budgetRepository.allocationsByBudgetMonth(it.id).sumOf { alloc -> alloc.plannedCents } }
                ?: 0L
        val safeVariableBaseline = variableBaselineCents.coerceAtLeast(0L)
        val safeGoalBps = goalAllocationPercentBps.coerceIn(0, 10_000).toLong()
        return (0 until monthsAhead).map { offset ->
            val ym = start.plusMonths(offset)
            val (ymFrom, ymTo) = FinancialCycle.bounds(ym, cycleConfig)
            val budget = if (offset == 0) startBudget else budgetRepository.findByYearMonth(ym)
            val allocations = budget?.let { budgetRepository.allocationsByBudgetMonth(it.id) }.orEmpty()
            val planned =
                when {
                    budget == null || allocations.isEmpty() -> carryPlanned
                    else -> allocations.sumOf { it.plannedCents }
                }
            // Each subscription/installment has 1 schedule entry per logical YearMonth; querying by
            // commitmentsForMonth(ym) avoids 0x/2x sawtooth jumps on end-of-month payday cycles.
            val commitments = scheduleRepository.commitmentsForMonth(ym)
            val recurring =
                if (includeRecurringExpenses) {
                    recurringExpenseRepository.activeForMonth(ym).sumOf { it.amountCents }
                } else {
                    0L
                }
            val loggedRecurringIncome =
                when {
                    offset == 0 -> startLoggedRecurringIncome
                    cycleConfig.isCustomCycle -> incomeRepository?.recurringTotalByDateRange(ymFrom, ymTo) ?: 0L
                    else -> incomeRepository?.recurringMonthlyTotal(ym) ?: 0L
                }
            val budgetIncome = budget?.totalIncomeCents ?: 0L
            val plannedIncomesTotal =
                activePlannedIncomes.filter { it.appliesToMonth(ym) }.sumOf { it.amountCents }
            val plannedFixedIncome =
                activePlannedIncomes.filter { it.recurringMonthly && it.appliesToMonth(ym) }.sumOf { it.amountCents }
            val recurringIncomeForMonth =
                when {
                    plannedIncomesTotal > 0L -> maxOf(loggedRecurringIncome, plannedIncomesTotal)
                    budgetIncome > 0L -> maxOf(loggedRecurringIncome, budgetIncome)
                    carryIncome > 0L -> maxOf(loggedRecurringIncome, carryIncome)
                    loggedRecurringIncome > 0L -> loggedRecurringIncome
                    else -> 0L
                }
            if (plannedFixedIncome > 0L) {
                carryIncome = plannedFixedIncome
            } else if (plannedIncomesTotal == 0L && (budgetIncome > 0L || loggedRecurringIncome > carryIncome)) {
                carryIncome = recurringIncomeForMonth
            }
            if (allocations.isNotEmpty() && (budgetIncome > 0L || loggedRecurringIncome > carryIncome)) {
                carryPlanned = allocations.sumOf { it.plannedCents }
            }
            val currentMonthLoggedIncome =
                if (includeRefundsAsIncome) startLoggedTotalIncome else startLoggedRecurringIncome
            val income =
                if (offset == 0) {
                    maxOf(currentMonthLoggedIncome, recurringIncomeForMonth)
                } else {
                    recurringIncomeForMonth
                }
            // Include already-logged expenses for every month in the horizon (not only offset == 0):
            // under bill-due credit card accounting, next month's open bills already hold posted
            // charges whose matching schedule items were reconciled to PAID, so omitting future
            // actualSpent would understate next month's spend relative to MonthlySummary.
            val actualSpent =
                if (cycleConfig.isCustomCycle) {
                    expenseRepository?.totalByDateRange(ymFrom, ymTo) ?: 0L
                } else {
                    expenseRepository?.monthlyTotal(ym) ?: 0L
                }
            val goalAllocation =
                if (safeGoalBps > 0L && recurringIncomeForMonth > 0L) {
                    (recurringIncomeForMonth * safeGoalBps) / 10_000L
                } else {
                    0L
                }
            val fixedSpend =
                if (actualSpent > 0L) {
                    maxOf(actualSpent, recurring) + commitments + goalAllocation
                } else {
                    commitments + recurring + goalAllocation
                }
            val realisticSpend =
                maxOf(actualSpent, recurring + safeVariableBaseline) + commitments + goalAllocation
            ForecastMonth(
                yearMonth = ym,
                incomeCents = income,
                plannedCents = planned,
                commitmentsCents = commitments,
                recurringCents = recurring,
                expectedSpendCents = fixedSpend,
                expectedFreeBalanceCents = income - fixedSpend,
                variableBaselineCents = safeVariableBaseline,
                goalAllocationCents = goalAllocation,
                realisticSpendCents = realisticSpend,
                realisticFreeBalanceCents = income - realisticSpend,
            )
        }
    }
}

class UpsertSubscriptionUseCase(
    private val subscriptionRepository: SubscriptionRepository,
    private val scheduleRepository: ScheduleRepository,
) {
    suspend operator fun invoke(
        subscription: Subscription,
        monthsAhead: Int = 6,
        scheduleStartYearMonth: YearMonth,
        persistSubscription: Boolean = true,
    ) {
        requireNonNegative(subscription.amountCents)
        if (persistSubscription) {
            subscriptionRepository.upsert(subscription)
        }

        if (!subscription.active) return
        subscription.endYearMonth?.let { endYm ->
            val firstAfterEnd = endYm.plusMonths(1)
            scheduleRepository.deleteByRefAndKindFromDate(
                refId = subscription.id,
                kind = ScheduleKind.SUBSCRIPTION,
                fromDateInclusive = LocalDate(firstAfterEnd.year, firstAfterEnd.month, 1),
            )
        }
        val nowYm =
            if (scheduleStartYearMonth < subscription.startYearMonth) {
                subscription.startYearMonth
            } else {
                scheduleStartYearMonth
            }
        repeat(monthsAhead) { offset ->
            val ym = nowYm.plusMonths(offset)
            val endYm = subscription.endYearMonth
            if (endYm != null && ym > endYm) return@repeat
            val due = dueDateForMonth(ym, subscription.billingDay)
            val existing = scheduleRepository.findByRefAndDate(subscription.id, due)
            if (existing == null) {
                scheduleRepository.upsert(
                    PaymentScheduleItem(
                        id = id("sch-sub"),
                        kind = ScheduleKind.SUBSCRIPTION,
                        refId = subscription.id,
                        categoryId = subscription.categoryId,
                        dueDate = due,
                        amountCents = subscription.amountCents,
                        status = ScheduleStatus.DUE,
                    ),
                )
            }
        }
    }
}

class CreateInstallmentPlanUseCase(
    private val installmentRepository: InstallmentRepository,
    private val scheduleRepository: ScheduleRepository,
) {
    suspend operator fun invoke(
        plan: InstallmentPlan,
        dueDayOfMonth: Int = 1,
    ) {
        requireNonNegative(plan.totalAmountCents)
        require(plan.totalInstallments > 0)

        installmentRepository.upsert(plan)

        repeat(plan.totalInstallments) { index ->
            val month = plan.startYearMonth.plusMonths(index)
            val safeDay = dueDayOfMonth.coerceIn(1, monthBounds(month).second.day)
            val due = LocalDate(month.year, month.month, safeDay)
            val existing = scheduleRepository.findByRefAndDate(plan.id, due)
            if (existing == null) {
                scheduleRepository.upsert(
                    PaymentScheduleItem(
                        id = id("sch-ins"),
                        kind = ScheduleKind.INSTALLMENT,
                        refId = plan.id,
                        categoryId = plan.categoryId,
                        dueDate = due,
                        amountCents = installmentAmountAt(plan.totalAmountCents, plan.totalInstallments, index),
                        status = ScheduleStatus.DUE,
                    ),
                )
            }
        }
    }
}

fun installmentAmountAt(
    totalAmountCents: Long,
    totalInstallments: Int,
    index: Int,
): Long {
    require(totalAmountCents >= 0L)
    require(totalInstallments > 0)
    require(index in 0 until totalInstallments)
    val base = totalAmountCents / totalInstallments
    val remainder = totalAmountCents % totalInstallments
    return base + if (index.toLong() < remainder) 1L else 0L
}

class MarkSchedulePaidUseCase(
    private val commitmentPaymentRepository: CommitmentPaymentRepository,
) {
    suspend operator fun invoke(
        scheduleItemId: String,
        categoryId: String,
        paymentMethod: PaymentMethod = PaymentMethod.TRANSFER,
        note: String? = null,
    ) {
        commitmentPaymentRepository.markSchedulePaidAndCreateExpense(
            scheduleItemId = scheduleItemId,
            categoryId = categoryId,
            paymentMethod = paymentMethod,
            note = note,
        )
    }
}

class HandleMonthRolloverUseCase(
    private val budgetRepository: BudgetRepository,
    private val expenseRepository: ExpenseRepository,
    private val recurringExpenseRepository: RecurringExpenseRepository,
) {
    suspend operator fun invoke(
        targetMonth: YearMonth,
        materializeRecurringExpenses: Boolean = true,
    ) {
        val previousMonth = targetMonth.plusMonths(-1)
        val previousBudget = budgetRepository.findByYearMonth(previousMonth)
        val targetBudget =
            budgetRepository.findByYearMonth(targetMonth)
                ?: budgetRepository.createOrUpdateMonth(targetMonth, previousBudget?.totalIncomeCents ?: 0L)

        if (previousBudget != null) {
            val targetAllocations = budgetRepository.allocationsByBudgetMonth(targetBudget.id)
            if (targetAllocations.isEmpty()) {
                val copied =
                    budgetRepository.allocationsByBudgetMonth(previousBudget.id).map { alloc ->
                        alloc.copy(id = id("alloc"), budgetMonthId = targetBudget.id)
                    }
                if (copied.isNotEmpty()) {
                    budgetRepository.setAllocations(targetBudget.id, copied)
                }
            }
        }

        if (!materializeRecurringExpenses) return

        val existingSeriesIds = expenseRepository.byMonth(targetMonth).mapNotNullTo(mutableSetOf()) { it.recurrenceSeriesId }
        recurringExpenseRepository.activeForMonth(targetMonth).forEach { series ->
            if (series.id !in existingSeriesIds) {
                val newDay = series.dayOfMonth.coerceAtMost(monthBounds(targetMonth).second.day)
                expenseRepository.upsert(
                    Expense(
                        id = id("exp-rec"),
                        occurredAt = LocalDate(targetMonth.year, targetMonth.month, newDay),
                        amountCents = series.amountCents,
                        categoryId = series.categoryId,
                        note = series.note,
                        merchant = series.merchant,
                        paymentMethod = series.paymentMethod,
                        recurrenceType = RecurrenceType.MONTHLY,
                        createdAt = nowInstantUtc(),
                        recurrenceSeriesId = series.id,
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalUuidApi::class)
fun id(prefix: String): String = "$prefix-${Uuid.random()}"
