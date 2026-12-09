package com.samluiz.gyst.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.ConversationMessageStatus
import com.samluiz.gyst.domain.service.AdvisorActionProposal
import com.samluiz.gyst.domain.service.AdvisorFailure
import com.samluiz.gyst.domain.service.AdvisorFailureCode
import com.samluiz.gyst.domain.service.AdvisorState
import com.samluiz.gyst.presentation.MainState

internal fun buildAdvisorQuickPrompts(
    state: MainState,
    s: AppStrings,
): List<String> {
    val isPt = s.languageCode.equals("pt", ignoreCase = true)
    val prompts = mutableListOf<String>()
    val categoriesById = state.categories.associateBy { it.id }

    // 1. Biggest category drift alert
    val topDrift =
        state.categoryDrifts.entries
            .filter { it.value.driftPercent >= 25 }
            .maxByOrNull { it.value.driftPercent }
    if (topDrift != null) {
        val catName = categoriesById[topDrift.key]?.name
        if (!catName.isNullOrBlank()) {
            prompts +=
                if (isPt) {
                    "Por que $catName subiu ${topDrift.value.driftPercent}% neste ciclo?"
                } else {
                    "Why did $catName rise ${topDrift.value.driftPercent}% this cycle?"
                }
        }
    }

    // 2. Credit card bills analysis
    val billsTotal = state.openCardBills.sumOf { it.displayAmountCents }
    if (billsTotal > 0L) {
        prompts +=
            if (isPt) {
                "Como equilibrar ${formatBrl(billsTotal)} em faturas neste mês?"
            } else {
                "How should I balance ${formatBrl(billsTotal)} in card bills this month?"
            }
    }

    // 3. Next freed cash from ending installment
    val nextEndingInstallment =
        state.installments
            .filter { it.active && it.endYearMonth >= state.currentMonth }
            .minByOrNull { it.endYearMonth }
    if (nextEndingInstallment != null) {
        val endLabel = formatYearMonthHuman(nextEndingInstallment.endYearMonth, s.languageCode)
        prompts +=
            if (isPt) {
                "Quanto libera no meu caixa quando ${nextEndingInstallment.name} terminar em $endLabel?"
            } else {
                "How much cash frees up when ${nextEndingInstallment.name} ends in $endLabel?"
            }
    }

    // 4. Always-useful classics to fill up to 4
    val classics =
        listOf(
            s.advisorSuggestionPurchase,
            if (isPt) "Onde consigo economizar R$ 500 por mês?" else "Where can I save R$ 500 per month?",
            s.advisorSuggestionExplain,
            s.advisorSuggestionChange,
        )
    classics.forEach { candidate ->
        if (prompts.size < 4 && candidate !in prompts) {
            prompts += candidate
        }
    }
    return prompts.take(4)
}

@Composable
internal fun AdvisorPulsingIndicator(
    label: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "advisor-pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "advisor-pulse-alpha",
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(8.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(accentColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun AdvisorBriefingCard(
    s: AppStrings,
    state: MainState,
    advisor: AdvisorState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRefresh: () -> Unit,
) {
    val palette = LocalGystPalette.current
    val monthLabel = formatYearMonthHuman(state.currentMonth, s.languageCode)
    val remaining = state.summary?.remainingTotalCents
    val overview = advisor.overview
    val shape = RoundedCornerShape(14.dp)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, palette.hairline, shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "${s.v38.advisorBriefingEyebrow.uppercase()} • ${monthLabel.uppercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (remaining != null) {
                    Text(
                        text = "${s.v38.heroBalanceProjected}: ${formatBrl(remaining)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (remaining >= 0L) palette.positive else palette.negative,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!advisor.isOverviewLoading) {
                IconCompactButton(
                    onClick = onRefresh,
                    icon = Icons.Default.Refresh,
                    contentDescription = s.advisorRefreshOverview,
                    compact = true,
                    subtle = true,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) s.v38.advisorBriefingCollapse else s.v38.advisorBriefingExpand,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    advisor.isOverviewLoading -> {
                        AdvisorPulsingIndicator(label = s.advisorPreparingOverview)
                    }
                    overview?.status == ConversationMessageStatus.COMPLETED && overview.content.isNotBlank() -> {
                        AdvisorMarkdown(
                            content = overview.content,
                            textStyle = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    overview?.status in setOf(ConversationMessageStatus.FAILED, ConversationMessageStatus.CANCELLED) -> {
                        Text(
                            text = advisorErrorText(AdvisorFailure(AdvisorFailureCode.REQUEST_FAILED), s),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CompactPrimaryButton(
                            text = s.advisorRefreshOverview,
                            compact = true,
                            subtle = true,
                            squared = true,
                            leadingContent = {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                            onClick = onRefresh,
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
internal fun AdvisorActionProposalCard(
    s: AppStrings,
    proposal: AdvisorActionProposal,
    applied: Boolean,
    onApply: () -> Unit,
) {
    val palette = LocalGystPalette.current
    val shape = RoundedCornerShape(12.dp)
    val accent =
        when (proposal) {
            is AdvisorActionProposal.AddPlannedIncome -> palette.positive
            is AdvisorActionProposal.AddPlannedExpense -> palette.warning
            is AdvisorActionProposal.CreateSavingsGoal -> MaterialTheme.colorScheme.primary
            is AdvisorActionProposal.AddInstallment -> palette.warning
        }
    val badgeText =
        when (proposal) {
            is AdvisorActionProposal.AddPlannedIncome -> s.v38.advisorActionIncomeBadge
            is AdvisorActionProposal.AddPlannedExpense -> s.v38.advisorActionExpenseBadge
            is AdvisorActionProposal.CreateSavingsGoal -> s.v38.advisorActionGoalBadge
            is AdvisorActionProposal.AddInstallment -> s.v38.advisorActionInstallmentBadge
        }
    val title =
        when (proposal) {
            is AdvisorActionProposal.AddPlannedIncome -> proposal.name
            is AdvisorActionProposal.AddPlannedExpense -> proposal.name
            is AdvisorActionProposal.CreateSavingsGoal -> proposal.name
            is AdvisorActionProposal.AddInstallment -> proposal.name
        }
    val amountText =
        when (proposal) {
            is AdvisorActionProposal.AddPlannedIncome -> "+ ${formatBrl(proposal.amountCents)}"
            is AdvisorActionProposal.AddPlannedExpense -> formatBrl(proposal.amountCents)
            is AdvisorActionProposal.CreateSavingsGoal -> formatBrl(proposal.targetCents)
            is AdvisorActionProposal.AddInstallment -> formatBrl(proposal.totalAmountCents)
        }
    val detailText =
        when (proposal) {
            is AdvisorActionProposal.AddPlannedIncome -> {
                val freq = if (proposal.recurringMonthly) s.v38.plannedIncomeFixedLabel else s.v38.plannedIncomeOneTimeLabel
                val month = formatYearMonthHuman(proposal.startYearMonth, s.languageCode)
                "$freq • ${s.v38.plannedIncomeDayLabel} ${proposal.expectedDay} • $month"
            }
            is AdvisorActionProposal.AddPlannedExpense -> {
                val cat = proposal.categoryName?.let { " • $it" }.orEmpty()
                "${formatLocalDateShort(proposal.dueDate, s.languageCode)}$cat"
            }
            is AdvisorActionProposal.CreateSavingsGoal -> {
                val target = proposal.targetMonth?.let { formatYearMonthHuman(it, s.languageCode) }
                val pct =
                    proposal.monthlyAllocationPercentBps
                        .takeIf { it > 0 }
                        ?.let { "${it / 100}%" }
                listOfNotNull(target, pct).joinToString(" • ").ifBlank { s.v31.planningGoalsTab }
            }
            is AdvisorActionProposal.AddInstallment -> {
                val perMonth = proposal.totalAmountCents / proposal.totalInstallments.coerceAtLeast(1)
                val cat = proposal.categoryName?.let { " • $it" }.orEmpty()
                "${proposal.totalInstallments}x de ${formatBrl(perMonth)}$cat"
            }
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(accent.copy(alpha = 0.08f))
                .border(1.dp, accent.copy(alpha = 0.32f), shape)
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(accent.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
            }
            Text(
                text = amountText,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = accent,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = detailText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            if (applied) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.positive.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = palette.positive,
                    )
                    Text(
                        text = s.v38.advisorActionApplied,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.positive,
                    )
                }
            } else {
                CompactPrimaryButton(
                    text = s.v38.advisorActionApply,
                    compact = true,
                    squared = true,
                    onClick = onApply,
                )
            }
        }
    }
}

@Composable
internal fun AdvisorEditorialComposer(
    s: AppStrings,
    prompt: String,
    onPromptChange: (String) -> Unit,
    isConfigured: Boolean,
    isLoading: Boolean,
    isOverviewLoading: Boolean,
    onAsk: () -> Unit,
    onCancelResponse: () -> Unit,
    onShowConfig: () -> Unit,
) {
    val palette = LocalGystPalette.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    val borderColor =
        when {
            focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            else -> palette.hairline
        }
    val canSend = isConfigured && !isLoading && !isOverviewLoading && prompt.isNotBlank()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, borderColor, shape)
                .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 34.dp, max = 120.dp)
                    .padding(vertical = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (prompt.isEmpty()) {
                Text(
                    text = if (isConfigured) s.advisorAsk else s.advisorAskDisabledPlaceholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = prompt,
                onValueChange = onPromptChange,
                enabled = isConfigured && !isLoading && !isOverviewLoading,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                maxLines = 5,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            if (
                                event.type == KeyEventType.KeyDown &&
                                (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                !event.isShiftPressed
                            ) {
                                if (canSend) onAsk()
                                true
                            } else {
                                false
                            }
                        },
            )
        }

        val actionBg =
            when {
                !isConfigured -> MaterialTheme.colorScheme.primary
                isLoading -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                canSend -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        val actionTint =
            when {
                !isConfigured -> MaterialTheme.colorScheme.onPrimary
                isLoading -> MaterialTheme.colorScheme.error
                canSend -> MaterialTheme.colorScheme.onPrimary
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            }
        val actionIcon =
            when {
                !isConfigured -> Icons.Default.Key
                isLoading -> Icons.Default.Stop
                else -> Icons.AutoMirrored.Filled.ArrowForward
            }
        val actionDesc =
            when {
                !isConfigured -> s.advisorConnectCta
                isLoading -> s.advisorCancelResponse
                else -> s.advisorAsk
            }
        val actionEnabled = !isConfigured || isLoading || canSend
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(actionBg)
                    .clickable(enabled = actionEnabled) {
                        when {
                            !isConfigured -> onShowConfig()
                            isLoading -> onCancelResponse()
                            canSend -> onAsk()
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = actionIcon,
                contentDescription = actionDesc,
                modifier = Modifier.size(18.dp),
                tint = actionTint,
            )
        }
    }
}

@Composable
internal fun AdvisorSuggestionChipsRow(
    prompts: List<String>,
    onSelectPrompt: (String) -> Unit,
) {
    val palette = LocalGystPalette.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        prompts.forEach { text ->
            val shape = RoundedCornerShape(10.dp)
            Row(
                modifier =
                    Modifier
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, palette.hairline, shape)
                        .clickable { onSelectPrompt(text) }
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
