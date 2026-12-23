package com.samluiz.gyst.data.advisor

import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.service.AdvisorActionProposal
import com.samluiz.gyst.domain.service.deriveAutoConversationTitle
import com.samluiz.gyst.domain.service.parseAdvisorMessage
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AdvisorActionProposalTest {
    @Test
    fun parsesAllSupportedActionBlocksAndStripsFenceFromMarkdown() {
        val raw =
            """
            Perfeito! Preparei o lançamento do seu 13º salário e a meta de viagem:

            ```gyst-action
            {"type":"add_planned_income","name":"13º Salário","amount":4000.0,"recurring_monthly":false,"expected_day":20,"start_month":"2026-12"}
            ```

            ```gyst-action
            {"type":"create_savings_goal","name":"Viagem Japão","target_amount":18000.0,"target_month":"2027-12","monthly_allocation_percent":12}
            ```
            """.trimIndent()

        val parsed = parseAdvisorMessage(raw, fallbackMonth = YearMonth(2026, 12))
        assertFalse(parsed.hasPendingActionBlock)
        assertFalse(parsed.markdownContent.contains("gyst-action"))
        assertTrue(parsed.markdownContent.contains("13º salário"))
        assertEquals(2, parsed.actions.size)

        val income = assertIs<AdvisorActionProposal.AddPlannedIncome>(parsed.actions[0])
        assertEquals("13º Salário", income.name)
        assertEquals(400_000L, income.amountCents)
        assertFalse(income.recurringMonthly)
        assertEquals(20, income.expectedDay)
        assertEquals(YearMonth(2026, 12), income.startYearMonth)

        val goal = assertIs<AdvisorActionProposal.CreateSavingsGoal>(parsed.actions[1])
        assertEquals("Viagem Japão", goal.name)
        assertEquals(1_800_000L, goal.targetCents)
        assertEquals(YearMonth(2027, 12), goal.targetMonth)
        assertEquals(1200, goal.monthlyAllocationPercentBps)
    }

    @Test
    fun hidesIncompleteActionFenceWhileStreaming() {
        val streaming =
            """
            Vou agendar seu IPVA para janeiro.

            ```gyst-action
            {"type":"add_planned_expense","name":"IPVA
            """.trimIndent()

        val parsed = parseAdvisorMessage(streaming, fallbackMonth = YearMonth(2026, 12))
        assertTrue(parsed.hasPendingActionBlock)
        assertTrue(parsed.actions.isEmpty())
        assertEquals("Vou agendar seu IPVA para janeiro.", parsed.markdownContent)
    }

    @Test
    fun ignoresMalformedJsonGracefullyAndParsesExpenseAndInstallment() {
        val raw =
            """
            Aqui está o plano:

            ```gyst-action
            {not valid json}
            ```

            ```gyst-action
            {"type":"add_planned_expense","name":"IPVA","amount":1250.5,"due_date":"2027-01-15","category":"Transporte"}
            ```

            ```gyst-action
            {"type":"add_installment","name":"Notebook","total_amount":4500.0,"total_installments":10,"category":"Compras"}
            ```
            """.trimIndent()

        val parsed = parseAdvisorMessage(raw, fallbackMonth = YearMonth(2026, 12))
        assertEquals(2, parsed.actions.size)
        val expense = assertIs<AdvisorActionProposal.AddPlannedExpense>(parsed.actions[0])
        assertEquals(125_050L, expense.amountCents)
        assertEquals(LocalDate(2027, 1, 15), expense.dueDate)
        val installment = assertIs<AdvisorActionProposal.AddInstallment>(parsed.actions[1])
        assertEquals(450_000L, installment.totalAmountCents)
        assertEquals(10, installment.totalInstallments)
    }

    @Test
    fun parsesVariableBudgetCapWithExactLongCentsAndDecimalFallback() {
        val raw =
            """
            Recomendo limitar seus gastos variáveis para ganhar folga.

            ```gyst-action
            {"type":"set_variable_budget_cap","monthly_cap_cents":9999999999}
            ```

            ```gyst-action {"type":"set_variable_budget_cap","monthly_cap":2500.75}```
            """.trimIndent()

        val parsed = parseAdvisorMessage(raw, fallbackMonth = YearMonth(2026, 12))
        assertFalse(parsed.hasPendingActionBlock)
        assertFalse(parsed.markdownContent.contains("gyst-action"))
        assertEquals(2, parsed.actions.size)

        val exactCap = assertIs<AdvisorActionProposal.SetVariableBudgetCap>(parsed.actions[0])
        assertEquals(9_999_999_999L, exactCap.monthlyCapCents)

        val fallbackCap = assertIs<AdvisorActionProposal.SetVariableBudgetCap>(parsed.actions[1])
        assertEquals(250_075L, fallbackCap.monthlyCapCents)
    }

    @Test
    fun rejectsInvalidVariableBudgetCapProposals() {
        val raw =
            """
            ```gyst-action
            {"type":"set_variable_budget_cap","monthly_cap_cents":0}
            ```

            ```gyst-action
            {"type":"set_variable_budget_cap","monthly_cap_cents":-500}
            ```

            ```gyst-action
            {"type":"set_variable_budget_cap"}
            ```
            """.trimIndent()

        val parsed = parseAdvisorMessage(raw, fallbackMonth = YearMonth(2026, 12))
        assertTrue(parsed.actions.isEmpty())
        assertEquals("", parsed.markdownContent)
    }

    @Test
    fun derivesCleanAutoConversationTitle() {
        assertEquals(
            "Posso parcelar um notebook de R$ 4.500?",
            deriveAutoConversationTitle("  Posso parcelar um notebook de R$ 4.500?\n"),
        )
        val longPrompt = "Analise minha previsão dos próximos 12 meses: onde estão os meses de maior risco?"
        val title = deriveAutoConversationTitle(longPrompt)
        assertTrue(title.length <= 43)
        assertTrue(title.endsWith("…"))
    }

    @Test
    fun parsesAllNineActionTypesIncludingOperationalChips() {
        val raw =
            """
            Ações sugeridas:

            ```gyst-action
            {"type":"add_planned_income","name":"Freela","amount_cents":200000,"recurring_monthly":false,"expected_day":15,"start_month":"2026-12"}
            ```
            ```gyst-action
            {"type":"add_planned_expense","name":"IPVA","amount_cents":120000,"due_date":"2027-01-15","category":"Transporte"}
            ```
            ```gyst-action
            {"type":"create_savings_goal","name":"Reserva","target_cents":1000000,"target_month":"2027-12","monthly_allocation_percent":15}
            ```
            ```gyst-action
            {"type":"add_installment","name":"TV","total_amount_cents":300000,"total_installments":10,"category":"Casa"}
            ```
            ```gyst-action
            {"type":"set_variable_budget_cap","monthly_cap_cents":250000}
            ```
            ```gyst-action
            {"type":"move_income_to_cycle","income_description":"Salário","target_month":"2027-01"}
            ```
            ```gyst-action
            {"type":"recategorize_merchant","merchant_keyword":"iFood","category_name":"Alimentação","save_rule":true}
            ```
            ```gyst-action
            {"type":"mark_bill_paid","card_name":"Nubank","amount_cents":125000}
            ```
            ```gyst-action
            {"type":"update_subscription_amount","subscription_name":"Netflix","new_amount_cents":5990}
            ```
            """.trimIndent()

        val parsed = parseAdvisorMessage(raw, fallbackMonth = YearMonth(2026, 12))
        assertFalse(parsed.hasPendingActionBlock)
        assertEquals(9, parsed.actions.size)

        assertIs<AdvisorActionProposal.AddPlannedIncome>(parsed.actions[0])
        assertIs<AdvisorActionProposal.AddPlannedExpense>(parsed.actions[1])
        assertIs<AdvisorActionProposal.CreateSavingsGoal>(parsed.actions[2])
        assertIs<AdvisorActionProposal.AddInstallment>(parsed.actions[3])
        assertIs<AdvisorActionProposal.SetVariableBudgetCap>(parsed.actions[4])

        val move = assertIs<AdvisorActionProposal.MoveIncomeToCycle>(parsed.actions[5])
        assertEquals("Salário", move.incomeDescription)
        assertEquals(YearMonth(2027, 1), move.targetMonth)

        val recat = assertIs<AdvisorActionProposal.RecategorizeMerchant>(parsed.actions[6])
        assertEquals("iFood", recat.merchantKeyword)
        assertEquals("Alimentação", recat.categoryName)
        assertTrue(recat.saveRule)

        val billPaid = assertIs<AdvisorActionProposal.MarkBillPaid>(parsed.actions[7])
        assertEquals("Nubank", billPaid.cardName)
        assertEquals(125_000L, billPaid.amountCents)

        val updateSub = assertIs<AdvisorActionProposal.UpdateSubscriptionAmount>(parsed.actions[8])
        assertEquals("Netflix", updateSub.subscriptionName)
        assertEquals(5_990L, updateSub.newAmountCents)
    }

    @Test
    fun parsesMarkBillPaidWithoutAmountAndRejectsInvalidNewActions() {
        val raw =
            """
            ```gyst-action
            {"type":"mark_bill_paid","card_name":"Caixa Elo"}
            ```
            ```gyst-action
            {"type":"mark_bill_paid","card_name":"Caixa Elo","amount_cents":-100}
            ```
            ```gyst-action
            {"type":"move_income_to_cycle","income_description":"Salário","target_month":"bad"}
            ```
            ```gyst-action
            {"type":"recategorize_merchant","merchant_keyword":"iFood"}
            ```
            ```gyst-action
            {"type":"update_subscription_amount","subscription_name":"Netflix","new_amount_cents":0}
            ```
            """.trimIndent()

        val parsed = parseAdvisorMessage(raw, fallbackMonth = YearMonth(2026, 12))
        assertEquals(1, parsed.actions.size)
        val billPaid = assertIs<AdvisorActionProposal.MarkBillPaid>(parsed.actions[0])
        assertEquals("Caixa Elo", billPaid.cardName)
        assertEquals(null, billPaid.amountCents)
    }
}
