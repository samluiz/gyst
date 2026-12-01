package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.ForecastMonth
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.YearMonth

data class ReplanScenario(
    val extraExpenseCents: Long = 0L,
    val installments: Int = 1,
    val monthlyReductionCents: Long = 0L,
    val extraIncomeCents: Long = 0L,
) {
    val isActive: Boolean
        get() = extraExpenseCents > 0L || monthlyReductionCents > 0L || extraIncomeCents > 0L
}

data class ReplanMonthProjection(
    val yearMonth: YearMonth,
    val baselineFreeCents: Long,
    val simulatedFreeCents: Long,
) {
    val deltaCents: Long
        get() = simulatedFreeCents - baselineFreeCents
}

data class ReplanResult(
    val currentMonthBaselineFreeCents: Long,
    val currentMonthSimulatedFreeCents: Long,
    val baselineDailySafeCents: Long,
    val simulatedDailySafeCents: Long,
    val months: List<ReplanMonthProjection>,
    val tightestMonth: ReplanMonthProjection?,
)

/**
 * Pure offline mid-month replanning simulator. Evaluates how an unexpected expense (cash or
 * split across installments), a monthly spend reduction, or extra income changes this month's
 * free cash, daily safe-to-spend pace, and the upcoming forecast horizon.
 */
fun simulateReplan(
    summary: MonthlySummary?,
    forecast: List<ForecastMonth>,
    scenario: ReplanScenario,
    remainingDaysInMonth: Int,
): ReplanResult {
    val safeInstallments = scenario.installments.coerceIn(1, 12)
    val safeDays = remainingDaysInMonth.coerceAtLeast(1)
    val safeExtraExpense = scenario.extraExpenseCents.coerceAtLeast(0L)
    val safeReduction = scenario.monthlyReductionCents.coerceAtLeast(0L)
    val safeExtraIncome = scenario.extraIncomeCents.coerceAtLeast(0L)

    val baselineCurrentFree = summary?.remainingTotalCents ?: forecast.firstOrNull()?.expectedFreeBalanceCents ?: 0L
    val currentInstallmentImpact =
        if (safeExtraExpense > 0L) installmentAmountAt(safeExtraExpense, safeInstallments, 0) else 0L
    val simulatedCurrentFree =
        baselineCurrentFree - currentInstallmentImpact + safeReduction + safeExtraIncome

    val projections =
        forecast.mapIndexed { index, month ->
            val baseline = if (index == 0 && summary != null) summary.remainingTotalCents else month.expectedFreeBalanceCents
            val installmentCost =
                if (safeExtraExpense > 0L && index < safeInstallments) {
                    installmentAmountAt(safeExtraExpense, safeInstallments, index)
                } else {
                    0L
                }
            val oneTimeBoost = if (index == 0) safeExtraIncome else 0L
            val simulated = baseline - installmentCost + safeReduction + oneTimeBoost
            ReplanMonthProjection(
                yearMonth = month.yearMonth,
                baselineFreeCents = baseline,
                simulatedFreeCents = simulated,
            )
        }

    return ReplanResult(
        currentMonthBaselineFreeCents = baselineCurrentFree,
        currentMonthSimulatedFreeCents = simulatedCurrentFree,
        baselineDailySafeCents = (baselineCurrentFree / safeDays).coerceAtLeast(0L),
        simulatedDailySafeCents = (simulatedCurrentFree / safeDays).coerceAtLeast(0L),
        months = projections,
        tightestMonth = projections.take(6).minByOrNull { it.simulatedFreeCents },
    )
}
