package com.samluiz.gyst.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.CycleLifecycle
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.MerchantCleaner
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.usecase.BankAccountBalanceSummary
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.GoalProgressSummary
import com.samluiz.gyst.domain.usecase.NextCycleCardBillsPreview
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import com.samluiz.gyst.presentation.MainState
import com.samluiz.gyst.presentation.SummaryBlock
import com.samluiz.gyst.presentation.SummaryLayoutConfig
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Clock

@Composable
internal fun ResumoTab(
    s: AppStrings,
    state: MainState,
    onSaveIncome: (Long, Boolean) -> Unit,
    onMarkSchedulePaid: (String) -> Unit,
    onSyncOpenFinance: () -> Unit = {},
    onOpenOpenFinance: () -> Unit = {},
    onOpenReplan: () -> Unit = {},
    onOpenCardExpenses: (String) -> Unit = {},
    onSetCardBillPartial: (String, YearMonth, Long?) -> Unit = { _, _, _ -> },
    onUpdateSummaryLayout: (SummaryLayoutConfig) -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onAddPlannedIncome: (String, Long, Boolean, Int, YearMonth, YearMonth?, String?) -> Unit = { _, _, _, _, _, _, _ -> },
    onAskAdvisor: ((String) -> Unit)? = null,
    onOpenNextCycleBills: (YearMonth) -> Unit = {},
) {
    val summary = state.summary
    var showAddPlannedIncomeDialog by remember(state.currentMonth) { mutableStateOf(false) }
    var selectedDonutCategoryId by remember(state.currentMonth) { mutableStateOf<String?>(null) }
    var partialDialogBill by remember(state.currentMonth) { mutableStateOf<OpenCardBillSummary?>(null) }
    var activeConceptHelp by remember(state.currentMonth) { mutableStateOf<Pair<FinancialConcept, String?>?>(null) }
    var isCustomizing by remember { mutableStateOf(false) }

    val budget = summary?.totalIncomeCents ?: 0L
    val expenses = summary?.spentTotalCents ?: 0L
    val billings = summary?.commitmentsCents ?: 0L
    val goalAllocation = summary?.goalAllocationCents ?: state.totalGoalAllocationCents
    val remaining = summary?.remainingTotalCents ?: (budget - (expenses + billings + goalAllocation))
    val loggedIncome = summary?.loggedIncomeCents ?: 0L
    val actualReceived = loggedIncome
    val plannedIncome = summary?.plannedIncomeCents ?: 0L
    val pendingIncome = summary?.pendingIncomeCents ?: 0L
    val explicitPlannedIncome = summary?.explicitPlannedIncomeCents
    val todayDate = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
    val activeCycleMonth = remember(todayDate, state.cycleConfig) { FinancialCycle.cycleMonthForDate(todayDate, state.cycleConfig) }
    val lifecycle =
        summary?.cycleLifecycle ?: when {
            state.currentMonth < activeCycleMonth -> CycleLifecycle.CLOSED
            state.currentMonth > activeCycleMonth -> CycleLifecycle.FUTURE
            else -> CycleLifecycle.ACTIVE
        }
    val isActiveCycle = lifecycle == CycleLifecycle.ACTIVE
    val palette = LocalGystPalette.current
    val v38 = s.v38

    val heroEyebrow =
        if (lifecycle == CycleLifecycle.CLOSED) v38.heroBalanceActual else v38.heroBalanceProjected
    val incomeStatLabel =
        when (lifecycle) {
            CycleLifecycle.CLOSED -> v38.incomeActualLabel
            CycleLifecycle.FUTURE -> v38.incomePlannedLabel
            CycleLifecycle.ACTIVE ->
                if (pendingIncome > 0L) {
                    v38.incomePlannedLabel
                } else if (actualReceived > 0L) {
                    v38.incomeActualLabel
                } else {
                    v38.incomePlannedLabel
                }
        }

    val incomeStatusPill: Pair<String, Color>? =
        when (lifecycle) {
            CycleLifecycle.ACTIVE ->
                when {
                    actualReceived == 0L && (plannedIncome > 0L || pendingIncome > 0L) ->
                        v38.incomeActivePendingZero to MaterialTheme.colorScheme.onSurfaceVariant
                    actualReceived > 0L && pendingIncome > 0L ->
                        v38.incomeActivePartial
                            .replace("{received}", formatBrl(actualReceived))
                            .replace("{missing}", formatBrl(pendingIncome)) to
                            MaterialTheme.colorScheme.primary
                    actualReceived > 0L && plannedIncome > 0L && actualReceived > plannedIncome ->
                        v38.incomeActiveExceeded
                            .replace("{planned}", formatBrl(plannedIncome))
                            .replace("{delta}", formatBrl((budget - plannedIncome).coerceAtLeast(0L))) to
                            palette.positive
                    actualReceived > 0L && plannedIncome > 0L ->
                        v38.incomeActiveMet to palette.positive
                    actualReceived > 0L ->
                        v38.incomeActiveNoPlan to palette.positive
                    else -> null
                }
            CycleLifecycle.CLOSED ->
                when {
                    explicitPlannedIncome != null && explicitPlannedIncome > 0L -> {
                        val delta = budget - explicitPlannedIncome
                        when {
                            delta > 0L ->
                                v38.incomeClosedAbovePlan
                                    .replace("{planned}", formatBrl(explicitPlannedIncome))
                                    .replace("{delta}", formatBrl(delta)) to palette.positive
                            delta < 0L ->
                                v38.incomeClosedBelowPlan
                                    .replace("{planned}", formatBrl(explicitPlannedIncome))
                                    .replace("{delta}", formatBrl(abs(delta))) to palette.negative
                            else ->
                                v38.incomeClosedOnPlan
                                    .replace("{planned}", formatBrl(explicitPlannedIncome)) to palette.positive
                        }
                    }
                    budget > 0L -> v38.incomeClosedActualOnly to MaterialTheme.colorScheme.onSurfaceVariant
                    else -> null
                }
            CycleLifecycle.FUTURE ->
                if (plannedIncome > 0L) {
                    v38.incomeFuturePlannedTag to MaterialTheme.colorScheme.primary
                } else {
                    null
                }
        }
    val (elapsedCycleDays, totalCycleDays) =
        remember(state.currentMonth, todayDate, state.cycleConfig) {
            FinancialCycle.elapsedAndTotalDays(state.currentMonth, todayDate, state.cycleConfig)
        }

    val dailyPaceHint =
        remember(isActiveCycle, elapsedCycleDays, totalCycleDays, remaining, s.ledger.dailySafeSpend) {
            if (isActiveCycle && remaining > 0L) {
                val remainingDays = (totalCycleDays - elapsedCycleDays + 1).coerceAtLeast(1)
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

    val burnPoints =
        remember(state.dailyBurnSeries) {
            state.dailyBurnSeries.map { sample ->
                DailyBurnPoint(
                    day = sample.day,
                    actualCumulativeCents = sample.actualCumulativeCents,
                    idealTargetCents = sample.idealTargetCents,
                    avgBaselineCents = sample.avgBaselineCents,
                )
            }
        }

    val categorySlices =
        remember(state.summary, state.categories, state.categoryDrifts) {
            val byId = state.categories.associateBy { it.id }
            state.summary?.perCategory.orEmpty()
                .filter { it.spentCents > 0L }
                .sortedByDescending { it.spentCents }
                .map { item ->
                    CategoryDonutSlice(
                        id = item.categoryId,
                        label = byId[item.categoryId]?.name ?: item.categoryId,
                        amountCents = item.spentCents,
                        driftPercent = state.categoryDrifts[item.categoryId]?.driftPercent,
                    )
                }
        }

    val layoutConfig = state.summaryLayout.normalized()
    val eligibleBlocks =
        remember(
            state.ledgerMode,
            state.totalSavedCents,
            state.goalProgress,
            burnPoints,
            state.openCardBills,
            categorySlices,
            dueSchedules,
            state.openFinance.upcomingScheduledDebits,
            state.predictedUpcomingBills,
            state.comparison,
        ) {
            buildSet {
                if (state.ledgerMode == LedgerMode.OPEN_FINANCE) add(SummaryBlock.OPEN_FINANCE)
                add(SummaryBlock.HERO_BALANCE)
                if (state.totalSavedCents > 0L || state.goalProgress.isNotEmpty()) add(SummaryBlock.PATRIMONY)
                if (burnPoints.size >= 2) add(SummaryBlock.SPENDING_PACE)
                if (state.openCardBills.isNotEmpty()) add(SummaryBlock.CARD_BILLS)
                if (categorySlices.isNotEmpty()) add(SummaryBlock.CATEGORY_DISTRIBUTION)
                if (
                    dueSchedules.isNotEmpty() ||
                    state.openFinance.upcomingScheduledDebits.isNotEmpty() ||
                    state.predictedUpcomingBills.isNotEmpty()
                ) {
                    add(SummaryBlock.UPCOMING_BILLS)
                }
                if (state.comparison != null) add(SummaryBlock.MONTH_COMPARISON)
            }
        }
    val orderedEligibleBlocks =
        remember(layoutConfig.order, eligibleBlocks) {
            layoutConfig.order.filter { it in eligibleBlocks }
        }
    val visibleBlocks =
        remember(orderedEligibleBlocks, layoutConfig.hidden) {
            orderedEligibleBlocks.filter { it !in layoutConfig.hidden }
        }

    val renderBlock: @Composable (SummaryBlock) -> Unit = { block ->
        when (block) {
            SummaryBlock.OPEN_FINANCE ->
                OpenFinanceCockpitRailCard(
                    s = s,
                    state = state,
                    onSyncNow = onSyncOpenFinance,
                    onConfigure = onOpenOpenFinance,
                )

            SummaryBlock.HERO_BALANCE ->
                EditorialPulseHero(
                    s = s,
                    eyebrow = heroEyebrow,
                    incomeLabel = incomeStatLabel,
                    budget = budget,
                    expenses = expenses,
                    billings = billings,
                    goalAllocation = goalAllocation,
                    remaining = remaining,
                    incomeStatusPill = incomeStatusPill,
                    dailyPaceHint = dailyPaceHint,
                    cashFlow = if (isActiveCycle) state.cycleCashFlow else null,
                    onAddPlannedIncome = { showAddPlannedIncomeDialog = true },
                    onHelpClick = {
                        activeConceptHelp =
                            FinancialConcept.PROJECTED_BALANCE to
                            formatProjectedBalanceLiveSummary(
                                s = s,
                                incomeCents = budget,
                                expensesCents = expenses,
                                commitmentsCents = billings,
                                goalAllocationCents = goalAllocation,
                                remainingCents = remaining,
                                receivedIncomeCents = actualReceived,
                                pendingIncomeCents = pendingIncome,
                                cashFlow = if (isActiveCycle) state.cycleCashFlow else null,
                            )
                    },
                )

            SummaryBlock.PATRIMONY ->
                PatrimonySummarySection(
                    s = s,
                    totalSavedCents = state.totalSavedCents,
                    goalProgress = state.goalProgress,
                    onOpenGoals = onOpenGoals,
                )

            SummaryBlock.SPENDING_PACE ->
                BurnPaceSection(
                    s = s,
                    points = burnPoints,
                    spendBreakdown = state.cycleSpendBreakdown,
                    onOpenReplan = onOpenReplan,
                    onAskAdvisor = onAskAdvisor,
                    onHelpClick = {
                        activeConceptHelp =
                            FinancialConcept.SPENDING_PACE to
                            formatSpendingPaceLiveSummary(s, burnPoints)
                    },
                )

            SummaryBlock.CARD_BILLS ->
                OpenCardBillsSection(
                    s = s,
                    bills = state.openCardBills,
                    nextCyclePreview = state.nextCycleCardBillsPreview,
                    onOpenCard = onOpenCardExpenses,
                    onOpenNextCycleBills = onOpenNextCycleBills,
                    onEditPartial = { partialDialogBill = it },
                    onHelpClick = {
                        val visibleTotal = state.openCardBills.sumOf { it.displayAmountCents }
                        val cardsCount = state.openCardBills.count { it.displayAmountCents > 0L }
                        val isPt = s.languageCode.equals("pt", ignoreCase = true)
                        val live =
                            if (isPt) {
                                "Total nas faturas deste ciclo: ${formatBrl(visibleTotal)} ($cardsCount cartões com fatura)."
                            } else {
                                "Total bills in this cycle: ${formatBrl(visibleTotal)} ($cardsCount active cards)."
                            }
                        activeConceptHelp = FinancialConcept.MONTHLY_CARD_BILLS to live
                    },
                )

            SummaryBlock.CATEGORY_DISTRIBUTION ->
                EditorialSection(eyebrow = s.categoryDistribution) {
                    CategoryDonutChart(
                        slices = categorySlices,
                        totalLabel = s.expenses,
                        selectedCategoryId = selectedDonutCategoryId,
                        onSelectCategory = { selectedDonutCategoryId = it },
                    )
                    SelectedCategoryInstallmentSplitLine(
                        s = s,
                        selectedCategoryId = selectedDonutCategoryId,
                        splits = state.categoryInstallmentSplits,
                    )
                }

            SummaryBlock.UPCOMING_BILLS ->
                UpcomingBillsSection(
                    s = s,
                    state = state,
                    dueSchedules = dueSchedules,
                    onMarkSchedulePaid = onMarkSchedulePaid,
                )

            SummaryBlock.MONTH_COMPARISON ->
                state.comparison?.let { comparison ->
                    MonthComparisonSection(
                        s = s,
                        comparison = comparison,
                        paceDay = if (isActiveCycle) elapsedCycleDays else null,
                        onHelpClick = {
                            activeConceptHelp =
                                FinancialConcept.MONTH_COMPARISON to
                                formatMonthComparisonLiveSummary(
                                    s = s,
                                    comparison = comparison,
                                    isActiveCycle = isActiveCycle,
                                    elapsedCycleDays = elapsedCycleDays,
                                )
                        },
                    )
                }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 760.dp
        if (isCustomizing) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SummaryCustomizeToolbar(
                    s = s,
                    onReset = { onUpdateSummaryLayout(SummaryLayoutConfig.DEFAULT) },
                    onDone = { isCustomizing = false },
                )
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(if (isWide) Modifier.widthIn(max = 720.dp) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        items = orderedEligibleBlocks,
                        key = { _, block -> block.key },
                    ) { index, block ->
                        val isHidden = block in layoutConfig.hidden
                        EditableSummaryBlockCard(
                            modifier = Modifier.animateItem(),
                            title = summaryBlockTitle(block, s),
                            isHidden = isHidden,
                            canHide = block != SummaryBlock.HERO_BALANCE,
                            canMoveUp = index > 0,
                            canMoveDown = index < orderedEligibleBlocks.lastIndex,
                            onMoveUp = { onUpdateSummaryLayout(layoutConfig.moveUp(block, orderedEligibleBlocks)) },
                            onMoveDown = { onUpdateSummaryLayout(layoutConfig.moveDown(block, orderedEligibleBlocks)) },
                            onToggleHidden = { onUpdateSummaryLayout(layoutConfig.toggleHidden(block)) },
                            hiddenHint = s.blockHiddenLabel,
                        ) {
                            renderBlock(block)
                        }
                    }
                }
            }
        } else if (isWide) {
            val leftPreferred = setOf(SummaryBlock.HERO_BALANCE, SummaryBlock.SPENDING_PACE, SummaryBlock.CATEGORY_DISTRIBUTION)
            val isDefaultOrder = layoutConfig.order == SummaryLayoutConfig.DEFAULT.order
            val leftBlocks =
                if (isDefaultOrder) {
                    visibleBlocks.filter { it in leftPreferred }
                } else {
                    visibleBlocks.filterIndexed { idx, _ -> idx % 2 == 0 }
                }
            val rightBlocks =
                if (isDefaultOrder) {
                    visibleBlocks.filter { it !in leftPreferred }
                } else {
                    visibleBlocks.filterIndexed { idx, _ -> idx % 2 == 1 }
                }
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier.weight(1.35f).fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        itemsIndexed(leftBlocks, key = { _, b -> b.key }) { _, block ->
                            Box(modifier = Modifier.animateItem()) {
                                renderBlock(block)
                            }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        itemsIndexed(rightBlocks, key = { _, b -> b.key }) { _, block ->
                            Box(modifier = Modifier.animateItem()) {
                                renderBlock(block)
                            }
                        }
                        item(key = "customize_footer_wide") {
                            SummaryCustomizeFooterButton(
                                label = s.customizeDashboard,
                                onClick = { isCustomizing = true },
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(visibleBlocks, key = { _, b -> b.key }) { _, block ->
                    Box(modifier = Modifier.animateItem()) {
                        renderBlock(block)
                    }
                }
                item(key = "customize_footer_mobile") {
                    SummaryCustomizeFooterButton(
                        label = s.customizeDashboard,
                        onClick = { isCustomizing = true },
                    )
                }
            }
        }
    }

    partialDialogBill?.let { bill ->
        CardBillPartialDialog(
            s = s,
            bill = bill,
            onDismiss = { partialDialogBill = null },
            onSave = { totalCents ->
                onSetCardBillPartial(bill.cardId, state.currentMonth, totalCents)
                partialDialogBill = null
            },
        )
    }

    if (showAddPlannedIncomeDialog) {
        PlannedIncomeFormDialog(
            s = s,
            title = s.v38.plannedIncomeDialogTitle,
            submitLabel = s.save,
            currentMonth = state.currentMonth,
            onDismiss = { showAddPlannedIncomeDialog = false },
            onSave = { name, amountCents, recurringMonthly, expectedDay, startYearMonth, endYearMonth, note ->
                onAddPlannedIncome(name, amountCents, recurringMonthly, expectedDay, startYearMonth, endYearMonth, note)
                showAddPlannedIncomeDialog = false
            },
        )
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

@Composable
private fun EditorialPulseHero(
    s: AppStrings,
    eyebrow: String,
    incomeLabel: String,
    budget: Long,
    expenses: Long,
    billings: Long,
    goalAllocation: Long,
    remaining: Long,
    incomeStatusPill: Pair<String, Color>?,
    dailyPaceHint: String?,
    cashFlow: com.samluiz.gyst.domain.usecase.CycleCashFlowSnapshot? = null,
    onAddPlannedIncome: () -> Unit,
    onHelpClick: (() -> Unit)? = null,
) {
    val palette = LocalGystPalette.current
    val remainingColor = if (remaining >= 0L) palette.positive else palette.negative

    EditorialSection(
        eyebrow = eyebrow,
        onHelpClick = onHelpClick,
        helpContentDescription = s.help.howItWorksA11y,
        trailing = {
            CompactPrimaryButton(
                text = "+ ${s.v38.addPlannedIncomeAction}",
                compact = true,
                subtle = true,
                squared = true,
                onClick = onAddPlannedIncome,
            )
        },
    ) {
        Text(
            text = formatBrl(remaining),
            style = MaterialTheme.typography.displaySmall,
            color = remainingColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HeroStatItem(label = incomeLabel, value = formatBrl(budget))
            HeroStatItem(label = s.expenses, value = formatBrl(expenses))
            HeroStatItem(label = s.billings, value = formatBrl(billings))
            if (goalAllocation > 0L) {
                HeroStatItem(label = s.v31.goalAllocationsLabel, value = formatBrl(goalAllocation))
            }
        }
        val showProspectiveCash =
            cashFlow != null &&
                (cashFlow.pendingIncomeCents > 0L || cashFlow.remainingCashOutflowsCents > 0L)
        if (incomeStatusPill != null || dailyPaceHint != null || showProspectiveCash) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dailyPaceHint?.let { StatusPill(label = it, accentColor = palette.positive, showDot = false) }
                incomeStatusPill?.let { (label, accent) ->
                    StatusPill(
                        label = label,
                        accentColor = accent,
                        showDot = false,
                    )
                }
                if (showProspectiveCash) {
                    StatusPill(
                        label =
                            s.v38.heroPendingOutflowPill.replace(
                                "{amount}",
                                formatBrl(cashFlow.remainingCashOutflowsCents),
                            ),
                        accentColor =
                            if (cashFlow.remainingCashOutflowsCents == 0L) {
                                palette.positive
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        showDot = false,
                    )
                }
            }
        }
        val realCash = cashFlow?.projectedRealCashCents
        val bankBalance = cashFlow?.currentBankBalanceCents
        if (showProspectiveCash && realCash != null && bankBalance != null) {
            Text(
                text =
                    s.v38.heroRealCashSummary
                        .replace("{cash}", formatBrl(realCash))
                        .replace("{bank}", formatBrl(bankBalance))
                        .replace("{inflow}", formatBrl(cashFlow.pendingIncomeCents))
                        .replace("{outflow}", formatBrl(cashFlow.remainingCashOutflowsCents)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HeroStatItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    subtitle: String? = null,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SelectedCategoryInstallmentSplitLine(
    s: AppStrings,
    selectedCategoryId: String?,
    splits: Map<String, com.samluiz.gyst.domain.usecase.CategoryInstallmentSplit>,
) {
    val split = selectedCategoryId?.let { splits[it] } ?: return
    if (split.installmentCents <= 0L) return
    Text(
        text =
            "${s.v38.categorySplitNew}: ${formatBrl(split.newSpendCents)} • " +
                "${s.v38.categorySplitInstallments}: ${formatBrl(split.installmentCents)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun BurnPaceSection(
    s: AppStrings,
    points: List<DailyBurnPoint>,
    spendBreakdown: com.samluiz.gyst.domain.usecase.CycleSpendBreakdown =
        com.samluiz.gyst.domain.usecase.CycleSpendBreakdown(0L, 0L),
    onOpenReplan: () -> Unit,
    onAskAdvisor: ((String) -> Unit)? = null,
    onHelpClick: (() -> Unit)? = null,
) {
    val palette = LocalGystPalette.current
    val lastActual = points.lastOrNull { it.actualCumulativeCents != null }
    val deltaCents =
        if (lastActual != null && lastActual.idealTargetCents > 0L) {
            (lastActual.actualCumulativeCents ?: 0L) - lastActual.idealTargetCents
        } else {
            null
        }

    EditorialSection(
        eyebrow = s.v3.burnPaceTitle,
        onHelpClick = onHelpClick,
        helpContentDescription = s.help.howItWorksA11y,
        trailing = {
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
                                    "Analise meu ritmo de gastos neste mês: o que está puxando a curva " +
                                        "e o que devo ajustar até o fim do ciclo?"
                                } else {
                                    "Analyze my spending pace this cycle: what is driving the curve " +
                                        "and what should I adjust before the cycle ends?"
                                }
                            onAskAdvisor(q)
                        },
                        icon = Icons.Default.AutoAwesome,
                        contentDescription = s.v38.advisorAskAiAction,
                        compact = true,
                        subtle = true,
                    )
                }
                if (deltaCents != null && deltaCents > 0L) {
                    CompactPrimaryButton(
                        text = s.v3.openReplanCta,
                        compact = true,
                        subtle = true,
                        onClick = onOpenReplan,
                    )
                }
            }
        },
    ) {
        if (deltaCents != null) {
            val over = deltaCents > 0L
            val pillLabel =
                (if (over) s.v3.burnOverPace else s.v3.burnUnderPace)
                    .replace("{amount}", formatBrl(abs(deltaCents)))
            StatusPill(
                label = pillLabel,
                accentColor = if (over) palette.negative else palette.positive,
                showDot = false,
            )
        }
        if (spendBreakdown.contractedCents > 0L && spendBreakdown.discretionaryCents > 0L) {
            Text(
                text =
                    "${s.v38.spendBreakdownContracted}: ${formatBrl(spendBreakdown.contractedCents)} • " +
                        "${s.v38.spendBreakdownDiscretionary}: ${formatBrl(spendBreakdown.discretionaryCents)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DailyBurnPaceChart(
            points = points,
            actualLabel = s.v3.burnActual,
            idealLabel = s.v3.burnIdeal,
            averageLabel = s.v3.burnAverage,
        )
    }
}

@Composable
private fun OpenFinanceCockpitRailCard(
    s: AppStrings,
    state: MainState,
    onSyncNow: () -> Unit,
    onConfigure: () -> Unit,
) {
    val ofState = state.openFinance
    val of = s.openFinance
    val palette = LocalGystPalette.current
    val bankBalances =
        remember(ofState.accounts, ofState.items) {
            FinancialAnalytics.computeBankAccountBalances(
                accounts = ofState.accounts,
                items = ofState.items,
            )
        }
    val bankBalanceCents = bankBalances.takeIf { it.isNotEmpty() }?.sumOf { it.balanceCents }
    val representedItemIds = remember(bankBalances) { bankBalances.mapTo(mutableSetOf()) { it.itemId } }
    val otherItems =
        remember(ofState.items, representedItemIds) {
            ofState.items.filter { it.itemId !in representedItemIds }
        }

    var expanded by remember { mutableStateOf(false) }

    PanelCard(
        title = of.summaryBannerTitle,
        icon = Icons.Default.AccountBalance,
        headerTrailing = {
            if (ofState.config.isConfigured) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (bankBalances.isNotEmpty()) {
                        IconCompactButton(
                            icon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (expanded) s.v38.bankBalancesHideDetails else s.v38.bankBalancesShowDetails,
                            compact = true,
                            subtle = true,
                            onClick = { expanded = !expanded },
                        )
                    }
                    IconCompactButton(
                        icon = Icons.Default.Sync,
                        contentDescription = of.syncNow,
                        compact = true,
                        subtle = true,
                        enabled = !ofState.isSyncing && !ofState.isConnecting,
                        onClick = onSyncNow,
                    )
                }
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
            if (bankBalanceCents != null) {
                val countLabel =
                    if (bankBalances.size == 1) {
                        s.v38.bankBalancesAccountSingular.replace("{count}", "1")
                    } else {
                        s.v38.bankBalancesAccountsPlural.replace("{count}", bankBalances.size.toString())
                    }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { expanded = !expanded }
                            .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = formatBrl(bankBalanceCents),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (bankBalanceCents < 0L) palette.negative else palette.positive,
                        )
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        bankBalances.take(4).forEach { acc ->
                            BankBrandBadge(
                                brandId = acc.brandId,
                                institutionName = acc.displayLabel,
                                size = 20.dp,
                            )
                        }
                        if (bankBalances.size > 4) {
                            Text(
                                text = "+${bankBalances.size - 4}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                val positiveAccounts = bankBalances.filter { it.balanceCents > 0L }
                if (positiveAccounts.size >= 2) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        positiveAccounts.forEach { acc ->
                            val brand =
                                BrazilianBankBrand.fromId(acc.brandId)
                                    ?: BrazilianBankBrand.resolveFromHints(listOf(acc.displayLabel, acc.institutionName))
                            val barColor = brand?.let { Color(it.accentHex) } ?: MaterialTheme.colorScheme.primary
                            Box(
                                modifier =
                                    Modifier
                                        .weight(acc.positiveShareBps.coerceAtLeast(150).toFloat())
                                        .fillMaxHeight()
                                        .background(barColor.copy(alpha = 0.85f)),
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        bankBalances.forEach { account ->
                            BankAccountBalanceRow(s = s, account = account)
                        }
                        ofState.lastSyncedAtIso?.let { iso ->
                            Text(
                                text = "${of.lastSynced}: ${formatInstantHuman(iso, s.languageCode)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (otherItems.isNotEmpty() && expanded) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    otherItems.forEach { item ->
                        BankHealthPill(s = s, item = item)
                    }
                }
            }
        } else {
            Text(
                text = of.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BankAccountBalanceRow(
    s: AppStrings,
    account: BankAccountBalanceSummary,
) {
    val palette = LocalGystPalette.current
    val bankAppLauncher = rememberBankAppLauncher()
    val brand =
        remember(account.brandId, account.displayLabel, account.institutionName) {
            BrazilianBankBrand.fromId(account.brandId)
                ?: BrazilianBankBrand.resolveFromHints(listOf(account.displayLabel, account.institutionName))
        }
    val canOpenBankApp =
        remember(brand, bankAppLauncher) {
            brand != null && bankAppLauncher.canLaunch(brand.androidPackageNames)
        }
    val (statusColor, statusWarning) =
        when (account.status.uppercase()) {
            "CONSENT_EXPIRED" -> gystWarningColor() to s.v3.bankStatusRenew
            "LOGIN_ERROR" -> MaterialTheme.colorScheme.error to s.v3.bankStatusError
            else -> palette.positive to null
        }
    val hasBalance = account.balanceCents != 0L
    val amountColor =
        when {
            account.balanceCents < 0L -> palette.negative
            account.balanceCents > 0L -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
        }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BankBrandBadge(
            brandId = account.brandId,
            institutionName = account.displayLabel,
            size = 20.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = account.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (hasBalance) FontWeight.Medium else FontWeight.Normal,
                    color =
                        if (hasBalance) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier =
                        Modifier
                            .size(6.dp)
                            .background(statusColor, CircleShape),
                )
                if (statusWarning != null) {
                    Text(
                        text = statusWarning,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        maxLines = 1,
                    )
                }
            }
            account.lastUpdatedAtIso?.let { updatedIso ->
                Text(
                    text = formatInstantHuman(updatedIso, s.languageCode),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = formatBrl(account.balanceCents),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (hasBalance) FontWeight.SemiBold else FontWeight.Normal,
            color = amountColor,
            maxLines = 1,
        )
        if (canOpenBankApp && brand != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = s.v38.openBankApp,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                modifier =
                    Modifier
                        .size(16.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { bankAppLauncher.launch(brand.androidPackageNames) },
            )
        }
    }
}

@Composable
internal fun BankHealthPill(
    s: AppStrings,
    item: OpenFinanceItemInfo,
    onClick: (() -> Unit)? = null,
) {
    BankHealthChip(s = s, item = item, onClick = onClick)
}

@Composable
private fun PatrimonySummarySection(
    s: AppStrings,
    totalSavedCents: Long,
    goalProgress: List<GoalProgressSummary>,
    onOpenGoals: () -> Unit,
) {
    val g = s.v31
    EditorialSection(
        eyebrow = g.patrimonyEyebrow,
        trailing = {
            CompactPrimaryButton(
                text = g.viewAllGoalsCta,
                compact = true,
                subtle = true,
                squared = true,
                onClick = onOpenGoals,
            )
        },
    ) {
        Text(
            text = formatBrl(totalSavedCents),
            style = MaterialTheme.typography.headlineMedium,
            color = gystPositiveColor(),
        )
        goalProgress.take(3).forEach { gp ->
            val pct = (gp.progressRatio * 100f).toInt().coerceIn(0, 100)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = gp.goal.name,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${formatBrl(gp.currentSavedCents)} / ${formatBrl(gp.goal.targetAmountCents)} ($pct%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { gp.progressRatio },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)),
                    color = if (gp.remainingCents == 0L) gystPositiveColor() else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun OpenCardBillsSection(
    s: AppStrings,
    bills: List<OpenCardBillSummary>,
    nextCyclePreview: NextCycleCardBillsPreview? = null,
    onOpenCard: (String) -> Unit,
    onOpenNextCycleBills: (YearMonth) -> Unit = {},
    onEditPartial: (OpenCardBillSummary) -> Unit = {},
    onHelpClick: (() -> Unit)? = null,
) {
    val palette = LocalGystPalette.current
    val activeBills =
        remember(bills) {
            bills
                .filter { it.displayAmountCents > 0L || it.hasUnexplainedOpenBalance }
                .sortedWith(
                    compareByDescending<OpenCardBillSummary> { it.displayAmountCents }
                        .thenByDescending { it.liveBalanceCents ?: 0L },
                )
        }
    if (activeBills.isEmpty()) return
    val totalCents = remember(activeBills) { activeBills.sumOf { it.displayAmountCents } }
    EditorialSection(
        eyebrow = s.v32.monthlyBillsTitle,
        onHelpClick = onHelpClick,
        helpContentDescription = s.help.howItWorksA11y,
        trailing = {
            Text(
                text = formatBrl(totalCents),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            activeBills.forEach { bill ->
                val closeLabel =
                    bill.closingDate?.let { s.v32.billClosesOn.replace("{date}", formatLocalDateShort(it, s.languageCode)) }
                        ?: s.v3.closesInDays.replace("{days}", bill.daysUntilClosing.toString())
                val dueLabel =
                    bill.dueDate?.let { s.v32.billDueOn.replace("{date}", formatLocalDateShort(it, s.languageCode)) }
                        ?: s.v3.dueInDays.replace("{days}", bill.daysUntilDue.toString())
                val borderColor =
                    if (bill.hasUnexplainedOpenBalance) {
                        palette.warning.copy(alpha = 0.55f)
                    } else {
                        palette.hairline
                    }
                Column(
                    modifier =
                        Modifier
                            .widthIn(min = 186.dp, max = 236.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                            .clickable {
                                if (bill.hasUnexplainedOpenBalance && bill.displayAmountCents == 0L) {
                                    onEditPartial(bill)
                                } else {
                                    onOpenCard(bill.cardId)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BankBrandBadge(
                            brandId = null,
                            institutionName = bill.institutionName ?: bill.cardName,
                            size = 18.dp,
                        )
                        Text(
                            text = bill.displayName,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatBrl(bill.displayAmountCents),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val statusText =
                            when {
                                bill.isPaid -> s.v32.billStatusPaid
                                bill.isClosed -> s.v38.billStatusClosed
                                bill.hasManualPartial -> s.v38.billStatusPartial
                                bill.isProjected -> s.v32.billStatusForecast
                                else -> s.v32.billStatusOpen
                            }
                        val statusColor =
                            when {
                                bill.isPaid -> palette.positive
                                bill.isClosed -> MaterialTheme.colorScheme.onSurfaceVariant
                                bill.hasManualPartial -> palette.warning
                                bill.isProjected -> MaterialTheme.colorScheme.primary
                                else -> palette.warning
                            }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                        )
                    }
                    Text(
                        text = "$closeLabel • $dueLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val limitRatio = bill.limitUsedRatio
                    val limitPct = bill.limitUsedPercent
                    val limitCents = bill.creditLimitCents
                    if (limitRatio != null && limitPct != null && limitCents != null) {
                        val usedCents = bill.liveBalanceCents ?: 0L
                        val barColor =
                            when {
                                bill.hasUnexplainedOpenBalance || limitPct >= 80 -> palette.warning
                                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                            }
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(palette.hairline),
                        ) {
                            if (limitRatio > 0f) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth(limitRatio.coerceIn(0.03f, 1f))
                                            .fillMaxHeight()
                                            .background(barColor),
                                )
                            }
                        }
                        val radarText =
                            if (bill.hasUnexplainedOpenBalance) {
                                s.v38.cardLimitUnexplainedCta.replace("{used}", formatCompactLimitBrl(usedCents))
                            } else {
                                s.v38.cardLimitRadarShort
                                    .replace("{used}", formatCompactLimitBrl(usedCents))
                                    .replace("{limit}", formatCompactLimitBrl(limitCents))
                                    .replace("{pct}", limitPct.toString())
                            }
                        Text(
                            text = radarText,
                            style = MaterialTheme.typography.labelSmall,
                            color =
                                if (bill.hasUnexplainedOpenBalance) {
                                    palette.warning
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            fontWeight = if (bill.hasUnexplainedOpenBalance) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                if (bill.hasUnexplainedOpenBalance) {
                                    Modifier.clickable { onEditPartial(bill) }
                                } else {
                                    Modifier
                                },
                        )
                    }
                }
            }
        }
        nextCyclePreview?.let { preview ->
            NextCycleCardBillsPreviewRow(
                s = s,
                preview = preview,
                onClick = { onOpenNextCycleBills(preview.cycleMonth) },
            )
        }
    }
}

@Composable
private fun UpcomingBillsSection(
    s: AppStrings,
    state: MainState,
    dueSchedules: List<com.samluiz.gyst.domain.model.PaymentScheduleItem>,
    onMarkSchedulePaid: (String) -> Unit,
) {
    val subById = remember(state.subscriptions) { state.subscriptions.associateBy { it.id } }
    val instById = remember(state.installments) { state.installments.associateBy { it.id } }
    val plannedById = remember(state.plannedExpenses) { state.plannedExpenses.associateBy { it.id } }
    val isOpenFinanceMode = state.ledgerMode == LedgerMode.OPEN_FINANCE
    val shownDues = dueSchedules.take(5)
    val bankScheduled = state.openFinance.upcomingScheduledDebits.take(4)
    val predicted = state.predictedUpcomingBills.take(4)

    PanelCard(title = s.ledger.upcomingBills, icon = Icons.Default.Event) {
        shownDues.forEachIndexed { index, item ->
            val rawLabel =
                when (item.kind) {
                    ScheduleKind.SUBSCRIPTION -> subById[item.refId]?.name ?: s.subscriptions
                    ScheduleKind.INSTALLMENT -> instById[item.refId]?.name ?: s.installments
                    ScheduleKind.PLANNED -> plannedById[item.refId]?.name ?: s.v38.plannedExpensesTitle
                }
            val label = MerchantCleaner.cleanDisplayTitle(rawLabel).ifBlank { rawLabel }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatLocalDateHuman(item.dueDate, s.languageCode),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatBrl(item.amountCents),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (isOpenFinanceMode && item.kind != ScheduleKind.PLANNED) {
                        StatusPill(
                            label = s.v32.autoReconciledBadge,
                            accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            showDot = false,
                        )
                    } else {
                        CompactPrimaryButton(
                            text =
                                if (item.kind == ScheduleKind.PLANNED && isOpenFinanceMode) {
                                    s.v38.markAlreadyPaid
                                } else {
                                    s.ledger.markPaid
                                },
                            compact = true,
                            subtle = true,
                            squared = true,
                            onClick = { onMarkSchedulePaid(item.id) },
                        )
                    }
                }
            }
            if (index < shownDues.lastIndex || bankScheduled.isNotEmpty() || predicted.isNotEmpty()) {
                HairlineDivider()
            }
        }
        bankScheduled.forEachIndexed { index, debit ->
            val label = MerchantCleaner.cleanDisplayTitle(debit.description).ifBlank { debit.description }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${formatLocalDateHuman(debit.date, s.languageCode)} • ${s.v31.scheduledUpcomingBadge}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = formatBrl(debit.amountCents),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (index < bankScheduled.lastIndex || predicted.isNotEmpty()) {
                HairlineDivider()
            }
        }
        predicted.forEachIndexed { index, bill ->
            val label = MerchantCleaner.cleanDisplayTitle(bill.name).ifBlank { bill.name }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = s.v32.predictedRecurringBadge.replace("{day}", bill.typicalDay.toString()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = formatBrl(bill.averageAmountCents),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (index < predicted.lastIndex) {
                HairlineDivider()
            }
        }
    }
}

@Composable
private fun MonthComparisonSection(
    s: AppStrings,
    comparison: com.samluiz.gyst.domain.model.MonthComparison,
    paceDay: Int? = null,
    onHelpClick: (() -> Unit)? = null,
) {
    val palette = LocalGystPalette.current
    val subtitle =
        if (paceDay != null) {
            s.v31.paceComparedHint.replace("{day}", paceDay.toString())
        } else {
            "${s.comparedTo} ${formatYearMonthHuman(comparison.previousMonth, s.languageCode)}"
        }
    val balanceLabel =
        if (paceDay != null) s.v38.comparisonBalanceAtPaceLabel else s.v38.comparisonBalanceClosedLabel
    val balanceColor =
        when {
            comparison.balanceAtPaceDeltaCents > 0L -> palette.positive
            comparison.balanceAtPaceDeltaCents < 0L -> palette.negative
            else -> MaterialTheme.colorScheme.onSurface
        }
    val spentColor =
        when {
            comparison.spentDeltaCents < 0L -> palette.positive
            comparison.spentDeltaCents > 0L -> palette.negative
            else -> MaterialTheme.colorScheme.onSurface
        }
    val commitmentsColor =
        when {
            comparison.commitmentsDeltaCents < 0L -> palette.positive
            comparison.commitmentsDeltaCents > 0L -> palette.negative
            else -> MaterialTheme.colorScheme.onSurface
        }
    val balanceSubtitle =
        s.v38.comparisonValuesHint
            .replace("{current}", formatBrl(comparison.currentBalanceAtPaceCents))
            .replace("{previous}", formatBrl(comparison.previousBalanceAtPaceCents))
    val spentSubtitle =
        s.v38.comparisonValuesHint
            .replace("{current}", formatBrl(comparison.currentSpentToDateCents))
            .replace("{previous}", formatBrl(comparison.previousSpentToDateCents))

    EditorialSection(
        eyebrow = s.monthComparison,
        subtitle = subtitle,
        onHelpClick = onHelpClick,
        helpContentDescription = s.help.howItWorksA11y,
        showBottomRule = false,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                HeroStatItem(
                    label = balanceLabel,
                    value = formatSigned(comparison.balanceAtPaceDeltaCents),
                    valueColor = balanceColor,
                    subtitle = balanceSubtitle,
                    modifier = Modifier.weight(1f),
                )
                HeroStatItem(
                    label = s.expenses,
                    value = formatSigned(comparison.spentDeltaCents),
                    valueColor = spentColor,
                    subtitle = spentSubtitle,
                    modifier = Modifier.weight(1f),
                )
            }
            val cardBillsDelta = comparison.cardBillsDeltaCents
            val showSaved = comparison.savedDeltaCents != null || comparison.currentSavedCents > 0L
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (cardBillsDelta != null) {
                    val billsColor =
                        when {
                            cardBillsDelta < 0L -> palette.positive
                            cardBillsDelta > 0L -> palette.negative
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    val billsSubtitle =
                        s.v38.comparisonValuesHint
                            .replace("{current}", formatBrl(comparison.currentCardBillsCents))
                            .replace("{previous}", formatBrl(comparison.previousCardBillsCents))
                    HeroStatItem(
                        label = s.v38.comparisonCardBillsLabel,
                        value = formatSigned(cardBillsDelta),
                        valueColor = billsColor,
                        subtitle = billsSubtitle,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    HeroStatItem(
                        label = s.billings,
                        value = formatSigned(comparison.commitmentsDeltaCents),
                        valueColor = commitmentsColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (showSaved) {
                    val savedDelta = comparison.savedDeltaCents
                    val savedColor =
                        when {
                            savedDelta == null -> MaterialTheme.colorScheme.onSurface
                            savedDelta > 0L -> palette.positive
                            savedDelta < 0L -> palette.negative
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    val savedValue =
                        if (savedDelta != null) {
                            formatSigned(savedDelta)
                        } else {
                            formatBrl(comparison.currentSavedCents)
                        }
                    val savedSubtitle =
                        if (savedDelta != null && comparison.previousSavedCents != null) {
                            s.v38.comparisonValuesHint
                                .replace("{current}", formatBrl(comparison.currentSavedCents))
                                .replace("{previous}", formatBrl(comparison.previousSavedCents))
                        } else {
                            s.v38.comparisonSavedBaselineNote
                        }
                    HeroStatItem(
                        label = s.v38.comparisonSavedLabel,
                        value = savedValue,
                        valueColor = savedColor,
                        subtitle = savedSubtitle,
                        modifier = Modifier.weight(1f),
                    )
                } else if (cardBillsDelta != null) {
                    HeroStatItem(
                        label = s.billings,
                        value = formatSigned(comparison.commitmentsDeltaCents),
                        valueColor = commitmentsColor,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f))
                }
            }
            if (cardBillsDelta != null && showSaved) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    HeroStatItem(
                        label = s.billings,
                        value = formatSigned(comparison.commitmentsDeltaCents),
                        valueColor = commitmentsColor,
                        modifier = Modifier.weight(1f),
                    )
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

private fun formatMonthComparisonLiveSummary(
    s: AppStrings,
    comparison: com.samluiz.gyst.domain.model.MonthComparison,
    isActiveCycle: Boolean,
    elapsedCycleDays: Int,
): String {
    val isPt = s.languageCode.equals("pt", ignoreCase = true)
    val prefix =
        if (isActiveCycle) {
            if (isPt) "Até o dia $elapsedCycleDays do ciclo" else "Through cycle day $elapsedCycleDays"
        } else {
            val prev = formatYearMonthHuman(comparison.previousMonth, s.languageCode)
            if (isPt) "Ciclo fechado vs. $prev" else "Closed cycle vs. $prev"
        }
    val parts =
        buildList {
            val balDelta = formatSigned(comparison.balanceAtPaceDeltaCents)
            val balCurr = formatBrl(comparison.currentBalanceAtPaceCents)
            val balPrev = formatBrl(comparison.previousBalanceAtPaceCents)
            add(
                if (isPt) {
                    "saldo $balDelta ($balCurr vs. $balPrev)"
                } else {
                    "balance $balDelta ($balCurr vs. $balPrev)"
                },
            )
            val spentDelta = formatSigned(comparison.spentDeltaCents)
            val spentCurr = formatBrl(comparison.currentSpentToDateCents)
            val spentPrev = formatBrl(comparison.previousSpentToDateCents)
            add(
                if (isPt) {
                    "despesas $spentDelta ($spentCurr vs. $spentPrev)"
                } else {
                    "expenses $spentDelta ($spentCurr vs. $spentPrev)"
                },
            )
            comparison.cardBillsDeltaCents?.let { delta ->
                add(
                    if (isPt) {
                        "faturas ${formatSigned(delta)}"
                    } else {
                        "card bills ${formatSigned(delta)}"
                    },
                )
            }
            comparison.savedDeltaCents?.let { delta ->
                add(
                    if (isPt) {
                        "guardado ${formatSigned(delta)}"
                    } else {
                        "saved ${formatSigned(delta)}"
                    },
                )
            }
        }
    return "$prefix: ${parts.joinToString(" • ")}."
}

private fun summaryBlockTitle(
    block: SummaryBlock,
    s: AppStrings,
): String =
    when (block) {
        SummaryBlock.OPEN_FINANCE -> s.openFinance.title
        SummaryBlock.HERO_BALANCE -> s.v38.heroBalanceProjected
        SummaryBlock.PATRIMONY -> s.v31.patrimonyEyebrow
        SummaryBlock.SPENDING_PACE -> s.v3.burnPaceTitle
        SummaryBlock.CARD_BILLS -> s.v32.monthlyBillsTitle
        SummaryBlock.CATEGORY_DISTRIBUTION -> s.categoryDistribution
        SummaryBlock.UPCOMING_BILLS -> s.ledger.upcomingBills
        SummaryBlock.MONTH_COMPARISON -> s.monthComparison
    }

@Composable
private fun SummaryCustomizeToolbar(
    s: AppStrings,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    val palette = LocalGystPalette.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.40f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = s.customizeDashboard,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = s.customizeDashboardHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactPrimaryButton(
                    text = s.resetDashboardLayout,
                    compact = true,
                    squared = true,
                    subtle = true,
                    onClick = onReset,
                )
                CompactPrimaryButton(
                    text = s.doneCustomizingDashboard,
                    compact = true,
                    squared = true,
                    onClick = onDone,
                )
            }
        }
    }
}

@Composable
private fun SummaryCustomizeFooterButton(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompactPrimaryButton(
            text = label,
            compact = true,
            squared = true,
            subtle = true,
            leadingContent = {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
            },
            onClick = onClick,
        )
    }
}

@Composable
private fun EditableSummaryBlockCard(
    title: String,
    isHidden: Boolean,
    canHide: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleHidden: () -> Unit,
    hiddenHint: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalGystPalette.current
    var dragAccumulatedY by remember(title) { mutableFloatStateOf(0f) }
    val borderColor =
        if (isHidden) {
            palette.hairline
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (isHidden) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                    },
                )
                .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .pointerInput(canMoveUp, canMoveDown) {
                            detectDragGestures(
                                onDragEnd = { dragAccumulatedY = 0f },
                                onDragCancel = { dragAccumulatedY = 0f },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragAccumulatedY += dragAmount.y
                                    val thresholdPx = 56f
                                    if (dragAccumulatedY <= -thresholdPx && canMoveUp) {
                                        dragAccumulatedY = 0f
                                        onMoveUp()
                                    } else if (dragAccumulatedY >= thresholdPx && canMoveDown) {
                                        dragAccumulatedY = 0f
                                        onMoveDown()
                                    }
                                },
                            )
                        },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.DragIndicator,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color =
                        if (isHidden) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isHidden) {
                    Text(
                        text = hiddenHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconCompactButton(
                    onClick = onMoveUp,
                    icon = Icons.Default.ArrowUpward,
                    contentDescription = "Move up",
                    enabled = canMoveUp,
                    compact = true,
                    subtle = true,
                )
                IconCompactButton(
                    onClick = onMoveDown,
                    icon = Icons.Default.ArrowDownward,
                    contentDescription = "Move down",
                    enabled = canMoveDown,
                    compact = true,
                    subtle = true,
                )
                if (canHide) {
                    IconCompactButton(
                        onClick = onToggleHidden,
                        icon = if (isHidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (isHidden) "Show block" else "Hide block",
                        compact = true,
                        subtle = true,
                    )
                }
            }
        }
        if (!isHidden) {
            Box(modifier = Modifier.fillMaxWidth().alpha(0.92f)) {
                content()
            }
        }
    }
}
