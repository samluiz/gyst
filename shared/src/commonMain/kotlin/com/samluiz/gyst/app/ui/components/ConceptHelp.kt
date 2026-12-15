package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal enum class FinancialConcept {
    PROJECTED_BALANCE,
    SPENDING_PACE,
    MONTHLY_CARD_BILLS,
    MONTH_COMPARISON,
    PLANNED_EXPENSES,
    CASH_FLOW_FORECAST,
    VARIABLE_BASELINE,
    FREED_CASH,
}

@Immutable
internal data class ConceptBullet(
    val text: String,
    val dotColor: Color? = null,
)

@Immutable
internal data class ConceptHelpEntry(
    val title: String,
    val summary: String,
    val bullets: List<ConceptBullet>,
    val tip: String? = null,
)

internal fun buildConceptHelpEntry(
    concept: FinancialConcept,
    s: AppStrings,
    palette: GystExtendedPalette,
    primaryColor: Color,
    mutedColor: Color,
): ConceptHelpEntry {
    val h = s.help
    return when (concept) {
        FinancialConcept.PROJECTED_BALANCE ->
            ConceptHelpEntry(
                title = h.balanceTitle,
                summary = h.balanceSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.balanceIncomeBullet, palette.positive),
                        ConceptBullet(h.balanceExpensesBullet, palette.negative),
                        ConceptBullet(h.balanceCommitmentsBullet, palette.warning),
                        ConceptBullet(h.balanceDailyBullet, primaryColor),
                    ),
                tip = h.balanceTip,
            )

        FinancialConcept.SPENDING_PACE ->
            ConceptHelpEntry(
                title = h.paceTitle,
                summary = h.paceSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.paceActualBullet, palette.negative),
                        ConceptBullet(h.paceIdealBullet, palette.positive),
                        ConceptBullet(h.paceAvgBullet, mutedColor),
                    ),
                tip = h.paceTip,
            )

        FinancialConcept.MONTHLY_CARD_BILLS ->
            ConceptHelpEntry(
                title = h.billsTitle,
                summary = h.billsSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.billsDueDateBullet, primaryColor),
                        ConceptBullet(h.billsRadarBullet, mutedColor),
                        ConceptBullet(h.billsPartialBullet, palette.warning),
                    ),
                tip = h.billsTip,
            )

        FinancialConcept.MONTH_COMPARISON ->
            ConceptHelpEntry(
                title = h.comparisonTitle,
                summary = h.comparisonSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.comparisonFairBullet, primaryColor),
                        ConceptBullet(h.comparisonDeltaBullet, palette.positive),
                    ),
                tip = h.comparisonTip,
            )

        FinancialConcept.PLANNED_EXPENSES ->
            ConceptHelpEntry(
                title = h.plannedTitle,
                summary = h.plannedSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.plannedNoDupBullet, palette.positive),
                        ConceptBullet(h.plannedCardBullet, primaryColor),
                    ),
                tip = h.plannedTip,
            )

        FinancialConcept.CASH_FLOW_FORECAST ->
            ConceptHelpEntry(
                title = h.cashFlowTitle,
                summary = h.cashFlowSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.cashFlowIncomeBullet, palette.positive),
                        ConceptBullet(h.cashFlowOutflowBullet, palette.negative),
                        ConceptBullet(h.cashFlowFreeBullet, primaryColor),
                    ),
                tip = h.cashFlowTip,
            )

        FinancialConcept.VARIABLE_BASELINE ->
            ConceptHelpEntry(
                title = h.forecastTitle,
                summary = h.forecastSummary,
                bullets =
                    listOf(
                        ConceptBullet(h.forecastFixedBullet, primaryColor),
                        ConceptBullet(h.forecastAvgBullet, mutedColor),
                        ConceptBullet(h.forecastCapBullet, palette.warning),
                    ),
                tip = h.forecastTip,
            )

        FinancialConcept.FREED_CASH ->
            ConceptHelpEntry(
                title = h.freedCashTitle,
                summary = h.freedCashSummary,
                bullets = listOf(ConceptBullet(h.freedCashBullet, palette.positive)),
                tip = h.freedCashTip,
            )
    }
}

internal fun formatProjectedBalanceLiveSummary(
    s: AppStrings,
    incomeCents: Long,
    expensesCents: Long,
    commitmentsCents: Long,
    goalAllocationCents: Long,
    remainingCents: Long,
    receivedIncomeCents: Long = 0L,
    pendingIncomeCents: Long = 0L,
    cashFlow: com.samluiz.gyst.domain.usecase.CycleCashFlowSnapshot? = null,
): String {
    val isPt = s.languageCode.equals("pt", ignoreCase = true)
    val incomeLabel = if (isPt) "Receita" else "Income"
    val incomeDetail =
        if (receivedIncomeCents > 0L && pendingIncomeCents > 0L) {
            val incStr = formatBrl(incomeCents)
            val recStr = formatBrl(receivedIncomeCents)
            val pendStr = formatBrl(pendingIncomeCents)
            if (isPt) {
                "$incomeLabel ($incStr = $recStr recebido + $pendStr a entrar)"
            } else {
                "$incomeLabel ($incStr = $recStr received + $pendStr expected)"
            }
        } else {
            "$incomeLabel (${formatBrl(incomeCents)})"
        }
    val goalsPart =
        if (goalAllocationCents > 0L) {
            " − ${s.v31.goalAllocationsLabel} (${formatBrl(goalAllocationCents)})"
        } else {
            ""
        }
    val base =
        "$incomeDetail − ${s.expenses} (${formatBrl(expensesCents)})" +
            " − ${s.billings} (${formatBrl(commitmentsCents)})$goalsPart = ${formatBrl(remainingCents)}"
    val realCash = cashFlow?.projectedRealCashCents
    val bank = cashFlow?.currentBankBalanceCents
    return if (realCash != null && bank != null) {
        val realCashLine =
            s.v38.heroRealCashSummary
                .replace("{cash}", formatBrl(realCash))
                .replace("{bank}", formatBrl(bank))
                .replace("{inflow}", formatBrl(cashFlow.pendingIncomeCents))
                .replace("{outflow}", formatBrl(cashFlow.remainingCashOutflowsCents))
        "$base\n$realCashLine"
    } else {
        base
    }
}

internal fun formatSpendingPaceLiveSummary(
    s: AppStrings,
    points: List<DailyBurnPoint>,
): String? {
    val lastActual = points.lastOrNull { it.actualCumulativeCents != null } ?: return null
    val actual = lastActual.actualCumulativeCents ?: return null
    val totalDays = points.size.coerceAtLeast(lastActual.day)
    val delta = actual - lastActual.idealTargetCents
    val isPt = s.languageCode.equals("pt", ignoreCase = true)
    val deltaSign = if (delta >= 0L) "+" else "−"
    val deltaStatus =
        when {
            delta > 0L -> if (isPt) "acima da meta" else "above target"
            delta < 0L -> if (isPt) "abaixo da meta" else "below target"
            else -> if (isPt) "exatamente na meta" else "right on target"
        }
    val baseLine =
        if (isPt) {
            "Dia ${lastActual.day} de $totalDays do ciclo • Meta até hoje: ${formatBrl(lastActual.idealTargetCents)} • " +
                "Real: ${formatBrl(actual)} ($deltaSign${formatBrl(abs(delta))}, $deltaStatus)."
        } else {
            "Day ${lastActual.day} of $totalDays • Target to date: ${formatBrl(lastActual.idealTargetCents)} • " +
                "Actual: ${formatBrl(actual)} ($deltaSign${formatBrl(abs(delta))}, $deltaStatus)."
        }
    val avg = lastActual.avgBaselineCents
    return if (avg != null && avg > 0L) {
        val avgLine =
            if (isPt) {
                "Média dos últimos 3 ciclos até este dia: ${formatBrl(avg)}."
            } else {
                "3-cycle average by this day: ${formatBrl(avg)}."
            }
        "$baseLine\n$avgLine"
    } else {
        baseLine
    }
}

@Composable
internal fun ConceptHelpDialog(
    s: AppStrings,
    concept: FinancialConcept,
    liveCalculation: String? = null,
    onDismiss: () -> Unit,
) {
    val palette = LocalGystPalette.current
    val entry =
        buildConceptHelpEntry(
            concept = concept,
            s = s,
            palette = palette,
            primaryColor = MaterialTheme.colorScheme.primary,
            mutedColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    AppDialog(
        title = entry.title,
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
        maxWidth = 430.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConceptHelpBody(
                s = s,
                entry = entry,
                liveCalculation = liveCalculation,
            )
        }
        CompactPrimaryButton(
            text = s.close,
            compact = true,
            subtle = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onDismiss,
        )
    }
}

@Composable
private fun ConceptHelpBody(
    s: AppStrings,
    entry: ConceptHelpEntry,
    liveCalculation: String?,
) {
    val palette = LocalGystPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = entry.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!liveCalculation.isNullOrBlank()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = s.help.liveNumbersHeading.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = liveCalculation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            entry.bullets.forEach { bullet ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .padding(top = 5.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(bullet.dotColor ?: MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                    Text(
                        text = bullet.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        entry.tip?.let { tip ->
            Text(
                text = tip,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.9f),
            )
        }
    }
}
