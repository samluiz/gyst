package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.math.absoluteValue

/**
 * Pure domain snapshot of an end-of-cycle "Cycle Closing / Wrapped" summary.
 * All monetary fields use integer cents ([Long]).
 */
data class CycleClosingReport(
    val yearMonth: YearMonth,
    val cycleRangeLabel: String,
    val savingsRateBps: Int,
    val totalIncomeCents: Long,
    val totalExpensesCents: Long,
    val netSavedCents: Long,
    val endedInstallmentsCount: Int,
    val freedMonthlyCents: Long,
    val topCategoryName: String?,
    val topCategoryShareBps: Int,
    val biggestDriftCategoryName: String?,
    val biggestDriftDeltaCents: Long,
) {
    /**
     * Generates a privacy-safe summary suitable for sharing on social media:
     * contains percentages and milestones only, with zero currency amounts.
     */
    fun anonymizedShareSummary(pt: Boolean): String {
        val monthLabel = yearMonth.toString()
        val savingsPct = formatBpsPercent(savingsRateBps, pt)
        val topSharePct = formatBpsPercent(topCategoryShareBps, pt)
        return if (pt) {
            buildString {
                appendLine("Fechamento Gyst • $monthLabel ($cycleRangeLabel)")
                appendLine("• Taxa de economia: $savingsPct")
                if (endedInstallmentsCount > 0) {
                    val label = if (endedInstallmentsCount == 1) "parcelamento encerrado" else "parcelamentos encerrados"
                    appendLine("• Marco: $endedInstallmentsCount $label no ciclo")
                }
                if (topCategoryName != null && topCategoryShareBps > 0) {
                    appendLine("• Principal categoria: $topCategoryName ($topSharePct dos gastos)")
                }
                if (biggestDriftCategoryName != null && biggestDriftDeltaCents != 0L) {
                    val direction = if (biggestDriftDeltaCents > 0L) "acima" else "abaixo"
                    appendLine("• Maior variação: $biggestDriftCategoryName ($direction do ciclo anterior)")
                }
            }.trimEnd()
        } else {
            buildString {
                appendLine("Gyst Cycle Closing • $monthLabel ($cycleRangeLabel)")
                appendLine("• Savings rate: $savingsPct")
                if (endedInstallmentsCount > 0) {
                    val label = if (endedInstallmentsCount == 1) "installment finished" else "installments finished"
                    appendLine("• Milestone: $endedInstallmentsCount $label this cycle")
                }
                if (topCategoryName != null && topCategoryShareBps > 0) {
                    appendLine("• Top category: $topCategoryName ($topSharePct of spending)")
                }
                if (biggestDriftCategoryName != null && biggestDriftDeltaCents != 0L) {
                    val direction = if (biggestDriftDeltaCents > 0L) "above" else "below"
                    appendLine("• Biggest shift: $biggestDriftCategoryName ($direction prior cycle)")
                }
            }.trimEnd()
        }
    }
}

object CycleClosingReportBuilder {
    fun build(
        yearMonth: YearMonth,
        summary: MonthlySummary,
        categories: List<Category>,
        installments: List<InstallmentPlan>,
        endingSubscriptions: List<Subscription> = emptyList(),
        previousMonthSummary: MonthlySummary? = null,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): CycleClosingReport {
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(yearMonth, cycleConfig)
        val cycleRangeLabel = "${formatShortDate(cycleStart)} – ${formatShortDate(cycleEnd)}"

        val totalIncomeCents = summary.totalIncomeCents
        val totalExpensesCents = summary.spentTotalCents + summary.commitmentsCents
        val netSavedCents = totalIncomeCents - totalExpensesCents
        val savingsRateBps =
            if (totalIncomeCents > 0L) {
                ((netSavedCents * 10_000L) / totalIncomeCents).toInt().coerceIn(-10_000, 10_000)
            } else {
                0
            }

        val endedInstallments = installments.filter { it.endYearMonth == yearMonth }
        val endedSubs = endingSubscriptions.filter { it.endYearMonth == yearMonth }
        val freedMonthlyCents =
            endedInstallments.sumOf { it.monthlyAmountCents } +
                endedSubs.sumOf { it.amountCents }

        val categoriesById = categories.associateBy { it.id }
        val categorySpendTotal = summary.perCategory.sumOf { it.spentCents.coerceAtLeast(0L) }
        val topCategory =
            summary.perCategory
                .filter { it.spentCents > 0L }
                .maxByOrNull { it.spentCents }
        val topCategoryName = topCategory?.let { categoriesById[it.categoryId]?.name ?: it.categoryId }
        val topCategoryShareBps =
            if (topCategory != null && categorySpendTotal > 0L) {
                ((topCategory.spentCents * 10_000L) / categorySpendTotal).toInt().coerceIn(0, 10_000)
            } else {
                0
            }

        val (biggestDriftCategoryName, biggestDriftDeltaCents) =
            if (previousMonthSummary != null) {
                val prevByCategory = previousMonthSummary.perCategory.associateBy { it.categoryId }
                val currByCategory = summary.perCategory.associateBy { it.categoryId }
                val allCatIds = (prevByCategory.keys + currByCategory.keys).distinct()
                val biggest =
                    allCatIds
                        .map { catId ->
                            val curr = currByCategory[catId]?.spentCents ?: 0L
                            val prev = prevByCategory[catId]?.spentCents ?: 0L
                            catId to (curr - prev)
                        }
                        .filter { it.second != 0L }
                        .maxByOrNull { it.second.absoluteValue }
                if (biggest != null) {
                    (categoriesById[biggest.first]?.name ?: biggest.first) to biggest.second
                } else {
                    null to 0L
                }
            } else {
                null to 0L
            }

        return CycleClosingReport(
            yearMonth = yearMonth,
            cycleRangeLabel = cycleRangeLabel,
            savingsRateBps = savingsRateBps,
            totalIncomeCents = totalIncomeCents,
            totalExpensesCents = totalExpensesCents,
            netSavedCents = netSavedCents,
            endedInstallmentsCount = endedInstallments.size,
            freedMonthlyCents = freedMonthlyCents,
            topCategoryName = topCategoryName,
            topCategoryShareBps = topCategoryShareBps,
            biggestDriftCategoryName = biggestDriftCategoryName,
            biggestDriftDeltaCents = biggestDriftDeltaCents,
        )
    }
}

private fun formatShortDate(date: LocalDate): String =
    "${date.day.toString().padStart(2, '0')}/${date.month.number.toString().padStart(2, '0')}"

private fun formatBpsPercent(
    bps: Int,
    pt: Boolean,
): String {
    val sign = if (bps < 0) "-" else ""
    val absTenths = (bps.absoluteValue + 5) / 10
    val whole = absTenths / 10
    val frac = absTenths % 10
    val sep = if (pt) "," else "."
    return "$sign$whole$sep$frac%"
}
