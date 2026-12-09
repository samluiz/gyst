package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardLinkedInstallmentTest {
    private val caixaCard = CreditCard(id = "card-caixa", name = "Caixa Elo", closingDay = 21, dueDay = 5)
    private val nubankCard = CreditCard(id = "card-nubank", name = "Nubank", closingDay = 26, dueDay = 3)
    private val cycleConfig = FinancialCycleConfig()

    @Test
    fun cardLinkedInstallmentProjectsIntoOpenAndFutureCardBillsWithoutAffectingOtherCards() {
        val plan =
            InstallmentPlan(
                id = "inst-notebook",
                name = "Notebook",
                totalInstallments = 10,
                totalAmountCents = 500_000L,
                monthlyAmountCents = 50_000L,
                startYearMonth = YearMonth(2026, 12),
                endYearMonth = YearMonth(2027, 9),
                categoryId = "cat-tech",
                active = true,
                creditCardId = caixaCard.id,
            )
        val decSchedule =
            PaymentScheduleItem(
                id = "sch-dec",
                kind = ScheduleKind.INSTALLMENT,
                refId = plan.id,
                categoryId = plan.categoryId,
                dueDate = LocalDate(2026, 12, 1),
                amountCents = 50_000L,
                status = ScheduleStatus.DUE,
            )
        val janSchedule =
            PaymentScheduleItem(
                id = "sch-jan",
                kind = ScheduleKind.INSTALLMENT,
                refId = plan.id,
                categoryId = plan.categoryId,
                dueDate = LocalDate(2027, 1, 1),
                amountCents = 50_000L,
                status = ScheduleStatus.DUE,
            )

        // Current open month (no closed bill yet)
        val decBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(caixaCard, nubankCard),
                expenses = emptyList(),
                openFinanceAccounts = emptyList(),
                today = LocalDate(2026, 12, 8),
                selectedMonth = YearMonth(2026, 12),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = listOf(decSchedule),
                installments = listOf(plan),
            ).associateBy { it.cardId }

        assertEquals(50_000L, decBills[caixaCard.id]!!.displayAmountCents)
        assertTrue(decBills[caixaCard.id]!!.isProjected)
        assertEquals(500_000L, decBills[caixaCard.id]!!.trackedFutureInstallmentsCents)
        assertEquals(0L, decBills[nubankCard.id]!!.displayAmountCents)

        // Future month (Prevista)
        val janBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(caixaCard, nubankCard),
                expenses = emptyList(),
                openFinanceAccounts = emptyList(),
                today = LocalDate(2026, 12, 8),
                selectedMonth = YearMonth(2027, 1),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = listOf(janSchedule),
                installments = listOf(plan),
            ).associateBy { it.cardId }

        assertEquals(50_000L, janBills[caixaCard.id]!!.displayAmountCents)
        assertTrue(janBills[caixaCard.id]!!.isProjected)
        assertEquals(0L, janBills[nubankCard.id]!!.displayAmountCents)
    }

    @Test
    fun closedOpenFinanceBillSuppressesProjectedCardInstallmentToPreventDoubleCounting() {
        val plan =
            InstallmentPlan(
                id = "inst-tv",
                name = "Smart TV",
                totalInstallments = 6,
                totalAmountCents = 300_000L,
                monthlyAmountCents = 50_000L,
                startYearMonth = YearMonth(2026, 12),
                endYearMonth = YearMonth(2027, 5),
                categoryId = "cat-home",
                active = true,
                creditCardId = caixaCard.id,
            )
        val decSchedule =
            PaymentScheduleItem(
                id = "sch-dec",
                kind = ScheduleKind.INSTALLMENT,
                refId = plan.id,
                categoryId = plan.categoryId,
                dueDate = LocalDate(2026, 12, 1),
                amountCents = 50_000L,
                status = ScheduleStatus.DUE,
            )
        val ofAccount =
            OpenFinanceAccount(
                id = "acc-caixa",
                itemId = "item-caixa",
                institutionName = "Caixa",
                name = "Caixa Elo",
                type = OpenFinanceAccountType.CREDIT,
                balanceCents = 250_000L,
                mappedCreditCardId = caixaCard.id,
                enabled = true,
            )
        val closedBill =
            OpenFinanceCreditBill(
                id = "bill-dec",
                accountId = ofAccount.id,
                dueDate = LocalDate(2026, 12, 5),
                closingDate = LocalDate(2026, 11, 21),
                totalAmountCents = 180_000L,
            )

        val bills =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(caixaCard),
                expenses = emptyList(),
                openFinanceAccounts = listOf(ofAccount),
                today = LocalDate(2026, 12, 8),
                creditBills = listOf(closedBill),
                selectedMonth = YearMonth(2026, 12),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = listOf(decSchedule),
                installments = listOf(plan),
            ).associateBy { it.cardId }

        assertEquals(180_000L, bills[caixaCard.id]!!.displayAmountCents)
        assertFalse(bills[caixaCard.id]!!.isProjected)
        assertEquals(0L, bills[caixaCard.id]!!.projectedScheduleCents)
    }
}
