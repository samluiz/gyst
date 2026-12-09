package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class SubscriptionBillingModeTest {
    private val nubankCard = CreditCard(id = "card-nubank", name = "Nubank", closingDay = 1, dueDay = 8)
    private val caixaCard = CreditCard(id = "card-caixa", name = "Caixa", closingDay = 23, dueDay = 1)
    private val cycleConfig = FinancialCycleConfig()

    private val recentCreditExpense =
        Expense(
            id = "exp-client-co-dec",
            amountCents = 7_500L,
            categoryId = "cat-internet",
            occurredAt = LocalDate(2026, 12, 8),
            note = "Client Co Servicos de Rede Nordeste",
            paymentMethod = PaymentMethod.CREDIT,
            creditCardId = nubankCard.id,
            createdAt = Instant.fromEpochMilliseconds(0L),
        )

    private val janSchedule =
        PaymentScheduleItem(
            id = "sch-sub-jan",
            kind = ScheduleKind.SUBSCRIPTION,
            refId = "sub-internet",
            categoryId = "cat-internet",
            dueDate = LocalDate(2027, 1, 27),
            amountCents = 7_500L,
            status = ScheduleStatus.DUE,
        )

    @Test
    fun accountBillingModeUnlinksSubscriptionFromInferredCreditCardBill() {
        val autoSub =
            Subscription(
                id = "sub-internet",
                name = "Client Co Servicos de Rede Nordeste",
                amountCents = 7_500L,
                billingDay = 27,
                categoryId = "cat-internet",
                active = true,
                startYearMonth = YearMonth(2026, 12),
                billingMode = SubscriptionBillingMode.AUTO,
            )
        val autoBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(nubankCard, caixaCard),
                expenses = emptyList(),
                openFinanceAccounts = emptyList(),
                creditBills = emptyList(),
                selectedMonth = YearMonth(2027, 1),
                today = LocalDate(2026, 12, 9),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = listOf(janSchedule),
                subscriptions = listOf(autoSub),
                cardLookupExpenses = listOf(recentCreditExpense),
            )
        assertEquals(7_500L, autoBills.first { it.cardId == nubankCard.id }.projectedScheduleCents)

        val accountSub = autoSub.copy(billingMode = SubscriptionBillingMode.ACCOUNT, creditCardId = null)
        val accountBills =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(nubankCard, caixaCard),
                expenses = emptyList(),
                openFinanceAccounts = emptyList(),
                creditBills = emptyList(),
                selectedMonth = YearMonth(2027, 1),
                today = LocalDate(2026, 12, 9),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = listOf(janSchedule),
                subscriptions = listOf(accountSub),
                cardLookupExpenses = listOf(recentCreditExpense),
            )
        assertEquals(0L, accountBills.first { it.cardId == nubankCard.id }.projectedScheduleCents)
        assertEquals(0L, accountBills.first { it.cardId == caixaCard.id }.projectedScheduleCents)
    }

    @Test
    fun cardBillingModeProjectsExplicitlyOntoSelectedCardEvenWithoutPriorHistory() {
        val explicitCardSub =
            Subscription(
                id = "sub-internet",
                name = "Client Co Servicos de Rede Nordeste",
                amountCents = 7_500L,
                billingDay = 27,
                categoryId = "cat-internet",
                active = true,
                startYearMonth = YearMonth(2026, 12),
                billingMode = SubscriptionBillingMode.CARD,
                creditCardId = caixaCard.id,
            )
        val bills =
            FinancialAnalytics.computeOpenCardBills(
                cards = listOf(nubankCard, caixaCard),
                expenses = emptyList(),
                openFinanceAccounts = emptyList(),
                creditBills = emptyList(),
                selectedMonth = YearMonth(2027, 1),
                today = LocalDate(2026, 12, 9),
                cycleConfig = cycleConfig,
                selectedMonthSchedules = listOf(janSchedule),
                subscriptions = listOf(explicitCardSub),
                cardLookupExpenses = listOf(recentCreditExpense),
            )
        assertEquals(0L, bills.first { it.cardId == nubankCard.id }.projectedScheduleCents)
        assertEquals(7_500L, bills.first { it.cardId == caixaCard.id }.projectedScheduleCents)
    }
}
