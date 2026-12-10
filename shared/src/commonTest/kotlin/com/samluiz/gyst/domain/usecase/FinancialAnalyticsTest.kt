package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.app.GystThemePreset
import com.samluiz.gyst.domain.model.BudgetAllocation
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.BudgetMonth
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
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

    @Test
    fun variableSpendBaselineExcludesOpenFinanceFixedBillsSubscriptionsAndInstallments() {
        val fixedCat = Category("cat-subs", "Assinaturas", CategoryType.FIXED)
        val variableCat = Category("cat-var", "Mercado", CategoryType.VARIABLE)
        val homeCat = Category("cat-home", "Moradia", CategoryType.VARIABLE)
        val carCat = Category("cat-car", "Carro", CategoryType.VARIABLE)

        val subs =
            listOf(
                Subscription("sub-rent", "Renascer Administradora", 55_195L, 27, homeCat.id, active = true, YearMonth(2026, 1)),
                Subscription("sub-canceled-fuel", "Posto Evandro", 15_000L, 10, carCat.id, active = false, YearMonth(2026, 1)),
            )
        val installments =
            listOf(
                InstallmentPlan(
                    id = "inst-magalu",
                    name = "Magalu",
                    totalInstallments = 10,
                    totalAmountCents = 235_220L,
                    monthlyAmountCents = 23_522L,
                    startYearMonth = YearMonth(2026, 12),
                    endYearMonth = YearMonth(2027, 9),
                    categoryId = variableCat.id,
                    active = true,
                ),
            )
        val cycleExpenses =
            listOf(
                // Active subscription matched by canonical name (no scheduleItemId, as from Open Finance)
                expense(
                    id = "e-rent",
                    date = LocalDate(2026, 11, 27),
                    cents = 55_195L,
                    categoryId = homeCat.id,
                    note = "Renascer Administradora",
                    method = PaymentMethod.DEBIT,
                ),
                // Fixed category subscription
                expense(
                    id = "e-yt",
                    date = LocalDate(2026, 11, 4),
                    cents = 5_390L,
                    categoryId = fixedCat.id,
                    note = "Google YouTube",
                    method = PaymentMethod.CREDIT,
                ),
                // Installment with fraction in description
                expense(
                    id = "e-globo",
                    date = LocalDate(2026, 11, 11),
                    cents = 33_300L,
                    categoryId = variableCat.id,
                    note = "Drogaria Globo 1/3",
                    method = PaymentMethod.CREDIT,
                ),
                // Installment matched by plan + metadata
                expense(
                    id = "e-magalu",
                    date = LocalDate(2026, 11, 12),
                    cents = 23_522L,
                    categoryId = variableCat.id,
                    note = "Magalu",
                    method = PaymentMethod.CREDIT,
                ),
                // Canceled false-positive subscription (fuel): MUST remain in variable spend!
                expense(
                    id = "e-fuel",
                    date = LocalDate(2026, 11, 15),
                    cents = 15_000L,
                    categoryId = carCat.id,
                    note = "Posto Evandro",
                    method = PaymentMethod.DEBIT,
                ),
                // Regular discretionary variable spend: MUST remain!
                expense(
                    id = "e-market",
                    date = LocalDate(2026, 11, 20),
                    cents = 42_000L,
                    categoryId = variableCat.id,
                    note = "Supermercado",
                    method = PaymentMethod.CREDIT,
                ),
            )
        val metadata =
            mapOf(
                "${OpenFinanceEntityKind.EXPENSE.name}:e-magalu" to
                    OpenFinanceEntityMetadata(
                        entityKind = OpenFinanceEntityKind.EXPENSE,
                        entityId = "e-magalu",
                        installmentNumber = 1,
                        totalInstallments = 10,
                        syncedAtIso = "2026-12-01T00:00:00Z",
                    ),
            )

        val baseline =
            FinancialAnalytics.computeVariableSpendBaselineCents(
                trailingCyclesExpenses = listOf(cycleExpenses),
                subscriptions = subs,
                installments = installments,
                categories = listOf(fixedCat, variableCat, homeCat, carCat),
                entityMetadata = metadata,
            )

        assertEquals(57_000L, baseline)
    }

    @Test
    fun computeOpenCardBillsProjectsFutureInstallmentsAndCardSubscriptionsPerCardWithoutDuplicatingPostedBills() {
        val today = LocalDate(2026, 12, 2)
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        val cardGold = CreditCard("card-gold", "Nubank gold", 26, 3, true)
        val cardPlat = CreditCard("card-plat", "Nubank platinum", 1, 8, true)
        val cardMp = CreditCard("card-mp", "Mercado Pago", 29, 4, true)
        val cards = listOf(cardGold, cardPlat, cardMp)
        val accounts =
            listOf(
                OpenFinanceAccount(
                    id = "acc-gold",
                    itemId = "i1",
                    institutionName = "Nubank",
                    name = "gold",
                    number = "3987",
                    type = OpenFinanceAccountType.CREDIT,
                    mappedCreditCardId = cardGold.id,
                    creditClosingDay = 26,
                    creditDueDay = 3,
                ),
                OpenFinanceAccount(
                    id = "acc-plat",
                    itemId = "i2",
                    institutionName = "Nubank",
                    name = "platinum",
                    number = "9737",
                    type = OpenFinanceAccountType.CREDIT,
                    mappedCreditCardId = cardPlat.id,
                    creditClosingDay = 1,
                    creditDueDay = 8,
                ),
                OpenFinanceAccount(
                    id = "acc-mp",
                    itemId = "i3",
                    institutionName = "Mercado Pago",
                    name = "Mercado Pago",
                    number = "2941",
                    type = OpenFinanceAccountType.CREDIT,
                    mappedCreditCardId = cardMp.id,
                    creditClosingDay = 29,
                    creditDueDay = 4,
                ),
            )
        val instGlobo =
            InstallmentPlan(
                id = "inst-globo",
                name = "Drogaria Globo Parnaib",
                totalInstallments = 3,
                totalAmountCents = 99_900L,
                monthlyAmountCents = 33_300L,
                startYearMonth = YearMonth(2026, 12),
                endYearMonth = YearMonth(2027, 2),
                categoryId = "cat-health",
                active = true,
            )
        val instMagalu =
            InstallmentPlan(
                id = "inst-magalu",
                name = "Magalu",
                totalInstallments = 10,
                totalAmountCents = 235_220L,
                monthlyAmountCents = 23_522L,
                startYearMonth = YearMonth(2026, 12),
                endYearMonth = YearMonth(2027, 9),
                categoryId = "cat-cloth",
                active = true,
            )
        val subYt = Subscription("sub-yt", "YouTube Premium", 5_390L, 2, "cat-subs", true, YearMonth(2026, 2))
        val subRent = Subscription("sub-rent", "Renascer Administradora", 55_195L, 27, "cat-home", true, YearMonth(2026, 11))

        val recentLookupExpenses =
            listOf(
                expense(
                    id = "e-magalu-1",
                    date = LocalDate(2026, 12, 8),
                    cents = 23_522L,
                    categoryId = "cat-cloth",
                    note = "Magalu (1/10)",
                    method = PaymentMethod.CREDIT,
                ).copy(creditCardId = cardPlat.id),
                expense(
                    id = "e-yt-dec",
                    date = LocalDate(2026, 12, 4),
                    cents = 5_390L,
                    categoryId = "cat-subs",
                    note = "Google YouTube",
                    method = PaymentMethod.CREDIT,
                ).copy(creditCardId = cardMp.id),
                expense(
                    id = "e-rent-dec",
                    date = LocalDate(2026, 11, 27),
                    cents = 55_195L,
                    categoryId = "cat-home",
                    note = "Renascer Administradora",
                    method = PaymentMethod.PIX,
                ),
            )
        val entityMetadata =
            mapOf(
                "${OpenFinanceEntityKind.INSTALLMENT.name}:${instGlobo.id}" to
                    OpenFinanceEntityMetadata(
                        entityKind = OpenFinanceEntityKind.INSTALLMENT,
                        entityId = instGlobo.id,
                        institutionName = "Nubank",
                        accountName = "gold",
                        cardLastDigits = "3987",
                        syncedAtIso = "2026-12-01T00:00:00Z",
                    ),
            )
        val febSchedules =
            listOf(
                PaymentScheduleItem(
                    "s-globo-feb",
                    ScheduleKind.INSTALLMENT,
                    instGlobo.id,
                    "cat-health",
                    LocalDate(2027, 2, 1),
                    33_300L,
                    ScheduleStatus.DUE,
                ),
                PaymentScheduleItem(
                    "s-magalu-feb",
                    ScheduleKind.INSTALLMENT,
                    instMagalu.id,
                    "cat-cloth",
                    LocalDate(2027, 2, 1),
                    23_522L,
                    ScheduleStatus.DUE,
                ),
                PaymentScheduleItem(
                    "s-yt-feb",
                    ScheduleKind.SUBSCRIPTION,
                    subYt.id,
                    "cat-subs",
                    LocalDate(2027, 2, 2),
                    5_390L,
                    ScheduleStatus.DUE,
                ),
                PaymentScheduleItem(
                    "s-rent-feb",
                    ScheduleKind.SUBSCRIPTION,
                    subRent.id,
                    "cat-home",
                    LocalDate(2027, 2, 27),
                    55_195L,
                    ScheduleStatus.DUE,
                ),
            )

        // Future month (Feb 2027): each card forecasts its DUE installments & card subscriptions,
        // while non-card Pix rent is excluded from credit card bills!
        val febBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = emptyList(),
                openFinanceAccounts = accounts,
                today = today,
                selectedMonth = YearMonth(2027, 2),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = febSchedules,
                installments = listOf(instGlobo, instMagalu),
                subscriptions = listOf(subYt, subRent),
                entityMetadata = entityMetadata,
                cardLookupExpenses = recentLookupExpenses,
            ).associateBy { it.cardId }

        assertEquals(33_300L, febBills[cardGold.id]?.displayAmountCents)
        assertTrue(febBills[cardGold.id]?.isProjected == true)
        assertEquals(23_522L, febBills[cardPlat.id]?.displayAmountCents)
        assertTrue(febBills[cardPlat.id]?.isProjected == true)
        assertEquals(5_390L, febBills[cardMp.id]?.displayAmountCents)
        assertTrue(febBills[cardMp.id]?.isProjected == true)

        // Current month (Dec 2026): NEVER adds projected schedules (strictly Pluggy truth)
        val decBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = emptyList(),
                openFinanceAccounts = accounts,
                today = today,
                selectedMonth = YearMonth(2026, 12),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = febSchedules,
                installments = listOf(instGlobo, instMagalu),
                subscriptions = listOf(subYt, subRent),
                entityMetadata = entityMetadata,
                cardLookupExpenses = recentLookupExpenses,
            ).associateBy { it.cardId }

        assertEquals(0L, decBills[cardGold.id]?.displayAmountCents)
        assertFalse(decBills[cardGold.id]?.isProjected == true)
    }

    @Test
    fun computeOpenCardBillsDetectsUnexplainedLimitRadarAndCombinesCardPlannedAndPartialWithoutDoubleCounting() {
        val today = LocalDate(2026, 12, 7)
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CUSTOM_DAY, customDay = 28)
        val cardCaixa = CreditCard("card-caixa", "Caixa Elo", closingDay = 23, dueDay = 1, active = true)
        val cardLuiza = CreditCard("card-luiza", "Cartão Luiza", closingDay = 28, dueDay = 5, active = true)
        val cards = listOf(cardCaixa, cardLuiza)
        val accounts =
            listOf(
                OpenFinanceAccount(
                    id = "acc-caixa",
                    itemId = "item-cx",
                    institutionName = "Caixa",
                    name = "CAIXA ELO",
                    number = "8727",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 636_194L,
                    creditLimitCents = 1_880_000L,
                    availableCreditLimitCents = 1_243_806L,
                    enabled = true,
                    mappedCreditCardId = cardCaixa.id,
                    creditClosingDay = 23,
                    creditDueDay = 1,
                ),
                OpenFinanceAccount(
                    id = "acc-luiza",
                    itemId = "item-itau",
                    institutionName = "Itaú",
                    name = "CARTAO LUIZA",
                    number = "8486",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 389_704L,
                    creditLimitCents = 800_000L,
                    availableCreditLimitCents = 410_296L,
                    enabled = true,
                    mappedCreditCardId = cardLuiza.id,
                    creditClosingDay = 28,
                    creditDueDay = 5,
                ),
            )
        val instCaixaFee =
            InstallmentPlan(
                id = "inst-cx-fee",
                name = "Anuidade Nac Diferenciada",
                totalInstallments = 12,
                totalAmountCents = 82_800L,
                monthlyAmountCents = 6_900L,
                startYearMonth = YearMonth(2026, 10),
                endYearMonth = YearMonth(2027, 9),
                categoryId = "cat-other",
                active = true,
            )
        val instLuiza =
            InstallmentPlan(
                id = "inst-luiza-ml",
                name = "Magazine Luiza",
                totalInstallments = 21,
                totalAmountCents = 388_899L,
                monthlyAmountCents = 18_519L,
                startYearMonth = YearMonth(2026, 12),
                endYearMonth = YearMonth(2028, 8),
                categoryId = "cat-shop",
                active = true,
            )
        val entityMetadata =
            mapOf(
                "${OpenFinanceEntityKind.INSTALLMENT.name}:${instCaixaFee.id}" to
                    OpenFinanceEntityMetadata(
                        entityKind = OpenFinanceEntityKind.INSTALLMENT,
                        entityId = instCaixaFee.id,
                        cardLastDigits = "8727",
                    ),
                "${OpenFinanceEntityKind.INSTALLMENT.name}:${instLuiza.id}" to
                    OpenFinanceEntityMetadata(
                        entityKind = OpenFinanceEntityKind.INSTALLMENT,
                        entityId = instLuiza.id,
                        cardLastDigits = "8486",
                    ),
            )
        val janSchedulesBase =
            listOf(
                PaymentScheduleItem(
                    id = "sch-cx-fee",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = instCaixaFee.id,
                    categoryId = "cat-other",
                    dueDate = LocalDate(2027, 1, 1),
                    amountCents = 6_900L,
                    status = ScheduleStatus.DUE,
                ),
                PaymentScheduleItem(
                    id = "sch-luiza-ml",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = instLuiza.id,
                    categoryId = "cat-shop",
                    dueDate = LocalDate(2027, 1, 5),
                    amountCents = 18_519L,
                    status = ScheduleStatus.DUE,
                ),
            )

        // 1) Before any manual partial: Caixa triggers limit radar alert (R$ 6.361,94 vs R$ 690 tracked),
        //    while Itaú Luiza does NOT (R$ 3.897,04 is fully explained by its 21x installment).
        val janBefore =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = emptyList(),
                openFinanceAccounts = accounts,
                today = today,
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = janSchedulesBase,
                installments = listOf(instCaixaFee, instLuiza),
                entityMetadata = entityMetadata,
            ).associateBy { it.cardId }

        val cxBefore = janBefore.getValue(cardCaixa.id)
        assertTrue(cxBefore.hasUnexplainedOpenBalance)
        assertTrue(cxBefore.canSetManualPartial)
        assertEquals(33, cxBefore.limitUsedPercent)
        assertEquals(6_900L, cxBefore.displayAmountCents)

        val luizaBefore = janBefore.getValue(cardLuiza.id)
        assertFalse(luizaBefore.hasUnexplainedOpenBalance)
        assertEquals(48, luizaBefore.limitUsedPercent)

        // 2) Add a card-linked PlannedExpense (R$ 200) + manual open-bill partial (total R$ 1.850 -> residual R$ 1.781)
        val plannedExtra =
            PlannedExpense(
                id = "plan-cx-extra",
                name = "Combustível viagem",
                amountCents = 20_000L,
                dueDate = LocalDate(2027, 1, 1),
                categoryId = "cat-other",
                createdAt = Instant.parse("2026-12-07T12:00:00Z"),
                creditCardId = cardCaixa.id,
                isCardBillPartial = false,
            )
        val plannedPartial =
            PlannedExpense(
                id = "plan-cx-partial",
                name = "Parcial fatura • Caixa Elo",
                amountCents = 185_000L,
                dueDate = LocalDate(2027, 1, 1),
                categoryId = "cat-other",
                createdAt = Instant.parse("2026-12-07T12:00:00Z"),
                creditCardId = cardCaixa.id,
                isCardBillPartial = true,
            )
        val janSchedulesWithHybrid =
            janSchedulesBase +
                listOf(
                    PaymentScheduleItem(
                        id = "sch-plan-extra",
                        kind = ScheduleKind.PLANNED,
                        refId = plannedExtra.id,
                        categoryId = "cat-other",
                        dueDate = LocalDate(2027, 1, 1),
                        amountCents = 20_000L,
                        status = ScheduleStatus.DUE,
                    ),
                    PaymentScheduleItem(
                        id = "sch-plan-partial",
                        kind = ScheduleKind.PLANNED,
                        refId = plannedPartial.id,
                        categoryId = "cat-other",
                        dueDate = LocalDate(2027, 1, 1),
                        amountCents = 178_100L,
                        status = ScheduleStatus.DUE,
                    ),
                )

        val janHybrid =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = emptyList(),
                openFinanceAccounts = accounts,
                today = today,
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = janSchedulesWithHybrid,
                installments = listOf(instCaixaFee, instLuiza),
                entityMetadata = entityMetadata,
                plannedExpenses = listOf(plannedExtra, plannedPartial),
            ).associateBy { it.cardId }

        val cxHybrid = janHybrid.getValue(cardCaixa.id)
        assertTrue(cxHybrid.hasManualPartial)
        assertFalse(cxHybrid.hasUnexplainedOpenBalance)
        assertEquals(205_000L, cxHybrid.displayAmountCents) // 69 (fee) + 1781 (partial residual) + 200 (extra planned)
        assertEquals(185_000L, cxHybrid.manualPartialTotalCents)
        assertEquals(20_000L, cxHybrid.plannedCardItemsCents)

        // 3) Once official closed /bills arrives for Jan (R$ 1.920), official bill takes over cleanly with zero double-counting
        val closedJanBill =
            OpenFinanceCreditBill(
                id = "bill-cx-jan",
                accountId = "acc-caixa",
                dueDate = LocalDate(2027, 1, 1),
                closingDate = LocalDate(2026, 12, 23),
                totalAmountCents = 192_000L,
            )
        val janClosed =
            FinancialAnalytics.computeOpenCardBills(
                cards = cards,
                expenses = emptyList(),
                openFinanceAccounts = accounts,
                today = LocalDate(2026, 12, 24),
                creditBills = listOf(closedJanBill),
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = janSchedulesWithHybrid,
                installments = listOf(instCaixaFee, instLuiza),
                entityMetadata = entityMetadata,
                plannedExpenses = listOf(plannedExtra, plannedPartial),
            ).associateBy { it.cardId }

        val cxClosed = janClosed.getValue(cardCaixa.id)
        assertEquals(192_000L, cxClosed.displayAmountCents)
        assertFalse(cxClosed.hasManualPartial)
        assertFalse(cxClosed.canSetManualPartial)
        assertTrue(cxClosed.isClosed)
    }

    @Test
    fun closedAndEarlyPaidZeroedBillsNeverAppearAsOpenOrUnexplained() {
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        val today = LocalDate(2026, 12, 10)
        val dec2026 = YearMonth(2026, 12)

        val cardNu = CreditCard(id = "c-nu", name = "Nubank platinum", closingDay = 1, dueDay = 8, active = true)
        val cardLuiza = CreditCard(id = "c-luiza", name = "Itaú Luiza", closingDay = 25, dueDay = 5, active = true)
        val cardMp = CreditCard(id = "c-mp", name = "Mercado Pago", closingDay = 29, dueDay = 4, active = true)

        val accounts =
            listOf(
                OpenFinanceAccount(
                    id = "acc-nu",
                    itemId = "it-1",
                    name = "Nubank platinum",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 212_186L,
                    creditLimitCents = 415_000L,
                    creditClosingDay = 1,
                    creditDueDay = 8,
                    institutionName = "Nubank",
                    mappedCreditCardId = "c-nu",
                ),
                OpenFinanceAccount(
                    id = "acc-luiza",
                    itemId = "it-2",
                    name = "Itaú Luiza",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 389_704L,
                    creditLimitCents = 800_000L,
                    creditClosingDay = 25,
                    creditDueDay = 5,
                    institutionName = "Itaú",
                    mappedCreditCardId = "c-luiza",
                ),
                OpenFinanceAccount(
                    id = "acc-mp",
                    itemId = "it-3",
                    name = "Mercado Pago",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 113_504L,
                    creditLimitCents = 290_000L,
                    creditClosingDay = 29,
                    creditDueDay = 4,
                    institutionName = "Mercado Pago",
                    mappedCreditCardId = "c-mp",
                ),
            )

        // Nubank paid early in full -> Pluggy reports total=0 and no payments; MP closed with positive amount & no payments yet
        val bills =
            listOf(
                OpenFinanceCreditBill(
                    id = "b-nu-dec",
                    accountId = "acc-nu",
                    dueDate = LocalDate(2026, 12, 8),
                    closingDate = LocalDate(2026, 12, 1),
                    totalAmountCents = 0L,
                ),
                OpenFinanceCreditBill(
                    id = "b-mp-dec",
                    accountId = "acc-mp",
                    dueDate = LocalDate(2026, 12, 4),
                    closingDate = LocalDate(2026, 11, 29),
                    totalAmountCents = 207_073L,
                ),
            )

        val result =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(cardNu, cardLuiza, cardMp),
                expenses = emptyList(),
                openFinanceAccounts = accounts,
                today = today,
                creditBills = bills,
                selectedMonth = dec2026,
                cycleConfig = cycleConfig,
            ).associateBy { it.cardId }

        val nu = result.getValue("c-nu")
        assertTrue(nu.isPaid)
        assertTrue(nu.isClosed)
        assertFalse(nu.canSetManualPartial)
        assertFalse(nu.hasUnexplainedOpenBalance)

        val luiza = result.getValue("c-luiza")
        assertTrue(luiza.isClosed)
        assertFalse(luiza.canSetManualPartial)
        assertFalse(luiza.hasUnexplainedOpenBalance)

        val mp = result.getValue("c-mp")
        assertFalse(mp.isPaid)
        assertTrue(mp.isClosed)
        assertEquals(207_073L, mp.displayAmountCents)
    }

    @Test
    fun variableSpendBaselineExcludesKeywordMatchedSubscriptionsAndExtraordinaryOneOffOutliers() {
        val homeCat = Category("cat-home", "Moradia", CategoryType.VARIABLE)
        val foodCat = Category("cat-food", "Mercado", CategoryType.VARIABLE)
        val renamedRent =
            Subscription(
                id = "sub-rent",
                name = "Aluguel",
                amountCents = 231_500L,
                billingDay = 27,
                categoryId = homeCat.id,
                active = true,
                startYearMonth = YearMonth(2026, 12),
                matchKeyword = "Ana Sofia",
            )
        val cycleExpenses =
            listOf(
                // Renamed subscription matched via matchKeyword ("Ana Sofia") -> EXCLUDED
                expense("e-rent", LocalDate(2026, 11, 27), 231_500L, homeCat.id, "Pix • Ana Sofia Prado Brandão"),
                // Extraordinary one-off R$ 35.000 transfer -> EXCLUDED by outlier guard
                expense("e-spike", LocalDate(2026, 11, 15), 3_500_000L, foodCat.id, "Pix • Compra Carro"),
                // 8 normal discretionary items (median R$ 100,00; sum R$ 800,00) -> KEPT
                expense("e-1", LocalDate(2026, 11, 1), 10_000L, foodCat.id, "Mercado 1"),
                expense("e-2", LocalDate(2026, 11, 2), 10_000L, foodCat.id, "Mercado 2"),
                expense("e-3", LocalDate(2026, 11, 3), 10_000L, foodCat.id, "Mercado 3"),
                expense("e-4", LocalDate(2026, 11, 4), 10_000L, foodCat.id, "Mercado 4"),
                expense("e-5", LocalDate(2026, 11, 5), 10_000L, foodCat.id, "Mercado 5"),
                expense("e-6", LocalDate(2026, 11, 6), 10_000L, foodCat.id, "Mercado 6"),
                expense("e-7", LocalDate(2026, 11, 7), 10_000L, foodCat.id, "Mercado 7"),
                expense("e-8", LocalDate(2026, 11, 8), 10_000L, foodCat.id, "Mercado 8"),
            )

        val baseline =
            FinancialAnalytics.computeVariableSpendBaselineCents(
                trailingCyclesExpenses = listOf(cycleExpenses),
                subscriptions = listOf(renamedRent),
                categories = listOf(homeCat, foodCat),
            )

        assertEquals(80_000L, baseline)
    }

    @Test
    fun computeBankAccountBalancesSortsDescendingDisambiguatesDuplicatesAndSumsExactTotal() {
        val items =
            listOf(
                com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo(
                    itemId = "it-itau",
                    institutionName = "Itaú",
                    status = "UPDATED",
                    brandId = "itau",
                ),
                com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo(
                    itemId = "it-nu-1",
                    institutionName = "Nubank",
                    status = "UPDATED",
                    brandId = "nubank",
                ),
                com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo(
                    itemId = "it-nu-2",
                    institutionName = "Nubank",
                    status = "CONSENT_EXPIRED",
                    brandId = "nubank",
                ),
            )
        val accounts =
            listOf(
                OpenFinanceAccount(
                    id = "a-nu-zero",
                    itemId = "it-nu-2",
                    institutionName = "Nubank",
                    name = "Nu Conta",
                    number = "1000437",
                    type = OpenFinanceAccountType.BANK,
                    balanceCents = 0L,
                    ownerName = "ANA SILVA",
                ),
                OpenFinanceAccount(
                    id = "a-itau",
                    itemId = "it-itau",
                    institutionName = "Itaú",
                    name = "itau",
                    number = "0008105",
                    type = OpenFinanceAccountType.BANK,
                    balanceCents = 70_847L,
                    ownerName = "SAMUEL LEAL",
                ),
                OpenFinanceAccount(
                    id = "a-nu-pos",
                    itemId = "it-nu-1",
                    institutionName = "Nubank",
                    name = "Nu Conta",
                    number = "2002340",
                    type = OpenFinanceAccountType.BANK,
                    balanceCents = 8_143L,
                    ownerName = "SAMUEL LEAL",
                ),
                // Credit card & disabled bank account must be excluded
                OpenFinanceAccount(
                    id = "a-card",
                    itemId = "it-nu-1",
                    institutionName = "Nubank",
                    name = "gold",
                    type = OpenFinanceAccountType.CREDIT,
                    balanceCents = 300_000L,
                ),
                OpenFinanceAccount(
                    id = "a-disabled",
                    itemId = "it-itau",
                    institutionName = "Itaú",
                    name = "Poupança",
                    type = OpenFinanceAccountType.BANK,
                    balanceCents = 99_999L,
                    enabled = false,
                ),
            )

        val balances = FinancialAnalytics.computeBankAccountBalances(accounts, items)

        assertEquals(3, balances.size)
        assertEquals(78_990L, balances.sumOf { it.balanceCents })
        assertEquals("Itaú", balances[0].displayName)
        assertEquals(70_847L, balances[0].balanceCents)
        assertEquals("Nubank • Samuel", balances[1].displayName)
        assertEquals(8_143L, balances[1].balanceCents)
        assertEquals("Nubank • Ana", balances[2].displayName)
        assertEquals(0L, balances[2].balanceCents)
        assertEquals("CONSENT_EXPIRED", balances[2].status)
    }

    @Test
    fun trailingMedianIncomeFiltersTruncatedPartialCycleWhenCurrentCycleIsFull() {
        // Fresh 30-day Open Finance sync: Nov has only R$ 139,49 partial Pix while Dec has R$ 13.691,86
        val currentFallback =
            FinancialAnalytics.computeTrailingMedianIncomeCents(
                trailingCyclesIncomes = listOf(13_949L, 0L, 0L),
                referenceCycleIncomeCents = 1_369_186L,
            )
        assertEquals(0L, currentFallback)

        val futureFallback =
            FinancialAnalytics.computeFutureMonthIncomeFallbackCents(
                trailingCyclesIncomes = listOf(13_949L, 0L, 0L),
                activeCycleRecurringIncomeCents = 1_369_186L,
            )
        assertEquals(1_369_186L, futureFallback)
    }

    @Test
    fun trailingMedianIncomePreservesMultiMonthLowerBaselineWhenCurrentCycleHasBonus() {
        // 3 completed trailing months of R$ 10.000 must NOT be dropped just because Dec had a R$ 50.000 windfall
        val currentFallback =
            FinancialAnalytics.computeTrailingMedianIncomeCents(
                trailingCyclesIncomes = listOf(1_000_000L, 1_000_000L, 1_000_000L),
                referenceCycleIncomeCents = 5_000_000L,
            )
        assertEquals(1_000_000L, currentFallback)

        // Pre-payday Dec (only R$ 200 logged so far) keeps full R$ 12.500 trailing baseline for current & future
        val prePaydayCurrent =
            FinancialAnalytics.computeTrailingMedianIncomeCents(
                trailingCyclesIncomes = listOf(1_250_000L, 1_250_000L, 1_250_000L),
                referenceCycleIncomeCents = 20_000L,
            )
        val prePaydayFuture =
            FinancialAnalytics.computeFutureMonthIncomeFallbackCents(
                trailingCyclesIncomes = listOf(1_250_000L, 1_250_000L, 1_250_000L),
                activeCycleRecurringIncomeCents = 20_000L,
            )
        assertEquals(1_250_000L, prePaydayCurrent)
        assertEquals(1_250_000L, prePaydayFuture)
    }

    @Test
    fun expenseMatchesSubscriptionReconcilesFixedBrlAndEssentialTelecomCards() {
        val youtubeSub =
            Subscription(
                id = "sub-yt",
                name = "Google YouTube",
                amountCents = 5_390L,
                billingDay = 4,
                categoryId = "cat-subs",
                startYearMonth = YearMonth(2026, 12),
                active = true,
                matchKeyword = "Google YouTube",
            )
        val claroSub =
            Subscription(
                id = "sub-claro",
                name = "Claro Pgto Fatu Mensal",
                amountCents = 3_462L,
                billingDay = 4,
                categoryId = "cat-subs",
                startYearMonth = YearMonth(2026, 12),
                active = true,
                matchKeyword = "Claro Pgto Fatu Mensal",
            )
        val ytJanCharge =
            expense(
                id = "e-yt-jan",
                date = LocalDate(2027, 1, 4),
                cents = 5_390L,
                method = PaymentMethod.CREDIT,
                cardId = "card-mp",
                note = "Google YouTube",
            )
        val claroJanCharge =
            expense(
                id = "e-claro-jan",
                date = LocalDate(2027, 1, 4),
                cents = 4_200L,
                method = PaymentMethod.CREDIT,
                cardId = "card-mp",
                note = "Claro Pgto Fatu Mensal",
            )
        val ytPriceSpike = ytJanCharge.copy(amountCents = 9_900L)

        assertTrue(FinancialAnalytics.expenseMatchesSubscription(ytJanCharge, youtubeSub))
        assertFalse(FinancialAnalytics.expenseMatchesSubscription(ytPriceSpike, youtubeSub))
        // Telecom is an essential recurring bill (±45% tolerance)
        assertTrue(FinancialAnalytics.expenseMatchesSubscription(claroJanCharge, claroSub))
        assertFalse(FinancialAnalytics.expenseMatchesSubscription(ytJanCharge, claroSub))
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
