package com.samluiz.gyst.domain

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MerchantRule
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.MerchantRuleEngine
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceDirection
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransaction
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import com.samluiz.gyst.domain.service.FinancialNotificationCategory
import com.samluiz.gyst.domain.service.FinancialReminderEvaluationInput
import com.samluiz.gyst.domain.service.FinancialReminderEvaluator
import com.samluiz.gyst.domain.service.NotificationPreferences
import com.samluiz.gyst.domain.usecase.BankAccountBalanceSummary
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CoreFinanceUpgradesTest {
    private val now = Instant.parse("2026-12-10T12:00:00Z")

    // --- 1. MerchantRuleEngine & Mapper priority ---

    @Test
    fun merchantRuleEngineMatchesCaseInsensitivelyWithLongestKeywordFirstAndSkipsInactive() {
        val rules =
            listOf(
                MerchantRule(
                    id = "r-short",
                    keyword = "uber",
                    categoryId = "cat-transport",
                    customLabel = "Uber",
                    createdAt = Instant.parse("2026-12-01T00:00:00Z"),
                ),
                MerchantRule(
                    id = "r-long",
                    keyword = "uber eats",
                    categoryId = "cat-food",
                    customLabel = "Uber Eats",
                    createdAt = Instant.parse("2026-12-01T00:00:00Z"),
                ),
                MerchantRule(
                    id = "r-inactive",
                    keyword = "UBER EATS PROMO",
                    categoryId = "cat-other",
                    active = false,
                    createdAt = Instant.parse("2026-12-02T00:00:00Z"),
                ),
            )

        val matched = MerchantRuleEngine.applyRules("Pagamento UBER EATS PROMO São Paulo", rules)
        assertNotNull(matched)
        assertEquals("r-long", matched.id)
        assertEquals("cat-food", matched.categoryId)

        assertNull(MerchantRuleEngine.applyRules("Padaria Central", rules))
        assertNull(MerchantRuleEngine.applyRules("   ", rules))
    }

    @Test
    fun openFinanceMapperAppliesMerchantRulesBeforeBrazilianMerchantBrainAndSupportsIgnoreAndCustomLabel() {
        val categories =
            listOf(
                Category("cat-food", "Alimentação", CategoryType.VARIABLE),
                Category("cat-work", "Trabalho", CategoryType.VARIABLE),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val account =
            OpenFinanceAccount(
                id = "acc-nu",
                itemId = "item-nu",
                name = "Nubank",
                institutionName = "Nubank",
                type = OpenFinanceAccountType.CREDIT,
                enabled = true,
                mappedCreditCardId = "card-nu",
                creditClosingDay = 25,
                creditDueDay = 5,
            )
        val txIfood =
            OpenFinanceTransaction(
                externalId = "tx-1",
                accountId = "acc-nu",
                itemId = "item-1",
                institutionName = "Nubank",
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 12, 3),
                description = "IFD*Restaurante Corp",
                amountCents = 8_500L,
                direction = OpenFinanceDirection.DEBIT,
            )
        val txIgnored =
            OpenFinanceTransaction(
                externalId = "tx-2",
                accountId = "acc-nu",
                itemId = "item-1",
                institutionName = "Nubank",
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 12, 4),
                description = "AJUSTE INTERNO TESTE",
                amountCents = 1_000L,
                direction = OpenFinanceDirection.DEBIT,
            )
        val rules =
            listOf(
                MerchantRule(
                    id = "rule-ifood-work",
                    keyword = "restaurante corp",
                    categoryId = "cat-work",
                    customLabel = "Almoço Reunião",
                    createdAt = now,
                ),
                MerchantRule(
                    id = "rule-ignore",
                    keyword = "ajuste interno",
                    categoryId = "cat-other",
                    ignoreTransaction = true,
                    createdAt = now,
                ),
            )

        val items =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = listOf(txIfood, txIgnored),
                accountsById = mapOf(account.id to account),
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
                today = LocalDate(2026, 12, 10),
                merchantRules = rules,
            )

        val workItem = items.first { it.transaction.externalId == "tx-1" }
        assertEquals("cat-work", workItem.categoryId)
        assertEquals("Almoço Reunião", workItem.transaction.description)
        assertTrue(workItem.selected)

        val ignoredItem = items.first { it.transaction.externalId == "tx-2" }
        assertFalse(ignoredItem.selected)
    }

    // --- 2. Subscription Price-Hike & 48h Duplicate-Charge Detection ---

    @Test
    fun detectSubscriptionPriceHikesRequiresBothFivePercentAndFiveReais() {
        val subs =
            listOf(
                // Netflix: R$ 40,00 -> R$ 45,90 (+R$ 5,90 / +14%) => FLAG
                Subscription("sub-nf", "Netflix", 4_000L, 10, "cat-sub", active = true, startYearMonth = YearMonth(2026, 1)),
                // Small plan: R$ 10,00 -> R$ 14,00 (+R$ 4,00 / +40%) => DO NOT FLAG (< R$ 5,00)
                Subscription("sub-sm", "Cloud Mini", 1_000L, 10, "cat-sub", active = true, startYearMonth = YearMonth(2026, 1)),
                // Expensive plan: R$ 200,00 -> R$ 208,00 (+R$ 8,00 / +4%) => DO NOT FLAG (< 5%)
                Subscription("sub-big", "Academia VIP", 20_000L, 10, "cat-sub", active = true, startYearMonth = YearMonth(2026, 1)),
                // Inactive: R$ 50,00 -> R$ 70,00 => DO NOT FLAG
                Subscription("sub-off", "Spotify Old", 5_000L, 10, "cat-sub", active = false, startYearMonth = YearMonth(2026, 1)),
            )
        val expenses =
            listOf(
                expense("e-nf-old", LocalDate(2026, 11, 10), 4_000L, "Netflix"),
                expense("e-nf-new", LocalDate(2026, 12, 10), 4_590L, "Netflix.com"),
                expense("e-sm", LocalDate(2026, 12, 10), 1_400L, "Cloud Mini"),
                expense("e-big", LocalDate(2026, 12, 10), 20_800L, "Academia VIP"),
                expense("e-off", LocalDate(2026, 12, 10), 7_000L, "Spotify Old"),
            )

        val hikes = FinancialAnalytics.detectSubscriptionPriceHikes(subs, expenses)
        assertEquals(1, hikes.size)
        val nf = hikes.single()
        assertEquals("sub-nf", nf.subscriptionId)
        assertEquals(4_000L, nf.previousCents)
        assertEquals(4_590L, nf.currentCents)
        assertEquals(590L, nf.deltaCents)
        assertEquals(14, nf.deltaPercent)
        assertEquals(LocalDate(2026, 12, 10), nf.expenseDate)
    }

    @Test
    fun detectDuplicateChargesFlagsWithin48hAndExcludesInstallmentsAndLaterDates() {
        val expenses =
            listOf(
                expense("d-1", LocalDate(2026, 12, 8), 12_990L, "Uber Viagem"),
                expense("d-2", LocalDate(2026, 12, 10), 12_990L, "uber viagem"),
                // 7 days away
                expense("d-3", LocalDate(2026, 12, 1), 12_990L, "Uber Viagem"),
                expense("i-1", LocalDate(2026, 12, 8), 50_000L, "Notebook (1/10)"),
                expense("i-2", LocalDate(2026, 12, 9), 50_000L, "Notebook (2/10)"),
                expense("i-3", LocalDate(2026, 12, 8), 30_000L, "TV 1/12"),
                expense("i-4", LocalDate(2026, 12, 9), 30_000L, "TV 1/12"),
            )

        val duplicates = FinancialAnalytics.detectDuplicateCharges(expenses)
        assertEquals(1, duplicates.size)
        val dup = duplicates.single()
        assertEquals("d-1", dup.expenseIdA)
        assertEquals("d-2", dup.expenseIdB)
        assertEquals(12_990L, dup.amountCents)
        assertEquals(2, dup.daysApart)
    }

    @Test
    fun reminderEvaluatorEmitsPriceHikeAndDuplicateChargeAlerts() {
        val sub = Subscription("sub-nf", "Netflix", 4_000L, 10, "cat-sub", active = true, startYearMonth = YearMonth(2026, 1))
        val expenses =
            listOf(
                expense("e-nf", LocalDate(2026, 12, 10), 5_590L, "Netflix"),
                expense("e-dup-1", LocalDate(2026, 12, 9), 9_900L, "Farmacia Central"),
                expense("e-dup-2", LocalDate(2026, 12, 10), 9_900L, "Farmacia Central"),
            )

        val alerts =
            FinancialReminderEvaluator.evaluate(
                FinancialReminderEvaluationInput(
                    today = LocalDate(2026, 12, 10),
                    currentHour = 10,
                    activeCycleMonth = YearMonth(2026, 12),
                    cycleStart = LocalDate(2026, 12, 1),
                    cycleEnd = LocalDate(2026, 12, 31),
                    preferences = NotificationPreferences(),
                    alreadySentKeys = emptySet(),
                    languageCode = "pt",
                    summary =
                        MonthlySummary(
                            yearMonth = YearMonth(2026, 12),
                            totalIncomeCents = 500_000L,
                            plannedTotalCents = 0L,
                            spentTotalCents = 25_390L,
                            remainingTotalCents = 474_610L,
                            commitmentsCents = 0L,
                            perCategory = emptyList(),
                        ),
                    subscriptions = listOf(sub),
                    recentExpenses = expenses,
                ),
            )

        val categories = alerts.map { it.category }.toSet()
        assertTrue(FinancialNotificationCategory.SUBSCRIPTION_PRICE_HIKE in categories)
        assertTrue(FinancialNotificationCategory.DUPLICATE_CHARGE in categories)
    }

    // --- 3. Household / Owner Filtering ---

    @Test
    fun householdOwnerBreakdownAndFilteringGroupByOwnerLabel() {
        val accounts =
            listOf(
                BankAccountBalanceSummary("a1", "i1", "Nubank", "Nubank", "nubank", null, null, 200_000L, 6666, "UPDATED"),
                BankAccountBalanceSummary("a2", "i2", "Itaú", "Itaú", "itau", null, "Ana", 100_000L, 3334, "UPDATED"),
            )
        val cards =
            listOf(
                OpenCardBillSummary("c1", "Nubank", 25, 5, 80_000L, 80_000L, 15, 25, openBillAmountCents = 80_000L, ownerLabel = null),
                OpenCardBillSummary("c2", "Itaú", 20, 1, 50_000L, 50_000L, 10, 21, openBillAmountCents = 50_000L, ownerLabel = "Ana"),
            )
        val reserves =
            listOf(
                SavingsReserve("r1", "Tesouro Selic", ReserveKind.INVESTMENT, ReserveSource.MANUAL, 500_000L, updatedAt = now),
                SavingsReserve(
                    "r2",
                    "Caixinha Ana",
                    ReserveKind.PARTNER,
                    ReserveSource.MANUAL,
                    300_000L,
                    ownerLabel = "Ana",
                    updatedAt = now,
                ),
            )

        val breakdown = FinancialAnalytics.computeHouseholdOwnerBreakdown(accounts, cards, reserves)
        assertEquals(2, breakdown.owners.size)
        assertEquals("Principal", breakdown.owners[0].ownerLabel)
        assertEquals(200_000L, breakdown.owners[0].bankBalanceCents)
        assertEquals(80_000L, breakdown.owners[0].openCardBillsCents)
        assertEquals(500_000L, breakdown.owners[0].reservesCents)

        assertEquals("Ana", breakdown.owners[1].ownerLabel)
        assertEquals(100_000L, breakdown.owners[1].bankBalanceCents)
        assertEquals(50_000L, breakdown.owners[1].openCardBillsCents)
        assertEquals(300_000L, breakdown.owners[1].reservesCents)

        val allView = FinancialAnalytics.filterByOwner("Todos", accounts, cards, reserves)
        assertNull(allView.selectedOwner)
        assertEquals(2, allView.bankAccounts.size)
        assertEquals(2, allView.openCardBills.size)
        assertEquals(2, allView.reserves.size)

        val anaView = FinancialAnalytics.filterByOwner("ana", accounts, cards, reserves)
        assertEquals("ana", anaView.selectedOwner)
        assertEquals(listOf("a2"), anaView.bankAccounts.map { it.accountId })
        assertEquals(listOf("c2"), anaView.openCardBills.map { it.cardId })
        assertEquals(listOf("r2"), anaView.reserves.map { it.id })
    }

    // --- 4. Net Worth & Reserve Evolution History ---

    @Test
    fun computeNetWorthSnapshotSubtractsOnlyRemainingActiveInstallments() {
        val reserves =
            listOf(
                SavingsReserve("r1", "CDB", ReserveKind.INVESTMENT, ReserveSource.MANUAL, 1_000_000L, updatedAt = now, active = true),
                SavingsReserve("r2", "Closed", ReserveKind.CASH, ReserveSource.MANUAL, 999_999L, updatedAt = now, active = false),
            )
        val bankAccounts =
            listOf(
                BankAccountBalanceSummary("a1", "i1", "Nubank", "Nubank", "nubank", null, null, 250_000L, 10000, "UPDATED"),
            )
        val installments =
            listOf(
                // 2026-12 through 2027-02 = 3 remaining months * R$ 500,00 = R$ 1.500,00
                InstallmentPlan("p1", "Notebook", 6, 300_000L, 50_000L, YearMonth(2026, 9), YearMonth(2027, 2), "cat-tech", active = true),
                // Ended before 2026-12 -> 0 remaining
                InstallmentPlan("p2", "Old", 3, 90_000L, 30_000L, YearMonth(2026, 8), YearMonth(2026, 10), "cat-tech", active = true),
                // Inactive -> 0 remaining
                InstallmentPlan(
                    "p3", "Canceled", 12, 120_000L, 10_000L,
                    YearMonth(
                        2026,
                        11,
                    ),
                    YearMonth(2027, 10), "cat-tech", active = false,
                ),
            )

        val snapshot =
            FinancialAnalytics.computeNetWorthSnapshot(
                yearMonth = YearMonth(2026, 12),
                reserves = reserves,
                bankAccounts = bankAccounts,
                installments = installments,
                capturedAt = now,
            )

        assertEquals(YearMonth(2026, 12), snapshot.yearMonth)
        assertEquals(1_000_000L, snapshot.totalReservesCents)
        assertEquals(250_000L, snapshot.totalBankBalanceCents)
        assertEquals(150_000L, snapshot.remainingInstallmentsCents)
        assertEquals(1_100_000L, snapshot.netWorthCents)
        assertEquals(now, snapshot.capturedAt)
    }

    // --- 5. Installment Prepayment vs. CDI Calculator ---

    @Test
    fun simulateInstallmentPrepaymentRecommendsPrepayOnlyWhenDiscountBeatsNetCdi() {
        // Default net CDI = 10.50% * 82.5% = 8.6625% a.a.
        val prepayWins =
            FinancialAnalytics.simulateInstallmentPrepayment(
                monthlyAmountCents = 100_000L,
                remainingInstallments = 12,
                // 12% a.a. > 8.6625% net CDI
                annualDiscountRateBps = 1200,
            )
        assertEquals(1_200_000L, prepayWins.nominalRemainingCents)
        assertTrue(prepayWins.prepaymentCostCents < prepayWins.nominalRemainingCents)
        assertTrue(prepayWins.discountSavedCents > prepayWins.cdiYieldIfInvestedCents)
        assertTrue(prepayWins.netAdvantagePrepayCents > 0L)
        assertTrue(prepayWins.recommendPrepay)

        val investWins =
            FinancialAnalytics.simulateInstallmentPrepayment(
                monthlyAmountCents = 100_000L,
                remainingInstallments = 12,
                // 4% a.a. < 8.6625% net CDI
                annualDiscountRateBps = 400,
            )
        assertEquals(1_200_000L, investWins.nominalRemainingCents)
        assertTrue(investWins.discountSavedCents < investWins.cdiYieldIfInvestedCents)
        assertTrue(investWins.netAdvantagePrepayCents < 0L)
        assertFalse(investWins.recommendPrepay)

        val zeroCase = FinancialAnalytics.simulateInstallmentPrepayment(0L, 12, 1000)
        assertEquals(0L, zeroCase.nominalRemainingCents)
        assertFalse(zeroCase.recommendPrepay)
    }

    private fun expense(
        id: String,
        date: LocalDate,
        amountCents: Long,
        description: String,
    ): Expense =
        Expense(
            id = id,
            occurredAt = date,
            amountCents = amountCents,
            categoryId = "cat-other",
            note = description,
            merchant = description,
            paymentMethod = PaymentMethod.CREDIT,
            recurrenceType = RecurrenceType.ONE_TIME,
            createdAt = now,
        )
}
