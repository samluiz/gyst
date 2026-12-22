package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.data.advisor.AdvisorPromptBuilder
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment
import com.samluiz.gyst.domain.service.AdvisorBankAccountContext
import com.samluiz.gyst.domain.service.AdvisorCardBillContext
import com.samluiz.gyst.domain.service.AdvisorCashFlowContext
import com.samluiz.gyst.domain.service.AdvisorFinancialContext
import com.samluiz.gyst.domain.service.AdvisorPlannedIncomeContext
import com.samluiz.gyst.domain.service.AdvisorReceivedIncomeContext
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CycleConsistencyAndCashFlowTest {
    private val createdAt = Instant.parse("2026-12-01T12:00:00Z")
    private val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)

    @Test
    fun reconcilesSalaryDepositAndPreservesPendingThirteenthSalaryInCustomCycle() {
        val dec = YearMonth(2026, 12)
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(dec, cycleConfig)
        assertEquals(LocalDate(2026, 11, 27), cycleStart)
        assertEquals(LocalDate(2026, 12, 29), cycleEnd)

        val plannedIncomes =
            listOf(
                PlannedIncome(
                    id = "p-salary",
                    name = "Salário Samuel",
                    amountCents = 1_250_000L,
                    recurringMonthly = true,
                    expectedDay = 30,
                    startYearMonth = YearMonth(2026, 1),
                    createdAt = createdAt,
                ),
                PlannedIncome(
                    id = "p-13th",
                    name = "13º Salário",
                    amountCents = 500_000L,
                    recurringMonthly = false,
                    expectedDay = 18,
                    startYearMonth = dec,
                    createdAt = createdAt,
                ),
            )
        val cycleIncomes =
            listOf(
                IncomeEntry(
                    id = "inc-salary",
                    receivedAt = LocalDate(2026, 11, 27),
                    amountCents = 1_250_000L,
                    description = "TED Salário Empresa",
                    kind = IncomeKind.INCOME,
                    createdAt = createdAt,
                ),
                IncomeEntry(
                    id = "inc-extra",
                    receivedAt = LocalDate(2026, 12, 3),
                    amountCents = 135_632L,
                    description = "PIX Reembolso",
                    kind = IncomeKind.REFUND,
                    createdAt = createdAt,
                ),
            )

        val result =
            FinancialAnalytics.reconcilePlannedIncomes(
                yearMonth = dec,
                cycleStart = cycleStart,
                cycleEnd = cycleEnd,
                today = LocalDate(2026, 12, 14),
                plannedIncomes = plannedIncomes,
                cycleIncomes = cycleIncomes,
                includeRefundsAsIncome = true,
            )

        val salaryRec = result.items.first { it.plannedIncome.id == "p-salary" }
        val thirteenthRec = result.items.first { it.plannedIncome.id == "p-13th" }
        assertTrue(salaryRec.isReceived)
        assertEquals(PlannedIncomeReceiptSource.BANK_DEPOSIT, salaryRec.source)
        assertEquals(LocalDate(2026, 11, 30), salaryRec.expectedDateInCycle)
        assertFalse(thirteenthRec.isReceived)
        assertEquals(PlannedIncomeReceiptSource.PENDING, thirteenthRec.source)
        assertEquals(LocalDate(2026, 12, 18), thirteenthRec.expectedDateInCycle)
        assertEquals(500_000L, result.pendingPlannedCents)
        // Received (13.856,32) + Pending 13th (5.000,00) = 18.856,32 — never swallows the 13th!
        assertEquals(1_885_632L, result.effectiveActiveIncomeCents)
    }

    @Test
    fun realCashFlowIsInvariantAcrossCardBillPaymentAndThirteenthArrival() {
        val unpaidBills =
            listOf(
                OpenCardBillSummary(
                    cardId = "c1",
                    cardName = "Nubank",
                    closingDay = 26,
                    dueDay = 3,
                    cycleSpendCents = 300_913L,
                    liveBalanceCents = 300_913L,
                    daysUntilClosing = 0,
                    daysUntilDue = 0,
                    openBillAmountCents = 300_913L,
                    isPaid = false,
                    isClosed = true,
                ),
                OpenCardBillSummary(
                    cardId = "c2",
                    cardName = "Mercado Pago",
                    closingDay = 29,
                    dueDay = 4,
                    cycleSpendCents = 417_039L,
                    liveBalanceCents = 417_039L,
                    daysUntilClosing = 0,
                    daysUntilDue = 0,
                    openBillAmountCents = 417_039L,
                    isPaid = false,
                    isClosed = true,
                ),
            )
        val paidBills = unpaidBills.map { it.copy(isPaid = true, paidAmountCents = it.displayAmountCents) }
        val bankBeforeBills =
            listOf(
                BankAccountBalanceSummary(
                    accountId = "b1",
                    itemId = "it1",
                    institutionName = "Nubank",
                    displayLabel = "Nubank",
                    brandId = "nubank",
                    lastDigits = null,
                    ownerLabel = null,
                    balanceCents = 1_000_000L,
                    positiveShareBps = 10_000,
                    status = "UPDATED",
                ),
            )
        val bankAfterBills = listOf(bankBeforeBills.first().copy(balanceCents = 282_048L))
        val bankAfter13th = listOf(bankBeforeBills.first().copy(balanceCents = 782_048L))

        val beforePay =
            FinancialAnalytics.computeCycleCashFlowSnapshot(
                receivedIncomeCents = 1_385_632L,
                recordedExpensesCents = 1_419_284L,
                pendingIncomeCents = 500_000L,
                pendingCommitmentsCents = 0L,
                openCardBills = unpaidBills,
                cycleExpenses = emptyList(),
                bankAccountBalances = bankBeforeBills,
            )
        val afterPay =
            FinancialAnalytics.computeCycleCashFlowSnapshot(
                receivedIncomeCents = 1_385_632L,
                recordedExpensesCents = 1_419_284L,
                pendingIncomeCents = 500_000L,
                pendingCommitmentsCents = 0L,
                openCardBills = paidBills,
                cycleExpenses = emptyList(),
                bankAccountBalances = bankAfterBills,
            )
        val after13th =
            FinancialAnalytics.computeCycleCashFlowSnapshot(
                receivedIncomeCents = 1_885_632L,
                recordedExpensesCents = 1_419_284L,
                pendingIncomeCents = 0L,
                pendingCommitmentsCents = 0L,
                openCardBills = paidBills,
                cycleExpenses = emptyList(),
                bankAccountBalances = bankAfter13th,
            )

        assertEquals(717_952L, beforePay.unpaidCardBillsCents)
        assertEquals(0L, afterPay.unpaidCardBillsCents)
        assertEquals(782_048L, beforePay.projectedRealCashCents)
        assertEquals(782_048L, afterPay.projectedRealCashCents)
        assertEquals(782_048L, after13th.projectedRealCashCents)
    }

    @Test
    fun variableBaselineExcludesExtraordinarySingleAndSplitPixCarPurchases() {
        val everyday =
            listOf(
                Expense("e1", LocalDate(2026, 9, 5), 18_000L, "food", "Mercado", null, PaymentMethod.DEBIT, createdAt = createdAt),
                Expense("e2", LocalDate(2026, 9, 9), 12_000L, "food", "Restaurante", null, PaymentMethod.CREDIT, createdAt = createdAt),
                Expense("e3", LocalDate(2026, 9, 14), 15_000L, "transport", "Posto", null, PaymentMethod.DEBIT, createdAt = createdAt),
            )
        // Case A: single R$ 35.000 PIX car purchase in a small 4-item partial cycle
        val singlePixCycle =
            everyday +
                Expense(
                    id = "car-1",
                    occurredAt = LocalDate(2026, 9, 20),
                    amountCents = 3_500_000L,
                    categoryId = "transport",
                    note = "PIX Concessionaria Carro",
                    merchant = null,
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = createdAt,
                )

        // Case B: split 7x R$ 4.900 PIX car purchase on the same day (under single-tx R$ 5k floor!)
        val splitPixLegs =
            (1..7).map { idx ->
                Expense(
                    id = "car-split-$idx",
                    occurredAt = LocalDate(2026, 9, 20),
                    amountCents = 490_000L,
                    categoryId = "transport",
                    note = "PIX Vendedor Carro",
                    merchant = null,
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = createdAt,
                )
            }
        val splitPixCycle = everyday + splitPixLegs

        val baselineSingle = FinancialAnalytics.computeVariableSpendBaselineCents(listOf(singlePixCycle))
        val baselineSplit = FinancialAnalytics.computeVariableSpendBaselineCents(listOf(splitPixCycle))

        assertEquals(45_000L, baselineSingle)
        assertEquals(45_000L, baselineSplit)
    }

    @Test
    fun monthlyComparisonComputesPaceBalanceCardBillsAndSavedMoneyDelta() {
        val currStart = LocalDate(2026, 11, 27)
        val prevStart = LocalDate(2026, 10, 29)
        val currIncomes =
            listOf(
                IncomeEntry("ci1", LocalDate(2026, 11, 27), 1_385_632L, "Salário", IncomeKind.INCOME, createdAt),
            )
        val prevIncomes =
            listOf(
                IncomeEntry("pi1", LocalDate(2026, 10, 29), 1_250_000L, "Salário", IncomeKind.INCOME, createdAt),
            )
        val currExpenses =
            listOf(
                Expense("ce1", LocalDate(2026, 12, 3), 900_000L, "cat", "Despesa", null, PaymentMethod.CREDIT, createdAt = createdAt),
                // Day 20 expense — after elapsed day 16, must be excluded from active pace comparison
                Expense("ce2", LocalDate(2026, 12, 16), 200_000L, "cat", "Depois", null, PaymentMethod.PIX, createdAt = createdAt),
            )
        val prevExpenses =
            listOf(
                Expense("pe1", LocalDate(2026, 11, 4), 800_000L, "cat", "Despesa ant", null, PaymentMethod.CREDIT, createdAt = createdAt),
                // Day 22 expense — after elapsed day 16, must be excluded from active pace comparison
                Expense("pe2", LocalDate(2026, 11, 19), 500_000L, "cat", "Depois ant", null, PaymentMethod.PIX, createdAt = createdAt),
            )

        val compWithHistory =
            FinancialAnalytics.computePaceAdjustedComparison(
                previousMonth = YearMonth(2026, 11),
                currentCycleExpenses = currExpenses,
                previousCycleExpenses = prevExpenses,
                currentCycleStart = currStart,
                previousCycleStart = prevStart,
                elapsedCycleDays = 16,
                isActiveCycle = true,
                currentCommitmentsCents = 0L,
                previousCommitmentsCents = 50_000L,
                currentCycleIncomes = currIncomes,
                previousCycleIncomes = prevIncomes,
                currentCardBillsCents = 717_952L,
                previousCardBillsCents = 650_000L,
                currentSavedCents = 2_500_000L,
                previousSavedCents = 2_200_000L,
            )

        assertEquals(900_000L, compWithHistory.currentSpentToDateCents)
        assertEquals(800_000L, compWithHistory.previousSpentToDateCents)
        assertEquals(
            compWithHistory.currentSpentToDateCents - compWithHistory.previousSpentToDateCents,
            compWithHistory.spentDeltaCents,
        )
        assertEquals(100_000L, compWithHistory.spentDeltaCents)
        assertEquals(485_632L, compWithHistory.currentBalanceAtPaceCents)
        assertEquals(450_000L, compWithHistory.previousBalanceAtPaceCents)
        assertEquals(35_632L, compWithHistory.balanceAtPaceDeltaCents)
        assertEquals(67_952L, compWithHistory.cardBillsDeltaCents)
        assertEquals(300_000L, compWithHistory.savedDeltaCents)

        val compFirstCycle =
            FinancialAnalytics.computePaceAdjustedComparison(
                previousMonth = YearMonth(2026, 11),
                currentCycleExpenses = currExpenses,
                previousCycleExpenses = prevExpenses,
                currentCycleStart = currStart,
                previousCycleStart = prevStart,
                elapsedCycleDays = 16,
                isActiveCycle = true,
                currentCommitmentsCents = 0L,
                previousCommitmentsCents = 0L,
                currentSavedCents = 2_500_000L,
                previousSavedCents = null,
            )
        assertNull(compFirstCycle.savedDeltaCents)
        assertEquals(2_500_000L, compFirstCycle.currentSavedCents)
    }

    @Test
    fun advisorPromptIncludesBankAccountsCashFlowClosedBillsAndReconciledIncomes() {
        val ctx =
            AdvisorFinancialContext(
                month = YearMonth(2026, 12),
                summary = null,
                forecast = emptyList(),
                activeSubscriptions = 0,
                activeInstallments = 0,
                nextFreedCashMonth = null,
                nextFreedCashCents = 0L,
                categoryBreakdown = emptyList(),
                previousMonthComparison = null,
                recordedMonthCount = 4,
                openCardBills =
                    listOf(
                        AdvisorCardBillContext("Nubank", 300_913L, "2026-11-26", "2026-12-03", isPaid = true, isClosed = true),
                        AdvisorCardBillContext("Caixa", 6_896L, "2026-11-23", "2026-12-01", isPaid = false, isClosed = true),
                    ),
                plannedIncomes =
                    listOf(
                        AdvisorPlannedIncomeContext(
                            name = "Salário",
                            amountCents = 1_250_000L,
                            recurringMonthly = true,
                            expectedDay = 30,
                            startYearMonth = YearMonth(2026, 1),
                            receivedThisMonth = true,
                            receiptSource = "bank_deposit",
                            expectedDateInCycle = "2026-11-30",
                        ),
                        AdvisorPlannedIncomeContext(
                            name = "13º",
                            amountCents = 500_000L,
                            recurringMonthly = false,
                            expectedDay = 18,
                            startYearMonth = YearMonth(2026, 12),
                            receivedThisMonth = false,
                            receiptSource = "pending",
                            expectedDateInCycle = "2026-12-18",
                        ),
                    ),
                bankAccounts = listOf(AdvisorBankAccountContext("Nubank", 282_048L)),
                receivedIncomes = listOf(AdvisorReceivedIncomeContext("TED Salário", "2026-11-27", 1_250_000L, "INCOME")),
                cycleCashFlow =
                    AdvisorCashFlowContext(
                        realizedCycleNetCents = -33_652L,
                        pendingIncomeCents = 500_000L,
                        pendingCommitmentsCents = 0L,
                        unpaidCardBillsCents = 0L,
                        remainingCashOutflowsCents = 0L,
                        currentBankBalanceCents = 282_048L,
                        projectedRealCashCents = 782_048L,
                        cardBillsTotalCents = 717_952L,
                        directExpensesCents = 701_332L,
                    ),
            )

        val prompt = AdvisorPromptBuilder.conversation(ctx, "pt")
        assertTrue(prompt.contains("<bank_accounts total=\"R$ 2.820,48\">"))
        assertTrue(prompt.contains("<cycle_cash_flow "))
        assertTrue(prompt.contains("projected_real_cash=\"R$ 7.820,48\""))
        assertTrue(prompt.contains("status=\"paid\""))
        assertTrue(prompt.contains("status=\"closed\""))
        assertTrue(prompt.contains("reconciled_by=\"bank_deposit\""))
        assertTrue(prompt.contains("reconciled_by=\"pending\""))
        assertTrue(prompt.contains("<received_incomes>"))
    }

    @Test
    fun nextCycleOpenCardBillIncludesBothPostedChargesAndDueInstallmentsWithoutDoubleCounting() {
        val mpCard = CreditCard(id = "card-mp", name = "Mercado Pago", closingDay = 29, dueDay = 4, active = true)
        val jan2027 = YearMonth(2027, 1)
        val jan4 = LocalDate(2027, 1, 4)
        val postedJanExpenses =
            listOf(
                Expense("e1", jan4, 590L, "cat", "Apple", null, PaymentMethod.CREDIT, createdAt = createdAt, creditCardId = "card-mp"),
                Expense("e2", jan4, 1990L, "cat", "Amazon", null, PaymentMethod.CREDIT, createdAt = createdAt, creditCardId = "card-mp"),
                Expense("e3", jan4, 5390L, "cat", "YouTube", null, PaymentMethod.CREDIT, createdAt = createdAt, creditCardId = "card-mp"),
                Expense("e4", jan4, 3390L, "cat", "Claro", null, PaymentMethod.CREDIT, createdAt = createdAt, creditCardId = "card-mp"),
                Expense("e5", jan4, 9990L, "cat", "Selfit", null, PaymentMethod.CREDIT, createdAt = createdAt, creditCardId = "card-mp"),
            )
        val plans =
            listOf(
                InstallmentPlan(
                    id = "inst-evo",
                    name = "Evo",
                    totalInstallments = 2,
                    totalAmountCents = 134_490L,
                    monthlyAmountCents = 67_245L,
                    startYearMonth = YearMonth(2026, 12),
                    endYearMonth = jan2027,
                    categoryId = "cat",
                    active = true,
                    creditCardId = "card-mp",
                ),
                InstallmentPlan(
                    id = "inst-ml",
                    name = "Mercadolivre",
                    totalInstallments = 2,
                    totalAmountCents = 51_000L,
                    monthlyAmountCents = 25_500L,
                    startYearMonth = YearMonth(2026, 12),
                    endYearMonth = jan2027,
                    categoryId = "cat",
                    active = true,
                    creditCardId = "card-mp",
                ),
            )
        val dueSchedules =
            listOf(
                PaymentScheduleItem("s1", ScheduleKind.INSTALLMENT, "inst-evo", "cat", LocalDate(2027, 1, 1), 67_245L, ScheduleStatus.DUE),
                PaymentScheduleItem("s2", ScheduleKind.INSTALLMENT, "inst-ml", "cat", LocalDate(2027, 1, 1), 25_500L, ScheduleStatus.DUE),
            )

        // Before 2/2 posts to Pluggy: cycleSpend (213,50) + DUE installments (927,45) = 1.140,95
        val billsBeforePost =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(mpCard),
                expenses = postedJanExpenses,
                openFinanceAccounts = emptyList(),
                today = LocalDate(2026, 12, 14),
                selectedMonth = jan2027,
                cycleConfig = cycleConfig,
                selectedMonthSchedules = dueSchedules,
                installments = plans,
            )
        assertEquals(114_095L, billsBeforePost.single().displayAmountCents)

        // After Evo 2/2 posts to Pluggy and its schedule is marked PAID: total stays 1.140,95 (zero double count)
        val evoPosted =
            Expense(
                id = "e6",
                occurredAt = LocalDate(2027, 1, 4),
                amountCents = 67_245L,
                categoryId = "cat",
                note = "Evo (2/2)",
                merchant = "Evo",
                paymentMethod = PaymentMethod.CREDIT,
                createdAt = createdAt,
                creditCardId = "card-mp",
            )
        val schedulesAfterPost =
            listOf(
                dueSchedules[0].copy(status = ScheduleStatus.PAID),
                dueSchedules[1],
            )
        val billsAfterPost =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(mpCard),
                expenses = postedJanExpenses + evoPosted,
                openFinanceAccounts = emptyList(),
                today = LocalDate(2026, 12, 14),
                selectedMonth = jan2027,
                cycleConfig = cycleConfig,
                selectedMonthSchedules = schedulesAfterPost,
                installments = plans,
            )
        assertEquals(114_095L, billsAfterPost.single().displayAmountCents)
    }

    @Test
    fun cycleCashFlowPreservesCycleSpendOnCardsWithProjectedItems() {
        val bills =
            listOf(
                OpenCardBillSummary(
                    cardId = "c-proj",
                    cardName = "Card Projected",
                    closingDay = 25,
                    dueDay = 4,
                    cycleSpendCents = 250_000L,
                    liveBalanceCents = 250_000L,
                    daysUntilClosing = 5,
                    daysUntilDue = 14,
                    openBillAmountCents = null,
                    isPaid = false,
                    isClosed = false,
                    projectedScheduleCents = 100_000L,
                    projectedItemsCount = 1,
                ),
            )
        val bankAccounts =
            listOf(
                BankAccountBalanceSummary(
                    accountId = "b1",
                    itemId = "it1",
                    institutionName = "Nubank",
                    displayLabel = "Nubank",
                    brandId = "nubank",
                    lastDigits = null,
                    ownerLabel = null,
                    balanceCents = 1_000_000L,
                    positiveShareBps = 10_000,
                    status = "UPDATED",
                ),
            )

        val snapshot =
            FinancialAnalytics.computeCycleCashFlowSnapshot(
                receivedIncomeCents = 1_000_000L,
                recordedExpensesCents = 250_000L,
                pendingIncomeCents = 0L,
                pendingCommitmentsCents = 100_000L,
                openCardBills = bills,
                cycleExpenses = emptyList(),
                bankAccountBalances = bankAccounts,
            )

        assertTrue(bills.single().isProjected)
        // Posted cycle spend (250k) stays in unpaidCardBillsCents; projected schedule (100k) is counted once in pendingCommitmentsCents.
        assertEquals(250_000L, snapshot.unpaidCardBillsCents)
        assertEquals(350_000L, snapshot.remainingCashOutflowsCents)
        assertEquals(650_000L, snapshot.projectedRealCashCents)
    }

    @Test
    fun openCardBillDoesNotAttributePriorBillFullPaymentToNextCycleWhenGapExceedsTenDays() {
        val card =
            CreditCard(
                id = "card-gap",
                name = "Long Gap Card",
                closingDay = 25,
                dueDay = 17,
                active = true,
            )
        val linkedAccount =
            OpenFinanceAccount(
                id = "acc-gap",
                itemId = "item-gap",
                institutionName = "Bank",
                name = "Long Gap Card",
                type = OpenFinanceAccountType.CREDIT,
                enabled = true,
                mappedCreditCardId = "card-gap",
                creditClosingDay = 25,
                creditDueDay = 17,
            )
        val priorBill =
            OpenFinanceCreditBill(
                id = "bill-nov",
                accountId = "acc-gap",
                dueDate = LocalDate(2026, 12, 17),
                closingDate = LocalDate(2026, 11, 25),
                totalAmountCents = 300_000L,
                payments =
                    listOf(
                        // Paid on Dec 17 — inside [Dec 25 - 10d .. Jan 17 + 10d], but belongs to prior bill (before Dec 25 closing).
                        OpenFinanceCreditBillPayment(
                            paymentDate = LocalDate(2026, 12, 17),
                            amountCents = 300_000L,
                            valueType = "FULL_PAYMENT",
                        ),
                    ),
            )
        val nextBill =
            OpenFinanceCreditBill(
                id = "bill-dec",
                accountId = "acc-gap",
                dueDate = LocalDate(2027, 1, 17),
                closingDate = LocalDate(2026, 12, 25),
                totalAmountCents = 180_000L,
                payments = emptyList(),
            )

        val summaries =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(card),
                expenses = emptyList(),
                openFinanceAccounts = listOf(linkedAccount),
                today = LocalDate(2026, 12, 28),
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CALENDAR_MONTH),
                creditBills = listOf(priorBill, nextBill),
            )

        val nextSummary = summaries.single()
        assertEquals(180_000L, nextSummary.openBillAmountCents)
        assertEquals(0L, nextSummary.paidAmountCents)
        assertFalse(nextSummary.isPaid)

        // Contrast: early payment attached to prior bill that occurred ON OR AFTER next bill's closingDate IS captured.
        val priorBillWithEarlyNextPayment =
            priorBill.copy(
                payments =
                    priorBill.payments +
                        OpenFinanceCreditBillPayment(
                            paymentDate = LocalDate(2026, 12, 26),
                            amountCents = 180_000L,
                            valueType = "FULL_PAYMENT",
                        ),
            )
        val paidSummaries =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(card),
                expenses = emptyList(),
                openFinanceAccounts = listOf(linkedAccount),
                today = LocalDate(2026, 12, 28),
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CALENDAR_MONTH),
                creditBills = listOf(priorBillWithEarlyNextPayment, nextBill),
            )
        assertEquals(180_000L, paidSummaries.single().paidAmountCents)
        assertTrue(paidSummaries.single().isPaid)
    }

    @Test
    fun reconcilePlannedIncomesPreservesManuallyMarkedUnmatchedIncomeAlongsideBankDeposit() {
        val dec = YearMonth(2026, 12)
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(dec, cycleConfig)
        val plannedIncomes =
            listOf(
                PlannedIncome(
                    id = "p-salary",
                    name = "Salário",
                    amountCents = 1_000_000L,
                    recurringMonthly = true,
                    expectedDay = 30,
                    startYearMonth = YearMonth(2026, 1),
                    createdAt = createdAt,
                ),
                PlannedIncome(
                    id = "p-freelance",
                    name = "Freelance",
                    amountCents = 200_000L,
                    recurringMonthly = false,
                    expectedDay = 10,
                    startYearMonth = dec,
                    receivedYearMonths = setOf(dec),
                    createdAt = createdAt,
                ),
            )
        val cycleIncomes =
            listOf(
                IncomeEntry(
                    id = "inc-salary",
                    receivedAt = LocalDate(2026, 11, 27),
                    amountCents = 1_000_000L,
                    description = "TED Salário",
                    kind = IncomeKind.INCOME,
                    createdAt = createdAt,
                ),
            )

        val result =
            FinancialAnalytics.reconcilePlannedIncomes(
                yearMonth = dec,
                cycleStart = cycleStart,
                cycleEnd = cycleEnd,
                today = LocalDate(2026, 12, 14),
                plannedIncomes = plannedIncomes,
                cycleIncomes = cycleIncomes,
                includeRefundsAsIncome = true,
            )

        val freelance = result.items.first { it.plannedIncome.id == "p-freelance" }
        assertEquals(PlannedIncomeReceiptSource.MANUAL, freelance.source)
        assertNull(freelance.matchedIncomeId)
        assertEquals(1_200_000L, result.effectiveActiveIncomeCents)
        assertEquals(1_200_000L, result.effectiveActiveNonRefundIncomeCents)

        // Adding a smaller unmatched refund must not swallow the manual unmatched floor.
        val withRefund =
            FinancialAnalytics.reconcilePlannedIncomes(
                yearMonth = dec,
                cycleStart = cycleStart,
                cycleEnd = cycleEnd,
                today = LocalDate(2026, 12, 14),
                plannedIncomes = plannedIncomes,
                cycleIncomes =
                    cycleIncomes +
                        IncomeEntry(
                            id = "inc-refund",
                            receivedAt = LocalDate(2026, 12, 3),
                            amountCents = 50_000L,
                            description = "Reembolso",
                            kind = IncomeKind.REFUND,
                            createdAt = createdAt,
                        ),
                includeRefundsAsIncome = true,
            )
        assertEquals(1_200_000L, withRefund.effectiveActiveIncomeCents)
        assertEquals(1_200_000L, withRefund.effectiveActiveNonRefundIncomeCents)
    }
}
