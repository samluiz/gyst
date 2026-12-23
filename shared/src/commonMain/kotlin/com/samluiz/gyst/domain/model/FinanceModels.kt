package com.samluiz.gyst.domain.model

import kotlinx.datetime.LocalDate
import kotlin.time.Instant

enum class CategoryType { ESSENTIAL, FIXED, VARIABLE, GOAL, RESERVE }

data class Category(
    val id: String,
    val name: String,
    val type: CategoryType,
    val color: String? = null,
    val icon: String? = null,
)

data class BudgetMonth(
    val id: String,
    val yearMonth: YearMonth,
    val totalIncomeCents: Long,
    val createdAt: Instant,
)

data class BudgetAllocation(
    val id: String,
    val budgetMonthId: String,
    val categoryId: String,
    val plannedCents: Long,
)

enum class PaymentMethod { PIX, DEBIT, CREDIT, CASH, TRANSFER }

enum class RecurrenceType { ONE_TIME, MONTHLY }

enum class IncomeKind { INCOME, REFUND, OTHER }

data class CreditCard(
    val id: String,
    val name: String,
    val closingDay: Int,
    val dueDay: Int,
    val active: Boolean = true,
)

fun creditCardInvoiceMonth(
    purchaseDate: LocalDate,
    closingDay: Int,
): YearMonth {
    val purchaseMonth = YearMonth.fromDate(purchaseDate)
    val isLeap =
        (purchaseMonth.year % 4 == 0 && purchaseMonth.year % 100 != 0) ||
            purchaseMonth.year % 400 == 0
    val lastDayOfMonth =
        when (purchaseMonth.month) {
            2 -> if (isLeap) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
    val safeClosingDay = closingDay.coerceIn(1, lastDayOfMonth)
    return if (purchaseDate.day >= safeClosingDay) {
        purchaseMonth.plusMonths(1)
    } else {
        purchaseMonth
    }
}

data class IncomeEntry(
    val id: String,
    val receivedAt: LocalDate,
    val amountCents: Long,
    val description: String,
    val kind: IncomeKind = IncomeKind.INCOME,
    val createdAt: Instant,
    val cycleYearMonth: YearMonth? = null,
)

fun IncomeEntry.effectiveCycleMonth(cycleConfig: FinancialCycleConfig): YearMonth =
    cycleYearMonth ?: FinancialCycle.cycleMonthForDate(receivedAt, cycleConfig)

data class Expense(
    val id: String,
    val occurredAt: LocalDate,
    val amountCents: Long,
    val categoryId: String,
    val note: String? = null,
    val merchant: String? = null,
    val paymentMethod: PaymentMethod,
    val recurrenceType: RecurrenceType = RecurrenceType.ONE_TIME,
    val createdAt: Instant,
    val scheduleItemId: String? = null,
    val recurrenceSeriesId: String? = null,
    val creditCardId: String? = null,
)

fun Expense.displayDescription(): String? =
    note?.trim()?.takeIf(String::isNotEmpty)
        ?: merchant?.trim()?.takeIf(String::isNotEmpty)

data class RecurringExpenseSeries(
    val id: String,
    val startYearMonth: YearMonth,
    val endYearMonth: YearMonth?,
    val dayOfMonth: Int,
    val amountCents: Long,
    val categoryId: String,
    val note: String?,
    val merchant: String?,
    val paymentMethod: PaymentMethod,
    val active: Boolean,
)

enum class SubscriptionBillingMode {
    AUTO,
    ACCOUNT,
    CARD,
    ;

    companion object {
        fun fromRaw(raw: String?): SubscriptionBillingMode = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class Subscription(
    val id: String,
    val name: String,
    val amountCents: Long,
    val billingDay: Int,
    val categoryId: String,
    val active: Boolean,
    val startYearMonth: YearMonth,
    val endYearMonth: YearMonth? = null,
    val matchKeyword: String? = null,
    val billingMode: SubscriptionBillingMode = SubscriptionBillingMode.AUTO,
    val creditCardId: String? = null,
)

data class InstallmentPlan(
    val id: String,
    val name: String,
    val totalInstallments: Int,
    val totalAmountCents: Long,
    val monthlyAmountCents: Long,
    val startYearMonth: YearMonth,
    val endYearMonth: YearMonth,
    val categoryId: String,
    val active: Boolean,
    val creditCardId: String? = null,
)

data class PlannedExpense(
    val id: String,
    val name: String,
    val amountCents: Long,
    val dueDate: LocalDate,
    val categoryId: String,
    val note: String? = null,
    val active: Boolean = true,
    val createdAt: Instant,
    val creditCardId: String? = null,
    val isCardBillPartial: Boolean = false,
)

data class PlannedIncome(
    val id: String,
    val name: String,
    val amountCents: Long,
    val recurringMonthly: Boolean,
    val expectedDay: Int,
    val startYearMonth: YearMonth,
    val endYearMonth: YearMonth? = null,
    val receivedYearMonths: Set<YearMonth> = emptySet(),
    val monthAmountOverrides: Map<YearMonth, Long> = emptyMap(),
    val note: String? = null,
    val active: Boolean = true,
    val createdAt: Instant,
) {
    fun amountForMonth(yearMonth: YearMonth): Long = monthAmountOverrides[yearMonth] ?: amountCents

    fun appliesToMonth(yearMonth: YearMonth): Boolean {
        if (!active || amountForMonth(yearMonth) <= 0L) return false
        return if (recurringMonthly) {
            yearMonth >= startYearMonth && (endYearMonth == null || yearMonth <= endYearMonth)
        } else {
            yearMonth == startYearMonth
        }
    }

    fun isReceivedForMonth(yearMonth: YearMonth): Boolean = yearMonth in receivedYearMonths

    fun expectedDateForMonth(yearMonth: YearMonth): LocalDate {
        val lastDay = BrazilianHolidays.daysInMonth(yearMonth.year, yearMonth.month)
        return LocalDate(yearMonth.year, yearMonth.month, expectedDay.coerceIn(1, lastDay))
    }
}

enum class ScheduleKind { SUBSCRIPTION, INSTALLMENT, PLANNED }

enum class ScheduleStatus { DUE, PAID, SKIPPED }

data class PaymentScheduleItem(
    val id: String,
    val kind: ScheduleKind,
    val refId: String,
    val categoryId: String,
    val dueDate: LocalDate,
    val amountCents: Long,
    val status: ScheduleStatus,
    val paidAt: Instant? = null,
)

data class CategorySummary(
    val categoryId: String,
    val plannedCents: Long,
    val spentCents: Long,
    val remainingCents: Long,
    val percentUsed: Double,
)

enum class CycleLifecycle {
    CLOSED,
    ACTIVE,
    FUTURE,
}

data class MonthlySummary(
    val yearMonth: YearMonth,
    val totalIncomeCents: Long,
    val plannedTotalCents: Long,
    val spentTotalCents: Long,
    val remainingTotalCents: Long,
    val commitmentsCents: Long,
    val perCategory: List<CategorySummary>,
    val loggedIncomeCents: Long = 0L,
    val plannedIncomeCents: Long = totalIncomeCents,
    val goalAllocationCents: Long = 0L,
    val cycleStartDate: LocalDate? = null,
    val cycleEndDate: LocalDate? = null,
    val cycleLifecycle: CycleLifecycle = CycleLifecycle.ACTIVE,
    val explicitPlannedIncomeCents: Long? = null,
    val receivedIncomeExcludingRefundsCents: Long = loggedIncomeCents,
    val pendingIncomeCents: Long = 0L,
)

data class ForecastMonth(
    val yearMonth: YearMonth,
    val incomeCents: Long,
    val plannedCents: Long,
    val commitmentsCents: Long,
    val recurringCents: Long,
    val expectedSpendCents: Long,
    val expectedFreeBalanceCents: Long,
    val variableBaselineCents: Long = 0L,
    val goalAllocationCents: Long = 0L,
    val realisticSpendCents: Long = expectedSpendCents,
    val realisticFreeBalanceCents: Long = expectedFreeBalanceCents,
)

data class MonthComparison(
    val previousMonth: YearMonth,
    val spentDeltaCents: Long,
    val commitmentsDeltaCents: Long,
    val currentBalanceAtPaceCents: Long = 0L,
    val previousBalanceAtPaceCents: Long = 0L,
    val balanceAtPaceDeltaCents: Long = 0L,
    val currentCardBillsCents: Long = 0L,
    val previousCardBillsCents: Long = 0L,
    val cardBillsDeltaCents: Long? = null,
    val currentSavedCents: Long = 0L,
    val previousSavedCents: Long? = null,
    val savedDeltaCents: Long? = null,
    val currentSpentToDateCents: Long = 0L,
    val previousSpentToDateCents: Long = 0L,
)
