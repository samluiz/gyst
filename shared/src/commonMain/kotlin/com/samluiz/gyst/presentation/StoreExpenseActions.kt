package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.RecurringExpenseRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.usecase.AddOrUpdateExpenseUseCase
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.DeleteExpenseUseCase
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.id
import com.samluiz.gyst.domain.usecase.installmentAmountAt
import com.samluiz.gyst.domain.usecase.monthBounds
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal class StoreExpenseActions(
    private val expenseRepository: ExpenseRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val installmentRepository: InstallmentRepository,
    private val recurringExpenseRepository: RecurringExpenseRepository,
    private val scheduleRepository: ScheduleRepository,
    private val addOrUpdateExpenseUseCase: AddOrUpdateExpenseUseCase,
    private val deleteExpenseUseCase: DeleteExpenseUseCase = DeleteExpenseUseCase(expenseRepository),
    private val upsertSubscriptionUseCase: UpsertSubscriptionUseCase,
    private val createInstallmentPlanUseCase: CreateInstallmentPlanUseCase,
    private val getState: () -> MainState,
    private val refresh: suspend (Boolean) -> Unit,
) {
    suspend fun addExpense(
        draft: ExpenseDraft,
        sanitizeNote: (String?) -> String?,
        requireCategoryId: (String) -> Unit,
    ) {
        requireNonNegative(draft.amountCents)
        requireCategoryId(draft.categoryId)
        val nowDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val targetMonth = getState().currentMonth
        val day = nowDate.day.coerceAtMost(monthBounds(targetMonth).second.day)
        val occurredAt = draft.occurredAt ?: LocalDate(targetMonth.year, targetMonth.month, day)
        val isOpenFinance = getState().ledgerMode == LedgerMode.OPEN_FINANCE
        val recurrenceSeriesId = id("rec").takeIf { draft.recurringMonthly && !isOpenFinance }
        val resolvedCardId = draft.creditCardId.takeIf { draft.paymentMethod == PaymentMethod.CREDIT }
        val expense =
            Expense(
                id = id("exp"),
                occurredAt = occurredAt,
                amountCents = draft.amountCents,
                categoryId = draft.categoryId,
                note = sanitizeNote(draft.note),
                paymentMethod = draft.paymentMethod,
                recurrenceType = if (draft.recurringMonthly) RecurrenceType.MONTHLY else RecurrenceType.ONE_TIME,
                createdAt = Clock.System.now(),
                recurrenceSeriesId = recurrenceSeriesId,
                creditCardId = resolvedCardId,
            )
        if (recurrenceSeriesId != null) {
            recurringExpenseRepository.upsert(expense.toRecurringSeries(recurrenceSeriesId))
        }
        addOrUpdateExpenseUseCase(expense)
        if (isOpenFinance && draft.recurringMonthly) {
            promoteExpenseToSubscription(expense)
        }
        refresh(false)
    }

    suspend fun addSubscription(
        draft: SubscriptionDraft,
        requireCategoryId: (String) -> Unit,
        requireName: (String) -> String,
    ) {
        requireNonNegative(draft.amountCents)
        requireCategoryId(draft.categoryId)
        val safeName = requireName(draft.name)
        val safeDay = draft.billingDay.coerceIn(1, 31)
        upsertSubscriptionUseCase(
            Subscription(
                id = id("sub"),
                name = safeName,
                amountCents = draft.amountCents,
                billingDay = safeDay,
                categoryId = draft.categoryId,
                active = true,
                startYearMonth = getState().currentMonth,
                endYearMonth = draft.endYearMonth,
                matchKeyword = draft.matchKeyword?.trim()?.takeIf(String::isNotBlank),
                billingMode = draft.billingMode,
                creditCardId = draft.creditCardId?.takeIf(String::isNotBlank),
            ),
            monthsAhead = 12,
            scheduleStartYearMonth = getState().currentMonth,
        )
        refresh(false)
    }

    suspend fun addInstallment(
        draft: InstallmentDraft,
        requireCategoryId: (String) -> Unit,
        requireName: (String) -> String,
    ) {
        requireNonNegative(draft.amountCents)
        requireCategoryId(draft.categoryId)
        val safeName = requireName(draft.name)
        val safeInstallments = draft.totalInstallments.coerceIn(1, 360)
        val monthlyAmountCents = installmentAmountAt(draft.amountCents, safeInstallments, 0)
        val start = getState().currentMonth
        val end = start.plusMonths(safeInstallments - 1)
        val resolvedCardId = draft.creditCardId?.takeIf(String::isNotBlank)
        val linkedCardDueDay =
            resolvedCardId?.let { cardId ->
                getState().creditCards.firstOrNull { it.id == cardId }?.dueDay
            } ?: 1
        createInstallmentPlanUseCase(
            plan =
                InstallmentPlan(
                    id = id("inst"),
                    name = safeName,
                    totalInstallments = safeInstallments,
                    totalAmountCents = draft.amountCents,
                    monthlyAmountCents = monthlyAmountCents,
                    startYearMonth = start,
                    endYearMonth = end,
                    categoryId = draft.categoryId,
                    active = true,
                    creditCardId = resolvedCardId,
                ),
            dueDayOfMonth = linkedCardDueDay,
        )
        refresh(false)
    }

    suspend fun updateExpense(
        expenseId: String,
        amountCents: Long,
        categoryId: String,
        description: String?,
        recurringMonthly: Boolean,
        occurredAt: LocalDate? = null,
        paymentMethod: PaymentMethod? = null,
        creditCardId: String? = null,
    ) {
        requireNonNegative(amountCents)
        requireCategoryId(categoryId)
        val current = expenseRepository.getById(expenseId) ?: return
        val resolvedMethod = paymentMethod ?: current.paymentMethod
        val resolvedCardId =
            when {
                resolvedMethod != PaymentMethod.CREDIT -> null
                paymentMethod != null -> creditCardId
                else -> current.creditCardId
            }
        var updated =
            current.copy(
                occurredAt = occurredAt ?: current.occurredAt,
                amountCents = amountCents,
                categoryId = categoryId,
                note = sanitizeOptionalNote(description),
                paymentMethod = resolvedMethod,
                recurrenceType = if (recurringMonthly) RecurrenceType.MONTHLY else RecurrenceType.ONE_TIME,
                creditCardId = resolvedCardId,
            )
        val isOpenFinance = getState().ledgerMode == LedgerMode.OPEN_FINANCE
        val currentSeriesId = current.recurrenceSeriesId
        if (isOpenFinance) {
            if (currentSeriesId != null) {
                recurringExpenseRepository.endBefore(currentSeriesId, YearMonth.fromDate(current.occurredAt).plusMonths(-1))
                updated = updated.copy(recurrenceSeriesId = null)
            }
            addOrUpdateExpenseUseCase(updated)
            if (recurringMonthly) {
                promoteExpenseToSubscription(updated)
            }
            refresh(false)
            return
        }
        when {
            recurringMonthly && currentSeriesId != null -> {
                val existingSeries = recurringExpenseRepository.findById(currentSeriesId)
                recurringExpenseRepository.upsert(
                    updated.toRecurringSeries(currentSeriesId).copy(
                        startYearMonth = existingSeries?.startYearMonth ?: YearMonth.fromDate(current.occurredAt),
                        endYearMonth = existingSeries?.endYearMonth,
                        active = existingSeries?.active ?: true,
                    ),
                )
                expenseRepository.updateFutureRecurringBySeries(
                    fromDateExclusive = current.occurredAt,
                    seriesId = currentSeriesId,
                    newTemplate = updated.copy(recurrenceType = RecurrenceType.MONTHLY),
                )
            }
            recurringMonthly -> {
                val newSeriesId = id("rec")
                updated = updated.copy(recurrenceSeriesId = newSeriesId)
                recurringExpenseRepository.upsert(updated.toRecurringSeries(newSeriesId))
            }
            currentSeriesId != null -> {
                recurringExpenseRepository.endBefore(currentSeriesId, YearMonth.fromDate(current.occurredAt).plusMonths(-1))
                expenseRepository.deleteFutureRecurringBySeries(
                    fromDateExclusive = current.occurredAt,
                    seriesId = currentSeriesId,
                )
                updated = updated.copy(recurrenceSeriesId = null)
            }
        }
        addOrUpdateExpenseUseCase(updated)
        refresh(false)
    }

    private suspend fun promoteExpenseToSubscription(expense: Expense) {
        val state = getState()
        val rawName =
            expense.displayDescription()?.trim()?.takeIf(String::isNotBlank)
                ?: state.categories.firstOrNull { it.id == expense.categoryId }?.name
                ?: return
        val normalizedName = rawName.lowercase()
        val existing =
            subscriptionRepository.listActive().firstOrNull { sub ->
                sub.name.trim().lowercase() == normalizedName ||
                    sub.matchKeyword?.trim()?.lowercase() == normalizedName
            }
        val billingMode =
            if (expense.paymentMethod == PaymentMethod.CREDIT && !expense.creditCardId.isNullOrBlank()) {
                SubscriptionBillingMode.CARD
            } else {
                SubscriptionBillingMode.ACCOUNT
            }
        val nextMonth = YearMonth.fromDate(expense.occurredAt).plusMonths(1)
        val subscriptionId = existing?.id ?: id("sub")
        upsertSubscriptionUseCase(
            Subscription(
                id = subscriptionId,
                name = existing?.name ?: rawName,
                amountCents = expense.amountCents,
                billingDay = expense.occurredAt.day.coerceIn(1, 31),
                categoryId = expense.categoryId,
                active = true,
                startYearMonth = existing?.startYearMonth ?: nextMonth,
                endYearMonth = existing?.endYearMonth,
                matchKeyword = existing?.matchKeyword ?: rawName,
                billingMode = billingMode,
                creditCardId = expense.creditCardId.takeIf { billingMode == SubscriptionBillingMode.CARD },
            ),
            monthsAhead = 12,
            scheduleStartYearMonth = nextMonth,
        )
    }

    suspend fun deleteExpense(expenseId: String) {
        val current = expenseRepository.getById(expenseId)
        if (current?.recurrenceSeriesId != null) {
            expenseRepository.deleteRecurringFromOccurrence(
                expenseId = current.id,
                occurrenceDate = current.occurredAt,
                seriesId = current.recurrenceSeriesId,
                lastActiveMonth = YearMonth.fromDate(current.occurredAt).plusMonths(-1),
            )
        } else {
            deleteExpenseUseCase(expenseId)
        }
        refresh(false)
    }

    suspend fun updateSubscription(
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
        requireNonNegative(amountCents)
        requireCategoryId(categoryId)
        val safeName = requireName(name)
        val safeDay = billingDay.coerceIn(1, 31)
        val currentMonth = getState().currentMonth
        val existing = subscriptionRepository.list().firstOrNull { it.id == subscriptionId }
        val preservedMatchKeyword =
            matchKeyword?.trim()?.takeIf(String::isNotBlank)
                ?: existing?.matchKeyword?.takeIf(String::isNotBlank)
                ?: existing?.name?.takeIf { !it.equals(safeName, ignoreCase = true) }
        val monthStart = LocalDate(currentMonth.year, currentMonth.month, 1)
        scheduleRepository.deleteByRefAndKindFromDate(subscriptionId, ScheduleKind.SUBSCRIPTION, monthStart)
        upsertSubscriptionUseCase(
            Subscription(
                id = subscriptionId,
                name = safeName,
                amountCents = amountCents,
                billingDay = safeDay,
                categoryId = categoryId,
                active = true,
                startYearMonth = existing?.startYearMonth ?: currentMonth,
                endYearMonth = endYearMonth,
                matchKeyword = preservedMatchKeyword,
                billingMode = billingMode,
                creditCardId = creditCardId?.takeIf(String::isNotBlank),
            ),
            monthsAhead = 12,
            scheduleStartYearMonth = currentMonth,
        )
        refresh(false)
    }

    suspend fun deleteSubscription(subscriptionId: String) {
        scheduleRepository.deleteByRefAndKindFromDate(
            subscriptionId,
            ScheduleKind.SUBSCRIPTION,
            LocalDate(1900, 1, 1),
        )
        subscriptionRepository.deactivate(subscriptionId)
        refresh(false)
    }

    suspend fun updateInstallment(
        installmentId: String,
        name: String,
        amountCents: Long,
        totalInstallments: Int,
        categoryId: String,
        creditCardId: String? = null,
    ) {
        requireNonNegative(amountCents)
        requireCategoryId(categoryId)
        val safeName = requireName(name)
        val safeInstallments = totalInstallments.coerceIn(1, 360)
        val monthlyAmountCents = installmentAmountAt(amountCents, safeInstallments, 0)
        val current = installmentRepository.list().firstOrNull { it.id == installmentId } ?: return
        val currentMonth = getState().currentMonth
        val start = current.startYearMonth
        val resolvedCardId = creditCardId?.takeIf(String::isNotBlank)
        val linkedCardDueDay =
            resolvedCardId?.let { cardId ->
                getState().creditCards.firstOrNull { it.id == cardId }?.dueDay
            } ?: 1
        val updatedPlan =
            InstallmentPlan(
                id = installmentId,
                name = safeName,
                totalInstallments = safeInstallments,
                totalAmountCents = amountCents,
                monthlyAmountCents = monthlyAmountCents,
                startYearMonth = start,
                endYearMonth = start.plusMonths(safeInstallments - 1),
                categoryId = categoryId,
                active = true,
                creditCardId = resolvedCardId,
            )
        installmentRepository.upsert(updatedPlan)

        val monthStart = LocalDate(currentMonth.year, currentMonth.month, 1)
        scheduleRepository.deleteByRefAndKindFromDate(installmentId, ScheduleKind.INSTALLMENT, monthStart)

        val (startBounds, _) = monthBounds(start)
        val (_, endBounds) = monthBounds(updatedPlan.endYearMonth)
        val existingByMonth =
            scheduleRepository.byDateRange(startBounds, endBounds)
                .filter { it.refId == installmentId && it.kind == ScheduleKind.INSTALLMENT }
                .groupBy { YearMonth.fromDate(it.dueDate) }

        repeat(updatedPlan.totalInstallments) { index ->
            val month = updatedPlan.startYearMonth.plusMonths(index)
            if (month < currentMonth) return@repeat
            val existingForMonth = existingByMonth[month].orEmpty()
            if (existingForMonth.any { it.status == ScheduleStatus.PAID }) return@repeat
            val safeDay = linkedCardDueDay.coerceIn(1, monthBounds(month).second.day)
            val due = LocalDate(month.year, month.month, safeDay)
            if (existingForMonth.none { it.dueDate == due }) {
                scheduleRepository.upsert(
                    PaymentScheduleItem(
                        id = id("sch-ins"),
                        kind = ScheduleKind.INSTALLMENT,
                        refId = updatedPlan.id,
                        categoryId = updatedPlan.categoryId,
                        dueDate = due,
                        amountCents = installmentAmountAt(updatedPlan.totalAmountCents, updatedPlan.totalInstallments, index),
                        status = ScheduleStatus.DUE,
                    ),
                )
            }
        }
        refresh(false)
    }

    suspend fun deleteInstallment(installmentId: String) {
        scheduleRepository.deleteByRefAndKindFromDate(
            installmentId,
            ScheduleKind.INSTALLMENT,
            LocalDate(1900, 1, 1),
        )
        installmentRepository.deactivate(installmentId)
        refresh(false)
    }

    suspend fun duplicateExpense(expenseId: String) {
        val current = expenseRepository.getById(expenseId) ?: return
        val targetMonth = getState().currentMonth
        val day = current.occurredAt.day.coerceAtMost(monthBounds(targetMonth).second.day)
        addOrUpdateExpenseUseCase(
            current.copy(
                id = id("exp"),
                occurredAt = LocalDate(targetMonth.year, targetMonth.month, day),
                createdAt = Clock.System.now(),
                scheduleItemId = null,
                recurrenceType = RecurrenceType.ONE_TIME,
                recurrenceSeriesId = null,
            ),
        )
        refresh(false)
    }

    suspend fun duplicateSubscription(subscriptionId: String) {
        val current = subscriptionRepository.list().firstOrNull { it.id == subscriptionId } ?: return
        upsertSubscriptionUseCase(
            current.copy(
                id = id("sub"),
                startYearMonth = getState().currentMonth,
            ),
            scheduleStartYearMonth = getState().currentMonth,
        )
        refresh(false)
    }

    suspend fun duplicateInstallment(installmentId: String) {
        val current = installmentRepository.list().firstOrNull { it.id == installmentId } ?: return
        val start = getState().currentMonth
        val safeInstallments = current.totalInstallments.coerceIn(1, 360)
        val monthlyAmountCents = installmentAmountAt(current.totalAmountCents, safeInstallments, 0)
        createInstallmentPlanUseCase(
            current.copy(
                id = id("inst"),
                monthlyAmountCents = monthlyAmountCents,
                startYearMonth = start,
                endYearMonth = start.plusMonths(safeInstallments - 1),
            ),
        )
        refresh(false)
    }

    private fun requireCategoryId(categoryId: String) {
        require(categoryId.isNotBlank()) { "Categoria obrigatoria" }
    }

    private fun requireName(name: String): String {
        val safeName = name.trim().take(120)
        require(safeName.isNotBlank()) { "Descricao obrigatoria" }
        return safeName
    }

    private fun sanitizeOptionalNote(value: String?): String? = value?.trim()?.takeIf { it.isNotBlank() }?.take(120)
}

private fun Expense.toRecurringSeries(seriesId: String) =
    RecurringExpenseSeries(
        id = seriesId,
        startYearMonth = YearMonth.fromDate(occurredAt),
        endYearMonth = null,
        dayOfMonth = occurredAt.day,
        amountCents = amountCents,
        categoryId = categoryId,
        note = note,
        merchant = merchant,
        paymentMethod = paymentMethod,
        active = true,
    )
