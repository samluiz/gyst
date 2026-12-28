package com.samluiz.gyst.demo

import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.SeedDataInitializer
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.monthBounds
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.time.Instant

/**
 * Payday cycle that keeps [today] well inside the cycle, with upcoming bills still to come. A fixed
 * payday would leave the demo empty for anyone who opens it right after the cycle turns.
 */
internal fun demoCycleConfig(today: LocalDate): FinancialCycleConfig =
    FinancialCycleConfig(
        mode = BudgetCycleMode.CUSTOM_DAY,
        customDay = if (today.day in 13..25) today.day - 12 else LATE_PAYDAY,
    )

/** Fills [ledger] with a fictional household: three closed cycles plus the one that contains [today]. */
internal class DemoSeed(
    private val ledger: InMemoryLedger,
    private val today: LocalDate,
    private val now: Instant,
    private val languageCode: String,
) {
    private val cycleConfig = demoCycleConfig(today)
    private val currentCycle = FinancialCycle.cycleMonthForDate(today, cycleConfig)
    private val historyCycles = (HISTORY_CYCLES downTo 1).map { currentCycle.plusMonths(-it) }
    private val upsertSubscription = UpsertSubscriptionUseCase(ledger.subscriptions, ledger.schedule)
    private val createInstallmentPlan = CreateInstallmentPlanUseCase(ledger.installments, ledger.schedule)
    private var nextId = 0

    /** Days of the month, all after today within the current cycle, for the bills still to be paid. */
    private val upcomingDays: IntRange =
        when (today.day) {
            in 1..12 -> today.day + 1 until LATE_PAYDAY
            in 13..25 -> today.day + 1..28
            else -> 2..17
        }

    suspend fun populate() {
        seedSettings()
        seedCards()
        seedIncome()
        seedBills()
        seedInstallments()
        seedPlannedExpense()
        historyCycles.forEachIndexed { cycleIndex, cycle ->
            seedVariableExpenses(cycle) { itemIndex -> HISTORY_PERCENT[(cycleIndex + itemIndex) % HISTORY_PERCENT.size] }
        }
        seedVariableExpenses(currentCycle) { 100 }
        seedSavings()
    }

    private suspend fun seedSettings() {
        with(ledger.settings) {
            setString("app.language", languageCode)
            setString("app.onboarding_completed", "true")
            setString(FinanceSettingKeys.CYCLE_MODE, cycleConfig.mode.id)
            setString(FinanceSettingKeys.CYCLE_CUSTOM_DAY, cycleConfig.customDay.toString())
        }
        SeedDataInitializer(ledger.categories, ledger.settings, ledger.budgets, now = { now }).ensureSeedData()
    }

    private suspend fun seedCards() {
        ledger.creditCards.upsert(card(CARD_BLUE_ID, DemoLabel.CARD_BLUE, dueDay = upcomingDay(3)))
        ledger.creditCards.upsert(card(CARD_GREEN_ID, DemoLabel.CARD_GREEN, dueDay = upcomingDay(4)))
    }

    private fun card(
        id: String,
        label: DemoLabel,
        dueDay: Int,
    ) = CreditCard(id = id, name = label.localized(), closingDay = (dueDay + 28 - 7 - 1) % 28 + 1, dueDay = dueDay)

    private suspend fun seedIncome() {
        ledger.plannedIncomes.upsert(
            PlannedIncome(
                id = "demo_income_plan",
                name = DemoLabel.SALARY.localized(),
                amountCents = SALARY_CENTS,
                recurringMonthly = true,
                expectedDay = cycleConfig.customDay,
                startYearMonth = historyCycles.first(),
                createdAt = now,
            ),
        )
        (historyCycles + currentCycle).forEach { cycle ->
            ledger.budgets.createOrUpdateMonth(cycle, SALARY_CENTS)
            receiveIncome(DemoLabel.SALARY, SALARY_CENTS, cycle, FinancialCycle.bounds(cycle, cycleConfig).first)
        }
        val payday = FinancialCycle.bounds(currentCycle, cycleConfig).first
        receiveIncome(DemoLabel.FREELANCE, 85_000L, currentCycle, payday.plus(DatePeriod(days = 4)))
    }

    private suspend fun receiveIncome(
        label: DemoLabel,
        amountCents: Long,
        cycle: YearMonth,
        date: LocalDate,
    ) {
        ledger.incomes.upsert(
            IncomeEntry(
                id = newId("income"),
                receivedAt = date,
                amountCents = amountCents,
                description = label.localized(),
                kind = IncomeKind.INCOME,
                createdAt = now,
                cycleYearMonth = cycle,
            ),
        )
    }

    private suspend fun seedBills() {
        val paidDay =
            when (today.day) {
                in 1..12 -> today.day.coerceAtMost(5)
                in 13..25 -> today.day - 10
                else -> 1
            }
        bill("demo_bill_rent", DemoLabel.RENT, 185_000L, paidDay, "cat_moradia", paidThisCycle = true)
        bill("demo_bill_gym", DemoLabel.GYM, 9_990L, paidDay, "cat_saude", paidThisCycle = true)
        bill("demo_bill_power", DemoLabel.POWER, 16_840L, upcomingDay(0), "cat_moradia")
        bill("demo_bill_internet", DemoLabel.INTERNET, 10_990L, upcomingDay(1), "cat_moradia")
        bill("demo_bill_mobile", DemoLabel.MOBILE, 5_490L, upcomingDay(2), "cat_assinaturas")
        bill("demo_bill_streaming", DemoLabel.STREAMING, 3_990L, upcomingDay(3), "cat_assinaturas", cardId = CARD_BLUE_ID)
    }

    private suspend fun bill(
        id: String,
        label: DemoLabel,
        amountCents: Long,
        billingDay: Int,
        categoryId: String,
        paidThisCycle: Boolean = false,
        cardId: String? = null,
    ) {
        val firstCycle = historyCycles.first()
        upsertSubscription(
            Subscription(
                id = id,
                name = label.localized(),
                amountCents = amountCents,
                billingDay = billingDay,
                categoryId = categoryId,
                active = true,
                startYearMonth = firstCycle,
                billingMode = if (cardId == null) SubscriptionBillingMode.ACCOUNT else SubscriptionBillingMode.CARD,
                creditCardId = cardId,
            ),
            monthsAhead = HISTORY_CYCLES + 1,
            scheduleStartYearMonth = firstCycle,
        )
        if (paidThisCycle) {
            // Paid right after every payday, so each cycle starts with the same step in the spending curve.
            (historyCycles + currentCycle).forEach { cycle ->
                settle(id, cycle, label, cardId, paidOn = FinancialCycle.bounds(cycle, cycleConfig).first.plus(DatePeriod(days = 1)))
            }
        } else {
            historyCycles.forEach { settle(id, it, label, cardId) }
        }
    }

    private suspend fun seedInstallments() {
        installment("demo_plan_laptop", DemoLabel.LAPTOP, 10, 28_990L, startOffset = -5, "cat_compras", CARD_BLUE_ID)
        installment("demo_plan_sofa", DemoLabel.SOFA, 6, 21_500L, startOffset = -3, "cat_moradia", CARD_GREEN_ID)
    }

    private suspend fun installment(
        id: String,
        label: DemoLabel,
        count: Int,
        monthlyCents: Long,
        startOffset: Int,
        categoryId: String,
        cardId: String,
    ) {
        val start = currentCycle.plusMonths(startOffset)
        createInstallmentPlan(
            InstallmentPlan(
                id = id,
                name = label.localized(),
                totalInstallments = count,
                totalAmountCents = monthlyCents * count,
                monthlyAmountCents = monthlyCents,
                startYearMonth = start,
                endYearMonth = start.plusMonths(count - 1),
                categoryId = categoryId,
                active = true,
                creditCardId = cardId,
            ),
            dueDayOfMonth = upcomingDay(3),
        )
        (startOffset until 0).map(currentCycle::plusMonths).forEach { settle(id, it, label, cardId) }
    }

    /** Marks the [refId] item of [cycle] as paid and records the matching expense, as the app does. */
    private suspend fun settle(
        refId: String,
        cycle: YearMonth,
        label: DemoLabel,
        cardId: String?,
        paidOn: LocalDate? = null,
    ) {
        val item = ledger.schedule.commitmentsOf(cycle).first { it.refId == refId }
        ledger.schedule.markStatus(item.id, ScheduleStatus.PAID, now.toString())
        spend(
            label = label,
            amountCents = item.amountCents,
            categoryId = item.categoryId,
            date = paidOn ?: minOf(item.dueDate, today),
            cardId = cardId,
            scheduleItemId = item.id,
        )
    }

    private suspend fun seedPlannedExpense() {
        val dueDate = FinancialCycle.bounds(currentCycle.plusMonths(2), cycleConfig).first.plus(DatePeriod(days = 9))
        val planned =
            PlannedExpense(
                id = "demo_planned_insurance",
                name = DemoLabel.CAR_INSURANCE.localized(),
                amountCents = 124_000L,
                dueDate = dueDate,
                categoryId = "cat_transporte",
                createdAt = now,
            )
        ledger.plannedExpenses.upsert(planned)
        ledger.schedule.upsert(
            PaymentScheduleItem(
                id = "demo_schedule_insurance",
                kind = ScheduleKind.PLANNED,
                refId = planned.id,
                categoryId = planned.categoryId,
                dueDate = dueDate,
                amountCents = planned.amountCents,
                status = ScheduleStatus.DUE,
            ),
        )
    }

    private suspend fun seedVariableExpenses(
        cycle: YearMonth,
        percentOf: (itemIndex: Int) -> Int,
    ) {
        val (start, end) = FinancialCycle.bounds(cycle, cycleConfig)
        val lastDay = (end.toEpochDays() - start.toEpochDays()).toInt()
        VARIABLE_EXPENSES.forEachIndexed { index, template ->
            val date = start.plus(DatePeriod(days = lastDay * index / VARIABLE_EXPENSES.lastIndex))
            if (date > today) return
            spend(
                label = template.label,
                amountCents = template.amountCents * percentOf(index) / 100,
                categoryId = template.categoryId,
                date = date,
                cardId = template.cardId,
                method = template.method,
            )
        }
    }

    private suspend fun spend(
        label: DemoLabel,
        amountCents: Long,
        categoryId: String,
        date: LocalDate,
        cardId: String?,
        method: PaymentMethod = if (cardId == null) PaymentMethod.PIX else PaymentMethod.CREDIT,
        scheduleItemId: String? = null,
    ) {
        ledger.expenses.upsert(
            Expense(
                id = newId("expense"),
                occurredAt = date,
                amountCents = amountCents,
                categoryId = categoryId,
                note = label.localized(),
                merchant = label.localized(),
                paymentMethod = method,
                createdAt = now,
                scheduleItemId = scheduleItemId,
                creditCardId = cardId,
            ),
        )
    }

    private suspend fun seedSavings() {
        goal("demo_goal_emergency", DemoLabel.EMERGENCY_GOAL, GoalCategory.EMERGENCY_FUND, 2_000_000L, percentBps = 1_000, priority = 1)
        goal("demo_goal_trip", DemoLabel.TRIP_GOAL, GoalCategory.TRAVEL, 600_000L, percentBps = 500, priority = 2)
        reserve("demo_reserve_emergency", DemoLabel.EMERGENCY_RESERVE, ReserveKind.INVESTMENT, 1_240_000L, "demo_goal_emergency")
        reserve("demo_reserve_trip", DemoLabel.TRIP_RESERVE, ReserveKind.PIGGY_BANK, 215_000L, "demo_goal_trip")
    }

    private suspend fun goal(
        id: String,
        label: DemoLabel,
        category: GoalCategory,
        targetCents: Long,
        percentBps: Int,
        priority: Int,
    ) {
        ledger.savings.upsertGoal(
            SavingsGoal(
                id = id,
                name = label.localized(),
                category = category,
                targetAmountCents = targetCents,
                monthlyAllocationPercentBps = percentBps,
                priority = priority,
                createdAt = now,
            ),
        )
    }

    private suspend fun reserve(
        id: String,
        label: DemoLabel,
        kind: ReserveKind,
        balanceCents: Long,
        goalId: String,
    ) {
        ledger.savings.upsertReserve(
            SavingsReserve(
                id = id,
                name = label.localized(),
                kind = kind,
                source = ReserveSource.MANUAL,
                balanceCents = balanceCents,
                linkedGoalId = goalId,
                updatedAt = now,
            ),
        )
    }

    private fun upcomingDay(slot: Int): Int = upcomingDays.first + (upcomingDays.last - upcomingDays.first) * slot / 4

    private fun newId(prefix: String): String = "demo_${prefix}_${nextId++}"

    private fun DemoLabel.localized(): String = text(languageCode)
}

private suspend fun ScheduleRepository.commitmentsOf(cycle: YearMonth): List<PaymentScheduleItem> {
    // Subscriptions and installments hold one logical entry per calendar month of the cycle label.
    val (from, to) = monthBounds(cycle)
    return byDateRange(from, to)
}

private data class ExpenseTemplate(
    val label: DemoLabel,
    val amountCents: Long,
    val categoryId: String,
    val method: PaymentMethod = PaymentMethod.CREDIT,
    val cardId: String? = null,
)

private const val LATE_PAYDAY = 20
private const val HISTORY_CYCLES = 3
private const val SALARY_CENTS = 720_000L
private const val CARD_BLUE_ID = "demo_card_blue"
private const val CARD_GREEN_ID = "demo_card_green"

/** Uneven on purpose: near-equal amounts every month would be detected as recurring bills. */
private val HISTORY_PERCENT = listOf(70, 145, 105)

/** One cycle of day-to-day spending, in order. The current cycle shows only the part that already happened. */
private val VARIABLE_EXPENSES =
    listOf(
        ExpenseTemplate(DemoLabel.GROCERIES, 41_270L, "cat_mercado", PaymentMethod.DEBIT),
        ExpenseTemplate(DemoLabel.RIDE, 2_870L, "cat_transporte", cardId = CARD_BLUE_ID),
        ExpenseTemplate(DemoLabel.LUNCH, 5_460L, "cat_alimentacao", cardId = CARD_GREEN_ID),
        ExpenseTemplate(DemoLabel.FUEL, 18_000L, "cat_transporte", cardId = CARD_BLUE_ID),
        ExpenseTemplate(DemoLabel.MARKET, 8_640L, "cat_mercado", PaymentMethod.PIX),
        ExpenseTemplate(DemoLabel.CINEMA, 6_400L, "cat_lazer", cardId = CARD_GREEN_ID),
        ExpenseTemplate(DemoLabel.PHARMACY, 7_835L, "cat_saude", PaymentMethod.PIX),
        ExpenseTemplate(DemoLabel.BAKERY, 2_350L, "cat_alimentacao", PaymentMethod.DEBIT),
        ExpenseTemplate(DemoLabel.DINNER, 13_280L, "cat_alimentacao", cardId = CARD_BLUE_ID),
        ExpenseTemplate(DemoLabel.MARKET, 9_215L, "cat_mercado", PaymentMethod.PIX),
        ExpenseTemplate(DemoLabel.BOOKS, 8_990L, "cat_lazer", cardId = CARD_BLUE_ID),
        ExpenseTemplate(DemoLabel.RIDE, 3_140L, "cat_transporte", cardId = CARD_GREEN_ID),
        ExpenseTemplate(DemoLabel.CLOTHES, 15_990L, "cat_vestuario", cardId = CARD_GREEN_ID),
        ExpenseTemplate(DemoLabel.FUEL, 16_500L, "cat_transporte", cardId = CARD_BLUE_ID),
        ExpenseTemplate(DemoLabel.BAKERY, 2_780L, "cat_alimentacao", PaymentMethod.DEBIT),
        ExpenseTemplate(DemoLabel.LUNCH, 4_990L, "cat_alimentacao", cardId = CARD_GREEN_ID),
        ExpenseTemplate(DemoLabel.MARKET, 7_460L, "cat_mercado", PaymentMethod.PIX),
        ExpenseTemplate(DemoLabel.PHARMACY, 4_325L, "cat_saude", PaymentMethod.PIX),
    )
