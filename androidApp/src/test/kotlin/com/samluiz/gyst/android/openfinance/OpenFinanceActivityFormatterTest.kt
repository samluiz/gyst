package com.samluiz.gyst.android.openfinance

import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityEvent
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityEventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenFinanceActivityFormatterTest {
    private val ptStrings =
        OpenFinanceNotificationStrings(
            expenseTitle = { bank -> "Nova compra • $bank" },
            expenseBody = { amt, merchant -> "$amt em $merchant" },
            transferOutTitle = { bank -> "Transferência enviada • $bank" },
            transferOutBody = { amt, target -> "$amt — $target" },
            incomeTitle = { bank -> "Nova receita • $bank" },
            incomeBody = { amt, source -> "$amt — $source" },
            incomeBodyWithBalance = { amt, source, bal -> "$amt — $source • Saldo: $bal" },
            refundTitle = { bank -> "Estorno recebido • $bank" },
            refundBody = { amt, source -> "$amt — $source" },
            internalTitle = "Transferência entre contas",
            internalBody = { amt -> "$amt movimentados entre suas contas" },
            balanceUpTitle = { bank -> "Saldo aumentou • $bank" },
            balanceUpBody = { delta, bal -> "+$delta • Saldo atual: $bal" },
            batchTitle = { count -> "$count novas movimentações no Open Finance" },
            batchMore = { extra -> "+$extra mais" },
        )

    @Test
    fun `formats expense transfer out and refund events and redacts long numbers`() {
        val expense =
            OpenFinanceActivityFormatter.formatSingle(
                OpenFinanceActivityEvent(
                    id = "tx:1",
                    kind = OpenFinanceActivityEventKind.EXPENSE,
                    title = "Padaria Central 4111222233334444",
                    institutionName = "Nubank",
                    amountCents = 4_290L,
                    paymentMethod = PaymentMethod.CREDIT,
                ),
                ptStrings,
            )
        assertEquals("Nova compra • Nubank", expense.title)
        assertTrue(expense.body.contains("R$ 42,90"))
        assertFalse(expense.body.contains("4111222233334444"))

        val transferOut =
            OpenFinanceActivityFormatter.formatSingle(
                OpenFinanceActivityEvent(
                    id = "tx:2",
                    kind = OpenFinanceActivityEventKind.TRANSFER_OUT,
                    title = "Pix • Energia Estadual",
                    institutionName = "Itaú",
                    amountCents = 17_140L,
                    paymentMethod = PaymentMethod.PIX,
                ),
                ptStrings,
            )
        assertEquals("Transferência enviada • Itaú", transferOut.title)
        assertEquals("R$ 171,40 — Pix • Energia Estadual", transferOut.body)

        val refund =
            OpenFinanceActivityFormatter.formatSingle(
                OpenFinanceActivityEvent(
                    id = "tx:4",
                    kind = OpenFinanceActivityEventKind.REFUND,
                    title = "Estorno Loja",
                    institutionName = "Nubank",
                    amountCents = 8_990L,
                ),
                ptStrings,
            )
        assertEquals("Estorno recebido • Nubank", refund.title)
        assertEquals("R$ 89,90 — Estorno Loja", refund.body)
    }

    @Test
    fun `formats income internal transfer and balance increase events`() {
        val income =
            OpenFinanceActivityFormatter.formatSingle(
                OpenFinanceActivityEvent(
                    id = "tx:3",
                    kind = OpenFinanceActivityEventKind.INCOME,
                    title = "Salário Mensal",
                    institutionName = "Itaú",
                    amountCents = 500_000L,
                    newBalanceCents = 570_847L,
                ),
                ptStrings,
            )
        assertEquals("Nova receita • Itaú", income.title)
        assertEquals("R$ 5.000,00 — Salário Mensal • Saldo: R$ 5.708,47", income.body)

        val internal =
            OpenFinanceActivityFormatter.formatSingle(
                OpenFinanceActivityEvent(
                    id = "xfer:5",
                    kind = OpenFinanceActivityEventKind.INTERNAL_TRANSFER,
                    title = "Pix enviado",
                    institutionName = "Nubank",
                    amountCents = 100_000L,
                ),
                ptStrings,
            )
        assertEquals("Transferência entre contas", internal.title)
        assertEquals("R$ 1.000,00 movimentados entre suas contas", internal.body)

        val balanceUp =
            OpenFinanceActivityFormatter.formatSingle(
                OpenFinanceActivityEvent(
                    id = "bal:6",
                    kind = OpenFinanceActivityEventKind.BALANCE_INCREASE,
                    title = "Nu Conta",
                    institutionName = "Nubank",
                    amountCents = 25_000L,
                    newBalanceCents = 105_586L,
                ),
                ptStrings,
            )
        assertEquals("Saldo aumentou • Nubank", balanceUp.title)
        assertEquals("+R$ 250,00 • Saldo atual: R$ 1.055,86", balanceUp.body)
    }

    @Test
    fun `batches more than three events into a single summary notification`() {
        val events =
            (1..5).map { idx ->
                OpenFinanceActivityEvent(
                    id = "tx:$idx",
                    kind = OpenFinanceActivityEventKind.EXPENSE,
                    title = "Loja $idx",
                    institutionName = "Nubank",
                    amountCents = idx * 1_000L,
                )
            }

        val formatted = OpenFinanceActivityFormatter.format(events, ptStrings)

        assertEquals(1, formatted.size)
        val summary = formatted.single()
        assertEquals("5 novas movimentações no Open Finance", summary.title)
        assertEquals(5, summary.expandedLines.size)
        assertEquals("+1 mais", summary.expandedLines.last())
    }
}
