package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.BrazilianHolidays
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceDirection
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransaction
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class PaydayCycleAndGoalsTest {
    private val created = Instant.parse("2026-11-01T10:00:00Z")

    private fun exp(
        id: String,
        date: LocalDate,
        cents: Long,
        note: String,
        cat: String = "cat-1",
        method: PaymentMethod = PaymentMethod.PIX,
    ) = Expense(
        id = id,
        occurredAt = date,
        amountCents = cents,
        categoryId = cat,
        note = note,
        paymentMethod = method,
        createdAt = created,
    )

    @Test
    fun brazilianHolidaysComputesFixedAndMovableFebrabanHolidaysAccurately() {
        val h2026 = BrazilianHolidays.holidaysForYear(2026)
        // Easter 2026 is April 5
        assertEquals(LocalDate(2026, 4, 5), BrazilianHolidays.gregorianEasterSunday(2026))
        assertTrue(LocalDate(2026, 2, 16) in h2026) // Carnival Mon
        assertTrue(LocalDate(2026, 2, 17) in h2026) // Carnival Tue
        assertTrue(LocalDate(2026, 4, 3) in h2026) // Good Friday
        assertTrue(LocalDate(2026, 6, 4) in h2026) // Corpus Christi
        assertTrue(LocalDate(2026, 11, 20) in h2026) // Consciência Negra
        assertTrue(LocalDate(2026, 12, 25) in h2026) // Natal

        assertFalse(BrazilianHolidays.isBusinessDay(LocalDate(2026, 11, 20)))
        assertFalse(BrazilianHolidays.isBusinessDay(LocalDate(2026, 11, 28))) // Saturday
        assertTrue(BrazilianHolidays.isBusinessDay(LocalDate(2026, 11, 27))) // Friday
    }

    @Test
    fun penultimateBusinessDayCycleAnchorsNovember27ToDecember29ForCycleDec2026() {
        val config = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        // Nov 2026: Nov 30 (Mon) is last business day -> Nov 27 (Fri) is penultimate business day
        // Dec 2026: Dec 31 (Thu) is last business day -> Dec 30 (Wed) is penultimate business day -> Cycle ends Dec 29
        val (start, end) = FinancialCycle.bounds(YearMonth(2026, 12), config)
        assertEquals(LocalDate(2026, 11, 27), start)
        assertEquals(LocalDate(2026, 12, 29), end)

        // Nov 27 salary AND Dec 2 bill both belong to Cycle Dec 2026!
        assertEquals(YearMonth(2026, 12), FinancialCycle.cycleMonthForDate(LocalDate(2026, 11, 27), config))
        assertEquals(YearMonth(2026, 12), FinancialCycle.cycleMonthForDate(LocalDate(2026, 12, 2), config))
        // Dec 30 belongs to Cycle Jan 2027!
        assertEquals(YearMonth(2027, 1), FinancialCycle.cycleMonthForDate(LocalDate(2026, 12, 30), config))
    }

    @Test
    fun fifthBusinessDaySkipsMayFirstLaborDay() {
        // May 2026: May 1 (Fri holiday), May 2-3 (wknd), Mon 4 (#1), Tue 5 (#2), Wed 6 (#3), Thu 7 (#4), Fri 8 (#5)
        assertEquals(LocalDate(2026, 5, 8), BrazilianHolidays.nthBusinessDay(YearMonth(2026, 5), 5))
        val config = FinancialCycleConfig(mode = BudgetCycleMode.FIFTH_BUSINESS_DAY)
        val (start, _) = FinancialCycle.bounds(YearMonth(2026, 5), config)
        assertEquals(LocalDate(2026, 5, 8), start)
    }

    @Test
    fun computeGoalProgressCalculatesLinkedReservesMonthlyAllocationEtaAndTargetGap() {
        val goal =
            SavingsGoal(
                id = "goal-car",
                name = "Carro Novo",
                category = GoalCategory.CAR,
                // R$ 50.000 target, R$ 5.000 manual, 10% monthly, 12 months from Dec 2026
                targetAmountCents = 5_000_000L,
                allocatedCents = 500_000L,
                monthlyAllocationPercentBps = 1000,
                targetMonth = YearMonth(2027, 12),
                priority = 1,
                createdAt = created,
            )
        val reserves =
            listOf(
                SavingsReserve(
                    id = "res-1",
                    name = "CDB Itaú",
                    kind = ReserveKind.INVESTMENT,
                    source = ReserveSource.OPEN_FINANCE_INVESTMENT,
                    balanceCents = 1_500_000L,
                    institutionName = "Itaú",
                    linkedGoalId = "goal-car",
                    updatedAt = created,
                ),
                SavingsReserve(
                    id = "res-2",
                    name = "Reserva Esposa",
                    kind = ReserveKind.PARTNER,
                    source = ReserveSource.MANUAL,
                    balanceCents = 1_000_000L,
                    linkedGoalId = "goal-car",
                    updatedAt = created,
                ),
            )
        val progress =
            FinancialAnalytics.computeGoalProgress(
                goals = listOf(goal),
                reserves = reserves,
                monthlyIncomeCents = 1_000_000L,
                currentCycleMonth = YearMonth(2026, 12),
            ).single()

        assertEquals(2_500_000L, progress.linkedReservesCents)
        assertEquals(3_000_000L, progress.currentSavedCents) // 5k + 15k + 10k = 30k
        assertEquals(2_000_000L, progress.remainingCents) // 20k left
        assertEquals(100_000L, progress.monthlyContributionCents) // 1k/month
        assertEquals(20, progress.estimatedMonthsToReach) // 20k / 1k = 20 months
        assertEquals(YearMonth(2028, 8), progress.estimatedCompletionMonth)
        // Needs ceil(2_000_000 / 12) = 166_667/mo to hit Dec 2027 -> gap = 66_667
        assertEquals(166_667L, progress.requiredMonthlyCentsForTargetDate)
        assertEquals(66_667L, progress.monthlyGapCents)
        assertEquals(false, progress.onTrackForTargetDate)
    }

    @Test
    fun brazilianBankCatalogResolvesBanksBehindMeuPluggyProxyItems() {
        assertTrue(BrazilianBankBrand.isGenericProxyName("MeuPluggy"))
        assertEquals(
            BrazilianBankBrand.CAIXA,
            BrazilianBankBrand.resolveFromHints(listOf("MeuPluggy", "Cartões Caixa Elo")),
        )
        assertEquals(
            BrazilianBankBrand.NUBANK,
            BrazilianBankBrand.resolveFromHints(listOf("MeuPluggy", "Ultravioleta")),
        )
        assertEquals(
            BrazilianBankBrand.ITAU,
            BrazilianBankBrand.resolveFromHints(listOf("MeuPluggy", "Uniclass Mastercard")),
        )
        assertEquals(
            BrazilianBankBrand.MERCADO_PAGO,
            BrazilianBankBrand.resolveFromHints(listOf("MeuPluggy", "Conta Mercado Pago")),
        )
    }

    @Test
    fun openFinanceMapperExcludesFutureScheduledDebitsAndCaixaCardBillPayments() {
        val today = LocalDate(2026, 12, 1)
        val bankAcc =
            OpenFinanceAccount(
                id = "acc-caixa",
                itemId = "item-1",
                institutionName = "Caixa",
                name = "Conta Corrente",
                type = OpenFinanceAccountType.BANK,
            )
        val txs =
            listOf(
                OpenFinanceTransaction(
                    externalId = "tx-future",
                    accountId = "acc-caixa",
                    itemId = "item-1",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 2),
                    description = "Pagamento agendado",
                    amountCents = 5_390L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "POSTED",
                ),
                OpenFinanceTransaction(
                    externalId = "tx-card-bill",
                    accountId = "acc-caixa",
                    itemId = "item-1",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 1),
                    description = "Pagamento de boleto CARTOES CAIXA",
                    amountCents = 6_896L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "POSTED",
                ),
            )
        val categories = listOf(Category("cat-1", "Outros", CategoryType.VARIABLE))
        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = txs,
                accountsById = mapOf(bankAcc.id to bankAcc),
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
                today = today,
            )

        // Future scheduled debit must NOT be imported into posted review items
        assertEquals(1, review.size)
        assertEquals("tx-card-bill", review.single().transaction.externalId)
        assertTrue(review.single().isInvoiceNoise)
        assertFalse(review.single().selected)

        // Future scheduled debit surfaces cleanly in upcomingScheduledDebits
        val upcoming =
            OpenFinanceTransactionMapper.extractUpcomingScheduledDebits(
                transactions = txs,
                today = today,
                hasConnectedCreditCard = true,
            )
        assertEquals(1, upcoming.size)
        assertEquals("tx-future", upcoming.single().externalId)
        assertEquals(5_390L, upcoming.single().amountCents)
    }

    @Test
    fun detectRecurringBillsAndPaceAdjustedDriftBehaveAccurately() {
        val cycle1 =
            listOf(
                exp("e1", LocalDate(2026, 10, 5), 180_000L, "Aluguel Apartamento"),
                exp("e2", LocalDate(2026, 10, 12), 14_990L, "Vivo Fibra"),
            )
        val cycle2 =
            listOf(
                exp("e3", LocalDate(2026, 11, 5), 180_000L, "Aluguel Apartamento"),
                exp("e4", LocalDate(2026, 11, 13), 15_200L, "Vivo Fibra"),
            )
        val recurring = FinancialAnalytics.detectRecurringBills(listOf(cycle1, cycle2), emptyList(), emptyList())
        assertEquals(2, recurring.size)
        assertEquals("Aluguel Apartamento", recurring.first().name)
        assertEquals(180_000L, recurring.first().averageAmountCents)

        // Day 1 of cycle must suppress noisy -99% drift
        val day1Drift =
            FinancialAnalytics.computeCategoryDrift(
                currentMonthExpenses = listOf(exp("d1", LocalDate(2026, 12, 1), 1_000L, "Café")),
                trailingMonthsExpenses = listOf(cycle1, cycle2),
                currentCycleStart = LocalDate(2026, 12, 1),
                trailingCycleStarts = listOf(LocalDate(2026, 10, 1), LocalDate(2026, 11, 1)),
                elapsedCycleDays = 1,
            )
        assertTrue(day1Drift.isEmpty())
    }
}
