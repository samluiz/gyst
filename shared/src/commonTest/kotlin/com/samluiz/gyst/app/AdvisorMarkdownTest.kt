package com.samluiz.gyst.app

import kotlin.test.Test
import kotlin.test.assertEquals

class AdvisorMarkdownTest {
    @Test
    fun escapesCompleteRealSymbolsForMarkdownRendering() {
        assertEquals(
            "R\\$ 7.855 e R\\$ 676",
            prepareAdvisorMarkdown("R$ 7.855 e R$ 676"),
        )
    }

    @Test
    fun repairsIncompleteRealPrefixesBeforeRendering() {
        assertEquals(
            "Você terá R\\$ 1.493 livres.",
            prepareAdvisorMarkdown("Você terá R 1.493 livres."),
        )
    }

    @Test
    fun preservesAlreadyEscapedSymbolsAndOrdinaryText() {
        assertEquals(
            "Valor: R\\$ 10.000. Resposta Rápida.",
            prepareAdvisorMarkdown("Valor: R\\$ 10.000. Resposta Rápida."),
        )
    }

    @Test
    fun stripsLeakedFinancialContextXmlTagsFromModelReply() {
        val raw =
            """
            <current_date today="2026-12-10"
            cycle_status="active" />
            Agora você foi direto ao ponto: não falta pagar nada.
            """.trimIndent()
        assertEquals(
            "Agora você foi direto ao ponto: não falta pagar nada.",
            prepareAdvisorMarkdown(raw),
        )
    }

    @Test
    fun replacesInlineHtmlBreakTagsInsideMarkdownTables() {
        val raw = "Saída projetada: **R$ 16.424,91**<br>Sobra projetada: **R$ 12.075,09**"
        assertEquals(
            "Saída projetada: **R\\$ 16.424,91** · Sobra projetada: **R\\$ 12.075,09**",
            prepareAdvisorMarkdown(raw),
        )
    }
}
