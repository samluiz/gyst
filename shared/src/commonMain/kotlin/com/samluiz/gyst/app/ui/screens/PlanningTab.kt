package com.samluiz.gyst.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoGraph
import androidx.compose.material.icons.filled.CreditCardOff
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.service.AdvisorActionProposal
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickResult
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.usecase.DetectedRecurringBill
import com.samluiz.gyst.domain.usecase.ReplanResult
import com.samluiz.gyst.domain.usecase.ReplanScenario
import com.samluiz.gyst.domain.usecase.simulateReplan
import com.samluiz.gyst.presentation.MainState
import com.samluiz.gyst.presentation.PlanningSection
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@Composable
internal fun PlanningTab(
    s: AppStrings,
    state: MainState,
    selectedSection: PlanningSection,
    onSelectSection: (PlanningSection) -> Unit,
    onConfigureAdvisor: (AdvisorConfig, String?) -> Unit,
    onAskAdvisor: (String, String) -> Unit,
    onEnsureAdvisorOverview: (Boolean, String) -> Unit,
    onCreateAdvisorConversation: (String?) -> Unit,
    onSelectAdvisorConversation: (String) -> Unit,
    onRenameAdvisorConversation: (String, String) -> Unit,
    onDeleteAdvisorConversation: (String) -> Unit,
    onRetryAdvisorMessage: (String, String) -> Unit,
    onCancelAdvisorResponse: () -> Unit,
    onDisconnectAdvisor: () -> Unit,
    onSwitchAdvisorProfile: (String) -> Unit = {},
    onApplyAdvisorAction: (AdvisorActionProposal) -> Unit = {},
    onFetchAdvisorModels: (String, String?, String, String?) -> Unit = { _, _, _, _ -> },
    onAskAdvisorWithAttachments: ((String, String, List<AdvisorAttachment>) -> Unit)? = null,
    canAttachAdvisorFiles: Boolean = false,
    onPickAdvisorAttachment: (suspend () -> AdvisorAttachmentPickResult)? = null,
    onSaveReserve: (String?, String, ReserveKind, Long, String?, String?, String?) -> Unit = { _, _, _, _, _, _, _ -> },
    onLinkReserveToGoal: (String, String?) -> Unit = { _, _ -> },
    onDeleteReserve: (String) -> Unit = {},
    onHideSyncedReserve: (String) -> Unit = {},
    onSaveGoal: (String?, String, GoalCategory, Long, Long, Int, YearMonth?) -> Unit = { _, _, _, _, _, _, _ -> },
    onContributeToGoal: (String, Long) -> Unit = { _, _ -> },
    onDeleteGoal: (String) -> Unit = {},
    onAcceptDetectedRecurringBill: (DetectedRecurringBill) -> Unit = {},
    onDismissDetectedRecurringBill: (String) -> Unit = {},
    onSetVariableBudgetTarget: (Long?) -> Unit = {},
) {
    val sections =
        listOf(
            PlanningSection.FUTURE to s.planningFuture,
            PlanningSection.GOALS to s.v31.planningGoalsTab,
            PlanningSection.ADVISOR to s.planningAdvisor,
        )
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            sections.forEach { (section, label) ->
                AppToggleChip(
                    selected = selectedSection == section,
                    onClick = { onSelectSection(section) },
                    text = label,
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            when (selectedSection) {
                PlanningSection.FUTURE ->
                    FuturePlanningTab(
                        s = s,
                        state = state,
                        onAcceptDetectedRecurringBill = onAcceptDetectedRecurringBill,
                        onDismissDetectedRecurringBill = onDismissDetectedRecurringBill,
                        onSetVariableBudgetTarget = onSetVariableBudgetTarget,
                        onAskAdvisor = { prompt ->
                            onSelectSection(PlanningSection.ADVISOR)
                            if (state.advisor.isConfigured) {
                                onAskAdvisor(prompt, s.languageCode)
                            }
                        },
                    )
                PlanningSection.GOALS ->
                    SavingsGoalsTab(
                        s = s,
                        state = state,
                        onSaveReserve = onSaveReserve,
                        onLinkReserveToGoal = onLinkReserveToGoal,
                        onDeleteReserve = onDeleteReserve,
                        onHideSyncedReserve = onHideSyncedReserve,
                        onSaveGoal = onSaveGoal,
                        onContributeToGoal = onContributeToGoal,
                        onDeleteGoal = onDeleteGoal,
                        onOpenAdvisor = { onSelectSection(PlanningSection.ADVISOR) },
                    )
                PlanningSection.ADVISOR ->
                    AdvisorPlanningContent(
                        s = s,
                        state = state,
                        onConfigure = onConfigureAdvisor,
                        onAsk = onAskAdvisor,
                        onEnsureOverview = onEnsureAdvisorOverview,
                        onCreateConversation = onCreateAdvisorConversation,
                        onSelectConversation = onSelectAdvisorConversation,
                        onRenameConversation = onRenameAdvisorConversation,
                        onDeleteConversation = onDeleteAdvisorConversation,
                        onRetryMessage = onRetryAdvisorMessage,
                        onCancelResponse = onCancelAdvisorResponse,
                        onDisconnect = onDisconnectAdvisor,
                        onSwitchProfile = onSwitchAdvisorProfile,
                        onApplyAction = onApplyAdvisorAction,
                        onFetchModels = onFetchAdvisorModels,
                        onAskWithAttachments = onAskAdvisorWithAttachments,
                        canAttachFiles = canAttachAdvisorFiles,
                        onPickAttachment = onPickAdvisorAttachment,
                    )
            }
        }
    }
}

@Composable
private fun FuturePlanningTab(
    s: AppStrings,
    state: MainState,
    onAcceptDetectedRecurringBill: (DetectedRecurringBill) -> Unit,
    onDismissDetectedRecurringBill: (String) -> Unit,
    onSetVariableBudgetTarget: (Long?) -> Unit,
    onAskAdvisor: ((String) -> Unit)? = null,
) {
    var activeConceptHelp by remember { mutableStateOf<Pair<FinancialConcept, String?>?>(null) }
    var showVariableCapDialog by remember { mutableStateOf(false) }
    var replanExpanded by remember { mutableStateOf(false) }
    val hasCustomVariableCap = (state.variableBudgetTargetCents ?: 0L) > 0L
    val hasAnyVariableForecast = hasCustomVariableCap || state.variableSpendBaselineCents > 0L
    // Default to confirmed commitments (fixed + installments + posted bills) unless the user
    // explicitly configured their own monthly variable spending cap.
    var useRealisticForecast by remember(hasCustomVariableCap) {
        mutableStateOf(hasCustomVariableCap)
    }
    var extraExpenseDigits by remember { mutableStateOf("") }
    var extraInstallments by remember { mutableStateOf(1) }
    var monthlyCutDigits by remember { mutableStateOf("") }
    var extraIncomeDigits by remember { mutableStateOf("") }

    val summary = state.summary
    val budgetCents = summary?.totalIncomeCents ?: 0L
    val expensesCents = summary?.spentTotalCents ?: 0L
    val commitmentsCents = summary?.commitmentsCents ?: 0L
    val goalAllocationCents = summary?.goalAllocationCents ?: state.totalGoalAllocationCents
    val committedCents = expensesCents + commitmentsCents + goalAllocationCents
    val remainingCents = summary?.remainingTotalCents ?: (budgetCents - committedCents)
    val pressureProgress = if (budgetCents > 0L) (committedCents.toFloat() / budgetCents.toFloat()).coerceIn(0f, 1f) else 0f
    val pressureLabel =
        when {
            budgetCents <= 0L -> s.noRecords
            pressureProgress >= 0.9f -> s.riskHigh
            pressureProgress >= 0.7f -> s.riskMedium
            else -> s.riskLow
        }

    val remainingDaysInMonth =
        remember(state.currentMonth, state.cycleConfig) {
            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val (elapsed, total) =
                com.samluiz.gyst.domain.model.FinancialCycle.elapsedAndTotalDays(
                    state.currentMonth,
                    today,
                    state.cycleConfig,
                )
            val activeCycle = com.samluiz.gyst.domain.model.FinancialCycle.cycleMonthForDate(today, state.cycleConfig)
            if (activeCycle == state.currentMonth) {
                (total - elapsed + 1).coerceAtLeast(1)
            } else {
                total.coerceAtLeast(1)
            }
        }
    val scenario =
        ReplanScenario(
            extraExpenseCents = extraExpenseDigits.toLongOrNull() ?: 0L,
            installments = extraInstallments,
            monthlyReductionCents = monthlyCutDigits.toLongOrNull() ?: 0L,
            extraIncomeCents = extraIncomeDigits.toLongOrNull() ?: 0L,
        )
    val effectiveForecast =
        remember(state.forecast, useRealisticForecast) {
            if (useRealisticForecast) {
                state.forecast.map { month ->
                    month.copy(
                        expectedSpendCents = month.realisticSpendCents,
                        expectedFreeBalanceCents = month.realisticFreeBalanceCents,
                    )
                }
            } else {
                state.forecast
            }
        }
    val replanResult =
        remember(summary, effectiveForecast, scenario, remainingDaysInMonth) {
            simulateReplan(summary, effectiveForecast, scenario, remainingDaysInMonth)
        }
    val simulatedByMonth =
        remember(replanResult) {
            replanResult.months.associateBy { it.yearMonth }
        }

    val installmentEndEvents =
        buildList {
            state.installments
                .filter { it.active && it.endYearMonth >= state.currentMonth }
                .forEach { add(it.endYearMonth to it.monthlyAmountCents) }
            state.subscriptions
                .filter { it.active && it.endYearMonth != null && it.endYearMonth >= state.currentMonth }
                .forEach { sub -> sub.endYearMonth?.let { add(it to sub.amountCents) } }
        }
            .groupBy { it.first }
            .map { (month, items) -> PlanningEvent(month, items.sumOf { it.second }) }
            .sortedBy { it.month.year * 100 + it.month.month }

    val cashFlowPoints =
        remember(state.recentHistorySummaries, effectiveForecast, simulatedByMonth, scenario.isActive, s.languageCode) {
            val historical =
                state.recentHistorySummaries
                    .filter { it.totalIncomeCents > 0L || it.spentTotalCents > 0L || it.commitmentsCents > 0L }
                    .map { hist ->
                        CashFlowBarPoint(
                            label = formatYearMonthHuman(hist.yearMonth, s.languageCode),
                            incomeCents = hist.totalIncomeCents,
                            outflowCents = hist.spentTotalCents + hist.commitmentsCents + hist.goalAllocationCents,
                            freeBalanceCents = hist.remainingTotalCents,
                            isHistorical = true,
                        )
                    }
            val projected =
                effectiveForecast.take(9).map { month ->
                    CashFlowBarPoint(
                        label = formatYearMonthHuman(month.yearMonth, s.languageCode),
                        incomeCents = month.incomeCents,
                        outflowCents = month.expectedSpendCents,
                        freeBalanceCents = month.expectedFreeBalanceCents,
                        simulatedFreeBalanceCents =
                            if (scenario.isActive) simulatedByMonth[month.yearMonth]?.simulatedFreeCents else null,
                        isHistorical = false,
                    )
                }
            historical + projected
        }

    val commitmentStepPoints =
        remember(state.forecast, installmentEndEvents, s.languageCode) {
            val freedByMonth = installmentEndEvents.associate { it.month to it.freedCents }
            val futureMonths = if (state.forecast.size > 1) state.forecast.drop(1) else state.forecast
            futureMonths.take(8).map { month ->
                CommitmentStepPoint(
                    label = formatYearMonthHuman(month.yearMonth, s.languageCode),
                    commitmentsCents = (month.expectedSpendCents - month.goalAllocationCents).coerceAtLeast(0L),
                    freedDeltaCents = freedByMonth[month.yearMonth] ?: 0L,
                )
            }
        }

    val forecastCardContent: @Composable () -> Unit = {
        PanelCard(
            title = s.longTermForecast,
            icon = Icons.Default.AutoGraph,
            onHelpClick = {
                val isPt = s.languageCode.equals("pt", ignoreCase = true)
                val live =
                    buildString {
                        if (state.variableSpendBaselineCents > 0L) {
                            append(
                                if (isPt) {
                                    "Média variável 3M: ${formatBrl(state.variableSpendBaselineCents)}."
                                } else {
                                    "3M variable avg: ${formatBrl(state.variableSpendBaselineCents)}."
                                },
                            )
                        }
                        val cap = state.variableBudgetTargetCents?.takeIf { it > 0L }
                        if (cap != null) {
                            if (isNotEmpty()) append(" ")
                            append(
                                if (isPt) {
                                    "Seu teto variável ativo: ${formatBrl(cap)}."
                                } else {
                                    "Your active variable cap: ${formatBrl(cap)}."
                                },
                            )
                        }
                    }.ifBlank { null }
                activeConceptHelp = FinancialConcept.VARIABLE_BASELINE to live
            },
            helpContentDescription = s.help.howItWorksA11y,
            headerTrailing = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onAskAdvisor != null) {
                        IconCompactButton(
                            onClick = {
                                val isPt = s.languageCode.equals("pt", ignoreCase = true)
                                val q =
                                    if (isPt) {
                                        "Analise minha previsão dos próximos 12 meses: onde estão os meses de maior risco " +
                                            "e quando meu caixa fica mais folgado?"
                                    } else {
                                        "Analyze my 12-month forecast: which months carry the highest risk " +
                                            "and when does my cash flow loosen up?"
                                    }
                                onAskAdvisor(q)
                            },
                            icon = Icons.Default.AutoAwesome,
                            contentDescription = s.v38.advisorAskAiAction,
                            compact = true,
                            subtle = true,
                        )
                    }
                    CompactPrimaryButton(
                        text = s.v32.variableCapAction,
                        compact = true,
                        subtle = !hasCustomVariableCap,
                        squared = true,
                        onClick = { showVariableCapDialog = true },
                    )
                }
            },
        ) {
            if (hasAnyVariableForecast) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppToggleChip(
                        selected = !useRealisticForecast,
                        onClick = { useRealisticForecast = false },
                        text = s.v31.forecastFixedOnly,
                    )
                    AppToggleChip(
                        selected = useRealisticForecast,
                        onClick = { useRealisticForecast = true },
                        text = if (hasCustomVariableCap) s.v32.variableCapActiveLabel else s.v31.forecastRealistic,
                    )
                }
            }
            if (effectiveForecast.isEmpty()) {
                Text(s.noRecords, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val breakdownText =
                    when {
                        useRealisticForecast && hasCustomVariableCap ->
                            s.v32.variableCapBreakdown.replace("{cap}", formatBrl(state.variableBudgetTargetCents ?: 0L))
                        useRealisticForecast && state.variableSpendBaselineCents > 0L ->
                            s.v32.forecastRealisticBreakdown.replace("{baseline}", formatBrl(state.variableSpendBaselineCents))
                        else -> s.v32.forecastFixedBreakdown
                    }
                Text(
                    text = breakdownText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val visibleMonths = effectiveForecast.take(6)
                visibleMonths.forEachIndexed { index, month ->
                    val simulatedFree =
                        if (scenario.isActive) {
                            simulatedByMonth[month.yearMonth]?.simulatedFreeCents
                        } else {
                            null
                        }
                    ForecastLine(
                        month = formatYearMonthHuman(month.yearMonth, s.languageCode),
                        commitmentsCents = month.expectedSpendCents,
                        freeCents = simulatedFree ?: month.expectedFreeBalanceCents,
                        baselineFreeCents = month.expectedFreeBalanceCents.takeIf { simulatedFree != null },
                        s = s,
                    )
                    if (index < visibleMonths.lastIndex) {
                        HairlineDivider()
                    }
                }
            }
        }
    }

    val monthlyControlCardContent: @Composable () -> Unit = {
        PanelCard(title = s.monthlyControl, icon = Icons.Default.Savings) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MiniMetric(s.monthlyBudget, formatBrl(budgetCents))
                MiniMetric(s.projectedSpend, formatBrl(committedCents))
                MiniMetric(s.remaining, formatBrl(remainingCents))
                if (hasCustomVariableCap) {
                    MiniMetric(s.v32.variableCapMetricLabel, formatBrl(state.variableBudgetTargetCents ?: 0L))
                }
                if (state.variableSpendBaselineCents > 0L) {
                    MiniMetric(s.v31.variableBaselineLabel, formatBrl(state.variableSpendBaselineCents))
                }
                if (goalAllocationCents > 0L) {
                    MiniMetric(s.v31.goalAllocationsLabel, formatBrl(goalAllocationCents))
                }
            }
            LinearProgressIndicator(
                progress = { pressureProgress },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp),
            )
            Text(
                pressureLabel,
                style = MaterialTheme.typography.labelMedium,
                color =
                    when {
                        pressureProgress >= 0.9f -> MaterialTheme.colorScheme.error
                        pressureProgress >= 0.7f -> gystWarningColor()
                        else -> gystPositiveColor()
                    },
            )
        }
    }

    val recurringBillsCardContent: @Composable (() -> Unit)? =
        state.detectedRecurringBills.takeIf { it.isNotEmpty() }?.let { detectedBills ->
            {
                PanelCard(
                    title = s.v31.detectedRecurringTitle,
                    icon = Icons.Default.Tune,
                    borderColor = LocalGystPalette.current.warning.copy(alpha = 0.45f),
                ) {
                    detectedBills.take(3).forEachIndexed { idx, bill ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${bill.name} • ${formatBrl(bill.averageAmountCents)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text =
                                        s.v31.detectedRecurringMeta
                                            .replace("{count}", bill.occurrencesCount.toString())
                                            .replace("{day}", bill.typicalDay.toString()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                CompactPrimaryButton(
                                    text = s.v31.trackAsFixedBill,
                                    compact = true,
                                    squared = true,
                                    onClick = { onAcceptDetectedRecurringBill(bill) },
                                )
                                CompactPrimaryButton(
                                    text = s.close,
                                    compact = true,
                                    subtle = true,
                                    onClick = { onDismissDetectedRecurringBill(bill.key) },
                                )
                            }
                        }
                        if (idx < minOf(detectedBills.size, 3) - 1) {
                            HairlineDivider()
                        }
                    }
                }
            }
        }

    val replanCardContent: @Composable () -> Unit = {
        MidMonthReplanCard(
            s = s,
            expanded = replanExpanded,
            onToggleExpanded = { replanExpanded = !replanExpanded },
            extraExpenseDigits = extraExpenseDigits,
            onExtraExpenseChange = { extraExpenseDigits = it.filter(Char::isDigit) },
            installments = extraInstallments,
            onInstallmentsChange = { extraInstallments = it },
            monthlyCutDigits = monthlyCutDigits,
            onMonthlyCutChange = { monthlyCutDigits = it.filter(Char::isDigit) },
            extraIncomeDigits = extraIncomeDigits,
            onExtraIncomeChange = { extraIncomeDigits = it.filter(Char::isDigit) },
            scenarioActive = scenario.isActive,
            result = replanResult,
            onReset = {
                extraExpenseDigits = ""
                extraInstallments = 1
                monthlyCutDigits = ""
                extraIncomeDigits = ""
            },
        )
    }

    val freedCashCardContent: @Composable () -> Unit = {
        PanelCard(
            title = s.freedCashEvents,
            icon = Icons.Default.CreditCardOff,
            onHelpClick = {
                val nextEvent = installmentEndEvents.firstOrNull()
                val isPt = s.languageCode.equals("pt", ignoreCase = true)
                val live =
                    nextEvent?.let { ev ->
                        val monthLabel = formatYearMonthHuman(ev.month, s.languageCode)
                        if (isPt) {
                            "Próximo alívio: +${formatBrl(ev.freedCents)}/mês em $monthLabel."
                        } else {
                            "Next cash relief: +${formatBrl(ev.freedCents)}/month in $monthLabel."
                        }
                    }
                activeConceptHelp = FinancialConcept.FREED_CASH to live
            },
            helpContentDescription = s.help.howItWorksA11y,
        ) {
            if (commitmentStepPoints.any { it.commitmentsCents > 0L }) {
                CommitmentStepDownChart(points = commitmentStepPoints)
                HairlineDivider()
            }
            if (installmentEndEvents.isEmpty()) {
                Text(s.noEvents, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                installmentEndEvents.take(6).forEachIndexed { index, event ->
                    ScenarioLine("${s.commitmentEnd}: ${formatYearMonthHuman(event.month, s.languageCode)}", event.freedCents)
                    if (index < installmentEndEvents.take(6).lastIndex) {
                        HairlineDivider()
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wideLayout = maxWidth >= 760.dp
        LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
            if (cashFlowPoints.size >= 2) {
                item {
                    EditorialSection(
                        eyebrow = s.v3.cashFlowTitle,
                        onHelpClick = {
                            val nextMonth = effectiveForecast.getOrNull(1) ?: effectiveForecast.firstOrNull()
                            val isPt = s.languageCode.equals("pt", ignoreCase = true)
                            val live =
                                nextMonth?.let { m ->
                                    val label = formatYearMonthHuman(m.yearMonth, s.languageCode)
                                    if (isPt) {
                                        "$label: receita ${formatBrl(
                                            m.incomeCents,
                                        )}, saídas ${formatBrl(m.expectedSpendCents)}, livre ${formatBrl(m.expectedFreeBalanceCents)}."
                                    } else {
                                        "$label: income ${formatBrl(
                                            m.incomeCents,
                                        )}, outflow ${formatBrl(m.expectedSpendCents)}, free ${formatBrl(m.expectedFreeBalanceCents)}."
                                    }
                                }
                            activeConceptHelp = FinancialConcept.CASH_FLOW_FORECAST to live
                        },
                        helpContentDescription = s.help.howItWorksA11y,
                    ) {
                        CashFlowTimelineChart(
                            points = cashFlowPoints,
                            incomeLabel = s.v3.chartIncome,
                            outflowLabel = s.v3.chartOutflow,
                            freeLabel = s.v3.chartFree,
                            simulatedLabel = s.v3.chartSimulated,
                        )
                    }
                }
            }
            if (wideLayout) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(0.56f),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            forecastCardContent()
                            freedCashCardContent()
                        }
                        Column(
                            modifier = Modifier.weight(0.44f),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            monthlyControlCardContent()
                            recurringBillsCardContent?.invoke()
                            replanCardContent()
                        }
                    }
                }
            } else {
                item { monthlyControlCardContent() }
                recurringBillsCardContent?.let { content -> item { content() } }
                item { replanCardContent() }
                item { forecastCardContent() }
                item { freedCashCardContent() }
            }
        }
    }

    if (showVariableCapDialog) {
        var capDigits by remember(state.variableBudgetTargetCents) {
            mutableStateOf(state.variableBudgetTargetCents?.takeIf { it > 0L }?.toString().orEmpty())
        }
        AppDialog(
            title = s.v32.variableCapDialogTitle,
            onClose = { showVariableCapDialog = false },
            closeLabel = s.close,
            onDismissRequest = { showVariableCapDialog = false },
            maxWidth = 420.dp,
        ) {
            Text(
                text = s.v32.variableCapDialogHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CompactMoneyInput(
                centsDigits = capDigits,
                onCentsDigitsChange = { capDigits = it.filter(Char::isDigit) },
                label = s.v32.variableCapMetricLabel,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasCustomVariableCap) {
                    CompactPrimaryButton(
                        text = s.v32.variableCapClear,
                        compact = true,
                        subtle = true,
                        squared = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onSetVariableBudgetTarget(null)
                            showVariableCapDialog = false
                        },
                    )
                }
                CompactPrimaryButton(
                    text = s.save,
                    compact = true,
                    squared = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val parsed = capDigits.toLongOrNull()?.takeIf { it > 0L }
                        onSetVariableBudgetTarget(parsed)
                        showVariableCapDialog = false
                    },
                )
            }
        }
    }

    activeConceptHelp?.let { (concept, liveCalculation) ->
        ConceptHelpDialog(
            s = s,
            concept = concept,
            liveCalculation = liveCalculation,
            onDismiss = { activeConceptHelp = null },
        )
    }
}

private data class PlanningEvent(
    val month: com.samluiz.gyst.domain.model.YearMonth,
    val freedCents: Long,
)

@Composable
private fun MidMonthReplanCard(
    s: AppStrings,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    extraExpenseDigits: String,
    onExtraExpenseChange: (String) -> Unit,
    installments: Int,
    onInstallmentsChange: (Int) -> Unit,
    monthlyCutDigits: String,
    onMonthlyCutChange: (String) -> Unit,
    extraIncomeDigits: String,
    onExtraIncomeChange: (String) -> Unit,
    scenarioActive: Boolean,
    result: ReplanResult,
    onReset: () -> Unit,
) {
    val rs = s.replan
    PanelCard(
        title = rs.title,
        icon = Icons.Default.Tune,
        headerTrailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (scenarioActive) {
                    CompactPrimaryButton(
                        text = rs.reset,
                        compact = true,
                        subtle = true,
                        squared = true,
                        onClick = onReset,
                    )
                }
                IconCompactButton(
                    onClick = onToggleExpanded,
                    icon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = rs.title,
                    compact = true,
                    subtle = true,
                )
            }
        },
    ) {
        if (!expanded) {
            Text(
                rs.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpanded),
            )
            return@PanelCard
        }

        CompactMoneyInput(
            centsDigits = extraExpenseDigits,
            onCentsDigitsChange = onExtraExpenseChange,
            label = rs.extraExpense,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                rs.installments,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            listOf(1, 3, 6, 12).forEach { count ->
                AppToggleChip(
                    selected = installments == count,
                    onClick = { onInstallmentsChange(count) },
                    text = "${count}x",
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CompactMoneyInput(
                centsDigits = monthlyCutDigits,
                onCentsDigitsChange = onMonthlyCutChange,
                label = rs.monthlyCut,
                modifier = Modifier.weight(1f),
            )
            CompactMoneyInput(
                centsDigits = extraIncomeDigits,
                onCentsDigitsChange = onExtraIncomeChange,
                label = rs.extraIncome,
                modifier = Modifier.weight(1f),
            )
        }
        if (scenarioActive) {
            HairlineDivider()
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MiniMetric(rs.thisMonthAfter, formatBrl(result.currentMonthSimulatedFreeCents))
                MiniMetric(rs.dailyPaceAfter, formatBrl(result.simulatedDailySafeCents))
                result.tightestMonth?.let { tightest ->
                    MiniMetric(
                        "${rs.tightestMonth} (${formatYearMonthHuman(tightest.yearMonth, s.languageCode)})",
                        formatBrl(tightest.simulatedFreeCents),
                    )
                }
            }
        }
    }
}

@Composable
private fun ForecastLine(
    month: String,
    commitmentsCents: Long,
    freeCents: Long,
    baselineFreeCents: Long? = null,
    s: AppStrings,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                month,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${s.v38.forecastOutflowLabel}: ${formatBrl(commitmentsCents)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                formatBrl(freeCents),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (freeCents < 0L) MaterialTheme.colorScheme.error else gystPositiveColor(),
            )
            if (baselineFreeCents != null && baselineFreeCents != freeCents) {
                Text(
                    formatSigned(freeCents - baselineFreeCents),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ScenarioLine(
    label: String,
    monthlyGainCents: Long,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("+ ${formatBrl(monthlyGainCents)}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun BudgetHero(
    s: AppStrings,
    budgetCentsDigits: String,
    onBudgetCentsDigits: (String) -> Unit,
    onSaveBudget: () -> Unit,
    budget: Long,
    expenses: Long,
    billings: Long,
    applyForward: Boolean,
    onApplyForwardChange: (Boolean) -> Unit,
    showApplyForward: Boolean,
    subtitleHint: String? = null,
    dailyPaceHint: String? = null,
) {
    val used = expenses + billings
    val progress = if (budget > 0L) (used.toFloat() / budget.toFloat()).coerceIn(0f, 1f) else 0f
    val remaining = budget - used
    val focusRequester = remember { FocusRequester() }
    var budgetField by remember {
        mutableStateOf(
            TextFieldValue(
                text = formatBrlFromCentsDigits(budgetCentsDigits),
                selection = TextRange(formatBrlFromCentsDigits(budgetCentsDigits).length),
            ),
        )
    }
    var hadFocus by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val borderAlpha by animateFloatAsState(targetValue = if (editing) 0.95f else 0.45f, label = "budget-border")

    LaunchedEffect(editing) {
        if (editing) focusRequester.requestFocus()
    }
    LaunchedEffect(budgetCentsDigits, editing) {
        if (!editing) return@LaunchedEffect
        val formatted = formatBrlFromCentsDigits(budgetCentsDigits)
        budgetField =
            TextFieldValue(
                text = formatted,
                selection = TextRange(formatted.length),
            )
    }

    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 12.dp,
                    shape = RoundedCornerShape(20.dp),
                    ambientColor = Color.Black.copy(alpha = 0.22f),
                    spotColor = Color.Black.copy(alpha = 0.18f),
                ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = borderAlpha * 0.6f)),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.monthlyBudget, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                subtitleHint?.let { hint ->
                    Text(
                        hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!editing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        formatBrl(budget),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier =
                            Modifier
                                .weight(1f)
                                .padding(vertical = 2.dp)
                                .clickable { editing = true },
                    )
                    IconCompactButton(onClick = { editing = true }, icon = Icons.Default.Edit, contentDescription = s.editBudget)
                }
            } else {
                BasicTextField(
                    value = budgetField,
                    onValueChange = { typed ->
                        val digits = typed.text.filter(Char::isDigit)
                        onBudgetCentsDigits(digits)
                        val formatted = formatBrlFromCentsDigits(digits)
                        budgetField =
                            TextFieldValue(
                                text = formatted,
                                selection = TextRange(formatted.length),
                            )
                    },
                    textStyle =
                        MaterialTheme.typography.headlineMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                        ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions =
                        KeyboardActions(
                            onDone = {
                                editing = false
                                hadFocus = false
                                onSaveBudget()
                            },
                        ),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged {
                                if (it.isFocused) hadFocus = true
                                if (!it.isFocused && hadFocus) {
                                    hadFocus = false
                                    editing = false
                                    onSaveBudget()
                                }
                            },
                )
            }

            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp))
            if (showApplyForward) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        s.applyToNextMonths,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Switch(
                        checked = applyForward,
                        onCheckedChange = onApplyForwardChange,
                        modifier = Modifier.scale(0.82f),
                        colors = appSwitchColors(),
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniMetric(s.expenses, formatBrl(expenses))
                MiniMetric(s.billings, formatBrl(billings))
                MiniMetric(s.remaining, formatBrl(remaining))
            }
            dailyPaceHint?.let { pace ->
                Text(
                    pace,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun MiniMetric(
    label: String,
    value: String,
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}
