package com.samluiz.gyst.demo

import com.samluiz.gyst.domain.model.BudgetAllocation
import com.samluiz.gyst.domain.model.BudgetMonth
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.RecurringExpenseSeries
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.repository.BudgetRepository
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CommitmentPaymentRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import com.samluiz.gyst.domain.repository.PlannedIncomeRepository
import com.samluiz.gyst.domain.repository.RecurringExpenseRepository
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.usecase.id
import com.samluiz.gyst.domain.usecase.monthBounds
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Page-lifetime stand-in for the SQLite adapters, one repository per table, matching the filters and
 * ordering of `finance.sq`. The browser runs it on a single thread, so plain maps need no locking.
 */
internal class InMemoryLedger(
    private var labelLanguage: String,
    private val now: () -> Instant = { Clock.System.now() },
) {
    val settings: SettingsRepository = Settings()
    val categories: CategoryRepository = Categories()
    val budgets: BudgetRepository = Budgets()
    val expenses: ExpenseRepository = Expenses()
    val incomes: IncomeRepository = Incomes()
    val creditCards: CreditCardRepository = CreditCards()
    val recurringExpenses: RecurringExpenseRepository = RecurringExpenses()
    val subscriptions: SubscriptionRepository = Subscriptions()
    val installments: InstallmentRepository = Installments()
    val plannedExpenses: PlannedExpenseRepository = PlannedExpenses()
    val plannedIncomes: PlannedIncomeRepository = PlannedIncomes()
    val schedule: ScheduleRepository = Schedule()
    val savings: SavingsRepository = Savings()
    val commitmentPayments: CommitmentPaymentRepository = CommitmentPayments()

    private val settingRows = mutableMapOf<String, String>()
    private val categoryRows = mutableMapOf<String, Category>()
    private val budgetRows = mutableMapOf<YearMonth, BudgetMonth>()
    private val allocationRows = mutableMapOf<String, List<BudgetAllocation>>()
    private val expenseRows = mutableMapOf<String, Expense>()
    private val incomeRows = mutableMapOf<String, IncomeEntry>()
    private val cardRows = mutableMapOf<String, CreditCard>()
    private val seriesRows = mutableMapOf<String, RecurringExpenseSeries>()
    private val subscriptionRows = mutableMapOf<String, Subscription>()
    private val installmentRows = mutableMapOf<String, InstallmentPlan>()
    private val plannedExpenseRows = mutableMapOf<String, PlannedExpense>()
    private val plannedIncomeRows = mutableMapOf<String, PlannedIncome>()
    private val scheduleRows = mutableMapOf<String, PaymentScheduleItem>()
    private val reserveRows = mutableMapOf<String, SavingsReserve>()
    private val goalRows = mutableMapOf<String, SavingsGoal>()

    /** Rewrites the seeded labels to follow the app's language. Returns false when they already do. */
    fun switchLabelsTo(languageCode: String): Boolean {
        if (labelLanguage == languageCode) return false
        labelLanguage = languageCode
        val translate = DemoLabel.translator(languageCode)
        categoryRows.replaceValues { it.copy(name = translate(it.name)) }
        cardRows.replaceValues { it.copy(name = translate(it.name)) }
        expenseRows.replaceValues { it.copy(note = it.note?.let(translate), merchant = it.merchant?.let(translate)) }
        incomeRows.replaceValues { it.copy(description = translate(it.description)) }
        subscriptionRows.replaceValues { it.copy(name = translate(it.name)) }
        installmentRows.replaceValues { it.copy(name = translate(it.name)) }
        plannedExpenseRows.replaceValues { it.copy(name = translate(it.name)) }
        plannedIncomeRows.replaceValues { it.copy(name = translate(it.name)) }
        reserveRows.replaceValues { it.copy(name = translate(it.name)) }
        goalRows.replaceValues { it.copy(name = translate(it.name)) }
        return true
    }

    private inner class Settings : SettingsRepository {
        override suspend fun getString(key: String): String? = settingRows[key]

        override suspend fun setString(
            key: String,
            value: String,
        ) {
            settingRows[key] = value
        }
    }

    private inner class Categories : CategoryRepository {
        override suspend fun list(): List<Category> = categoryRows.values.sortedBy { it.name }

        override suspend fun upsert(category: Category) {
            categoryRows[category.id] = category
        }

        override suspend fun delete(id: String) {
            categoryRows.remove(id)
        }

        override suspend fun usageCount(id: String): Long =
            (
                expenseRows.values.count { it.categoryId == id } +
                    subscriptionRows.values.count { it.categoryId == id && it.active } +
                    installmentRows.values.count { it.categoryId == id && it.active } +
                    allocationRows.values.flatten().count { it.categoryId == id && it.plannedCents > 0L }
            ).toLong()
    }

    private inner class Budgets : BudgetRepository {
        override suspend fun createOrUpdateMonth(
            yearMonth: YearMonth,
            incomeCents: Long,
        ): BudgetMonth {
            val budget =
                budgetRows[yearMonth]?.copy(totalIncomeCents = incomeCents)
                    ?: BudgetMonth(id("bud"), yearMonth, incomeCents, now())
            budgetRows[yearMonth] = budget
            return budget
        }

        override suspend fun findByYearMonth(yearMonth: YearMonth): BudgetMonth? = budgetRows[yearMonth]

        override suspend fun setAllocations(
            budgetMonthId: String,
            allocations: List<BudgetAllocation>,
        ) {
            allocationRows[budgetMonthId] = allocations
        }

        override suspend fun allocationsByBudgetMonth(budgetMonthId: String): List<BudgetAllocation> =
            allocationRows[budgetMonthId].orEmpty().sortedBy { categoryRows[it.categoryId]?.name }

        override suspend fun listMonths(): List<YearMonth> = budgetRows.keys.sortedDescending()
    }

    private inner class Expenses : ExpenseRepository {
        private val newestFirst = compareByDescending<Expense> { it.occurredAt }.thenByDescending { it.createdAt }

        override suspend fun upsert(expense: Expense) {
            expenseRows[expense.id] = expense
        }

        override suspend fun delete(id: String) {
            expenseRows.remove(id)
        }

        override suspend fun getById(id: String): Expense? = expenseRows[id]

        override suspend fun listAll(): List<Expense> = expenseRows.values.sortedWith(newestFirst)

        override suspend fun byMonth(yearMonth: YearMonth): List<Expense> {
            val (from, to) = monthBounds(yearMonth)
            return byDateRange(from, to)
        }

        override suspend fun byDateRange(
            from: LocalDate,
            to: LocalDate,
        ): List<Expense> = listAll().filter { it.occurredAt in from..to }

        override suspend fun byMonthPaged(
            yearMonth: YearMonth,
            limit: Long,
            offset: Long,
        ): List<Expense> = byMonth(yearMonth).page(limit, offset)

        override suspend fun byDateRangePaged(
            from: LocalDate,
            to: LocalDate,
            limit: Long,
            offset: Long,
        ): List<Expense> = byDateRange(from, to).page(limit, offset)

        override suspend fun search(
            yearMonth: YearMonth,
            categoryId: String?,
            query: String?,
        ): List<Expense> =
            byMonth(yearMonth).filter { expense ->
                (categoryId == null || expense.categoryId == categoryId) &&
                    (
                        query == null ||
                            expense.note.orEmpty().contains(query, ignoreCase = true) ||
                            expense.merchant.orEmpty().contains(query, ignoreCase = true)
                    )
            }

        override suspend fun deleteFutureRecurringBySeries(
            fromDateExclusive: LocalDate,
            seriesId: String,
        ) {
            futureOfSeries(fromDateExclusive, seriesId).forEach { expenseRows.remove(it.id) }
        }

        override suspend fun deleteRecurringFromOccurrence(
            expenseId: String,
            occurrenceDate: LocalDate,
            seriesId: String,
            lastActiveMonth: YearMonth,
        ) {
            expenseRows.values
                .filter { it.recurrenceSeriesId == seriesId && it.scheduleItemId == null }
                .filter { it.id == expenseId || it.occurredAt > occurrenceDate }
                .forEach { expenseRows.remove(it.id) }
            recurringExpenses.endBefore(seriesId, lastActiveMonth)
        }

        override suspend fun updateFutureRecurringBySeries(
            fromDateExclusive: LocalDate,
            seriesId: String,
            newTemplate: Expense,
        ) {
            futureOfSeries(fromDateExclusive, seriesId).forEach { expense ->
                expenseRows[expense.id] =
                    expense.copy(
                        categoryId = newTemplate.categoryId,
                        amountCents = newTemplate.amountCents,
                        note = newTemplate.note,
                        merchant = newTemplate.merchant,
                        paymentMethod = newTemplate.paymentMethod,
                        creditCardId = newTemplate.creditCardId,
                    )
            }
        }

        override suspend fun monthlySpentByCategory(yearMonth: YearMonth): Map<String, Long> = byMonth(yearMonth).sumByCategory()

        override suspend fun spentByCategoryInDateRange(
            from: LocalDate,
            to: LocalDate,
        ): Map<String, Long> = byDateRange(from, to).sumByCategory()

        override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }

        override suspend fun totalByDateRange(
            from: LocalDate,
            to: LocalDate,
        ): Long = byDateRange(from, to).sumOf { it.amountCents }

        override suspend fun countByNormalizedMerchant(
            normalizedMerchant: String,
            excludingExpenseId: String?,
        ): Int = matchingMerchant(normalizedMerchant).count { it.id != excludingExpenseId }

        override suspend fun updateCategoryForNormalizedMerchant(
            normalizedMerchant: String,
            categoryId: String,
        ): Int {
            val matches = matchingMerchant(normalizedMerchant).filter { it.categoryId != categoryId }
            matches.forEach { expenseRows[it.id] = it.copy(categoryId = categoryId) }
            return matches.size
        }

        private fun matchingMerchant(normalizedMerchant: String): List<Expense> =
            if (normalizedMerchant.isBlank()) {
                emptyList()
            } else {
                expenseRows.values.filter { normalizeTransactionText(it.displayDescription().orEmpty()) == normalizedMerchant }
            }

        private fun futureOfSeries(
            fromDateExclusive: LocalDate,
            seriesId: String,
        ): List<Expense> =
            expenseRows.values.filter {
                it.occurredAt > fromDateExclusive &&
                    it.recurrenceType == RecurrenceType.MONTHLY &&
                    it.scheduleItemId == null &&
                    it.recurrenceSeriesId == seriesId
            }

        private fun List<Expense>.page(
            limit: Long,
            offset: Long,
        ): List<Expense> = drop(offset.toInt()).take(limit.toInt())

        private fun List<Expense>.sumByCategory(): Map<String, Long> =
            groupBy { it.categoryId }.mapValues { (_, rows) -> rows.sumOf { it.amountCents } }
    }

    private inner class Incomes : IncomeRepository {
        override suspend fun upsert(entry: IncomeEntry) {
            incomeRows[entry.id] = entry
        }

        override suspend fun delete(id: String) {
            incomeRows.remove(id)
        }

        override suspend fun getById(id: String): IncomeEntry? = incomeRows[id]

        override suspend fun listAll(): List<IncomeEntry> =
            incomeRows.values.sortedWith(compareByDescending<IncomeEntry> { it.receivedAt }.thenByDescending { it.createdAt })

        override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> {
            val (from, to) = monthBounds(yearMonth)
            return byDateRange(from, to)
        }

        override suspend fun byDateRange(
            from: LocalDate,
            to: LocalDate,
        ): List<IncomeEntry> = listAll().filter { it.receivedAt in from..to }

        override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }

        override suspend fun totalByDateRange(
            from: LocalDate,
            to: LocalDate,
        ): Long = byDateRange(from, to).sumOf { it.amountCents }
    }

    private inner class CreditCards : CreditCardRepository {
        override suspend fun upsert(card: CreditCard) {
            cardRows[card.id] = card
        }

        override suspend fun deactivate(id: String) {
            cardRows[id]?.let { cardRows[id] = it.copy(active = false) }
        }

        override suspend fun list(): List<CreditCard> =
            cardRows.values.sortedWith(compareByDescending<CreditCard> { it.active }.thenBy { it.name })

        override suspend fun listActive(): List<CreditCard> = list().filter { it.active }
    }

    private inner class RecurringExpenses : RecurringExpenseRepository {
        override suspend fun upsert(series: RecurringExpenseSeries) {
            seriesRows[series.id] = series
        }

        override suspend fun findById(id: String): RecurringExpenseSeries? = seriesRows[id]

        override suspend fun activeForMonth(yearMonth: YearMonth): List<RecurringExpenseSeries> =
            seriesRows.values
                .filter { yearMonth.isWithin(it.startYearMonth, it.endYearMonth) }
                .sortedWith(compareBy<RecurringExpenseSeries> { it.dayOfMonth }.thenBy { it.id })

        override suspend fun endBefore(
            id: String,
            lastActiveMonth: YearMonth,
        ) {
            val series = seriesRows[id] ?: return
            if (series.startYearMonth > lastActiveMonth) {
                seriesRows.remove(id)
            } else {
                seriesRows[id] = series.copy(active = false, endYearMonth = lastActiveMonth)
            }
        }
    }

    private inner class Subscriptions : SubscriptionRepository {
        override suspend fun upsert(subscription: Subscription) {
            subscriptionRows[subscription.id] = subscription
        }

        override suspend fun deactivate(id: String) {
            subscriptionRows[id]?.let { subscriptionRows[id] = it.copy(active = false) }
        }

        override suspend fun list(): List<Subscription> =
            subscriptionRows.values.sortedWith(compareByDescending<Subscription> { it.active }.thenByDescending { it.amountCents })

        override suspend fun listActive(): List<Subscription> = list().filter { it.active }
    }

    private inner class Installments : InstallmentRepository {
        override suspend fun upsert(plan: InstallmentPlan) {
            installmentRows[plan.id] = plan
        }

        override suspend fun deactivate(id: String) {
            installmentRows[id]?.let { installmentRows[id] = it.copy(active = false) }
        }

        override suspend fun list(): List<InstallmentPlan> =
            installmentRows.values.sortedWith(compareByDescending<InstallmentPlan> { it.active }.thenBy { it.endYearMonth })

        override suspend fun listActive(): List<InstallmentPlan> = list().filter { it.active }
    }

    private inner class PlannedExpenses : PlannedExpenseRepository {
        override suspend fun upsert(item: PlannedExpense) {
            plannedExpenseRows[item.id] = item
        }

        override suspend fun delete(id: String) {
            plannedExpenseRows.remove(id)
        }

        override suspend fun findById(id: String): PlannedExpense? = plannedExpenseRows[id]

        override suspend fun list(): List<PlannedExpense> =
            plannedExpenseRows.values.sortedWith(compareBy<PlannedExpense> { it.dueDate }.thenBy { it.name })

        override suspend fun listActive(): List<PlannedExpense> = list().filter { it.active }
    }

    private inner class PlannedIncomes : PlannedIncomeRepository {
        override suspend fun upsert(item: PlannedIncome) {
            plannedIncomeRows[item.id] = item
        }

        override suspend fun delete(id: String) {
            plannedIncomeRows.remove(id)
        }

        override suspend fun findById(id: String): PlannedIncome? = plannedIncomeRows[id]

        override suspend fun list(): List<PlannedIncome> =
            plannedIncomeRows.values.sortedWith(
                compareByDescending<PlannedIncome> { it.recurringMonthly }.thenBy { it.expectedDay }.thenBy { it.name },
            )

        override suspend fun listActive(): List<PlannedIncome> = list().filter { it.active }
    }

    private inner class Schedule : ScheduleRepository {
        override suspend fun upsert(item: PaymentScheduleItem) {
            scheduleRows[item.id] = item
        }

        override suspend fun byDateRange(
            from: LocalDate,
            to: LocalDate,
        ): List<PaymentScheduleItem> =
            scheduleRows.values
                .filter { it.dueDate in from..to && (it.status != ScheduleStatus.DUE || it.hasActiveSource()) }
                .sortedBy { it.dueDate }

        override suspend fun findByRefAndDate(
            refId: String,
            dueDate: LocalDate,
        ): PaymentScheduleItem? = scheduleRows.values.firstOrNull { it.refId == refId && it.dueDate == dueDate }

        override suspend fun findById(id: String): PaymentScheduleItem? = scheduleRows[id]

        override suspend fun deleteByRefAndKindFromDate(
            refId: String,
            kind: ScheduleKind,
            fromDateInclusive: LocalDate,
        ) = removeDue { it.refId == refId && it.kind == kind && it.dueDate >= fromDateInclusive }

        override suspend fun deleteOrphanDue() = removeDue { !it.hasActiveSource() }

        override suspend fun markStatus(
            id: String,
            status: ScheduleStatus,
            paidAtIso: String?,
        ) {
            scheduleRows[id]?.let { scheduleRows[id] = it.copy(status = status, paidAt = paidAtIso?.let(Instant::parse)) }
        }

        override suspend fun commitmentsForMonth(yearMonth: YearMonth): Long {
            val (from, to) = monthBounds(yearMonth)
            return commitmentsForDateRange(from, to)
        }

        override suspend fun commitmentsForDateRange(
            from: LocalDate,
            to: LocalDate,
        ): Long = byDateRange(from, to).filter { it.status == ScheduleStatus.DUE }.sumOf { it.amountCents }

        private fun removeDue(matches: (PaymentScheduleItem) -> Boolean) {
            scheduleRows.values
                .filter { it.status == ScheduleStatus.DUE && matches(it) }
                .forEach { scheduleRows.remove(it.id) }
        }

        private fun PaymentScheduleItem.hasActiveSource(): Boolean {
            val dueMonth = YearMonth.fromDate(dueDate)
            return when (kind) {
                ScheduleKind.SUBSCRIPTION ->
                    subscriptionRows[refId]?.let { it.active && dueMonth.isWithin(it.startYearMonth, it.endYearMonth) } == true
                ScheduleKind.INSTALLMENT ->
                    installmentRows[refId]?.let { it.active && dueMonth.isWithin(it.startYearMonth, it.endYearMonth) } == true
                ScheduleKind.PLANNED -> plannedExpenseRows[refId]?.active == true
            }
        }
    }

    private inner class Savings : SavingsRepository {
        override suspend fun listReserves(): List<SavingsReserve> =
            
                reserveRows.values.filter { it.active }.sortedWith(
                compareByDescending<SavingsReserve> { it.source.name }.thenByDescending { it.balanceCents }.thenBy { it.name },
            )

        override suspend fun upsertReserve(reserve: SavingsReserve) {
            reserveRows[reserve.id] = reserve
        }

        override suspend fun deleteReserve(id: String) {
            reserveRows.remove(id)
        }

        override suspend fun findReserveByExternalId(externalId: String): SavingsReserve? =
            reserveRows.values.firstOrNull { it.externalId == externalId }

        override suspend fun listGoals(): List<SavingsGoal> = goalRows.values.filter { it.active }.sortedBy { it.priority }

        override suspend fun upsertGoal(goal: SavingsGoal) {
            goalRows[goal.id] = goal
        }

        override suspend fun deleteGoal(id: String) {
            goalRows.remove(id)
        }
    }

    private inner class CommitmentPayments : CommitmentPaymentRepository {
        override suspend fun markSchedulePaidAndCreateExpense(
            scheduleItemId: String,
            categoryId: String,
            paymentMethod: PaymentMethod,
            note: String?,
        ) {
            val item = scheduleRows[scheduleItemId] ?: return
            val paidAt = now()
            val today = paidAt.toLocalDateTime(TimeZone.currentSystemDefault()).date
            val sourceName =
                when (item.kind) {
                    ScheduleKind.SUBSCRIPTION -> subscriptionRows[item.refId]?.name
                    ScheduleKind.INSTALLMENT -> installmentRows[item.refId]?.name
                    ScheduleKind.PLANNED -> plannedExpenseRows[item.refId]?.name
                }?.takeIf(String::isNotBlank)
            val title = note?.takeIf { it.isNotBlank() && it != GENERIC_PAYMENT_NOTE } ?: sourceName ?: GENERIC_PAYMENT_NOTE
            scheduleRows[item.id] = item.copy(status = ScheduleStatus.PAID, paidAt = paidAt)
            expenses.upsert(
                Expense(
                    id = id("exp-sch"),
                    occurredAt = minOf(item.dueDate, today),
                    amountCents = item.amountCents,
                    categoryId = categoryId,
                    note = title,
                    merchant = sourceName ?: title,
                    paymentMethod = paymentMethod,
                    createdAt = paidAt,
                    scheduleItemId = item.id,
                ),
            )
        }
    }

    private companion object {
        /** Placeholder the app sends when the user marks a bill as paid without typing a note. */
        const val GENERIC_PAYMENT_NOTE = "Pagamento agendado"
    }
}

private fun YearMonth.isWithin(
    start: YearMonth,
    end: YearMonth?,
): Boolean = this >= start && (end == null || this <= end)

private fun <V> MutableMap<String, V>.replaceValues(transform: (V) -> V) {
    keys.toList().forEach { key -> put(key, transform(getValue(key))) }
}
