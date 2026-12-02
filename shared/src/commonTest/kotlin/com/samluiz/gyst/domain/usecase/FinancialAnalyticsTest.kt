package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.app.GystThemePreset
import com.samluiz.gyst.domain.model.BudgetAllocation
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.BudgetMonth
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment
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
import kotlin.test.assertFalse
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
    fun computeOpenCardBillsNeverFallsBackToLiveBalanceAndSupportsMonthSwitchingAndPaidStatus() {
        val today = LocalDate(2026, 12, 1)
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        val cards =
            listOf(
                CreditCard("card-luiza", "Cartão Luiza", closingDay = 25, dueDay = 5, active = true),
                CreditCard("card-nu-gold", "Nubank Gold", closingDay = 26, dueDay = 3, active = true),
                CreditCard("card-nu-plat", "Nubank Platinum", closingDay = 1, dueDay = 8, active = true),
                CreditCard("card-caixa", "Caixa Elo", closingDay = 23, dueDay = 1, active = true),
            )
        val openFinanceAccounts =
            listOf(
                // Card with used credit limit from 21x installment, but Pluggy reports 0 bills & 0 txs -> MUST stay R$ 0,00
                OpenFinanceAccount(
                    id = "acc-luiza",
                    itemId = "item-itau",
                    institutionName = "Itaú",
                    name = "CARTAO LUIZA PREF MC GOLD",
                    number = "8486",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 388_899L,
                    enabled = true,
                    mappedCreditCardId = "card-luiza",
                ),
                OpenFinanceAccount(
                    id = "acc-nu-gold",
                    itemId = "item-nu2",
                    institutionName = "Nubank",
                    name = "gold",
                    number = "3987",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 127_730L,
                    enabled = true,
                    mappedCreditCardId = "card-nu-gold",
                ),
                OpenFinanceAccount(
                    id = "acc-nu-plat",
                    itemId = "item-nu1",
                    institutionName = "Nubank",
                    name = "platinum",
                    number = "9737",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 211_653L,
                    enabled = true,
                    mappedCreditCardId = "card-nu-plat",
                ),
                OpenFinanceAccount(
                    id = "acc-caixa",
                    itemId = "item-cx",
                    institutionName = "Caixa",
                    name = "CAIXA ELO",
                    number = "8727",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 643_090L,
                    enabled = true,
                    mappedCreditCardId = "card-caixa",
                ),
            )
        val creditBills =
            listOf(
                // Nubank Gold: Dec 2026 bill paid in full, Nov 2026 bill paid in full
                OpenFinanceCreditBill(
                    id = "bill-gold-dec",
                    accountId = "acc-nu-gold",
                    dueDate = LocalDate(2026, 12, 3),
                    closingDate = LocalDate(2026, 11, 26),
                    totalAmountCents = 300_913L,
                    payments = listOf(OpenFinanceCreditBillPayment(LocalDate(2026, 11, 27), 300_913L, "FULL_PAYMENT")),
                ),
                OpenFinanceCreditBill(
                    id = "bill-gold-nov",
                    accountId = "acc-nu-gold",
                    dueDate = LocalDate(2026, 11, 3),
                    closingDate = LocalDate(2026, 10, 27),
                    totalAmountCents = 410_330L,
                    payments = listOf(OpenFinanceCreditBillPayment(LocalDate(2026, 10, 29), 410_330L, "FULL_PAYMENT")),
                ),
                // Nubank Platinum: Dec 2026 bill zeroed because early payment on Nov 27 was recorded under Nov bill
                OpenFinanceCreditBill(
                    id = "bill-plat-dec",
                    accountId = "acc-nu-plat",
                    dueDate = LocalDate(2026, 12, 8),
                    closingDate = LocalDate(2026, 12, 1),
                    totalAmountCents = 0L,
                    payments = emptyList(),
                ),
                OpenFinanceCreditBill(
                    id = "bill-plat-nov",
                    accountId = "acc-nu-plat",
                    dueDate = LocalDate(2026, 11, 9),
                    closingDate = LocalDate(2026, 11, 1),
                    totalAmountCents = 0L,
                    payments = listOf(OpenFinanceCreditBillPayment(LocalDate(2026, 11, 27), 203_071L, "OTHER_PAYMENT")),
                ),
                // Caixa Elo: Dec 2026 bill R$ 68,96 still unpaid in Pluggy
                OpenFinanceCreditBill(
                    id = "bill-cx-dec",
                    accountId = "acc-caixa",
                    dueDate = LocalDate(2026, 12, 1),
                    closingDate = LocalDate(2026, 11, 23),
                    totalAmountCents = 6_896L,
                    payments = emptyList(),
                ),
            )
        // Under rule 1A, credit card expenses are anchored to their bill due date
        val decExpenses =
            listOf(
                expense("e-plat-dec", LocalDate(2026, 12, 8), 203_070L, method = PaymentMethod.CREDIT, cardId = "card-nu-plat"),
                expense("e-cx-dec", LocalDate(2026, 12, 1), 6_900L, method = PaymentMethod.CREDIT, cardId = "card-caixa"),
            )
        val janExpenses =
            listOf(
                expense("e-gold-jan", LocalDate(2027, 1, 3), 94_430L, method = PaymentMethod.CREDIT, cardId = "card-nu-gold"),
                expense("e-plat-jan", LocalDate(2027, 1, 8), 23_517L, method = PaymentMethod.CREDIT, cardId = "card-nu-plat"),
            )

        // 1) Cycle Dec 2026 (Nov 27 – Dec 29)
        val decBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = decExpenses,
                openFinanceAccounts = openFinanceAccounts,
                today = today,
                creditBills = creditBills,
                selectedMonth = YearMonth(2026, 12),
                cycleConfig = cycleConfig,
            )
        val luizaDec = decBills.first { it.cardId == "card-luiza" }
        assertEquals(0L, luizaDec.displayAmountCents)
        assertEquals(388_899L, luizaDec.liveBalanceCents)
        assertNull(luizaDec.closingDate)
        assertNull(luizaDec.dueDate)
        assertFalse(luizaDec.isPaid)

        val goldDec = decBills.first { it.cardId == "card-nu-gold" }
        assertEquals(300_913L, goldDec.displayAmountCents)
        assertEquals(LocalDate(2026, 11, 26), goldDec.closingDate)
        assertEquals(LocalDate(2026, 12, 3), goldDec.dueDate)
        assertTrue(goldDec.isPaid)

        val platDec = decBills.first { it.cardId == "card-nu-plat" }
        assertEquals(203_070L, platDec.displayAmountCents)
        assertEquals(LocalDate(2026, 12, 1), platDec.closingDate)
        assertEquals(LocalDate(2026, 12, 8), platDec.dueDate)
        assertTrue(platDec.isPaid)

        val cxDec = decBills.first { it.cardId == "card-caixa" }
        assertEquals(6_896L, cxDec.displayAmountCents)
        assertFalse(cxDec.isPaid)

        // 2) Switching to Nov 2026 updates bills dynamically to Nov statements
        val novBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = emptyList(),
                openFinanceAccounts = openFinanceAccounts,
                today = today,
                creditBills = creditBills,
                selectedMonth = YearMonth(2026, 11),
                cycleConfig = cycleConfig,
            )
        val goldNov = novBills.first { it.cardId == "card-nu-gold" }
        assertEquals(410_330L, goldNov.displayAmountCents)
        assertEquals(LocalDate(2026, 11, 3), goldNov.dueDate)
        assertTrue(goldNov.isPaid)

        // 3) Switching to Jan 2027 shows only open Jan statements (Em aberto) and keeps Luiza at 0
        val janBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = janExpenses,
                openFinanceAccounts = openFinanceAccounts,
                today = today,
                creditBills = creditBills,
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = cycleConfig,
            )
        assertEquals(0L, janBills.first { it.cardId == "card-luiza" }.displayAmountCents)
        val goldJan = janBills.first { it.cardId == "card-nu-gold" }
        assertEquals(94_430L, goldJan.displayAmountCents)
        assertEquals(LocalDate(2026, 12, 26), goldJan.closingDate)
        assertEquals(LocalDate(2027, 1, 3), goldJan.dueDate)
        assertFalse(goldJan.isPaid)
        val platJan = janBills.first { it.cardId == "card-nu-plat" }
        assertEquals(23_517L, platJan.displayAmountCents)
        assertEquals(LocalDate(2027, 1, 1), platJan.closingDate)
        assertEquals(LocalDate(2027, 1, 8), platJan.dueDate)
        assertFalse(platJan.isPaid)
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

    override suspend fun recurringMonthlyTotal(yearMonth: YearMonth): Long = totals[yearMonth] ?: 0L
}
