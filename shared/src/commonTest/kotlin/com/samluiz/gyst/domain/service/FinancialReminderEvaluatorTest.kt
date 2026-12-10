package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class FinancialReminderEvaluatorTest {
    @Test
    fun quietHoursSuppressAllNotifications() {
        val input =
            baseInput(
                today = LocalDate(2026, 12, 7),
                currentHour = 23,
                discretionarySpendCents = 250_000L,
                variableBudgetTargetCents = 200_000L,
            )
        assertTrue(FinancialReminderEvaluator.evaluate(input).isEmpty())
    }

    @Test
    fun dueRemindersFireAtD2AndD0AndDeduplicate() {
        val today = LocalDate(2026, 12, 6)
        val bill =
            OpenCardBillSummary(
                cardId = "card-nu",
                cardName = "Nubank",
                closingDay = 26,
                dueDay = 8,
                cycleSpendCents = 200_000L,
                liveBalanceCents = 200_000L,
                daysUntilClosing = 20,
                daysUntilDue = 2,
                openBillAmountCents = 200_000L,
                dueDate = LocalDate(2026, 12, 8),
                isPaid = false,
            )
        val sub =
            Subscription(
                id = "sub-1",
                name = "Internet",
                amountCents = 10_000L,
                billingDay = 6,
                categoryId = "cat-home",
                startYearMonth = YearMonth(2026, 12),
                active = true,
            )
        val dueToday =
            PaymentScheduleItem(
                id = "sch-1",
                kind = ScheduleKind.SUBSCRIPTION,
                refId = "sub-1",
                categoryId = "cat-home",
                dueDate = today,
                amountCents = 10_000L,
                status = ScheduleStatus.DUE,
            )

        val first =
            FinancialReminderEvaluator.evaluate(
                baseInput(
                    today = today,
                    currentHour = 10,
                    openCardBills = listOf(bill),
                    dueSchedules = listOf(dueToday),
                    subscriptionsById = mapOf(sub.id to sub),
                ),
            )
        assertEquals(2, first.size)
        assertTrue(first.all { it.category == FinancialNotificationCategory.DUE_REMINDER })

        val second =
            FinancialReminderEvaluator.evaluate(
                baseInput(
                    today = today,
                    currentHour = 15,
                    alreadySentKeys = first.map { it.dedupKey }.toSet(),
                    openCardBills = listOf(bill),
                    dueSchedules = listOf(dueToday),
                    subscriptionsById = mapOf(sub.id to sub),
                ),
            )
        assertTrue(second.isEmpty())
    }

    @Test
    fun variableCap80PercentWeeklyDigestCycleTurnoverAndPlannedIncomeFireAsExpected() {
        val mondayCycleStart = LocalDate(2026, 12, 7) // Monday
        val plannedSalary =
            PlannedIncome(
                id = "pi-sal",
                name = "Salário",
                amountCents = 800_000L,
                recurringMonthly = true,
                expectedDay = 7,
                startYearMonth = YearMonth(2026, 12),
                createdAt = Instant.parse("2026-12-01T00:00:00Z"),
            )
        val results =
            FinancialReminderEvaluator.evaluate(
                baseInput(
                    today = mondayCycleStart,
                    cycleStart = mondayCycleStart,
                    cycleEnd = LocalDate(2026, 12, 29),
                    currentHour = 9,
                    discretionarySpendCents = 170_000L,
                    variableBudgetTargetCents = 200_000L,
                    weeklySpendCents = 95_000L,
                    plannedIncomes = listOf(plannedSalary),
                    freedThisCycleCents = 137_200L,
                    endedInstallmentsCount = 3,
                ),
            )
        val categories = results.map { it.category }.toSet()
        assertTrue(FinancialNotificationCategory.PACE_AND_CAP in categories)
        assertTrue(FinancialNotificationCategory.WEEKLY_DIGEST in categories)
        assertTrue(FinancialNotificationCategory.CYCLE_TURNOVER in categories)
        assertTrue(FinancialNotificationCategory.PLANNED_INCOME in categories)
    }

    @Test
    fun cycleSpendBreakdownAndCategoryInstallmentSplitSeparateOldInstallmentsFromNewSpend() {
        val now = Instant.parse("2026-12-05T12:00:00Z")
        val cats =
            listOf(
                Category("cat-home", "Moradia", CategoryType.FIXED),
                Category("cat-pets", "Pets", CategoryType.VARIABLE),
            )
        val evoPlan =
            InstallmentPlan(
                id = "inst-evo",
                name = "Evo",
                totalInstallments = 2,
                totalAmountCents = 134_490L,
                monthlyAmountCents = 67_245L,
                startYearMonth = YearMonth(2026, 12),
                endYearMonth = YearMonth(2027, 1),
                categoryId = "cat-pets",
                active = true,
            )
        val expenses =
            listOf(
                Expense(
                    id = "e-rent",
                    occurredAt = LocalDate(2026, 12, 1),
                    amountCents = 200_000L,
                    categoryId = "cat-home",
                    merchant = "Renascer Imóveis",
                    paymentMethod = PaymentMethod.PIX,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = now,
                ),
                Expense(
                    id = "e-evo",
                    occurredAt = LocalDate(2026, 12, 4),
                    amountCents = 67_245L,
                    categoryId = "cat-pets",
                    merchant = "Evo 1/2",
                    paymentMethod = PaymentMethod.CREDIT,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = now,
                ),
                Expense(
                    id = "e-racao",
                    occurredAt = LocalDate(2026, 12, 5),
                    amountCents = 20_325L,
                    categoryId = "cat-pets",
                    merchant = "Petz Ração",
                    paymentMethod = PaymentMethod.CREDIT,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = now,
                ),
            )

        val breakdown =
            FinancialAnalytics.computeCycleSpendBreakdown(
                expenses = expenses,
                installments = listOf(evoPlan),
                categories = cats,
            )
        assertEquals(267_245L, breakdown.contractedCents)
        assertEquals(20_325L, breakdown.discretionaryCents)

        val splits =
            FinancialAnalytics.computeCategoryInstallmentSplit(
                expenses = expenses,
                installments = listOf(evoPlan),
            )
        val petsSplit = splits["cat-pets"]
        assertEquals(20_325L, petsSplit?.newSpendCents)
        assertEquals(67_245L, petsSplit?.installmentCents)
    }

    private fun baseInput(
        today: LocalDate,
        currentHour: Int,
        cycleStart: LocalDate = LocalDate(2026, 11, 27),
        cycleEnd: LocalDate = LocalDate(2026, 12, 29),
        alreadySentKeys: Set<String> = emptySet(),
        discretionarySpendCents: Long = 0L,
        variableBudgetTargetCents: Long? = null,
        weeklySpendCents: Long = 0L,
        openCardBills: List<OpenCardBillSummary> = emptyList(),
        dueSchedules: List<PaymentScheduleItem> = emptyList(),
        subscriptionsById: Map<String, Subscription> = emptyMap(),
        plannedIncomes: List<PlannedIncome> = emptyList(),
        freedThisCycleCents: Long = 0L,
        endedInstallmentsCount: Int = 0,
    ): FinancialReminderEvaluationInput =
        FinancialReminderEvaluationInput(
            today = today,
            currentHour = currentHour,
            activeCycleMonth = YearMonth(2026, 12),
            cycleStart = cycleStart,
            cycleEnd = cycleEnd,
            preferences = NotificationPreferences(),
            alreadySentKeys = alreadySentKeys,
            languageCode = "pt",
            summary =
                MonthlySummary(
                    yearMonth = YearMonth(2026, 12),
                    totalIncomeCents = 1_000_000L,
                    plannedTotalCents = 0L,
                    spentTotalCents = 400_000L,
                    remainingTotalCents = 600_000L,
                    commitmentsCents = 0L,
                    perCategory = emptyList(),
                ),
            previousCycleSummary =
                MonthlySummary(
                    yearMonth = YearMonth(2026, 11),
                    totalIncomeCents = 1_000_000L,
                    plannedTotalCents = 0L,
                    spentTotalCents = 800_000L,
                    remainingTotalCents = 200_000L,
                    commitmentsCents = 0L,
                    perCategory = emptyList(),
                ),
            discretionarySpendCents = discretionarySpendCents,
            variableBudgetTargetCents = variableBudgetTargetCents,
            weeklySpendCents = weeklySpendCents,
            openCardBills = openCardBills,
            dueSchedules = dueSchedules,
            subscriptionsById = subscriptionsById,
            plannedIncomes = plannedIncomes,
            freedThisCycleCents = freedThisCycleCents,
            endedInstallmentsCount = endedInstallmentsCount,
        )
}
