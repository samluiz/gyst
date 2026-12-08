package com.samluiz.gyst.app

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConceptHelpTest {
    @Test
    fun allFinancialConceptsHaveNonEmptyLocalizedHelpInPortugueseAndEnglish() {
        val palette =
            GystExtendedPalette(
                accent = Color.Cyan,
                surfaceElevated = Color.DarkGray,
                surfaceSubtle = Color.DarkGray,
                hairline = Color.Gray,
                positive = Color.Green,
                warning = Color.Yellow,
                negative = Color.Red,
                chartIncome = Color.Green,
                chartExpense = Color.Red,
                chartCommitments = Color.Yellow,
                chartFreeLine = Color.Blue,
                chartSeries = emptyList(),
            )
        listOf("pt", "en").forEach { lang ->
            val strings = appStringsForLanguage(lang)
            FinancialConcept.entries.forEach { concept ->
                val entry =
                    buildConceptHelpEntry(
                        concept = concept,
                        s = strings,
                        palette = palette,
                        primaryColor = Color.White,
                        mutedColor = Color.Gray,
                    )
                assertTrue(entry.title.isNotBlank(), "Missing title for $concept ($lang)")
                assertTrue(entry.summary.isNotBlank(), "Missing summary for $concept ($lang)")
                assertTrue(entry.bullets.isNotEmpty(), "Missing bullets for $concept ($lang)")
                assertTrue(entry.bullets.all { it.text.isNotBlank() }, "Blank bullet for $concept ($lang)")
            }
        }
    }

    @Test
    fun spendingPaceAndProjectedBalanceLiveSummariesReflectExactNumbers() {
        val pt = appStringsForLanguage("pt")
        val balanceLine =
            formatProjectedBalanceLiveSummary(
                s = pt,
                incomeCents = 1_010_000L,
                expensesCents = 364_412L,
                commitmentsCents = 180_000L,
                goalAllocationCents = 50_000L,
                remainingCents = 415_588L,
            )
        assertTrue(balanceLine.contains("R$ 10.100,00"))
        assertTrue(balanceLine.contains("R$ 3.644,12"))
        assertTrue(balanceLine.contains("R$ 1.800,00"))
        assertTrue(balanceLine.contains("R$ 500,00"))
        assertTrue(balanceLine.contains("R$ 4.155,88"))

        val points =
            listOf(
                DailyBurnPoint(day = 1, actualCumulativeCents = 100_000L, idealTargetCents = 30_000L, avgBaselineCents = 80_000L),
                DailyBurnPoint(day = 2, actualCumulativeCents = 150_000L, idealTargetCents = 60_000L, avgBaselineCents = 120_000L),
                DailyBurnPoint(day = 3, actualCumulativeCents = null, idealTargetCents = 90_000L, avgBaselineCents = 160_000L),
            )
        val pacePt = formatSpendingPaceLiveSummary(pt, points)
        assertNotNull(pacePt)
        assertTrue(pacePt.contains("Dia 2 de 3"))
        assertTrue(pacePt.contains("R$ 600,00"))
        assertTrue(pacePt.contains("R$ 1.500,00"))
        assertTrue(pacePt.contains("acima da meta"))
        assertTrue(pacePt.contains("R$ 1.200,00"))

        val en = appStringsForLanguage("en")
        val paceEn = formatSpendingPaceLiveSummary(en, points)
        assertNotNull(paceEn)
        assertTrue(paceEn.contains("Day 2 of 3"))
        assertTrue(paceEn.contains("above target"))
        assertEquals(null, formatSpendingPaceLiveSummary(pt, emptyList()))
    }
}
