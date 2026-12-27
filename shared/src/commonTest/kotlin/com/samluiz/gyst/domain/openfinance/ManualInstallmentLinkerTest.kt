package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ManualInstallmentLinkerTest {
    @Test
    fun linksPlanWithoutSharedNameWhenPurchaseIsUnambiguous() {
        val links = ManualInstallmentLinker.link(listOf(plan("p", "Passagens")), listOf(purchase("AEREA LINHAS")))

        assertEquals(listOf("p"), links.map { it.manualPlan.id })
    }

    @Test
    fun ignoresPurchasesFromAnotherCardCountStartOrAmount() {
        val base = purchase("AEREA LINHAS")
        val others =
            listOf(
                base.copy(creditCardId = "other"),
                base.copy(totalInstallments = 4),
                base.copy(startYearMonth = YearMonth(2027, 2)),
                base.copy(monthlyAmountCents = base.monthlyAmountCents + 4L),
            )

        assertTrue(ManualInstallmentLinker.link(listOf(plan("p", "Passagens")), others).isEmpty())
    }

    @Test
    fun leavesAmbiguousPurchasesUnlinked() {
        val purchases = listOf(purchase("LOJA AZUL"), purchase("LOJA VERDE"))

        assertTrue(ManualInstallmentLinker.link(listOf(plan("p", "Presente")), purchases).isEmpty())
    }

    @Test
    fun sharedNameResolvesEqualPurchasesAndLeavesTheRemainingPairUnambiguous() {
        val purchases = listOf(purchase("HOTEL CENTRAL"), purchase("AEREA LINHAS"))
        val plans = listOf(plan("flight", "Passagens"), plan("hotel", "Hotel RJ"))

        val linked =
            ManualInstallmentLinker.link(plans, purchases)
                .associate { it.manualPlan.id to it.purchase.metadata.descriptionRaw }

        assertEquals(mapOf("hotel" to "HOTEL CENTRAL", "flight" to "AEREA LINHAS"), linked)
    }

    private fun plan(
        id: String,
        name: String,
    ) = InstallmentPlan(
        id = id,
        name = name,
        totalInstallments = 3,
        monthlyAmountCents = 10_000L,
        totalAmountCents = 30_000L,
        startYearMonth = YearMonth(2027, 1),
        endYearMonth = YearMonth(2027, 3),
        categoryId = "cat",
        active = true,
        creditCardId = "card",
    )

    private fun purchase(description: String) =
        BankInstallmentPurchase(
            creditCardId = "card",
            totalInstallments = 3,
            monthlyAmountCents = 10_000L,
            startYearMonth = YearMonth(2027, 1),
            metadata =
                OpenFinanceEntityMetadata(
                    entityKind = OpenFinanceEntityKind.INSTALLMENT,
                    entityId = "",
                    descriptionRaw = description,
                ),
        )
}
