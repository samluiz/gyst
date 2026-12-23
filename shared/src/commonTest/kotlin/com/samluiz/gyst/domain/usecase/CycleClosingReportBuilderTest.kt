package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategorySummary
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CycleClosingReportBuilderTest {
    private val categories =
        listOf(
            Category("cat-home", "Moradia", CategoryType.FIXED),
            Category("cat-food", "Alimentação", CategoryType.VARIABLE),
            Category("cat-fun", "Lazer", CategoryType.VARIABLE),
        )

    @Test
    fun computesDetailedCycleClosingMetricsAndFreedCash() {
        val month = YearMonth(2026, 12)
        val summary =
            MonthlySummary(
                yearMonth = month,
                totalIncomeCents = 1_000_000L,
                plannedTotalCents = 700_000L,
                spentTotalCents = 600_000L,
                commitmentsCents = 100_000L,
                remainingTotalCents = 300_000L,
                perCategory =
                    listOf(
                        CategorySummary("cat-home", 300_000L, 300_000L, 0L, 100.0),
                        CategorySummary("cat-food", 200_000L, 210_000L, -10_000L, 105.0),
                        CategorySummary("cat-fun", 100_000L, 90_000L, 10_000L, 90.0),
                    ),
            )
        val previousSummary =
            MonthlySummary(
                yearMonth = YearMonth(2026, 11),
                totalIncomeCents = 1_000_000L,
                plannedTotalCents = 700_000L,
                spentTotalCents = 540_000L,
                commitmentsCents = 100_000L,
                remainingTotalCents = 360_000L,
                perCategory =
                    listOf(
                        CategorySummary("cat-home", 300_000L, 300_000L, 0L, 100.0),
                        CategorySummary("cat-food", 200_000L, 150_000L, 50_000L, 75.0),
                        CategorySummary("cat-fun", 100_000L, 90_000L, 10_000L, 90.0),
                    ),
            )
        val installments =
            listOf(
                InstallmentPlan(
                    id = "i1",
                    name = "Notebook",
                    totalInstallments = 10,
                    totalAmountCents = 500_000L,
                    monthlyAmountCents = 50_000L,
                    startYearMonth = YearMonth(2026, 3),
                    endYearMonth = month,
                    categoryId = "cat-fun",
                    active = true,
                ),
                InstallmentPlan(
                    id = "i2",
                    name = "Sofá",
                    totalInstallments = 12,
                    totalAmountCents = 360_000L,
                    monthlyAmountCents = 30_000L,
                    startYearMonth = YearMonth(2026, 6),
                    endYearMonth = YearMonth(2027, 5),
                    categoryId = "cat-home",
                    active = true,
                ),
            )
        val endingSubs =
            listOf(
                Subscription(
                    id = "s1",
                    name = "Promo Streaming",
                    amountCents = 2_990L,
                    billingDay = 15,
                    categoryId = "cat-fun",
                    active = true,
                    startYearMonth = YearMonth(2026, 1),
                    endYearMonth = month,
                ),
            )

        val report =
            CycleClosingReportBuilder.build(
                yearMonth = month,
                summary = summary,
                categories = categories,
                installments = installments,
                endingSubscriptions = endingSubs,
                previousMonthSummary = previousSummary,
                cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY),
            )

        assertEquals(month, report.yearMonth)
        assertEquals("27/11 – 29/12", report.cycleRangeLabel)
        assertEquals(1_000_000L, report.totalIncomeCents)
        assertEquals(700_000L, report.totalExpensesCents)
        assertEquals(300_000L, report.netSavedCents)
        assertEquals(3_000, report.savingsRateBps)
        assertEquals(1, report.endedInstallmentsCount)
        assertEquals(52_990L, report.freedMonthlyCents)
        assertEquals("Moradia", report.topCategoryName)
        assertEquals(5_000, report.topCategoryShareBps)
        assertEquals("Alimentação", report.biggestDriftCategoryName)
        assertEquals(60_000L, report.biggestDriftDeltaCents)

        val ptShare = report.anonymizedShareSummary(pt = true)
        assertFalse(ptShare.contains("R$"), "Anonymized PT share must never contain R$ amounts: $ptShare")
        assertFalse(ptShare.contains("10.000"), "Anonymized PT share must never leak income amounts: $ptShare")
        assertTrue(ptShare.contains("30,0%"))
        assertTrue(ptShare.contains("1 parcelamento encerrado"))
        assertTrue(ptShare.contains("Moradia"))
        assertTrue(ptShare.contains("50,0%"))
        assertTrue(ptShare.contains("Alimentação"))

        val enShare = report.anonymizedShareSummary(pt = false)
        assertFalse(enShare.contains("R$"), "Anonymized EN share must never contain R$ amounts: $enShare")
        assertFalse(enShare.contains("600"), "Anonymized EN share must never leak delta amounts: $enShare")
        assertTrue(enShare.contains("30.0%"))
        assertTrue(enShare.contains("1 installment finished"))
        assertTrue(enShare.contains("50.0%"))
    }

    @Test
    fun handlesZeroIncomeAndEmptyCategoriesCleanly() {
        val month = YearMonth(2026, 8)
        val summary =
            MonthlySummary(
                yearMonth = month,
                totalIncomeCents = 0L,
                plannedTotalCents = 0L,
                spentTotalCents = 0L,
                commitmentsCents = 0L,
                remainingTotalCents = 0L,
                perCategory = emptyList(),
            )

        val report =
            CycleClosingReportBuilder.build(
                yearMonth = month,
                summary = summary,
                categories = emptyList(),
                installments = emptyList(),
            )

        assertEquals("01/08 – 31/08", report.cycleRangeLabel)
        assertEquals(0, report.savingsRateBps)
        assertEquals(0L, report.netSavedCents)
        assertEquals(0, report.endedInstallmentsCount)
        assertEquals(0L, report.freedMonthlyCents)
        assertNull(report.topCategoryName)
        assertEquals(0, report.topCategoryShareBps)
        assertNull(report.biggestDriftCategoryName)
        assertEquals(0L, report.biggestDriftDeltaCents)
        assertFalse(report.anonymizedShareSummary(pt = true).contains("R$"))
        assertFalse(report.anonymizedShareSummary(pt = false).contains("R$"))
    }
}
