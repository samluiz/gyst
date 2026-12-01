package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.app.GystThemePreset
import com.samluiz.gyst.domain.model.BudgetAllocation
import com.samluiz.gyst.domain.model.BudgetMonth
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.repository.BudgetRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.presentation.normalizeThemeMode
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class FinancialAnalyticsTest {
    private fun expense(
        id: String,
        date: LocalDate,
        cents: Long,
        categoryId: String = "cat-food",
        note: String? = null,
        method: PaymentMethod = PaymentMethod.PIX,
        cardId: String? = null,
    ) = Expense(
        id = id,
        occurredAt = date,
        amountCents = cents,
        categoryId = categoryId,
        note = note,
        paymentMethod = method,
        createdAt = Instant.parse("2026-07-01T10:00:00Z"),
        creditCardId = cardId,
    )

    @Test
    fun computeCategoryDriftCalculatesPositiveAndNegativeDriftAgainstTrailingMonths() {
        val current =
            listOf(
                expense("e1", LocalDate(2026, 7, 10), 150_000L, categoryId = "food"),
                expense("e2", LocalDate(2026, 7, 12), 40_000L, categoryId = "transport"),
            )
        val trailing =
            listOf(
                listOf(
                    expense("t1", LocalDate(2026, 6, 5), 100_000L, categoryId = "food"),
                    expense("t2", LocalDate(2026, 6, 8), 50_000L, categoryId = "transport"),
                ),
                listOf(
                    expense("t3", LocalDate(2026, 5, 5), 100_000L, categoryId = "food"),
                    expense("t4", LocalDate(2026, 5, 8), 50_000L, categoryId = "transport"),
                ),
            )

        val drift = FinancialAnalytics.computeCategoryDrift(current, trailing)
        assertEquals(50, drift["food"]?.driftPercent)
        assertEquals(100_000L, drift["food"]?.trailingAverageCents)
        assertEquals(-20, drift["transport"]?.driftPercent)
        assertEquals(50_000L, drift["transport"]?.trailingAverageCents)
    }

    @Test
    fun computeDailyBurnSeriesComputesCumulativeIdealAndBaselineWithFutureNull() {
        val ym = YearMonth(2026, 7)
        val today = LocalDate(2026, 7, 10)
        val current =
            listOf(
                expense("e1", LocalDate(2026, 7, 1), 10_000L),
                expense("e2", LocalDate(2026, 7, 5), 25_000L),
            )
        val prev =
            listOf(
                expense("p1", LocalDate(2026, 6, 1), 20_000L),
                expense("p2", LocalDate(2026, 6, 5), 10_000L),
            )

        val series =
            FinancialAnalytics.computeDailyBurnSeries(
                yearMonth = ym,
                today = today,
                monthlyTargetCents = 310_000L,
                currentMonthExpenses = current,
                trailingMonthsExpenses = listOf(prev),
            )

        assertEquals(31, series.size)
        assertEquals(10_000L, series[0].actualCumulativeCents)
        assertEquals(10_000L, series[0].idealTargetCents)
        assertEquals(20_000L, series[0].avgBaselineCents)

        assertEquals(35_000L, series[4].actualCumulativeCents)
        assertEquals(50_000L, series[4].idealTargetCents)
        assertEquals(30_000L, series[4].avgBaselineCents)

        assertEquals(35_000L, series[9].actualCumulativeCents) // day 10 == today
        assertNull(series[10].actualCumulativeCents) // day 11 is in the future
        assertEquals(310_000L, series.last().idealTargetCents)
    }

    @Test
    fun detectOpenFinanceInstallmentsFindsActivePlansAndSkipsCompletedOrTracked() {
        val currentMonth = YearMonth(2026, 7)
        val expenses =
            listOf(
                expense(
                    id = "e1",
                    date = LocalDate(2026, 7, 8),
                    cents = 35_000L,
                    note = "Mercado Livre (3/10)",
                    method = PaymentMethod.CREDIT,
                    cardId = "card-1",
                ),
                expense(
                    id = "e2",
                    date = LocalDate(2026, 7, 9),
                    cents = 15_000L,
                    note = "Amazon 10/10",
                    method = PaymentMethod.CREDIT,
                    cardId = "card-1",
                ),
                expense(
                    id = "e3",
                    date = LocalDate(2026, 7, 10),
                    cents = 50_000L,
                    note = "Notebook Dell (2/6)",
                    method = PaymentMethod.CREDIT,
                    cardId = "card-1",
                ),
            )
        val existingPlans =
            listOf(
                InstallmentPlan(
                    id = "plan-1",
                    name = "Notebook Dell",
                    totalInstallments = 6,
                    totalAmountCents = 300_000L,
                    monthlyAmountCents = 50_000L,
                    startYearMonth = YearMonth(2026, 6),
                    endYearMonth = YearMonth(2026, 11),
                    categoryId = "cat-food",
                    active = true,
                ),
            )

        val detected = FinancialAnalytics.detectOpenFinanceInstallments(expenses, existingPlans, currentMonth)
        assertEquals(1, detected.size)
        val candidate = detected.first()
        assertEquals("Mercado Livre", candidate.name)
        assertEquals(35_000L, candidate.monthlyAmountCents)
        assertEquals(3, candidate.currentInstallment)
        assertEquals(10, candidate.totalInstallments)
        assertEquals(YearMonth(2026, 5), candidate.startYearMonth)
        assertEquals(YearMonth(2027, 2), candidate.endYearMonth)
        assertEquals(8, candidate.remainingInstallments)
    }

    @Test
    fun computeOpenCardBillsUsesCycleBoundaryAndPrefersLivePluggyBalance() {
        val today = LocalDate(2026, 7, 15)
        val cards =
            listOf(
                CreditCard("card-nu", "Nubank", closingDay = 25, dueDay = 5, active = true),
                CreditCard("card-itau", "Itaú", closingDay = 10, dueDay = 20, active = true),
            )
        val expenses =
            listOf(
                // Inside Nubank cycle (Jun 25..Jul 15)
                expense("e1", LocalDate(2026, 7, 2), 40_000L, method = PaymentMethod.CREDIT, cardId = "card-nu"),
                // Before Nubank cycle (Jun 20) — excluded
                expense("e2", LocalDate(2026, 6, 20), 99_000L, method = PaymentMethod.CREDIT, cardId = "card-nu"),
                // Inside Itaú cycle (Jul 10..Jul 15)
                expense("e3", LocalDate(2026, 7, 12), 25_000L, method = PaymentMethod.CREDIT, cardId = "card-itau"),
            )
        val openFinanceAccounts =
            listOf(
                OpenFinanceAccount(
                    id = "acc-nu",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    name = "Nubank",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 82_500L,
                    enabled = true,
                    mappedCreditCardId = "card-nu",
                ),
            )

        val bills = FinancialAnalytics.computeOpenCardBills(cards, expenses, openFinanceAccounts, today)
        assertEquals(2, bills.size)

        val nu = bills.first { it.cardId == "card-nu" }
        assertEquals(40_000L, nu.cycleSpendCents)
        assertEquals(82_500L, nu.liveBalanceCents)
        assertEquals(82_500L, nu.displayAmountCents)
        assertEquals(10, nu.daysUntilClosing) // Jul 25 - Jul 15

        val itau = bills.first { it.cardId == "card-itau" }
        assertEquals(25_000L, itau.cycleSpendCents)
        assertNull(itau.liveBalanceCents)
        assertEquals(25_000L, itau.displayAmountCents)
        assertEquals(5, itau.daysUntilDue) // Jul 20 - Jul 15
    }

    @Test
    fun themePresetAndNormalizeThemeModeSupportAllSixPresetsAndLegacyAliases() {
        assertEquals(6, GystThemePreset.entries.size)
        assertEquals(GystThemePreset.OBSIDIAN_BRASS, GystThemePreset.fromId("dark"))
        assertEquals(GystThemePreset.PAPER_EDITORIAL, GystThemePreset.fromId("light"))
        assertEquals(GystThemePreset.OLED_PITCH, GystThemePreset.fromId("amoled"))
        assertEquals(GystThemePreset.MIDNIGHT_SLATE, GystThemePreset.fromId("midnight_slate"))
        assertEquals(GystThemePreset.MATCHA_SAGE, GystThemePreset.fromId("matcha_sage"))
        assertEquals(GystThemePreset.NORDIC_ESPRESSO, GystThemePreset.fromId("nordic_espresso"))

        assertEquals("obsidian_brass", normalizeThemeMode("dark"))
        assertEquals("obsidian_brass", normalizeThemeMode("system"))
        assertEquals("paper_editorial", normalizeThemeMode("light"))
        assertEquals("oled_pitch", normalizeThemeMode("amoled"))
        assertEquals("matcha_sage", normalizeThemeMode("matcha_sage"))
        assertEquals("obsidian_brass", normalizeThemeMode("unknown_theme"))
    }

    @Test
    fun monthlySummaryUsesMaxOfLoggedAndPlannedIncomeOnCurrentMonthAndRawRealityOnPastMonth() =
        runTest {
            val todayMonth = YearMonth.fromDate(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date)
            val pastMonth = todayMonth.plusMonths(-2)
            val created = Instant.parse("2026-07-01T00:00:00Z")
            val budgets =
                mapOf(
                    todayMonth to BudgetMonth("b-now", todayMonth, 800_000L, created),
                    pastMonth to BudgetMonth("b-past", pastMonth, 800_000L, created),
                )
            val loggedByMonth =
                mapOf(
                    // Small refund before salary arrives
                    todayMonth to 12_000L,
                    // Actual received income in completed past month
                    pastMonth to 650_000L,
                )

            val useCase =
                ComputeMonthlySummaryUseCase(
                    budgetRepository = StubBudgetRepository(budgets),
                    expenseRepository = StubExpenseRepository(),
                    scheduleRepository = StubScheduleRepository(),
                    incomeRepository = StubIncomeRepository(loggedByMonth),
                )

            val currentSummary = useCase(todayMonth)
            assertEquals(800_000L, currentSummary.totalIncomeCents)
            assertEquals(12_000L, currentSummary.loggedIncomeCents)
            assertEquals(800_000L, currentSummary.plannedIncomeCents)

            val pastSummary = useCase(pastMonth)
            assertEquals(650_000L, pastSummary.totalIncomeCents)
            assertEquals(650_000L, pastSummary.loggedIncomeCents)
            assertEquals(800_000L, pastSummary.plannedIncomeCents)
            assertTrue(pastSummary.remainingTotalCents == 650_000L)
        }
}

private class StubBudgetRepository(
    private val budgets: Map<YearMonth, BudgetMonth>,
) : BudgetRepository {
    override suspend fun createOrUpdateMonth(
        yearMonth: YearMonth,
        incomeCents: Long,
    ): BudgetMonth = BudgetMonth("b-$yearMonth", yearMonth, incomeCents, Instant.parse("2026-07-01T00:00:00Z"))

    override suspend fun findByYearMonth(yearMonth: YearMonth): BudgetMonth? = budgets[yearMonth]

    override suspend fun setAllocations(
        budgetMonthId: String,
        allocations: List<BudgetAllocation>,
    ) = Unit

    override suspend fun allocationsByBudgetMonth(budgetMonthId: String): List<BudgetAllocation> = emptyList()

    override suspend fun listMonths(): List<YearMonth> = budgets.keys.toList()
}

private class StubExpenseRepository : ExpenseRepository {
    override suspend fun upsert(expense: Expense) = Unit

    override suspend fun delete(id: String) = Unit

    override suspend fun getById(id: String): Expense? = null

    override suspend fun byMonth(yearMonth: YearMonth): List<Expense> = emptyList()

    override suspend fun byMonthPaged(
        yearMonth: YearMonth,
        limit: Long,
        offset: Long,
    ): List<Expense> = emptyList()

    override suspend fun search(
        yearMonth: YearMonth,
        categoryId: String?,
        query: String?,
    ): List<Expense> = emptyList()

    override suspend fun deleteFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
    ) = Unit

    override suspend fun deleteRecurringFromOccurrence(
        expenseId: String,
        occurrenceDate: LocalDate,
        seriesId: String,
        lastActiveMonth: YearMonth,
    ) = Unit

    override suspend fun updateFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
        newTemplate: Expense,
    ) = Unit

    override suspend fun monthlySpentByCategory(yearMonth: YearMonth): Map<String, Long> = emptyMap()

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = 0L
}

private class StubScheduleRepository : ScheduleRepository {
    override suspend fun upsert(item: PaymentScheduleItem) = Unit

    override suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<PaymentScheduleItem> = emptyList()

    override suspend fun findByRefAndDate(
        refId: String,
        dueDate: LocalDate,
    ): PaymentScheduleItem? = null

    override suspend fun findById(id: String): PaymentScheduleItem? = null

    override suspend fun deleteByRefAndKindFromDate(
        refId: String,
        kind: ScheduleKind,
        fromDateInclusive: LocalDate,
    ) = Unit

    override suspend fun markStatus(
        id: String,
        status: ScheduleStatus,
        paidAtIso: String?,
    ) = Unit

    override suspend fun commitmentsForMonth(yearMonth: YearMonth): Long = 0L
}

private class StubIncomeRepository(
    private val totals: Map<YearMonth, Long>,
) : IncomeRepository {
    override suspend fun upsert(entry: IncomeEntry) = Unit

    override suspend fun delete(id: String) = Unit

    override suspend fun getById(id: String): IncomeEntry? = null

    override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> = emptyList()

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = totals[yearMonth] ?: 0L
}
