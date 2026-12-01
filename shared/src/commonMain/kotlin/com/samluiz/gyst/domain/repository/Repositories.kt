package com.samluiz.gyst.domain.repository

import com.samluiz.gyst.domain.model.*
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

    suspend fun byMonthPaged(
        yearMonth: YearMonth,
        limit: Long,
        offset: Long,
    ): List<Expense>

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

    suspend fun monthlyTotal(yearMonth: YearMonth): Long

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

    suspend fun markStatus(
        id: String,
        status: ScheduleStatus,
        paidAtIso: String?,
    )

    suspend fun commitmentsForMonth(yearMonth: YearMonth): Long
}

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

    suspend fun monthlyTotal(yearMonth: YearMonth): Long
}

interface CreditCardRepository {
    suspend fun upsert(card: CreditCard)

    suspend fun deactivate(id: String)

    suspend fun list(): List<CreditCard>

    suspend fun listActive(): List<CreditCard>
}
