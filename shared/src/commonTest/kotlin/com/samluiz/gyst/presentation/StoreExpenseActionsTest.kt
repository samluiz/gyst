package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.RecurringExpenseRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.usecase.AddOrUpdateExpenseUseCase
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class StoreExpenseActionsTest {
    @Test
    fun addInstallmentCreatesPlan() =
        runTest {
            val expenseRepo = FakeExpenseRepo()
            val subRepo = FakeSubscriptionRepo()
            val instRepo = FakeInstallmentRepo()
            val scheduleRepo = FakeScheduleRepo()
            val recurringRepo = FakeRecurringExpenseRepo()
            var state = MainState()

            val actions =
                StoreExpenseActions(
                    expenseRepository = expenseRepo,
                    subscriptionRepository = subRepo,
                    installmentRepository = instRepo,
                    recurringExpenseRepository = recurringRepo,
                    scheduleRepository = scheduleRepo,
                    addOrUpdateExpenseUseCase = AddOrUpdateExpenseUseCase(expenseRepo),
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subRepo, scheduleRepo),
                    createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(instRepo, scheduleRepo),
                    getState = { state },
                    refresh = { },
                )

            actions.addInstallment(
                draft =
                    InstallmentDraft(
                        name = "Phone",
                        amountCents = 2_000_00L,
                        totalInstallments = 10,
                        categoryId = "cat-a",
                    ),
                requireCategoryId = { },
                requireName = { it },
            )

            val created = instRepo.list().single()
            assertEquals("Phone", created.name)
            assertEquals(200_00L, created.monthlyAmountCents)
        }

    @Test
    fun addExpenseCreatesMonthlyExpenseWhenRequested() =
        runTest {
            val expenseRepo = FakeExpenseRepo()
            val subRepo = FakeSubscriptionRepo()
            val instRepo = FakeInstallmentRepo()
            val scheduleRepo = FakeScheduleRepo()
            val recurringRepo = FakeRecurringExpenseRepo()
            var state = MainState(currentMonth = YearMonth(2026, 5))

            val actions =
                StoreExpenseActions(
                    expenseRepository = expenseRepo,
                    subscriptionRepository = subRepo,
                    installmentRepository = instRepo,
                    recurringExpenseRepository = recurringRepo,
                    scheduleRepository = scheduleRepo,
                    addOrUpdateExpenseUseCase = AddOrUpdateExpenseUseCase(expenseRepo),
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subRepo, scheduleRepo),
                    createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(instRepo, scheduleRepo),
                    getState = { state },
                    refresh = { },
                )

            actions.addExpense(
                draft = ExpenseDraft(120_00, "cat-a", "  internet ", recurringMonthly = true),
                sanitizeNote = { it?.trim() },
                requireCategoryId = { },
            )

            val created = expenseRepo.byMonth(YearMonth(2026, 5)).single()
            assertEquals(RecurrenceType.MONTHLY, created.recurrenceType)
            assertEquals(1, recurringRepo.activeForMonth(YearMonth(2026, 5)).size)
            assertEquals("internet", created.note)
        }

    @Test
    fun setCycleConfigPersistsCustomDayWithConfirmationAndNoSkeletonFlash() =
        runTest {
            val settingsValues = mutableMapOf<String, String>()
            val settingsRepo =
                object : SettingsRepository {
                    override suspend fun getString(key: String): String? = settingsValues[key]

                    override suspend fun setString(
                        key: String,
                        value: String,
                    ) {
                        settingsValues[key] = value
                    }
                }
            val subRepo = FakeSubscriptionRepo()
            val instRepo = FakeInstallmentRepo()
            val scheduleRepo = FakeScheduleRepo()
            var state = MainState()
            val refreshSkeletonFlags = mutableListOf<Boolean>()

            val savingsActions =
                StoreSavingsActions(
                    savingsRepository = null,
                    settingsRepository = settingsRepo,
                    openFinanceSyncService = null,
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subRepo, scheduleRepo),
                    createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(instRepo, scheduleRepo),
                    getState = { state },
                    updateState = { reducer -> state = reducer(state) },
                    refresh = { showSkeleton -> refreshSkeletonFlags += showSkeleton },
                )

            savingsActions.setCycleConfig(
                mode = BudgetCycleMode.CUSTOM_DAY,
                customDay = 28,
                confirmationMessage = "Ciclo financeiro atualizado: início no dia 28.",
            )

            assertEquals(BudgetCycleMode.CUSTOM_DAY, state.cycleConfig.mode)
            assertEquals(28, state.cycleConfig.customDay)
            assertEquals("Ciclo financeiro atualizado: início no dia 28.", state.infoMessage)
            assertEquals(listOf(false), refreshSkeletonFlags)
            assertEquals("custom_day", settingsValues[StoreSavingsActions.KEY_CYCLE_MODE])
            assertEquals("28", settingsValues[StoreSavingsActions.KEY_CYCLE_CUSTOM_DAY])
            assertEquals(FinancialCycleConfig(BudgetCycleMode.CUSTOM_DAY, 28), savingsActions.loadCycleConfig())
        }

    @Test
    fun updateSubscriptionPreservesOriginalBankNameAsMatchKeywordAndDeletePurgesAllDueSchedules() =
        runTest {
            val expenseRepo = FakeExpenseRepo()
            val subRepo = FakeSubscriptionRepo()
            val instRepo = FakeInstallmentRepo()
            val recurringRepo = FakeRecurringExpenseRepo()
            val scheduleRepo = FakeScheduleRepo()
            val state = MainState(currentMonth = YearMonth(2027, 1))

            subRepo.upsert(
                Subscription(
                    id = "sub-1",
                    name = "Renascer Administradora e Corretora de Imoveis",
                    amountCents = 55_195L,
                    billingDay = 28,
                    categoryId = "cat-moradia",
                    active = true,
                    startYearMonth = YearMonth(2026, 12),
                ),
            )

            val actions =
                StoreExpenseActions(
                    expenseRepository = expenseRepo,
                    subscriptionRepository = subRepo,
                    installmentRepository = instRepo,
                    recurringExpenseRepository = recurringRepo,
                    scheduleRepository = scheduleRepo,
                    addOrUpdateExpenseUseCase = AddOrUpdateExpenseUseCase(expenseRepo),
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subRepo, scheduleRepo),
                    createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(instRepo, scheduleRepo),
                    getState = { state },
                    refresh = { },
                )

            actions.updateSubscription(
                subscriptionId = "sub-1",
                name = "Aluguel (Pais)",
                amountCents = 55_195L,
                billingDay = 27,
                categoryId = "cat-moradia",
                endYearMonth = null,
                matchKeyword = null,
            )

            val updated = subRepo.listActive().single()
            assertEquals("Aluguel (Pais)", updated.name)
            assertEquals("Renascer Administradora e Corretora de Imoveis", updated.matchKeyword)

            actions.deleteSubscription("sub-1")
            assertEquals(LocalDate(1900, 1, 1), scheduleRepo.deletedFromDates.last())
        }

    @Test
    fun updateInstallmentDoesNotDuplicatePastOrPaidSchedulesWhenCardDueDayChanges() =
        runTest {
            val expenseRepo = FakeExpenseRepo()
            val subRepo = FakeSubscriptionRepo()
            val instRepo = FakeInstallmentRepo()
            val recurringRepo = FakeRecurringExpenseRepo()
            val scheduleRepo = FakeScheduleRepo()
            val card = CreditCard(id = "card-15", name = "C6", closingDay = 8, dueDay = 15, active = true)
            val state =
                MainState(
                    currentMonth = YearMonth(2026, 7),
                    creditCards = listOf(card),
                )

            instRepo.upsert(
                InstallmentPlan(
                    id = "inst-1",
                    name = "Laptop",
                    totalInstallments = 4,
                    totalAmountCents = 400_00L,
                    monthlyAmountCents = 100_00L,
                    startYearMonth = YearMonth(2026, 5),
                    endYearMonth = YearMonth(2026, 8),
                    categoryId = "cat-tech",
                    active = true,
                    creditCardId = null,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "sch-may",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-1",
                    categoryId = "cat-tech",
                    dueDate = LocalDate(2026, 5, 1),
                    amountCents = 100_00L,
                    status = ScheduleStatus.PAID,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "sch-jun",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-1",
                    categoryId = "cat-tech",
                    dueDate = LocalDate(2026, 6, 1),
                    amountCents = 100_00L,
                    status = ScheduleStatus.DUE,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "sch-jul-paid",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-1",
                    categoryId = "cat-tech",
                    dueDate = LocalDate(2026, 7, 1),
                    amountCents = 100_00L,
                    status = ScheduleStatus.PAID,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "sch-aug-due",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-1",
                    categoryId = "cat-tech",
                    dueDate = LocalDate(2026, 8, 1),
                    amountCents = 100_00L,
                    status = ScheduleStatus.DUE,
                ),
            )

            val actions =
                StoreExpenseActions(
                    expenseRepository = expenseRepo,
                    subscriptionRepository = subRepo,
                    installmentRepository = instRepo,
                    recurringExpenseRepository = recurringRepo,
                    scheduleRepository = scheduleRepo,
                    addOrUpdateExpenseUseCase = AddOrUpdateExpenseUseCase(expenseRepo),
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subRepo, scheduleRepo),
                    createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(instRepo, scheduleRepo),
                    getState = { state },
                    refresh = { },
                )

            actions.updateInstallment(
                installmentId = "inst-1",
                name = "Laptop Pro",
                amountCents = 480_00L,
                totalInstallments = 4,
                categoryId = "cat-tech",
                creditCardId = "card-15",
            )

            val allSchedules = scheduleRepo.byDateRange(LocalDate(2026, 1, 1), LocalDate(2026, 12, 31))
            assertEquals(1, allSchedules.count { YearMonth.fromDate(it.dueDate) == YearMonth(2026, 5) })
            assertEquals(1, allSchedules.count { YearMonth.fromDate(it.dueDate) == YearMonth(2026, 6) })
            assertEquals(1, allSchedules.count { YearMonth.fromDate(it.dueDate) == YearMonth(2026, 7) })
            assertEquals(1, allSchedules.count { YearMonth.fromDate(it.dueDate) == YearMonth(2026, 8) })

            val augSchedule = allSchedules.single { YearMonth.fromDate(it.dueDate) == YearMonth(2026, 8) }
            assertEquals(LocalDate(2026, 8, 15), augSchedule.dueDate)
            assertEquals(120_00L, augSchedule.amountCents)
            assertEquals(ScheduleStatus.DUE, augSchedule.status)
        }
}

private class FakeExpenseRepo : ExpenseRepository {
    private val items = mutableListOf<Expense>()

    override suspend fun upsert(expense: Expense) {
        items.removeAll { it.id == expense.id }
        items += expense
    }

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
    }

    override suspend fun getById(id: String): Expense? = items.firstOrNull { it.id == id }

    override suspend fun byMonth(yearMonth: YearMonth): List<Expense> = items.filter { YearMonth.fromDate(it.occurredAt) == yearMonth }

    override suspend fun byMonthPaged(
        yearMonth: YearMonth,
        limit: Long,
        offset: Long,
    ): List<Expense> = byMonth(yearMonth)

    override suspend fun search(
        yearMonth: YearMonth,
        categoryId: String?,
        query: String?,
    ): List<Expense> = byMonth(yearMonth)

    override suspend fun deleteFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
    ) = Unit

    override suspend fun deleteRecurringFromOccurrence(
        expenseId: String,
        occurrenceDate: LocalDate,
        seriesId: String,
        lastActiveMonth: YearMonth,
    ) {
        items.removeAll {
            it.recurrenceSeriesId == seriesId && (it.id == expenseId || it.occurredAt > occurrenceDate)
        }
    }

    override suspend fun updateFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
        newTemplate: Expense,
    ) = Unit

    override suspend fun monthlySpentByCategory(yearMonth: YearMonth): Map<String, Long> = emptyMap()

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = 0L
}

private class FakeSubscriptionRepo : SubscriptionRepository {
    private val items = mutableListOf<Subscription>()

    override suspend fun upsert(subscription: Subscription) {
        items.removeAll { it.id == subscription.id }
        items += subscription
    }

    override suspend fun deactivate(id: String) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(active = false)
    }

    override suspend fun list(): List<Subscription> = items.toList()

    override suspend fun listActive(): List<Subscription> = items.filter { it.active }
}

private class FakeInstallmentRepo : InstallmentRepository {
    private val items = mutableListOf<InstallmentPlan>()

    override suspend fun upsert(plan: InstallmentPlan) {
        items.removeAll { it.id == plan.id }
        items += plan
    }

    override suspend fun deactivate(id: String) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) items[index] = items[index].copy(active = false)
    }

    override suspend fun list(): List<InstallmentPlan> = items.toList()

    override suspend fun listActive(): List<InstallmentPlan> = items.filter { it.active }
}

private class FakeRecurringExpenseRepo : RecurringExpenseRepository {
    private val items = mutableMapOf<String, RecurringExpenseSeries>()

    override suspend fun upsert(series: RecurringExpenseSeries) {
        items[series.id] = series
    }

    override suspend fun findById(id: String): RecurringExpenseSeries? = items[id]

    override suspend fun activeForMonth(yearMonth: YearMonth): List<RecurringExpenseSeries> =
        items.values.filter {
            it.startYearMonth <= yearMonth && (it.endYearMonth == null || it.endYearMonth >= yearMonth)
        }

    override suspend fun endBefore(
        id: String,
        lastActiveMonth: YearMonth,
    ) {
        items[id]?.let { items[id] = it.copy(active = false, endYearMonth = lastActiveMonth) }
    }
}

private class FakeScheduleRepo : ScheduleRepository {
    val deletedFromDates = mutableListOf<LocalDate>()
    private val items = mutableListOf<PaymentScheduleItem>()

    override suspend fun upsert(item: PaymentScheduleItem) {
        items.removeAll { it.id == item.id }
        items += item
    }

    override suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<PaymentScheduleItem> = items.filter { it.dueDate in from..to }

    override suspend fun findByRefAndDate(
        refId: String,
        dueDate: LocalDate,
    ): PaymentScheduleItem? = items.firstOrNull { it.refId == refId && it.dueDate == dueDate }

    override suspend fun findById(id: String): PaymentScheduleItem? = items.firstOrNull { it.id == id }

    override suspend fun deleteByRefAndKindFromDate(
        refId: String,
        kind: ScheduleKind,
        fromDateInclusive: LocalDate,
    ) {
        deletedFromDates += fromDateInclusive
        items.removeAll {
            it.refId == refId &&
                it.kind == kind &&
                it.dueDate >= fromDateInclusive &&
                it.status == ScheduleStatus.DUE
        }
    }

    override suspend fun markStatus(
        id: String,
        status: ScheduleStatus,
        paidAtIso: String?,
    ) = Unit

    override suspend fun commitmentsForMonth(yearMonth: YearMonth): Long = 0L
}
