package com.samluiz.gyst.domain

import com.samluiz.gyst.data.openfinance.DefaultOpenFinanceSyncService
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.effectiveCycleMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment
import com.samluiz.gyst.domain.openfinance.OpenFinanceDirection
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransaction
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.presentation.MainState
import com.samluiz.gyst.presentation.toAdvisorFinancialContext
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class CycleOverrideAndBillPaymentRegressionTest {
    private val penultimateCycle = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)

    @Test
    fun earlyPaycheckMovedToNextCycleExitsDecemberAndEntersJanuary() =
        runTest {
            val novSalary =
                IncomeEntry(
                    id = "inc_nov",
                    receivedAt = LocalDate(2026, 11, 27),
                    amountCents = 12_500_00L,
                    description = "Salário Novembro",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-11-27T10:00:00Z"),
                )
            val earlyDecSalary =
                IncomeEntry(
                    id = "inc_early_jan",
                    receivedAt = LocalDate(2026, 12, 22),
                    amountCents = 12_481_79L,
                    description = "Pix • Samuel Luiz Rego Leal",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-12-22T12:00:00Z"),
                    cycleYearMonth = YearMonth(2027, 1),
                )
            val repo = InMemoryCycleIncomeRepo(listOf(novSalary, earlyDecSalary))

            assertEquals(YearMonth(2026, 12), novSalary.effectiveCycleMonth(penultimateCycle))
            assertEquals(YearMonth(2027, 1), earlyDecSalary.effectiveCycleMonth(penultimateCycle))

            val decIncomes = repo.byCycle(YearMonth(2026, 12), penultimateCycle)
            val janIncomes = repo.byCycle(YearMonth(2027, 1), penultimateCycle)

            assertEquals(listOf("inc_nov"), decIncomes.map { it.id })
            assertEquals(listOf("inc_early_jan"), janIncomes.map { it.id })
            assertEquals(12_500_00L, repo.recurringTotalByCycle(YearMonth(2026, 12), penultimateCycle))
            assertEquals(12_481_79L, repo.recurringTotalByCycle(YearMonth(2027, 1), penultimateCycle))

            // Reconciling January's planned salary should automatically mark it received from the moved paycheck.
            val (janStart, janEnd) = FinancialCycle.bounds(YearMonth(2027, 1), penultimateCycle)
            val plannedJanSalary =
                PlannedIncome(
                    id = "pi_sal",
                    name = "Salário Samuel",
                    amountCents = 12_000_00L,
                    recurringMonthly = true,
                    expectedDay = 30,
                    startYearMonth = YearMonth(2026, 1),
                    active = true,
                    createdAt = Instant.parse("2026-01-01T00:00:00Z"),
                )
            val rec =
                FinancialAnalytics.reconcilePlannedIncomes(
                    yearMonth = YearMonth(2027, 1),
                    cycleStart = janStart,
                    cycleEnd = janEnd,
                    today = LocalDate(2026, 12, 22),
                    plannedIncomes = listOf(plannedJanSalary),
                    cycleIncomes = janIncomes,
                    includeRefundsAsIncome = false,
                )
            assertTrue(rec.items.single().isReceived)
            assertEquals(0L, rec.pendingPlannedCents)
        }

    @Test
    fun settledPlannedExpenseIsExcludedFromAdvisorPlannedExpensesList() {
        val marilucia =
            PlannedExpense(
                id = "pe_marilucia",
                name = "Pix Marilucia",
                amountCents = 756_00L,
                dueDate = LocalDate(2026, 12, 28),
                categoryId = "cat_outros",
                active = true,
                createdAt = Instant.parse("2026-12-01T00:00:00Z"),
            )
        val futureExpense =
            PlannedExpense(
                id = "pe_future",
                name = "IPVA",
                amountCents = 1_200_00L,
                dueDate = LocalDate(2027, 1, 15),
                categoryId = "cat_outros",
                active = true,
                createdAt = Instant.parse("2026-12-01T00:00:00Z"),
            )
        val settledSchedule =
            PaymentScheduleItem(
                id = "sch_1",
                kind = ScheduleKind.PLANNED,
                refId = marilucia.id,
                dueDate = marilucia.dueDate,
                amountCents = marilucia.amountCents,
                status = ScheduleStatus.PAID,
                categoryId = marilucia.categoryId,
            )

        val state =
            MainState(
                currentMonth = YearMonth(2026, 12),
                plannedExpenses = listOf(marilucia, futureExpense),
                selectedMonthSchedules = listOf(settledSchedule),
                cycleConfig = penultimateCycle,
            )
        val ctx = state.toAdvisorFinancialContext()

        assertTrue(ctx.pendingBills.isEmpty())
        assertEquals(listOf("IPVA"), ctx.plannedExpenses.map { it.name })
    }

    @Test
    fun creditBillMergePreservesPaymentsAndSelfHealsFromCardPaymentTransactions() {
        val paidPayment =
            OpenFinanceCreditBillPayment(
                paymentDate = LocalDate(2026, 12, 3),
                amountCents = 3_544_69L,
                valueType = "FULL_PAYMENT",
            )
        val existingBill =
            OpenFinanceCreditBill(
                id = "bill_dec_nubank",
                accountId = "acc_nubank",
                dueDate = LocalDate(2026, 12, 3),
                closingDate = LocalDate(2026, 11, 26),
                totalAmountCents = 3_544_69L,
                payments = listOf(paidPayment),
            )
        val incomingWithoutPayments = existingBill.copy(payments = emptyList())

        // 1. Merging an incoming bill with empty payments must preserve existing payments.
        val merged = DefaultOpenFinanceSyncService.mergeCreditBillPreservingPayments(existingBill, incomingWithoutPayments)
        assertTrue(merged.isPaid)
        assertEquals(3_544_69L, merged.paidAmountCents)

        // 2. Even if payments were previously wiped, a card payment transaction self-heals the bill.
        val paymentTx =
            OpenFinanceTransaction(
                externalId = "tx_pay_1",
                accountId = "acc_nubank",
                itemId = "item_1",
                institutionName = "Nubank",
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 12, 2),
                description = "Pagamento recebido",
                amountCents = 3_544_69L,
                direction = OpenFinanceDirection.CREDIT,
            )
        val healed =
            DefaultOpenFinanceSyncService.enrichCreditBillsWithCardPaymentTransactions(
                bills = listOf(incomingWithoutPayments),
                transactions = listOf(paymentTx),
                hasConnectedCredit = true,
            )
        assertFalse(incomingWithoutPayments.isPaid)
        assertTrue(healed.single().isPaid)
        assertEquals(3_544_69L, healed.single().paidAmountCents)

        // 3. When the prior bill already carries an early payday payment for the same date/amount,
        // enriching from card transactions must NOT double-attach a duplicate TX_PAYMENT, and
        // buildOpenCardBills must deduplicate any legacy duplicate TX_PAYMENT.
        val novBillWithEarlyDecPay =
            OpenFinanceCreditBill(
                id = "bill_nov_mp",
                accountId = "acc_mp",
                dueDate = LocalDate(2026, 11, 4),
                closingDate = LocalDate(2026, 10, 29),
                totalAmountCents = 1_500_00L,
                payments =
                    listOf(
                        OpenFinanceCreditBillPayment(
                            paymentDate = LocalDate(2026, 11, 27),
                            amountCents = 2_057_83L,
                            valueType = "FULL_PAYMENT",
                        ),
                    ),
            )
        val decBillMp =
            OpenFinanceCreditBill(
                id = "bill_dec_mp",
                accountId = "acc_mp",
                dueDate = LocalDate(2026, 12, 4),
                closingDate = LocalDate(2026, 11, 29),
                totalAmountCents = 2_070_73L,
                payments = emptyList(),
            )
        val mpPaymentTx =
            OpenFinanceTransaction(
                externalId = "tx_mp_pay",
                accountId = "acc_mp",
                itemId = "item_mp",
                institutionName = "Mercado Pago",
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 11, 27),
                description = "Pagamento de fatura",
                amountCents = 2_057_83L,
                direction = OpenFinanceDirection.CREDIT,
            )
        val enrichedMp =
            DefaultOpenFinanceSyncService.enrichCreditBillsWithCardPaymentTransactions(
                bills = listOf(novBillWithEarlyDecPay, decBillMp),
                transactions = listOf(mpPaymentTx),
                hasConnectedCredit = true,
            )
        // Dec bill stays without duplicate synthetic payment because Nov bill already recorded it.
        assertTrue(enrichedMp.first { it.id == "bill_dec_mp" }.payments.isEmpty())

        // Even if a legacy duplicate TX_PAYMENT already existed on decBillMp, buildOpenCardBills deduplicates it.
        val duplicatedDecBill =
            decBillMp.copy(
                payments =
                    listOf(
                        OpenFinanceCreditBillPayment(
                            paymentDate = LocalDate(2026, 11, 27),
                            amountCents = 2_057_83L,
                            valueType = "TX_PAYMENT",
                        ),
                    ),
            )
        val mpCard =
            com.samluiz.gyst.domain.model.CreditCard(
                id = "card_mp",
                name = "Mercado Pago",
                closingDay = 29,
                dueDay = 4,
            )
        val mpAcc =
            com.samluiz.gyst.domain.openfinance.OpenFinanceAccount(
                id = "acc_mp",
                itemId = "item_mp",
                institutionName = "Mercado Pago",
                name = "Mercado Pago",
                type = OpenFinanceAccountType.CREDIT,
                mappedCreditCardId = "card_mp",
                creditClosingDay = 29,
                creditDueDay = 4,
            )
        val summaries =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(mpCard),
                expenses = emptyList(),
                openFinanceAccounts = listOf(mpAcc),
                today = LocalDate(2026, 12, 22),
                creditBills = listOf(novBillWithEarlyDecPay, duplicatedDecBill),
                selectedMonth = YearMonth(2026, 12),
                cycleConfig = penultimateCycle,
            )
        assertTrue(summaries.single().isPaid)
        assertEquals(2_057_83L, summaries.single().paidAmountCents)
    }

    @Test
    fun parseOpenFinanceItemIdsExtractsUuidsFromPassportUrlsAndText() {
        val pasted =
            """
            Nubank: https://passport.pluggy.ai/items/123e4567-e89b-12d3-a456-426614174000
            Itau -> 987fcdeb-51a2-43d1-9012-123456789abc (duplicado 123E4567-E89B-12D3-A456-426614174000)
            """.trimIndent()
        val parsed = com.samluiz.gyst.domain.openfinance.parseOpenFinanceItemIds(pasted)
        assertEquals(
            listOf(
                "123e4567-e89b-12d3-a456-426614174000",
                "987fcdeb-51a2-43d1-9012-123456789abc",
            ),
            parsed,
        )
        assertEquals(
            listOf("item-1", "item-2"),
            com.samluiz.gyst.domain.openfinance.parseOpenFinanceItemIds("item-1, item-2\nitem-1"),
        )
    }

    private class InMemoryCycleIncomeRepo(initial: List<IncomeEntry>) : IncomeRepository {
        private val items = initial.associateBy { it.id }.toMutableMap()

        override suspend fun upsert(entry: IncomeEntry) {
            items[entry.id] = entry
        }

        override suspend fun delete(id: String) {
            items.remove(id)
        }

        override suspend fun getById(id: String): IncomeEntry? = items[id]

        override suspend fun listAll(): List<IncomeEntry> = items.values.toList()

        override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> =
            items.values.filter { YearMonth.fromDate(it.receivedAt) == yearMonth }

        override suspend fun byDateRange(
            from: LocalDate,
            to: LocalDate,
        ): List<IncomeEntry> = items.values.filter { it.receivedAt in from..to }

        override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }

        override suspend fun totalByDateRange(
            from: LocalDate,
            to: LocalDate,
        ): Long = byDateRange(from, to).sumOf { it.amountCents }
    }
}
