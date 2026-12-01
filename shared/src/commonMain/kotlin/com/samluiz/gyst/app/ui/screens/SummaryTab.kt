package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoGraph
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.CategorySummary
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.usecase.monthBounds
import com.samluiz.gyst.presentation.MainState
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@Composable
internal fun ResumoTab(
    s: AppStrings,
    state: MainState,
    onSaveIncome: (Long, Boolean) -> Unit,
    onMarkSchedulePaid: (String) -> Unit,
    onSyncOpenFinance: () -> Unit = {},
    onOpenOpenFinance: () -> Unit = {},
) {
    val summary = state.summary
    var budgetCentsDigits by remember(state.currentMonth, summary?.totalIncomeCents) {
        mutableStateOf((summary?.totalIncomeCents ?: 0L).toString())
    }
    var applyForward by rememberSaveable(state.currentMonth) { mutableStateOf(false) }
    val budget = summary?.totalIncomeCents ?: 0L
    val expenses = summary?.spentTotalCents ?: 0L
    val billings = summary?.commitmentsCents ?: 0L
    val remaining = budget - (expenses + billings)
    val subtitleHint =
        s.ledger.receivedIncomeHint.takeIf { (summary?.loggedIncomeCents ?: 0L) > 0L }
    val dailyPaceHint =
        remember(state.currentMonth, remaining, s.ledger.dailySafeSpend) {
            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            if (YearMonth.fromDate(today) == state.currentMonth && remaining > 0L) {
                val lastDay = monthBounds(state.currentMonth).second.day
                val remainingDays = (lastDay - today.day + 1).coerceAtLeast(1)
                "${s.ledger.dailySafeSpend}: ${formatBrl(remaining / remainingDays)}"
            } else {
                null
            }
        }
    val dueSchedules =
        remember(state.upcomingDues) {
            state.upcomingDues
                .filter { it.status == ScheduleStatus.DUE }
                .sortedBy { it.dueDate }
        }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        if (state.ledgerMode == LedgerMode.OPEN_FINANCE) {
            item {
                OpenFinanceSummaryStrip(
                    s = s,
                    state = state,
                    onSyncNow = onSyncOpenFinance,
                    onConfigure = onOpenOpenFinance,
                )
            }
        }
        item {
            BudgetHero(
                s = s,
                budgetCentsDigits = budgetCentsDigits,
                onBudgetCentsDigits = { budgetCentsDigits = it.ifBlank { "0" } },
                onSaveBudget = {
                    onSaveIncome(
                        (budgetCentsDigits.toLongOrNull() ?: 0L).coerceAtLeast(0L),
                        applyForward,
                    )
                },
                budget = budget,
                expenses = expenses,
                billings = billings,
                applyForward = applyForward,
                onApplyForwardChange = { applyForward = it },
                showApplyForward = true,
                subtitleHint = subtitleHint,
                dailyPaceHint = dailyPaceHint,
            )
        }
        if (dueSchedules.isNotEmpty()) {
            item {
                UpcomingBillsCard(
                    s = s,
                    state = state,
                    dueSchedules = dueSchedules,
                    onMarkSchedulePaid = onMarkSchedulePaid,
                )
            }
        }
        item {
            MonthComparisonCard(s, state)
        }
        item {
            CategoryDistributionCard(s, state)
        }
    }
}

@Composable
private fun UpcomingBillsCard(
    s: AppStrings,
    state: MainState,
    dueSchedules: List<com.samluiz.gyst.domain.model.PaymentScheduleItem>,
    onMarkSchedulePaid: (String) -> Unit,
) {
    val subscriptionNameById = remember(state.subscriptions) { state.subscriptions.associate { it.id to it.name } }
    val installmentNameById = remember(state.installments) { state.installments.associate { it.id to it.name } }
    val categoryNameById = remember(state.categories) { state.categories.associate { it.id to it.name } }

    PanelCard(title = s.ledger.upcomingBills, icon = Icons.Default.Event) {
        dueSchedules.take(5).forEachIndexed { index, item ->
            val label =
                when (item.kind) {
                    ScheduleKind.SUBSCRIPTION -> subscriptionNameById[item.refId] ?: s.subscriptions
                    ScheduleKind.INSTALLMENT -> installmentNameById[item.refId] ?: s.installments
                }
            val subtitle =
                "${formatLocalDateHuman(item.dueDate, s.languageCode)} • ${categoryNameById[item.categoryId] ?: s.category}"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    formatBrl(item.amountCents),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                )
                CompactPrimaryButton(
                    text = s.ledger.markPaid,
                    compact = true,
                    subtle = true,
                    squared = true,
                    onClick = { onMarkSchedulePaid(item.id) },
                )
            }
            if (index < dueSchedules.take(5).lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            }
        }
    }
}

@Composable
private fun CategoryDistributionCard(
    s: AppStrings,
    state: MainState,
) {
    val summary = state.summary ?: return
    val categoryById = remember(state.categories) { state.categories.associateBy { it.id } }
    val rows =
        summary.perCategory
            .filter { it.spentCents > 0L }
            .sortedByDescending { it.spentCents }

    PanelCard(title = s.categoryDistribution, icon = Icons.Default.PieChart) {
        if (rows.isEmpty()) {
            Text(
                s.noCategoryData,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@PanelCard
        }

        val totalSpent = rows.sumOf { it.spentCents }.coerceAtLeast(1L)
        rows.forEachIndexed { index, row ->
            CategoryDistributionRow(
                row = row,
                totalSpent = totalSpent,
                label = categoryById[row.categoryId]?.name ?: s.category,
                tint =
                    when (index % 4) {
                        0 -> MaterialTheme.colorScheme.primary
                        1 -> MaterialTheme.colorScheme.secondary
                        2 -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                    },
            )
            if (index < rows.lastIndex) {
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun CategoryDistributionRow(
    row: CategorySummary,
    totalSpent: Long,
    label: String,
    tint: Color,
) {
    val ratio = (row.spentCents.toFloat() / totalSpent.toFloat()).coerceIn(0f, 1f)
    val percentage = (ratio * 100f).toInt()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "$percentage%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                formatBrl(row.spentCents),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .background(tint.copy(alpha = 0.9f)),
            )
        }
    }
}

@Composable
private fun MonthComparisonCard(
    s: AppStrings,
    state: MainState,
) {
    val comparison = state.comparison ?: return
    PanelCard(title = s.monthComparison, icon = Icons.Default.AutoGraph) {
        Text(
            "${s.comparedTo} ${formatYearMonthHuman(comparison.previousMonth, s.languageCode)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MiniMetric(s.expenses, formatSigned(comparison.spentDeltaCents))
            MiniMetric(s.billings, formatSigned(comparison.commitmentsDeltaCents))
        }
    }
}

@Composable
private fun OpenFinanceSummaryStrip(
    s: AppStrings,
    state: MainState,
    onSyncNow: () -> Unit,
    onConfigure: () -> Unit,
) {
    val ofState = state.openFinance
    val of = s.openFinance
    val enabledAccounts = ofState.accounts.filter { it.enabled }
    val bankBalanceCents =
        enabledAccounts
            .filter { it.type == OpenFinanceAccountType.BANK && it.balanceCents != null }
            .takeIf { it.isNotEmpty() }
            ?.sumOf { it.balanceCents ?: 0L }

    PanelCard(
        title = of.summaryBannerTitle,
        icon = Icons.Default.AccountBalance,
        headerTrailing = {
            if (ofState.config.isConfigured) {
                IconCompactButton(
                    icon = Icons.Default.Sync,
                    contentDescription = of.syncNow,
                    compact = true,
                    subtle = true,
                    enabled = !ofState.isSyncing && !ofState.isConnecting,
                    onClick = onSyncNow,
                )
            } else {
                CompactPrimaryButton(
                    text = of.summaryBannerSetup,
                    compact = true,
                    squared = true,
                    onClick = onConfigure,
                )
            }
        },
    ) {
        if (ofState.config.isConfigured) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        of.accountsCount.replace("{count}", enabledAccounts.size.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    ofState.lastSyncedAtIso?.let { iso ->
                        Text(
                            "${of.lastSynced}: ${formatInstantHuman(iso, s.languageCode)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (bankBalanceCents != null) {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            of.summaryBannerBalance,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            formatBrl(bankBalanceCents),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        } else {
            Text(
                of.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
