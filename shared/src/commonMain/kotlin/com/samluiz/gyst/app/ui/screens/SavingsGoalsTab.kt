package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.usecase.GoalProgressSummary
import com.samluiz.gyst.presentation.MainState

@Composable
internal fun SavingsGoalsTab(
    s: AppStrings,
    state: MainState,
    onSaveReserve: (String?, String, ReserveKind, Long, String?, String?, String?) -> Unit,
    onLinkReserveToGoal: (String, String?) -> Unit,
    onDeleteReserve: (String) -> Unit,
    onHideSyncedReserve: (String) -> Unit = {},
    onSaveGoal: (String?, String, GoalCategory, Long, Long, Int, YearMonth?) -> Unit,
    onContributeToGoal: (String, Long) -> Unit,
    onDeleteGoal: (String) -> Unit,
    onOpenAdvisor: () -> Unit,
) {
    val g = s.v31
    var editingGoal by remember { mutableStateOf<SavingsGoal?>(null) }
    var showGoalDialog by remember { mutableStateOf(false) }
    var editingReserve by remember { mutableStateOf<SavingsReserve?>(null) }
    var showReserveDialog by remember { mutableStateOf(false) }
    var depositGoal by remember { mutableStateOf<SavingsGoal?>(null) }
    var linkingReserve by remember { mutableStateOf<SavingsReserve?>(null) }
    var inspectingReserve by remember { mutableStateOf<SavingsReserve?>(null) }

    val syncedTotal =
        remember(state.savingsReserves) {
            state.savingsReserves
                .filter { it.active && it.source != ReserveSource.MANUAL }
                .sumOf { it.balanceCents.coerceAtLeast(0L) }
        }
    val manualTotal =
        remember(state.savingsReserves, state.savingsGoals) {
            state.savingsReserves
                .filter { it.active && it.source == ReserveSource.MANUAL }
                .sumOf { it.balanceCents.coerceAtLeast(0L) } +
                state.savingsGoals.filter { it.active }.sumOf { it.allocatedCents.coerceAtLeast(0L) }
        }
    val goalsById = remember(state.savingsGoals) { state.savingsGoals.associateBy { it.id } }
    val realisticMonthlyFree = state.forecast.firstOrNull()?.realisticFreeBalanceCents
    val allocationOverSurplus =
        state.totalGoalAllocationCents > 0L && realisticMonthlyFree != null && realisticMonthlyFree < 0L

    val heroBlock: @Composable () -> Unit = {
        EditorialSection(
            eyebrow = g.patrimonyEyebrow,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactPrimaryButton(
                        text = g.newGoal,
                        compact = true,
                        squared = true,
                        onClick = {
                            editingGoal = null
                            showGoalDialog = true
                        },
                    )
                    CompactPrimaryButton(
                        text = g.newReserve,
                        compact = true,
                        subtle = true,
                        squared = true,
                        onClick = {
                            editingReserve = null
                            showReserveDialog = true
                        },
                    )
                }
            },
        ) {
            Text(
                text = formatBrl(state.totalSavedCents),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(
                    label = "${g.openFinanceReservesBadge}: ${formatBrl(syncedTotal)}",
                    accentColor = gystPositiveColor(),
                )
                StatusPill(
                    label = "${g.manualReservesBadge}: ${formatBrl(manualTotal)}",
                    accentColor = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = g.patrimonySubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val allocationBlock: @Composable () -> Unit = {
        PanelCard(
            title = g.monthlyAllocationTitle,
            icon = Icons.AutoMirrored.Filled.TrendingUp,
        ) {
            val pctLabel = formatBpsPercent(state.totalGoalAllocationPercentBps)
            Text(
                text =
                    g.monthlyAllocationSummary
                        .replace("{percent}", pctLabel)
                        .replace("{amount}", formatBrl(state.totalGoalAllocationCents)),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val ratio = (state.totalGoalAllocationPercentBps / 10_000f).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (allocationOverSurplus) gystWarningColor() else gystPositiveColor(),
            )
            if (allocationOverSurplus) {
                Text(
                    text = g.monthlyAllocationOverWarning,
                    style = MaterialTheme.typography.labelSmall,
                    color = gystWarningColor(),
                )
            }
            CompactPrimaryButton(
                text = g.askAdvisorGoalsCta,
                compact = true,
                subtle = true,
                squared = true,
                onClick = onOpenAdvisor,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    val goalsSection: @Composable () -> Unit = {
        EditorialSection(
            eyebrow = g.goalsSectionTitle,
            trailing = {
                IconCompactButton(
                    onClick = {
                        editingGoal = null
                        showGoalDialog = true
                    },
                    icon = Icons.Default.Add,
                    contentDescription = g.newGoal,
                    compact = true,
                    subtle = true,
                )
            },
        ) {
            if (state.goalProgress.isEmpty()) {
                Text(
                    text = g.emptyGoalsHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.goalProgress.forEachIndexed { idx, progress ->
                    GoalRowItem(
                        s = s,
                        progress = progress,
                        onDeposit = { depositGoal = progress.goal },
                        onEdit = {
                            editingGoal = progress.goal
                            showGoalDialog = true
                        },
                        onDelete = { onDeleteGoal(progress.goal.id) },
                    )
                    if (idx < state.goalProgress.lastIndex) {
                        HairlineDivider()
                    }
                }
            }
        }
    }

    val reservesSection: @Composable () -> Unit = {
        PanelCard(
            title = g.reservesSectionTitle,
            icon = Icons.Default.AccountBalanceWallet,
            headerTrailing = {
                IconCompactButton(
                    onClick = {
                        editingReserve = null
                        showReserveDialog = true
                    },
                    icon = Icons.Default.Add,
                    contentDescription = g.newReserve,
                    compact = true,
                    subtle = true,
                )
            },
        ) {
            if (state.savingsReserves.isEmpty()) {
                Text(
                    text = g.emptyReservesHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.savingsReserves.forEachIndexed { idx, reserve ->
                    ReserveRowItem(
                        s = s,
                        reserve = reserve,
                        linkedGoalName = reserve.linkedGoalId?.let { goalsById[it]?.name },
                        rateDisplay = state.metadataFor(OpenFinanceEntityKind.RESERVE, reserve.id)?.investmentRate,
                        onInspect = { inspectingReserve = reserve },
                        onLinkGoal = { linkingReserve = reserve },
                        onEdit = {
                            editingReserve = reserve
                            showReserveDialog = true
                        },
                        onDelete = { onDeleteReserve(reserve.id) },
                    )
                    if (idx < state.savingsReserves.lastIndex) {
                        HairlineDivider()
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wideLayout = maxWidth >= 760.dp
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (wideLayout) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(0.58f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            heroBlock()
                            goalsSection()
                        }
                        Column(
                            modifier = Modifier.weight(0.42f),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            allocationBlock()
                            reservesSection()
                        }
                    }
                }
            } else {
                item { heroBlock() }
                item { allocationBlock() }
                item { goalsSection() }
                item { reservesSection() }
            }
        }
    }

    if (showGoalDialog) {
        GoalEditorDialog(
            s = s,
            initial = editingGoal,
            onDismiss = { showGoalDialog = false },
            onSave = { name, cat, targetCents, allocatedCents, bps, targetMonth ->
                onSaveGoal(editingGoal?.id, name, cat, targetCents, allocatedCents, bps, targetMonth)
                showGoalDialog = false
            },
        )
    }

    if (showReserveDialog) {
        ReserveEditorDialog(
            s = s,
            initial = editingReserve,
            goals = state.savingsGoals,
            onDismiss = { showReserveDialog = false },
            onSave = { name, kind, balanceCents, inst, goalId, note ->
                onSaveReserve(editingReserve?.id, name, kind, balanceCents, inst, goalId, note)
                showReserveDialog = false
            },
        )
    }

    depositGoal?.let { target ->
        QuickDepositDialog(
            s = s,
            goal = target,
            onDismiss = { depositGoal = null },
            onDeposit = { deltaCents ->
                onContributeToGoal(target.id, deltaCents)
                depositGoal = null
            },
        )
    }

    linkingReserve?.let { reserve ->
        LinkReserveGoalDialog(
            s = s,
            reserve = reserve,
            goals = state.savingsGoals,
            onDismiss = { linkingReserve = null },
            onSelectGoal = { goalId ->
                onLinkReserveToGoal(reserve.id, goalId)
                linkingReserve = null
            },
        )
    }

    inspectingReserve?.let { reserve ->
        ReserveDetailDialog(
            s = s,
            reserve = reserve,
            linkedGoalName = reserve.linkedGoalId?.let { goalsById[it]?.name },
            metadata = state.metadataFor(OpenFinanceEntityKind.RESERVE, reserve.id),
            onLinkGoal = { linkingReserve = reserve },
            onHideSynced = { onHideSyncedReserve(reserve.id) },
            onEdit = {
                editingReserve = reserve
                showReserveDialog = true
            },
            onDelete = { onDeleteReserve(reserve.id) },
            onDismiss = { inspectingReserve = null },
        )
    }
}

@Composable
private fun GoalRowItem(
    s: AppStrings,
    progress: GoalProgressSummary,
    onDeposit: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val g = s.v31
    val goal = progress.goal
    val pctComplete = (progress.progressRatio * 100f).toInt().coerceIn(0, 100)
    val etaLabel =
        when {
            progress.remainingCents == 0L -> g.goalReached
            progress.estimatedCompletionMonth != null && progress.estimatedMonthsToReach != null ->
                g.goalEtaMonths
                    .replace("{month}", formatYearMonthHuman(progress.estimatedCompletionMonth, s.languageCode))
                    .replace("{months}", progress.estimatedMonthsToReach.toString())
            else -> g.goalNoAllocation
        }
    val deadlineNote =
        goal.targetMonth?.let { targetYm ->
            val monthStr = formatYearMonthHuman(targetYm, s.languageCode)
            when (progress.onTrackForTargetDate) {
                true -> g.goalOnTrack.replace("{month}", monthStr) to gystPositiveColor()
                false -> {
                    val gap = progress.monthlyGapCents ?: 0L
                    g.goalBehindGap.replace("{gap}", formatBrl(gap)).replace("{month}", monthStr) to gystWarningColor()
                }
                null -> null
            }
        }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = goalCategoryIcon(goal.category),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = goal.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${formatBrl(progress.currentSavedCents)} / ${formatBrl(goal.targetAmountCents)} ($pctComplete%)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactPrimaryButton(
                    text = g.quickDeposit,
                    compact = true,
                    subtle = true,
                    squared = true,
                    onClick = onDeposit,
                )
                IconCompactButton(
                    onClick = onEdit,
                    icon = Icons.Default.Edit,
                    contentDescription = s.edit,
                    compact = true,
                    subtle = true,
                )
                IconCompactButton(
                    onClick = onDelete,
                    icon = Icons.Default.Delete,
                    contentDescription = s.delete,
                    compact = true,
                    subtle = true,
                )
            }
        }
        LinearProgressIndicator(
            progress = { progress.progressRatio },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = if (progress.remainingCents == 0L) gystPositiveColor() else MaterialTheme.colorScheme.primary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (goal.monthlyAllocationPercentBps > 0) {
                StatusPill(
                    label = "${formatBpsPercent(goal.monthlyAllocationPercentBps)} • ${formatBrl(progress.monthlyContributionCents)}/m",
                    accentColor = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = etaLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (progress.remainingCents == 0L) gystPositiveColor() else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            deadlineNote?.let { (label, color) ->
                Text(
                    text = "• $label",
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                )
            }
        }
    }
}

@Composable
private fun ReserveRowItem(
    s: AppStrings,
    reserve: SavingsReserve,
    linkedGoalName: String?,
    rateDisplay: String?,
    onInspect: () -> Unit,
    onLinkGoal: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val g = s.v31
    val isSynced = reserve.source != ReserveSource.MANUAL
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onInspect)
                .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            BankBrandBadge(
                brandId = null,
                institutionName = reserve.institutionName ?: reserve.name,
                size = 24.dp,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = reserve.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sourceTag = if (isSynced) g.reserveSourceSynced else g.reserveSourceManual
                val kindTag = reserveKindLabel(reserve.kind, s)
                val rateTag = rateDisplay?.takeIf(String::isNotBlank)?.let { " • $it" }.orEmpty()
                val goalTag = linkedGoalName?.let { " • $it" }.orEmpty()
                Text(
                    text = "$kindTag • $sourceTag$rateTag$goalTag",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = formatBrl(reserve.balanceCents),
                style = MaterialTheme.typography.titleSmall,
                color = gystPositiveColor(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = linkedGoalName ?: g.linkedGoalLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onLinkGoal),
                )
                if (!isSynced) {
                    IconCompactButton(
                        onClick = onEdit,
                        icon = Icons.Default.Edit,
                        contentDescription = s.edit,
                        compact = true,
                        subtle = true,
                    )
                    IconCompactButton(
                        onClick = onDelete,
                        icon = Icons.Default.Delete,
                        contentDescription = s.delete,
                        compact = true,
                        subtle = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun GoalEditorDialog(
    s: AppStrings,
    initial: SavingsGoal?,
    onDismiss: () -> Unit,
    onSave: (String, GoalCategory, Long, Long, Int, YearMonth?) -> Unit,
) {
    val g = s.v31
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var category by remember(initial) { mutableStateOf(initial?.category ?: GoalCategory.EMERGENCY_FUND) }
    var targetDigits by remember(initial) { mutableStateOf(initial?.targetAmountCents?.takeIf { it > 0L }?.toString().orEmpty()) }
    var savedDigits by remember(initial) { mutableStateOf(initial?.allocatedCents?.takeIf { it > 0L }?.toString().orEmpty()) }
    var percentText by remember(initial) {
        val bps = initial?.monthlyAllocationPercentBps ?: 0
        mutableStateOf(if (bps > 0) (bps / 100).toString() else "")
    }
    var targetMonthText by remember(initial) { mutableStateOf(initial?.targetMonth?.toString().orEmpty()) }

    AppDialog(
        title = if (initial == null) g.newGoal else g.editGoal,
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
        maxWidth = 460.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompactInput(
                value = name,
                onValueChange = { name = it },
                label = s.description,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GoalCategory.entries.forEach { cat ->
                    AppToggleChip(
                        selected = category == cat,
                        onClick = {
                            category = cat
                            if (name.isBlank()) name = goalCategoryLabel(cat, s)
                        },
                        text = goalCategoryLabel(cat, s),
                    )
                }
            }
            CompactMoneyInput(
                centsDigits = targetDigits,
                onCentsDigitsChange = { targetDigits = it.filter(Char::isDigit) },
                label = g.goalTargetAmount,
            )
            CompactMoneyInput(
                centsDigits = savedDigits,
                onCentsDigitsChange = { savedDigits = it.filter(Char::isDigit) },
                label = g.goalSavedManual,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                CompactInput(
                    value = percentText,
                    onValueChange = { raw -> percentText = raw.filter { it.isDigit() || it == '.' || it == ',' }.take(5) },
                    label = g.goalMonthlyPercent,
                    modifier = Modifier.weight(1f),
                )
                CompactInput(
                    value = targetMonthText,
                    onValueChange = { targetMonthText = it.take(7) },
                    label = g.goalTargetMonthOptional,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CompactPrimaryButton(
                    text = s.save,
                    enabled = name.trim().isNotEmpty() && (targetDigits.toLongOrNull() ?: 0L) > 0L,
                    onClick = {
                        val bps = parsePercentToBps(percentText)
                        val ym = targetMonthText.trim().takeIf { it.length == 7 }?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
                        onSave(
                            name.trim(),
                            category,
                            targetDigits.toLongOrNull() ?: 0L,
                            savedDigits.toLongOrNull() ?: 0L,
                            bps,
                            ym,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ReserveEditorDialog(
    s: AppStrings,
    initial: SavingsReserve?,
    goals: List<SavingsGoal>,
    onDismiss: () -> Unit,
    onSave: (String, ReserveKind, Long, String?, String?, String?) -> Unit,
) {
    val g = s.v31
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var kind by remember(initial) { mutableStateOf(initial?.kind ?: ReserveKind.PIGGY_BANK) }
    var balanceDigits by remember(initial) { mutableStateOf(initial?.balanceCents?.takeIf { it > 0L }?.toString().orEmpty()) }
    var institution by remember(initial) { mutableStateOf(initial?.institutionName.orEmpty()) }
    var note by remember(initial) { mutableStateOf(initial?.note.orEmpty()) }
    var linkedGoalId by remember(initial) { mutableStateOf(initial?.linkedGoalId) }

    AppDialog(
        title = if (initial == null) g.newReserve else g.editReserve,
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
        maxWidth = 460.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompactInput(
                value = name,
                onValueChange = { name = it },
                label = g.reserveNameLabel,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReserveKind.entries.forEach { rk ->
                    AppToggleChip(
                        selected = kind == rk,
                        onClick = { kind = rk },
                        text = reserveKindLabel(rk, s),
                    )
                }
            }
            CompactMoneyInput(
                centsDigits = balanceDigits,
                onCentsDigitsChange = { balanceDigits = it.filter(Char::isDigit) },
                label = s.amount,
            )
            CompactInput(
                value = institution,
                onValueChange = { institution = it },
                label = g.reserveInstitutionLabel,
            )
            if (goals.isNotEmpty()) {
                Text(g.linkedGoalLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppToggleChip(
                        selected = linkedGoalId == null,
                        onClick = { linkedGoalId = null },
                        text = g.noLinkedGoal,
                    )
                    goals.forEach { goal ->
                        AppToggleChip(
                            selected = linkedGoalId == goal.id,
                            onClick = { linkedGoalId = goal.id },
                            text = goal.name,
                        )
                    }
                }
            }
            CompactInput(
                value = note,
                onValueChange = { note = it },
                label = g.reserveNoteLabel,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CompactPrimaryButton(
                    text = s.save,
                    enabled = name.trim().isNotEmpty(),
                    onClick = {
                        onSave(
                            name.trim(),
                            kind,
                            balanceDigits.toLongOrNull() ?: 0L,
                            institution.trim().takeIf(String::isNotBlank),
                            linkedGoalId,
                            note.trim().takeIf(String::isNotBlank),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun QuickDepositDialog(
    s: AppStrings,
    goal: SavingsGoal,
    onDismiss: () -> Unit,
    onDeposit: (Long) -> Unit,
) {
    val g = s.v31
    var digits by remember { mutableStateOf("") }
    AppDialog(
        title = "${g.quickDeposit} • ${goal.name}",
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
        maxWidth = 380.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CompactMoneyInput(
                centsDigits = digits,
                onCentsDigitsChange = { digits = it.filter(Char::isDigit) },
                label = g.depositAmountLabel,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CompactPrimaryButton(
                    text = s.save,
                    enabled = (digits.toLongOrNull() ?: 0L) > 0L,
                    onClick = { onDeposit(digits.toLongOrNull() ?: 0L) },
                )
            }
        }
    }
}

@Composable
private fun LinkReserveGoalDialog(
    s: AppStrings,
    reserve: SavingsReserve,
    goals: List<SavingsGoal>,
    onDismiss: () -> Unit,
    onSelectGoal: (String?) -> Unit,
) {
    val g = s.v31
    AppDialog(
        title = "${g.linkedGoalLabel} • ${reserve.name}",
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
        maxWidth = 400.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppToggleChip(
                    selected = reserve.linkedGoalId == null,
                    onClick = { onSelectGoal(null) },
                    text = g.noLinkedGoal,
                )
                goals.forEach { goal ->
                    AppToggleChip(
                        selected = reserve.linkedGoalId == goal.id,
                        onClick = { onSelectGoal(goal.id) },
                        text = goal.name,
                    )
                }
            }
        }
    }
}

internal fun goalCategoryIcon(category: GoalCategory): ImageVector =
    when (category) {
        GoalCategory.EMERGENCY_FUND -> Icons.Default.Shield
        GoalCategory.CAR -> Icons.Default.DirectionsCar
        GoalCategory.HOME -> Icons.Default.Home
        GoalCategory.TECH_PC -> Icons.Default.Computer
        GoalCategory.GAMING -> Icons.Default.SportsEsports
        GoalCategory.TRAVEL -> Icons.Default.Flight
        GoalCategory.EDUCATION -> Icons.Default.School
        GoalCategory.RETIREMENT -> Icons.Default.Savings
        GoalCategory.CUSTOM -> Icons.Default.Star
    }

internal fun goalCategoryLabel(
    category: GoalCategory,
    s: AppStrings,
): String =
    when (category) {
        GoalCategory.EMERGENCY_FUND -> s.v31.goalCatEmergency
        GoalCategory.CAR -> s.v31.goalCatCar
        GoalCategory.HOME -> s.v31.goalCatHome
        GoalCategory.TECH_PC -> s.v31.goalCatPc
        GoalCategory.GAMING -> s.v31.goalCatGaming
        GoalCategory.TRAVEL -> s.v31.goalCatTravel
        GoalCategory.EDUCATION -> s.v31.goalCatEducation
        GoalCategory.RETIREMENT -> s.v31.goalCatRetirement
        GoalCategory.CUSTOM -> s.v31.goalCatCustom
    }

internal fun reserveKindLabel(
    kind: ReserveKind,
    s: AppStrings,
): String =
    when (kind) {
        ReserveKind.INVESTMENT -> s.v31.reserveKindInvestment
        ReserveKind.PIGGY_BANK -> s.v31.reserveKindPiggyBank
        ReserveKind.CASH -> s.v31.reserveKindCash
        ReserveKind.PARTNER -> s.v31.reserveKindPartner
        ReserveKind.OTHER -> s.v31.reserveKindOther
    }

internal fun formatBpsPercent(bps: Int): String {
    val safe = bps.coerceIn(0, 10_000)
    val whole = safe / 100
    val frac = (safe % 100) / 10
    return if (frac == 0) "$whole%" else "$whole,$frac%"
}

private fun parsePercentToBps(raw: String): Int {
    val normalized = raw.trim().replace(',', '.')
    if (normalized.isBlank()) return 0
    val parts = normalized.split('.')
    val whole = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 100) ?: 0
    val tenth = parts.getOrNull(1)?.take(1)?.toIntOrNull()?.coerceIn(0, 9) ?: 0
    return (whole * 100 + tenth * 10).coerceIn(0, 10_000)
}
