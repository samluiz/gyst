package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.service.AdvisorBankAccountContext
import com.samluiz.gyst.domain.service.AdvisorCardBillContext
import com.samluiz.gyst.domain.service.AdvisorCashFlowContext
import com.samluiz.gyst.domain.service.AdvisorCategoryContext
import com.samluiz.gyst.domain.service.AdvisorCommitmentContext
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AdvisorExpenseContext
import com.samluiz.gyst.domain.service.AdvisorGoalContext
import com.samluiz.gyst.domain.service.AdvisorPendingBillContext
import com.samluiz.gyst.domain.service.AdvisorPlannedExpenseContext
import com.samluiz.gyst.domain.service.AdvisorPlannedIncomeContext
import com.samluiz.gyst.domain.service.AdvisorReceivedIncomeContext
import com.samluiz.gyst.domain.service.AdvisorReserveContext
import com.samluiz.gyst.domain.service.AdvisorService
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal class StoreAdvisorActions(
    private val advisorService: AdvisorService,
    private val getState: () -> MainState,
) {
    suspend fun configure(
        config: AdvisorConfig,
        apiKey: String?,
    ) {
        advisorService.configure(config, apiKey)
    }

    suspend fun switchProfile(profileId: String) {
        advisorService.switchProfile(profileId)
    }

    suspend fun fetchAvailableModels(
        baseUrl: String,
        apiKey: String?,
        providerId: String,
        profileId: String?,
    ) {
        advisorService.fetchAvailableModels(baseUrl, apiKey, providerId, profileId)
    }

    suspend fun ask(
        prompt: String,
        languageCode: String,
        attachments: List<com.samluiz.gyst.domain.service.AdvisorAttachment> = emptyList(),
    ) {
        val state = getState()
        advisorService.ask(
            prompt = prompt,
            context = state.toAdvisorFinancialContext(),
            languageCode = languageCode,
            attachments = attachments,
        )
    }

    suspend fun ensureOverview(
        force: Boolean,
        languageCode: String,
    ) {
        val state = getState()
        advisorService.ensureOverview(
            context = state.toAdvisorFinancialContext(),
            languageCode = languageCode,
            force = force,
        )
    }

    suspend fun createConversation(title: String?) = advisorService.createConversation(title)

    suspend fun selectConversation(conversationId: String) = advisorService.selectConversation(conversationId)

    suspend fun renameConversation(
        conversationId: String,
        title: String,
    ) = advisorService.renameConversation(conversationId, title)

    suspend fun deleteConversation(conversationId: String) = advisorService.deleteConversation(conversationId)

    suspend fun retryMessage(
        messageId: String,
        languageCode: String,
    ) {
        advisorService.retryMessage(
            messageId = messageId,
            context = getState().toAdvisorFinancialContext(),
            languageCode = languageCode,
        )
    }

    suspend fun cancelResponse() = advisorService.cancelResponse()

    suspend fun disconnect() = advisorService.disconnect()
}

internal fun MainState.toAdvisorFinancialContext(): com.samluiz.gyst.domain.service.AdvisorFinancialContext {
    val activeInstallments =
        installments
            .filter { it.active && it.endYearMonth >= currentMonth }
    val activeEndingSubs =
        subscriptions
            .filter { it.active && it.endYearMonth != null && it.endYearMonth >= currentMonth }
    val nextFreedCashMonth =
        (activeInstallments.map { it.endYearMonth } + activeEndingSubs.mapNotNull { it.endYearMonth })
            .minOrNull()
    val nextFreedCashCents =
        activeInstallments
            .filter { it.endYearMonth == nextFreedCashMonth }
            .sumOf { it.monthlyAmountCents } +
            activeEndingSubs
                .filter { it.endYearMonth == nextFreedCashMonth }
                .sumOf { it.amountCents }
    val categoriesById = categories.associateBy { it.id }
    val categoryBreakdown =
        summary
            ?.perCategory
            .orEmpty()
            .mapNotNull { categorySummary ->
                val category = categoriesById[categorySummary.categoryId] ?: return@mapNotNull null
                AdvisorCategoryContext(
                    name = category.name,
                    type = category.type.name,
                    plannedCents = categorySummary.plannedCents,
                    spentCents = categorySummary.spentCents,
                    remainingCents = categorySummary.remainingCents,
                )
            }
            .sortedByDescending { it.spentCents }
    val largestExpenses =
        expenses
            .sortedByDescending { it.amountCents }
            .take(8)
            .map { expense ->
                val categoryName = categoriesById[expense.categoryId]?.name.orEmpty().ifBlank { "Uncategorized" }
                AdvisorExpenseContext(
                    description = expense.displayDescription() ?: categoryName,
                    category = categoryName,
                    occurredAt = expense.occurredAt.toString(),
                    amountCents = expense.amountCents,
                    recurring = expense.recurrenceType == com.samluiz.gyst.domain.model.RecurrenceType.MONTHLY,
                )
            }
    val commitmentDetails =
        subscriptions.filter { it.active && (it.endYearMonth == null || it.endYearMonth >= currentMonth) }.map {
            AdvisorCommitmentContext(
                name = it.name,
                kind = "SUBSCRIPTION",
                monthlyCents = it.amountCents,
                endMonth = it.endYearMonth,
            )
        } +
            installments.filter { it.active && it.endYearMonth >= currentMonth }.map {
                AdvisorCommitmentContext(
                    name = it.name,
                    kind = "INSTALLMENT",
                    monthlyCents = it.monthlyAmountCents,
                    endMonth = it.endYearMonth,
                )
            }
    val goalsById = savingsGoals.associateBy { it.id }
    val reserveContexts =
        savingsReserves
            .filter { it.active }
            .sortedByDescending { it.balanceCents }
            .take(15)
            .map { reserve ->
                AdvisorReserveContext(
                    name = reserve.name,
                    kind = reserve.kind.name,
                    source = reserve.source.name,
                    balanceCents = reserve.balanceCents,
                    institutionName = reserve.institutionName,
                    linkedGoalName = reserve.linkedGoalId?.let { goalsById[it]?.name },
                )
            }
    val goalContexts =
        goalProgress.map { gp ->
            AdvisorGoalContext(
                name = gp.goal.name,
                category = gp.goal.category.name,
                targetCents = gp.goal.targetAmountCents,
                savedCents = gp.currentSavedCents,
                remainingCents = gp.remainingCents,
                monthlyAllocationPercentBps = gp.goal.monthlyAllocationPercentBps,
                monthlyContributionCents = gp.monthlyContributionCents,
                targetMonth = gp.goal.targetMonth,
                estimatedCompletionMonth = gp.estimatedCompletionMonth,
                monthlyGapCents = gp.monthlyGapCents,
            )
        }
    val cycleLabel =
        if (cycleConfig.isCustomCycle) {
            val (start, end) = FinancialCycle.bounds(currentMonth, cycleConfig)
            "${cycleConfig.mode.id}: $start..$end"
        } else {
            null
        }
    val cardBillContexts =
        openCardBills
            .filter { it.displayAmountCents > 0L || it.hasUnexplainedOpenBalance }
            .sortedByDescending { it.displayAmountCents }
            .map { bill ->
                AdvisorCardBillContext(
                    cardName = bill.displayName,
                    billAmountCents = bill.displayAmountCents,
                    closingDate = bill.closingDate?.toString(),
                    dueDate = bill.dueDate?.toString(),
                    isPaid = bill.isPaid,
                    isClosed = bill.isClosed,
                    isPartial = bill.hasManualPartial,
                    isProjected = bill.isProjected,
                    paidAmountCents = bill.paidAmountCents,
                    usedLimitCents = bill.liveBalanceCents,
                    creditLimitCents = bill.creditLimitCents,
                )
            }
    val cardsById = creditCards.associateBy { it.id }
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val (cycleStart, cycleEnd) = FinancialCycle.bounds(currentMonth, cycleConfig)
    val effectiveReconciledPlanned =
        if (reconciledPlannedIncomes.isNotEmpty()) {
            reconciledPlannedIncomes
        } else {
            FinancialAnalytics.reconcilePlannedIncomes(
                yearMonth = currentMonth,
                cycleStart = cycleStart,
                cycleEnd = cycleEnd,
                today = today,
                plannedIncomes = plannedIncomes,
                cycleIncomes = incomes,
                includeRefundsAsIncome = includeRefundsAsIncome,
            ).items
        }
    val plannedIncomeContexts =
        effectiveReconciledPlanned
            .sortedByDescending { it.expectedAmountCents }
            .map { rec ->
                val item = rec.plannedIncome
                AdvisorPlannedIncomeContext(
                    name = item.name,
                    amountCents = rec.expectedAmountCents,
                    recurringMonthly = item.recurringMonthly,
                    expectedDay = item.expectedDay,
                    startYearMonth = item.startYearMonth,
                    endYearMonth = item.endYearMonth,
                    receivedThisMonth = rec.isReceived,
                    receiptSource = rec.source.name.lowercase(),
                    expectedDateInCycle = rec.expectedDateInCycle.toString(),
                )
            }
    val bankAccountSummaries =
        FinancialAnalytics.computeBankAccountBalances(
            accounts = openFinance.accounts,
            items = openFinance.items,
        )
    val bankAccountContexts =
        bankAccountSummaries.map { acc ->
            AdvisorBankAccountContext(
                name = acc.displayName,
                balanceCents = acc.balanceCents,
                status = acc.status,
            )
        }
    val receivedIncomeContexts =
        incomes
            .sortedWith(
                compareByDescending<com.samluiz.gyst.domain.model.IncomeEntry> { it.amountCents }
                    .thenByDescending { it.receivedAt },
            )
            .take(25)
            .map { inc ->
                AdvisorReceivedIncomeContext(
                    description = inc.description,
                    receivedAt = inc.receivedAt.toString(),
                    amountCents = inc.amountCents,
                    kind = inc.kind.name,
                )
            }
    val resolvedCashFlow =
        cycleCashFlow ?: summary?.let { sum ->
            FinancialAnalytics.computeCycleCashFlowSnapshot(
                receivedIncomeCents = sum.loggedIncomeCents,
                recordedExpensesCents = sum.spentTotalCents,
                pendingIncomeCents = sum.pendingIncomeCents,
                pendingCommitmentsCents = sum.commitmentsCents,
                openCardBills = openCardBills,
                cycleExpenses = expenses,
                bankAccountBalances = bankAccountSummaries,
            )
        }
    val cashFlowContext =
        resolvedCashFlow?.let { cf ->
            AdvisorCashFlowContext(
                realizedCycleNetCents = cf.realizedCycleNetCents,
                pendingIncomeCents = cf.pendingIncomeCents,
                pendingCommitmentsCents = cf.pendingCommitmentsCents,
                unpaidCardBillsCents = cf.unpaidCardBillsCents,
                remainingCashOutflowsCents = cf.remainingCashOutflowsCents,
                currentBankBalanceCents = cf.currentBankBalanceCents,
                projectedRealCashCents = cf.projectedRealCashCents,
                cardBillsTotalCents = cf.cardBillsTotalCents,
                creditExpensesCents = cf.creditExpensesCents,
                directExpensesCents = cf.directExpensesCents,
            )
        }
    val settledPlannedExpenseIds =
        selectedMonthSchedules
            .filter { it.kind == ScheduleKind.PLANNED && it.status != ScheduleStatus.DUE }
            .mapTo(mutableSetOf()) { it.refId }
    val plannedExpenseContexts =
        plannedExpenses
            .filter { it.active && it.id !in settledPlannedExpenseIds }
            .sortedByDescending { it.amountCents }
            .take(15)
            .map { item ->
                AdvisorPlannedExpenseContext(
                    name = item.name,
                    amountCents = item.amountCents,
                    dueDate = item.dueDate.toString(),
                    categoryName = categoriesById[item.categoryId]?.name.orEmpty().ifBlank { "Outros" },
                    cardName = item.creditCardId?.let { cardsById[it]?.name },
                )
            }
    val (elapsedDays, totalDays) = FinancialCycle.elapsedAndTotalDays(currentMonth, today, cycleConfig)
    val activeCycleMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
    val remainingDays =
        if (currentMonth == activeCycleMonth) {
            (totalDays - elapsedDays + 1).coerceAtLeast(1)
        } else {
            null
        }
    val dailyFreeBudgetCents =
        remainingDays?.let { days ->
            val rem = summary?.remainingTotalCents ?: 0L
            if (rem > 0L) rem / days else 0L
        }
    val subsById = subscriptions.associateBy { it.id }
    val instById = installments.associateBy { it.id }
    val plannedExpById = plannedExpenses.associateBy { it.id }
    val pendingBillContexts =
        selectedMonthSchedules
            .filter { it.status == ScheduleStatus.DUE }
            .sortedBy { it.dueDate }
            .take(20)
            .map { item ->
                val resolvedName =
                    when (item.kind) {
                        ScheduleKind.SUBSCRIPTION -> subsById[item.refId]?.name ?: "Assinatura"
                        ScheduleKind.INSTALLMENT -> instById[item.refId]?.name ?: "Parcela"
                        ScheduleKind.PLANNED -> plannedExpById[item.refId]?.name ?: "Despesa prevista"
                    }
                val resolvedCardId =
                    when (item.kind) {
                        ScheduleKind.SUBSCRIPTION -> subsById[item.refId]?.creditCardId
                        ScheduleKind.INSTALLMENT -> instById[item.refId]?.creditCardId
                        ScheduleKind.PLANNED -> plannedExpById[item.refId]?.creditCardId
                    }
                AdvisorPendingBillContext(
                    name = resolvedName,
                    kind = item.kind.name,
                    amountCents = item.amountCents,
                    dueDate = item.dueDate.toString(),
                    cardName = resolvedCardId?.let { cardsById[it]?.name },
                )
            }
    return com.samluiz.gyst.domain.service.AdvisorFinancialContext(
        month = currentMonth,
        summary = summary,
        forecast = forecast,
        activeSubscriptions = subscriptions.count { it.active },
        activeInstallments = activeInstallments.size,
        nextFreedCashMonth = nextFreedCashMonth,
        nextFreedCashCents = nextFreedCashCents,
        categoryBreakdown = categoryBreakdown,
        largestExpenses = largestExpenses,
        commitments = commitmentDetails.sortedByDescending { it.monthlyCents }.take(30),
        previousMonthComparison = comparison,
        recordedMonthCount = monthHistory.size,
        cycleLabel = cycleLabel,
        todayDate = today.toString(),
        cycleElapsedDays = elapsedDays,
        cycleTotalDays = totalDays,
        cycleRemainingDays = remainingDays,
        dailyFreeBudgetCents = dailyFreeBudgetCents,
        variableSpendBaselineCents = variableSpendBaselineCents,
        variableBudgetTargetCents = variableBudgetTargetCents,
        totalSavedCents = totalSavedCents,
        totalGoalAllocationPercentBps = totalGoalAllocationPercentBps,
        totalGoalAllocationCents = totalGoalAllocationCents,
        reserves = reserveContexts,
        goals = goalContexts,
        openCardBills = cardBillContexts,
        plannedIncomes = plannedIncomeContexts,
        plannedExpenses = plannedExpenseContexts,
        pendingBills = pendingBillContexts,
        bankAccounts = bankAccountContexts,
        receivedIncomes = receivedIncomeContexts,
        cycleCashFlow = cashFlowContext,
    )
}
