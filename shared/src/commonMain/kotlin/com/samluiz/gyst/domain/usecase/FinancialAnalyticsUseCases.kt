package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.DuplicateChargeAlert
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.InstallmentPrepaymentComparison
import com.samluiz.gyst.domain.model.MonthComparison
import com.samluiz.gyst.domain.model.NetWorthSnapshot
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.SubscriptionPriceHikeAlert
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.BrazilianMerchantBrain
import com.samluiz.gyst.domain.openfinance.MerchantCleaner
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Instant

data class CategoryDrift(
    val categoryId: String,
    val currentCents: Long,
    val trailingAverageCents: Long,
    /** Positive = above trailing average (e.g. +28), negative = below average (e.g. -15). */
    val driftPercent: Int,
)

data class DailyBurnSample(
    val day: Int,
    val actualCumulativeCents: Long?,
    val idealTargetCents: Long,
    val avgBaselineCents: Long?,
)

data class DetectedOpenFinanceInstallment(
    val key: String,
    val name: String,
    val monthlyAmountCents: Long,
    val currentInstallment: Int,
    val totalInstallments: Int,
    val remainingInstallments: Int,
    val startYearMonth: YearMonth,
    val endYearMonth: YearMonth,
    val categoryId: String,
    val creditCardId: String?,
    val installmentGroupKey: String? = null,
    val sourceExternalId: String? = null,
)

data class DetectedRecurringBill(
    val key: String,
    val name: String,
    val averageAmountCents: Long,
    val typicalDay: Int,
    val occurrencesCount: Int,
    val categoryId: String,
)

data class NextCycleCardBillsPreview(
    val cycleMonth: YearMonth,
    val totalCents: Long,
    val activeCardsCount: Int,
) {
    companion object {
        fun fromBills(
            cycleMonth: YearMonth,
            bills: List<OpenCardBillSummary>,
        ): NextCycleCardBillsPreview? {
            val total = bills.sumOf { it.displayAmountCents }
            if (total <= 0L) return null
            val activeCards = bills.count { it.displayAmountCents > 0L }
            return NextCycleCardBillsPreview(
                cycleMonth = cycleMonth,
                totalCents = total,
                activeCardsCount = activeCards,
            )
        }
    }
}

data class OpenCardBillSummary(
    val cardId: String,
    val cardName: String,
    val closingDay: Int,
    val dueDay: Int,
    val cycleSpendCents: Long,
    val liveBalanceCents: Long?,
    val daysUntilClosing: Int,
    val daysUntilDue: Int,
    val openBillAmountCents: Long? = null,
    val institutionName: String? = null,
    val ownerLabel: String? = null,
    val cardLastDigits: String? = null,
    val creditLimitCents: Long? = null,
    val availableCreditLimitCents: Long? = null,
    val closingDate: LocalDate? = null,
    val dueDate: LocalDate? = null,
    val paidAmountCents: Long = 0L,
    val isPaid: Boolean = false,
    val isClosed: Boolean = false,
    val projectedScheduleCents: Long = 0L,
    val projectedItemsCount: Int = 0,
    val manualPartialCents: Long = 0L,
    val manualPartialTotalCents: Long? = null,
    val manualPartialPlannedId: String? = null,
    val plannedCardItemsCents: Long = 0L,
    val trackedFutureInstallmentsCents: Long = 0L,
    val canSetManualPartial: Boolean = false,
) {
    /**
     * True when the user supplied a provisional open-bill partial for this card & month while
     * Pluggy has not closed `/bills` yet (auto-reconciled once the official bill arrives).
     */
    val hasManualPartial: Boolean
        get() = openBillAmountCents == null && manualPartialCents > 0L

    /**
     * True when this card bill includes projected DUE installment, subscription, or card-linked
     * planned schedules because Pluggy has not issued a statement for that month yet.
     */
    val isProjected: Boolean
        get() = openBillAmountCents == null && !hasManualPartial && (projectedScheduleCents + plannedCardItemsCents) > 0L

    /**
     * Amount already accounted on this card from bank transactions + tracked installment/subscription
     * schedules before adding a user-entered open-bill partial.
     */
    val accountedBeforePartialCents: Long
        get() = cycleSpendCents + projectedScheduleCents

    /**
     * Selected month's credit card bill total strictly from Pluggy's `/bills` or the cycle's
     * billed/open transactions (plus projected DUE card schedules, card-linked planned expenses,
     * and user-supplied open-bill partials where no closed bill exists yet, or recorded bill
     * payment for zeroed historical closed bills).
     * NEVER falls back to [liveBalanceCents] (total used credit limit across future installments):
     * if Pluggy sends no bill, no transactions, and no scheduled card commitments, this stays `0L`.
     */
    val displayAmountCents: Long
        get() =
            openBillAmountCents?.takeIf { it > 0L }
                ?: (cycleSpendCents + projectedScheduleCents + plannedCardItemsCents + manualPartialCents).takeIf { it > 0L }
                ?: paidAmountCents.takeIf { isPaid && it > 0L }
                ?: 0L

    val limitUsedRatio: Float?
        get() {
            val limit = creditLimitCents?.takeIf { it > 0L } ?: return null
            val used = liveBalanceCents?.coerceAtLeast(0L) ?: 0L
            return (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
        }

    val limitUsedPercent: Int?
        get() {
            val limit = creditLimitCents?.takeIf { it > 0L } ?: return null
            val used = liveBalanceCents?.coerceAtLeast(0L) ?: 0L
            return ((used * 100L) / limit).toInt().coerceIn(0, 100)
        }

    val effectiveAvailableLimitCents: Long?
        get() {
            availableCreditLimitCents?.let { return it.coerceAtLeast(0L) }
            val limit = creditLimitCents?.takeIf { it > 0L } ?: return null
            val used = liveBalanceCents?.coerceAtLeast(0L) ?: 0L
            return (limit - used).coerceAtLeast(0L)
        }

    /**
     * True when Open Finance reports meaningful used credit limit ([liveBalanceCents]) that is
     * neither covered by a closed `/bills` statement, open-cycle transactions, tracked future
     * installments, nor a user-entered open-bill partial — e.g. banks like Caixa that omit
     * open-bill transactions prior to statement closing.
     */
    val hasUnexplainedOpenBalance: Boolean
        get() {
            if (!canSetManualPartial || hasManualPartial || cycleSpendCents > 0L) return false
            val live = liveBalanceCents ?: return false
            if (live < UNEXPLAINED_BALANCE_MIN_CENTS) return false
            val accounted = maxOf(trackedFutureInstallmentsCents, projectedScheduleCents) + plannedCardItemsCents
            return live > accounted + UNEXPLAINED_BALANCE_MIN_CENTS
        }

    val displayName: String
        get() =
            when {
                !ownerLabel.isNullOrBlank() && !cardName.contains(ownerLabel, ignoreCase = true) ->
                    "$cardName • $ownerLabel"
                !cardLastDigits.isNullOrBlank() && !cardName.contains(cardLastDigits) ->
                    "$cardName •••• $cardLastDigits"
                else -> cardName
            }

    companion object {
        private const val UNEXPLAINED_BALANCE_MIN_CENTS = 5_000L
    }
}

data class BankAccountBalanceSummary(
    val accountId: String,
    val itemId: String,
    val institutionName: String,
    val displayLabel: String,
    val brandId: String?,
    val lastDigits: String?,
    val ownerLabel: String?,
    val balanceCents: Long,
    val positiveShareBps: Int,
    val status: String,
    val lastUpdatedAtIso: String? = null,
) {
    val displayName: String
        get() =
            when {
                !ownerLabel.isNullOrBlank() && !displayLabel.contains(ownerLabel, ignoreCase = true) ->
                    "$displayLabel • $ownerLabel"
                !lastDigits.isNullOrBlank() && !displayLabel.contains(lastDigits) ->
                    "$displayLabel •••• $lastDigits"
                else -> displayLabel
            }
}

data class GoalProgressSummary(
    val goal: SavingsGoal,
    val linkedReservesCents: Long,
    val currentSavedCents: Long,
    val remainingCents: Long,
    val progressRatio: Float,
    val monthlyContributionCents: Long,
    val estimatedMonthsToReach: Int?,
    val estimatedCompletionMonth: YearMonth?,
    val requiredMonthlyCentsForTargetDate: Long?,
    /** Positive means user needs to save this much MORE per month to meet [goal.targetMonth]. */
    val monthlyGapCents: Long?,
    val onTrackForTargetDate: Boolean?,
)

/**
 * Pure domain analytics functions (strictly [Long] cents) powering Gyst charts,
 * pace-adjusted drift & cycle comparisons, open credit card bills, installment & recurring-bill
 * detection, variable spend baselines, and financial goal progress.
 */
data class HouseholdOwnerSummary(
    val ownerLabel: String,
    val bankBalanceCents: Long,
    val openCardBillsCents: Long,
    val reservesCents: Long,
    val accountCount: Int,
    val cardCount: Int,
    val reserveCount: Int,
) {
    val totalAssetsCents: Long
        get() = bankBalanceCents + reservesCents
}

data class HouseholdOwnerBreakdown(
    val owners: List<HouseholdOwnerSummary>,
    val totalBankBalanceCents: Long,
    val totalOpenCardBillsCents: Long,
    val totalReservesCents: Long,
)

data class HouseholdFilteredView(
    val selectedOwner: String?,
    val bankAccounts: List<BankAccountBalanceSummary>,
    val openCardBills: List<OpenCardBillSummary>,
    val reserves: List<SavingsReserve>,
)

data class CycleSpendBreakdown(
    val contractedCents: Long,
    val discretionaryCents: Long,
)

data class CategoryInstallmentSplit(
    val newSpendCents: Long,
    val installmentCents: Long,
)

enum class PlannedIncomeReceiptSource {
    PENDING,
    MANUAL,
    BANK_DEPOSIT,
}

data class ReconciledPlannedIncome(
    val plannedIncome: PlannedIncome,
    val expectedAmountCents: Long,
    val expectedDateInCycle: LocalDate,
    val source: PlannedIncomeReceiptSource,
    val matchedIncomeId: String? = null,
    val matchedAmountCents: Long? = null,
) {
    val isReceived: Boolean
        get() = source != PlannedIncomeReceiptSource.PENDING
}

data class CycleIncomeReconciliation(
    val items: List<ReconciledPlannedIncome>,
    val loggedTotalCents: Long,
    val loggedRecurringCents: Long,
    val pendingPlannedCents: Long,
    val pendingRecurringPlannedCents: Long,
    val receivedPlannedCents: Long,
    val totalPlannedCents: Long,
    val effectiveActiveIncomeCents: Long,
    val effectiveActiveNonRefundIncomeCents: Long,
)

/**
 * Pure domain snapshot separating what has already happened in the cycle from what is still
 * expected to arrive or be paid before the cycle closes — bridging cycle accounting and real
 * checking-account cash flow without double-counting paid card bills.
 */
data class CycleCashFlowSnapshot(
    val realizedCycleNetCents: Long,
    val pendingIncomeCents: Long,
    val pendingCommitmentsCents: Long,
    val unpaidCardBillsCents: Long,
    val remainingCashOutflowsCents: Long,
    val currentBankBalanceCents: Long?,
    val projectedRealCashCents: Long?,
    val cardBillsTotalCents: Long,
    val creditExpensesCents: Long = 0L,
    val directExpensesCents: Long,
)

object FinancialAnalytics {
    private val INSTALLMENT_REGEX =
        Regex("(?:\\((\\d{1,2})/(\\d{1,2})\\)|(?:parc(?:ela)?\\.?\\s*)?\\b(\\d{1,2})/(\\d{1,2})\\b)", RegexOption.IGNORE_CASE)
    private val INSTALLMENT_DE_REGEX =
        Regex("(?:parc(?:ela)?\\.?\\s*)?\\b(\\d{1,2})\\s+de\\s+(\\d{1,2})\\b", RegexOption.IGNORE_CASE)

    /**
     * Computes category drift vs trailing months. When [elapsedCycleDays] is provided for an active
     * cycle, compares **cycle-to-date (days 1..elapsedCycleDays)** against the exact same day window
     * of trailing cycles (and returns empty on days 1–2 so Day 1 never flashes misleading `-99%`).
     */
    fun computeCategoryDrift(
        currentMonthExpenses: List<Expense>,
        trailingMonthsExpenses: List<List<Expense>>,
        currentCycleStart: LocalDate? = null,
        trailingCycleStarts: List<LocalDate> = emptyList(),
        elapsedCycleDays: Int? = null,
    ): Map<String, CategoryDrift> {
        if (elapsedCycleDays != null && elapsedCycleDays < MIN_PACE_DRIFT_DAYS) return emptyMap()
        val nonEmptyWithStarts =
            trailingMonthsExpenses.mapIndexedNotNull { idx, list ->
                if (list.isEmpty()) null else list to trailingCycleStarts.getOrNull(idx)
            }
        if (nonEmptyWithStarts.isEmpty()) return emptyMap()

        val filteredCurrent =
            if (elapsedCycleDays != null && currentCycleStart != null) {
                currentMonthExpenses.filter { exp ->
                    val offset = (exp.occurredAt.toEpochDays() - currentCycleStart.toEpochDays()).toInt() + 1
                    offset in 1..elapsedCycleDays
                }
            } else {
                currentMonthExpenses
            }
        val currentByCat = filteredCurrent.groupBy { it.categoryId }.mapValues { (_, list) -> list.sumOf { it.amountCents } }

        val result = mutableMapOf<String, CategoryDrift>()
        currentByCat.forEach { (catId, currentCents) ->
            if (currentCents <= 0L) return@forEach
            val monthTotals =
                nonEmptyWithStarts
                    .map { (monthList, cycleStart) ->
                        monthList
                            .filter { exp ->
                                exp.categoryId == catId &&
                                    (
                                        elapsedCycleDays == null ||
                                            cycleStart == null ||
                                            ((exp.occurredAt.toEpochDays() - cycleStart.toEpochDays()).toInt() + 1) <= elapsedCycleDays
                                    )
                            }
                            .sumOf { it.amountCents }
                    }
                    .filter { it > 0L }
            if (monthTotals.isEmpty()) return@forEach
            val avgCents = monthTotals.sum() / monthTotals.size.toLong()
            if (avgCents <= 0L) return@forEach
            val driftPct = (((currentCents - avgCents) * 100L) / avgCents).toInt()
            result[catId] =
                CategoryDrift(
                    categoryId = catId,
                    currentCents = currentCents,
                    trailingAverageCents = avgCents,
                    driftPercent = driftPct,
                )
        }
        return result
    }

    fun computePaceAdjustedComparison(
        previousMonth: YearMonth,
        currentCycleExpenses: List<Expense>,
        previousCycleExpenses: List<Expense>,
        currentCycleStart: LocalDate,
        previousCycleStart: LocalDate,
        elapsedCycleDays: Int,
        isActiveCycle: Boolean,
        currentCommitmentsCents: Long,
        previousCommitmentsCents: Long,
        currentCycleIncomes: List<IncomeEntry> = emptyList(),
        previousCycleIncomes: List<IncomeEntry> = emptyList(),
        currentIncomeFallbackCents: Long = 0L,
        previousIncomeFallbackCents: Long = 0L,
        includeRefundsAsIncome: Boolean = true,
        currentCardBillsCents: Long = 0L,
        previousCardBillsCents: Long = 0L,
        currentSavedCents: Long = 0L,
        previousSavedCents: Long? = null,
    ): MonthComparison {
        val currentTotal =
            if (isActiveCycle) {
                currentCycleExpenses
                    .filter { ((it.occurredAt.toEpochDays() - currentCycleStart.toEpochDays()).toInt() + 1) <= elapsedCycleDays }
                    .sumOf { it.amountCents }
            } else {
                currentCycleExpenses.sumOf { it.amountCents }
            }
        val previousTotal =
            if (isActiveCycle) {
                previousCycleExpenses
                    .filter { ((it.occurredAt.toEpochDays() - previousCycleStart.toEpochDays()).toInt() + 1) <= elapsedCycleDays }
                    .sumOf { it.amountCents }
            } else {
                previousCycleExpenses.sumOf { it.amountCents }
            }
        val filteredCurrentIncomes =
            currentCycleIncomes.filter { includeRefundsAsIncome || it.kind != IncomeKind.REFUND }
        val filteredPreviousIncomes =
            previousCycleIncomes.filter { includeRefundsAsIncome || it.kind != IncomeKind.REFUND }
        val currentIncomeAtPace =
            if (filteredCurrentIncomes.isNotEmpty()) {
                if (isActiveCycle) {
                    filteredCurrentIncomes
                        .filter { ((it.receivedAt.toEpochDays() - currentCycleStart.toEpochDays()).toInt() + 1) <= elapsedCycleDays }
                        .sumOf { it.amountCents }
                } else {
                    filteredCurrentIncomes.sumOf { it.amountCents }
                }
            } else {
                currentIncomeFallbackCents
            }
        val previousIncomeAtPace =
            if (filteredPreviousIncomes.isNotEmpty()) {
                if (isActiveCycle) {
                    filteredPreviousIncomes
                        .filter { ((it.receivedAt.toEpochDays() - previousCycleStart.toEpochDays()).toInt() + 1) <= elapsedCycleDays }
                        .sumOf { it.amountCents }
                } else {
                    filteredPreviousIncomes.sumOf { it.amountCents }
                }
            } else {
                previousIncomeFallbackCents
            }
        val currentBalanceAtPace = currentIncomeAtPace - currentTotal
        val previousBalanceAtPace = previousIncomeAtPace - previousTotal
        val hasCardBills = currentCardBillsCents > 0L || previousCardBillsCents > 0L
        return MonthComparison(
            previousMonth = previousMonth,
            spentDeltaCents = currentTotal - previousTotal,
            commitmentsDeltaCents = currentCommitmentsCents - previousCommitmentsCents,
            currentBalanceAtPaceCents = currentBalanceAtPace,
            previousBalanceAtPaceCents = previousBalanceAtPace,
            balanceAtPaceDeltaCents = currentBalanceAtPace - previousBalanceAtPace,
            currentCardBillsCents = currentCardBillsCents,
            previousCardBillsCents = previousCardBillsCents,
            cardBillsDeltaCents = if (hasCardBills) currentCardBillsCents - previousCardBillsCents else null,
            currentSavedCents = currentSavedCents,
            previousSavedCents = previousSavedCents,
            savedDeltaCents = previousSavedCents?.let { currentSavedCents - it },
            currentSpentToDateCents = currentTotal,
            previousSpentToDateCents = previousTotal,
        )
    }

    /**
     * Resolves a planned income's [expectedDay] into the exact date falling inside the active
     * financial cycle bounds for [yearMonth] (e.g., day 30 in a `penultimate_business_day` Dec 2026
     * cycle `27 nov – 29 dez` resolves to `2026-11-30`, not `2026-12-30`).
     */
    fun resolveExpectedDateInCycle(
        yearMonth: YearMonth,
        cycleConfig: FinancialCycleConfig,
        expectedDay: Int,
    ): LocalDate {
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(yearMonth, cycleConfig)
        return resolveDueDateInCycle(yearMonth, cycleStart, cycleEnd, expectedDay.coerceIn(1, 31))
    }

    /**
     * Reconciles each active [PlannedIncome] applicable to [yearMonth] against real [cycleIncomes]
     * (and manual `receivedYearMonths` marks) so already-received salaries are never double-counted
     * and pending inflows (such as a 13th salary arriving later in the cycle) are preserved intact.
     */
    fun reconcilePlannedIncomes(
        yearMonth: YearMonth,
        cycleStart: LocalDate,
        cycleEnd: LocalDate,
        today: LocalDate,
        plannedIncomes: List<PlannedIncome>,
        cycleIncomes: List<IncomeEntry>,
        includeRefundsAsIncome: Boolean = true,
    ): CycleIncomeReconciliation {
        val applicable = plannedIncomes.filter { it.appliesToMonth(yearMonth) }
        val loggedTotal = cycleIncomes.sumOf { it.amountCents }
        val loggedRecurring = cycleIncomes.filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }
        val activeLogged = if (includeRefundsAsIncome) loggedTotal else loggedRecurring
        val totalPlanned = applicable.sumOf { it.amountForMonth(yearMonth) }

        if (applicable.isEmpty()) {
            return CycleIncomeReconciliation(
                items = emptyList(),
                loggedTotalCents = loggedTotal,
                loggedRecurringCents = loggedRecurring,
                pendingPlannedCents = 0L,
                pendingRecurringPlannedCents = 0L,
                receivedPlannedCents = 0L,
                totalPlannedCents = 0L,
                effectiveActiveIncomeCents = activeLogged,
                effectiveActiveNonRefundIncomeCents = loggedRecurring,
            )
        }

        val nonRefundEntries = cycleIncomes.filter { it.kind != IncomeKind.REFUND && it.amountCents > 0L }
        val consumedIds = mutableSetOf<String>()
        val resultsById = mutableMapOf<String, ReconciledPlannedIncome>()

        // Pass 1: honor explicit manual receipt marks and consume any matching real deposit so
        // it cannot accidentally satisfy another still-pending planned income.
        applicable
            .filter { it.isReceivedForMonth(yearMonth) }
            .sortedByDescending { it.amountForMonth(yearMonth) }
            .forEach { item ->
                val expected = item.amountForMonth(yearMonth)
                val expectedDate = resolveDueDateInCycle(yearMonth, cycleStart, cycleEnd, item.expectedDay)
                val bestDeposit =
                    findBestMatchingDeposit(
                        item = item,
                        expectedAmountCents = expected,
                        expectedDateInCycle = expectedDate,
                        candidates = nonRefundEntries.filter { it.id !in consumedIds },
                        allowLooseManualMatch = true,
                    )
                if (bestDeposit != null) {
                    consumedIds += bestDeposit.id
                }
                resultsById[item.id] =
                    ReconciledPlannedIncome(
                        plannedIncome = item,
                        expectedAmountCents = expected,
                        expectedDateInCycle = expectedDate,
                        source = PlannedIncomeReceiptSource.MANUAL,
                        matchedIncomeId = bestDeposit?.id,
                        matchedAmountCents = bestDeposit?.amountCents,
                    )
            }

        // Pass 2: auto-match remaining planned incomes against unmatched non-refund deposits.
        applicable
            .filterNot { it.id in resultsById }
            .sortedByDescending { it.amountForMonth(yearMonth) }
            .forEach { item ->
                val expected = item.amountForMonth(yearMonth)
                val expectedDate = resolveDueDateInCycle(yearMonth, cycleStart, cycleEnd, item.expectedDay)
                val available = nonRefundEntries.filter { it.id !in consumedIds }
                val singleMatch =
                    findBestMatchingDeposit(
                        item = item,
                        expectedAmountCents = expected,
                        expectedDateInCycle = expectedDate,
                        candidates = available,
                        allowLooseManualMatch = false,
                    )
                if (singleMatch != null) {
                    consumedIds += singleMatch.id
                    resultsById[item.id] =
                        ReconciledPlannedIncome(
                            plannedIncome = item,
                            expectedAmountCents = expected,
                            expectedDateInCycle = expectedDate,
                            source = PlannedIncomeReceiptSource.BANK_DEPOSIT,
                            matchedIncomeId = singleMatch.id,
                            matchedAmountCents = singleMatch.amountCents,
                        )
                } else {
                    // Split-payroll fallback (e.g. adiantamento + saldo both within this cycle):
                    // only applies to recurring planned incomes whose expected date already passed.
                    val splitWindowEnd = expectedDate.plus(DatePeriod(days = 5))
                    val splitDeposits =
                        if (item.recurringMonthly && expectedDate <= today) {
                            available.filter { it.receivedAt <= splitWindowEnd }
                        } else {
                            emptyList()
                        }
                    val splitSum = splitDeposits.sumOf { it.amountCents }
                    val splitMatches =
                        splitDeposits.size >= 2 &&
                            splitSum >= (expected * 85L) / 100L &&
                            splitSum <= (expected * 135L) / 100L
                    if (splitMatches) {
                        splitDeposits.forEach { consumedIds += it.id }
                        resultsById[item.id] =
                            ReconciledPlannedIncome(
                                plannedIncome = item,
                                expectedAmountCents = expected,
                                expectedDateInCycle = expectedDate,
                                source = PlannedIncomeReceiptSource.BANK_DEPOSIT,
                                matchedIncomeId = splitDeposits.maxByOrNull { it.amountCents }?.id,
                                matchedAmountCents = splitSum,
                            )
                    } else {
                        resultsById[item.id] =
                            ReconciledPlannedIncome(
                                plannedIncome = item,
                                expectedAmountCents = expected,
                                expectedDateInCycle = expectedDate,
                                source = PlannedIncomeReceiptSource.PENDING,
                            )
                    }
                }
            }

        val orderedItems = applicable.mapNotNull { resultsById[it.id] }
        val pendingPlanned = orderedItems.filter { !it.isReceived }.sumOf { it.expectedAmountCents }
        val pendingRecurring =
            orderedItems.filter { !it.isReceived && it.plannedIncome.recurringMonthly }.sumOf { it.expectedAmountCents }
        val receivedPlanned = orderedItems.filter { it.isReceived }.sumOf { it.expectedAmountCents }
        val manualUnmatchedFloor =
            orderedItems
                .filter { it.source == PlannedIncomeReceiptSource.MANUAL && it.matchedIncomeId == null }
                .sumOf { it.expectedAmountCents }
        val matchedLoggedCents =
            nonRefundEntries
                .filter { it.id in consumedIds }
                .sumOf { it.amountCents }
        val unmatchedLogged = (activeLogged - matchedLoggedCents).coerceAtLeast(0L)
        val unmatchedLoggedRecurring = (loggedRecurring - matchedLoggedCents).coerceAtLeast(0L)
        val effectiveBase = matchedLoggedCents + maxOf(unmatchedLogged, manualUnmatchedFloor)
        val effectiveNonRefundBase = matchedLoggedCents + maxOf(unmatchedLoggedRecurring, manualUnmatchedFloor)

        return CycleIncomeReconciliation(
            items = orderedItems,
            loggedTotalCents = loggedTotal,
            loggedRecurringCents = loggedRecurring,
            pendingPlannedCents = pendingPlanned,
            pendingRecurringPlannedCents = pendingRecurring,
            receivedPlannedCents = receivedPlanned,
            totalPlannedCents = totalPlanned,
            effectiveActiveIncomeCents = effectiveBase + pendingPlanned,
            effectiveActiveNonRefundIncomeCents = effectiveNonRefundBase + pendingPlanned,
        )
    }

    /**
     * Computes a transparent cash-flow snapshot for a cycle: realized cycle net, still-pending
     * incomes/outflows, unpaid credit card bills (which remain in checking until paid), and real
     * projected cash (`bankBalance + pendingIncome - unpaidCardBills - pendingCommitments`).
     */
    fun computeCycleCashFlowSnapshot(
        receivedIncomeCents: Long,
        recordedExpensesCents: Long,
        pendingIncomeCents: Long,
        pendingCommitmentsCents: Long,
        openCardBills: List<OpenCardBillSummary>,
        cycleExpenses: List<Expense>,
        bankAccountBalances: List<BankAccountBalanceSummary>,
    ): CycleCashFlowSnapshot {
        val safePendingIncome = pendingIncomeCents.coerceAtLeast(0L)
        val safePendingCommitments = pendingCommitmentsCents.coerceAtLeast(0L)
        val unpaidCardBillsCents =
            openCardBills
                .filter { !it.isPaid }
                .sumOf { bill ->
                    val rawBill = bill.openBillAmountCents ?: bill.cycleSpendCents
                    (rawBill - bill.paidAmountCents).coerceAtLeast(0L)
                }
        val remainingCashOutflows = unpaidCardBillsCents + safePendingCommitments
        val bankTotal = bankAccountBalances.takeIf { it.isNotEmpty() }?.sumOf { it.balanceCents }
        val projectedRealCash = bankTotal?.let { it + safePendingIncome - remainingCashOutflows }
        val cardBillsTotal = openCardBills.sumOf { it.displayAmountCents }
        val creditExpensesInCycle =
            cycleExpenses
                .filter { it.paymentMethod == PaymentMethod.CREDIT }
                .sumOf { it.amountCents }
        val directExpenses = (recordedExpensesCents - creditExpensesInCycle).coerceAtLeast(0L)

        return CycleCashFlowSnapshot(
            realizedCycleNetCents = receivedIncomeCents - recordedExpensesCents,
            pendingIncomeCents = safePendingIncome,
            pendingCommitmentsCents = safePendingCommitments,
            unpaidCardBillsCents = unpaidCardBillsCents,
            remainingCashOutflowsCents = remainingCashOutflows,
            currentBankBalanceCents = bankTotal,
            projectedRealCashCents = projectedRealCash,
            cardBillsTotalCents = cardBillsTotal,
            creditExpensesCents = creditExpensesInCycle,
            directExpensesCents = directExpenses,
        )
    }

    private fun findBestMatchingDeposit(
        item: PlannedIncome,
        expectedAmountCents: Long,
        expectedDateInCycle: LocalDate,
        candidates: List<IncomeEntry>,
        allowLooseManualMatch: Boolean,
    ): IncomeEntry? {
        if (candidates.isEmpty() || expectedAmountCents <= 0L) return null
        val itemNorm = normalizeTransactionText(item.name)
        val itemTokens = itemNorm.split(' ').filter { it.length >= 3 && it !in GENERIC_INCOME_TOKENS }.toSet()
        val itemIsSalary = SALARY_KEYWORDS.any { itemNorm.contains(it) }
        val itemIs13th = THIRTEENTH_KEYWORDS.any { itemNorm.contains(it) }

        return candidates
            .mapNotNull { entry ->
                val entryNorm = normalizeTransactionText(entry.description)
                val entryTokens = entryNorm.split(' ').filter { it.length >= 3 && it !in GENERIC_INCOME_TOKENS }.toSet()
                val directNameHit =
                    (itemNorm.length >= 4 && entryNorm.length >= 4 && (entryNorm.contains(itemNorm) || itemNorm.contains(entryNorm))) ||
                        (itemTokens.isNotEmpty() && itemTokens.any { it in entryTokens })
                val salaryHit = itemIsSalary && SALARY_KEYWORDS.any { entryNorm.contains(it) }
                val thirteenthHit = itemIs13th && THIRTEENTH_KEYWORDS.any { entryNorm.contains(it) }
                val nameAffinity = directNameHit || salaryHit || thirteenthHit
                val diff = abs(entry.amountCents - expectedAmountCents)
                val dayDelta = abs((entry.receivedAt.toEpochDays() - expectedDateInCycle.toEpochDays()).toInt())

                val strongTol = maxOf(50_000L, (expectedAmountCents * 20L) / 100L)
                val nameTol = maxOf(50_000L, (expectedAmountCents * 35L) / 100L)
                val looseTol = maxOf(50_000L, (expectedAmountCents * 30L) / 100L)

                val eligible =
                    when {
                        nameAffinity && diff <= nameTol -> true
                        diff <= strongTol && (item.recurringMonthly || dayDelta <= 10) -> true
                        allowLooseManualMatch && diff <= looseTol -> true
                        else -> false
                    }
                if (!eligible) return@mapNotNull null

                val score =
                    (if (nameAffinity) 1_000_000L else 0L) -
                        (diff / 100L) -
                        (dayDelta.toLong() * 25L)
                entry to score
            }
            .maxByOrNull { it.second }
            ?.first
    }

    fun computeDailyBurnSeries(
        yearMonth: YearMonth,
        today: LocalDate,
        monthlyTargetCents: Long,
        currentMonthExpenses: List<Expense>,
        trailingMonthsExpenses: List<List<Expense>>,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): List<DailyBurnSample> {
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(yearMonth, cycleConfig)
        val totalDays = (cycleEnd.toEpochDays() - cycleStart.toEpochDays()).toInt().coerceAtLeast(1) + 1
        val currentCycle = FinancialCycle.cycleMonthForDate(today, cycleConfig)
        val actualCutoffDay =
            when {
                yearMonth < currentCycle -> totalDays
                yearMonth == currentCycle ->
                    ((today.toEpochDays() - cycleStart.toEpochDays()).toInt() + 1).coerceIn(1, totalDays)
                else -> 0
            }

        val dailyActual = LongArray(totalDays + 1)
        currentMonthExpenses.forEach { exp ->
            val d = ((exp.occurredAt.toEpochDays() - cycleStart.toEpochDays()).toInt() + 1).coerceIn(1, totalDays)
            dailyActual[d] += exp.amountCents
        }

        val nonEmptyTrailing =
            trailingMonthsExpenses.mapIndexedNotNull { idx, list ->
                if (list.isEmpty()) null else list to FinancialCycle.bounds(yearMonth.plusMonths(-(idx + 1)), cycleConfig).first
            }
        val avgCumulative =
            if (nonEmptyTrailing.isNotEmpty()) {
                val sumByDay = LongArray(totalDays + 1)
                nonEmptyTrailing.forEach { (monthExpenses, prevStart) ->
                    val monthDaily = LongArray(totalDays + 1)
                    monthExpenses.forEach { exp ->
                        val d = ((exp.occurredAt.toEpochDays() - prevStart.toEpochDays()).toInt() + 1).coerceIn(1, totalDays)
                        monthDaily[d] += exp.amountCents
                    }
                    var running = 0L
                    for (d in 1..totalDays) {
                        running += monthDaily[d]
                        sumByDay[d] += running
                    }
                }
                LongArray(totalDays + 1) { d -> sumByDay[d] / nonEmptyTrailing.size.toLong() }
            } else {
                null
            }

        val target = monthlyTargetCents.coerceAtLeast(0L)
        var runningActual = 0L
        return (1..totalDays).map { day ->
            runningActual += dailyActual[day]
            DailyBurnSample(
                day = day,
                actualCumulativeCents = if (day <= actualCutoffDay) runningActual else null,
                idealTargetCents = (target * day.toLong()) / totalDays.toLong(),
                avgBaselineCents = avgCumulative?.get(day),
            )
        }
    }

    /**
     * Computes trailing median non-commitment variable spend (in `Long` cents) across the given
     * trailing cycles so the 12-month realistic forecast reflects discretionary spending habits
     * without double-counting fixed bills, subscriptions, or installments (even when imported via
     * Open Finance without a `scheduleItemId` link).
     */
    fun computeVariableSpendBaselineCents(
        trailingCyclesExpenses: List<List<Expense>>,
        subscriptions: List<Subscription> = emptyList(),
        installments: List<InstallmentPlan> = emptyList(),
        categories: List<Category> = emptyList(),
        entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    ): Long {
        val fixedCategoryIds =
            categories
                .filter { it.type == CategoryType.FIXED }
                .mapTo(mutableSetOf()) { it.id }
        val activeSubMatchers =
            subscriptions
                .filter { it.active }
                .flatMap { sub ->
                    buildList {
                        add(CommitmentMatcher.from(sub.name, sub.amountCents))
                        sub.matchKeyword?.takeIf(String::isNotBlank)?.let { kw ->
                            add(CommitmentMatcher.from(kw, sub.amountCents))
                        }
                    }
                }
        val installmentMatchers =
            installments.map { CommitmentMatcher.from(it.name, it.monthlyAmountCents) }

        val totals =
            trailingCyclesExpenses
                .map { cycleList ->
                    val discretionary =
                        cycleList.filterNot { exp ->
                            isFixedOrInstallmentExpense(
                                expense = exp,
                                fixedCategoryIds = fixedCategoryIds,
                                activeSubMatchers = activeSubMatchers,
                                installmentMatchers = installmentMatchers,
                                metadata = entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"],
                            )
                        }
                    sumDiscretionaryExcludingOutliers(discretionary)
                }
                .filter { it > 0L }
                .sorted()
        if (totals.isEmpty()) return 0L
        val mid = totals.size / 2
        return if (totals.size % 2 == 1) {
            totals[mid]
        } else {
            (totals[mid - 1] + totals[mid]) / 2L
        }
    }

    /**
     * Computes trailing median monthly logged income (in `Long` cents) across completed cycles as
     * a realistic income fallback when no explicit [BudgetMonth] is configured yet.
     *
     * When [referenceCycleIncomeCents] is positive, trailing cycles below 25% of that full-cycle
     * scale (e.g., an incomplete partial-month window after a fresh 30-day Open Finance sync) are
     * discarded unless at least two completed trailing cycles exist to confirm the lower baseline.
     */
    fun computeTrailingMedianIncomeCents(
        trailingCyclesIncomes: List<Long>,
        referenceCycleIncomeCents: Long = 0L,
    ): Long {
        val positive = trailingCyclesIncomes.filter { it > 0L }.sorted()
        if (positive.isEmpty()) return 0L
        val filtered =
            if (referenceCycleIncomeCents > 0L) {
                val minFullCycleCents = referenceCycleIncomeCents / 4L
                val fullCycles = positive.filter { it >= minFullCycleCents }
                when {
                    fullCycles.isNotEmpty() -> fullCycles
                    positive.size >= 2 -> positive
                    else -> emptyList()
                }
            } else {
                positive
            }
        if (filtered.isEmpty()) return 0L
        val mid = filtered.size / 2
        return if (filtered.size % 2 == 1) filtered[mid] else (filtered[mid - 1] + filtered[mid]) / 2L
    }

    /**
     * Resolves the recurring monthly income fallback (in `Long` cents) for any future cycle
     * (`yearMonth > activeCycleMonth`) that has no explicit [BudgetMonth], staying mathematically
     * aligned with [ComputeCashFlowForecastUseCase]'s carry-forward income baseline.
     */
    fun computeFutureMonthIncomeFallbackCents(
        trailingCyclesIncomes: List<Long>,
        activeCycleRecurringIncomeCents: Long,
        activeCyclePlannedIncomeCents: Long = 0L,
    ): Long {
        val safeCurrentRecurring = activeCycleRecurringIncomeCents.coerceAtLeast(0L)
        val safeCurrentPlanned = activeCyclePlannedIncomeCents.coerceAtLeast(0L)
        val trailingMedian =
            computeTrailingMedianIncomeCents(
                trailingCyclesIncomes = trailingCyclesIncomes,
                referenceCycleIncomeCents = maxOf(safeCurrentRecurring, safeCurrentPlanned),
            )
        return maxOf(safeCurrentRecurring, safeCurrentPlanned, trailingMedian)
    }

    /**
     * Returns true when [expense] satisfies [subscription]'s recurring charge for a billing cycle.
     * Essential utility/telecom bills allow ±45% amount variance; fixed subscriptions allow ±R$ 2,00.
     */
    fun expenseMatchesSubscription(
        expense: Expense,
        subscription: Subscription,
        scheduledAmountCents: Long = subscription.amountCents,
    ): Boolean {
        val expDesc = expense.displayDescription().orEmpty()
        val matchTarget = subscription.matchKeyword?.takeIf(String::isNotBlank) ?: subscription.name
        val canonicalTarget = MerchantCleaner.canonicalMerchantKey(matchTarget)
        val canonicalName = MerchantCleaner.canonicalMerchantKey(subscription.name)
        val nameOk =
            matchesCanonicalOrNormalized(expDesc, matchTarget, canonicalTarget) ||
                matchesCanonicalOrNormalized(expDesc, subscription.name, canonicalName)
        if (!nameOk) return false
        val isEssential =
            BrazilianMerchantBrain.isEssentialRecurringBill(subscription.name) ||
                BrazilianMerchantBrain.isEssentialRecurringBill(matchTarget)
        return if (isEssential) {
            abs(expense.amountCents - scheduledAmountCents) * 100L <= scheduledAmountCents.coerceAtLeast(1L) * 45L
        } else {
            abs(expense.amountCents - scheduledAmountCents) <= 200L
        }
    }

    /**
     * Returns true when a credit-card [expense] satisfies an [InstallmentPlan]'s monthly installment.
     * Prefers structured Open Finance identity (`installmentGroupKey`, `purchaseDate` + `totalInstallments`,
     * or `ANNUAL_FEE` metadata) before falling back to normalized merchant name matching.
     */
    fun expenseMatchesInstallment(
        expense: Expense,
        plan: InstallmentPlan,
        scheduledAmountCents: Long = plan.monthlyAmountCents,
        expenseMeta: OpenFinanceEntityMetadata? = null,
        planMeta: OpenFinanceEntityMetadata? = null,
    ): Boolean {
        if (expense.paymentMethod != PaymentMethod.CREDIT) return false
        val amountTol = maxOf(200L, (scheduledAmountCents * 2L) / 100L)
        if (abs(expense.amountCents - scheduledAmountCents) > amountTol) return false
        if (expenseMeta != null && planMeta != null) {
            val expGroup = expenseMeta.installmentGroupKey
            val planGroup = planMeta.installmentGroupKey
            if (!expGroup.isNullOrBlank() && expGroup == planGroup) return true
            val sameTotal =
                expenseMeta.totalInstallments == plan.totalInstallments &&
                    planMeta.totalInstallments == plan.totalInstallments
            val sameCard =
                expenseMeta.cardLastDigits.isNullOrBlank() ||
                    planMeta.cardLastDigits.isNullOrBlank() ||
                    expenseMeta.cardLastDigits == planMeta.cardLastDigits
            if (sameTotal && sameCard) {
                if (expenseMeta.purchaseDate != null && expenseMeta.purchaseDate == planMeta.purchaseDate) {
                    return true
                }
                if (expenseMeta.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                    planMeta.feeType.equals("ANNUAL_FEE", ignoreCase = true)
                ) {
                    return true
                }
            }
        }
        val cleanExpenseDesc =
            OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                raw = expense.displayDescription().orEmpty(),
                installmentNumber = expenseMeta?.installmentNumber,
                totalInstallments = expenseMeta?.totalInstallments ?: plan.totalInstallments,
            )
        val cleanPlanName =
            OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                raw = plan.name,
                installmentNumber = planMeta?.installmentNumber,
                totalInstallments = plan.totalInstallments,
            )
        val canonicalKey = MerchantCleaner.canonicalMerchantKey(cleanPlanName)
        return matchesCanonicalOrNormalized(cleanExpenseDesc, cleanPlanName, canonicalKey)
    }

    fun matchesCanonicalOrNormalized(
        expenseDesc: String,
        commitmentName: String,
        canonicalKey: String,
    ): Boolean {
        val expNorm = normalizeTransactionText(expenseDesc)
        val nameNorm = normalizeTransactionText(commitmentName)
        if (expNorm.isBlank() || nameNorm.isBlank()) return false
        if (expNorm == nameNorm || expNorm.contains(nameNorm) || nameNorm.contains(expNorm)) return true
        if (canonicalKey.length >= 3) {
            val expCanonical = MerchantCleaner.canonicalMerchantKey(expenseDesc)
            if (expCanonical.isNotBlank() &&
                (expCanonical == canonicalKey || expCanonical.contains(canonicalKey) || canonicalKey.contains(expCanonical))
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Scans trailing cycles of expenses to surface repeating monthly bills (same merchant, similar
     * amount within ±15% in >= 2 distinct cycles) not yet tracked as a [Subscription] or [InstallmentPlan].
     */
    fun detectRecurringBills(
        trailingCyclesExpenses: List<List<Expense>>,
        existingSubscriptions: List<Subscription>,
        existingInstallments: List<InstallmentPlan>,
        entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    ): List<DetectedRecurringBill> {
        val trackedNames =
            buildSet {
                existingSubscriptions.filter { it.active }.forEach { add(normalizeTransactionText(it.name)) }
                existingInstallments.filter { it.active }.forEach { add(normalizeTransactionText(it.name)) }
            }
        val byMerchantPerCycle = linkedMapOf<String, MutableList<Pair<Int, Expense>>>()
        trailingCyclesExpenses.forEachIndexed { cycleIdx, list ->
            list
                .filter { it.amountCents >= MIN_RECURRING_BILL_CENTS && it.scheduleItemId == null }
                .forEach { exp ->
                    val rawName = exp.displayDescription()?.trim().orEmpty()
                    if (rawName.isBlank() || INSTALLMENT_REGEX.containsMatchIn(rawName)) return@forEach
                    val norm = normalizeTransactionText(rawName)
                    if (norm.length < 3 || norm in GENERIC_NON_RECURRING_DESCRIPTIONS) return@forEach
                    val alreadyTracked = trackedNames.any { it.isNotBlank() && (it == norm || it.contains(norm) || norm.contains(it)) }
                    if (alreadyTracked) return@forEach
                    byMerchantPerCycle.getOrPut(norm) { mutableListOf() }.add(cycleIdx to exp)
                }
        }
        return byMerchantPerCycle.entries
            .mapNotNull { (norm, entries) ->
                val distinctCycles = entries.map { it.first }.distinct()
                if (distinctCycles.size < 2) return@mapNotNull null
                // Take one representative charge per cycle
                val reps =
                    entries
                        .groupBy { it.first }
                        .values
                        .mapNotNull { cycleGroup -> cycleGroup.maxByOrNull { it.second.amountCents }?.second }
                val avg = reps.sumOf { it.amountCents } / reps.size.toLong()
                if (avg <= 0L) return@mapNotNull null
                val latest = reps.maxByOrNull { it.occurredAt } ?: return@mapNotNull null
                val latestMeta = entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${latest.id}"]
                val isUtility =
                    BrazilianMerchantBrain.isEssentialRecurringBill(
                        description = latest.displayDescription().orEmpty(),
                        businessName = latestMeta?.merchantBusinessName,
                        counterpartyName = latestMeta?.counterpartyName,
                        cnae = latestMeta?.merchantCnae,
                        providerCategory = latestMeta?.providerCategory,
                    )
                val tolerancePct = if (isUtility) 45L else 15L
                val consistent = reps.all { abs(it.amountCents - avg) * 100L <= avg * tolerancePct }
                if (!consistent) return@mapNotNull null
                val typicalDay = (reps.sumOf { it.occurredAt.day } / reps.size).coerceIn(1, 28)
                DetectedRecurringBill(
                    key = "$norm|$avg",
                    name = latest.displayDescription() ?: norm,
                    averageAmountCents = avg,
                    typicalDay = typicalDay,
                    occurrencesCount = distinctCycles.size,
                    categoryId = latest.categoryId,
                )
            }
            .sortedByDescending { it.averageAmountCents }
            .take(5)
    }

    /**
     * Scans recent credit card expenses containing installment indicators (either via Pluggy
     * `entityMetadata` or text patterns like `(3/10)`, `PARC 3/10`, `3 de 10`) and returns active
     * [InstallmentPlan] candidates not already tracked in [existingPlans].
     */
    fun detectOpenFinanceInstallments(
        recentExpenses: List<Expense>,
        existingPlans: List<InstallmentPlan>,
        currentMonth: YearMonth,
        entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): List<DetectedOpenFinanceInstallment> {
        val existingActivePlans = existingPlans.filter { it.active }
        val existingTracked =
            existingActivePlans.map { plan ->
                val pMeta = entityMetadata["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
                val strippedPlan =
                    OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                        raw = plan.name,
                        installmentNumber = pMeta?.installmentNumber,
                        totalInstallments = plan.totalInstallments,
                    )
                Triple(plan, pMeta, normalizeTransactionText(strippedPlan))
            }
        val candidates = mutableListOf<DetectedOpenFinanceInstallment>()

        recentExpenses
            .filter { it.paymentMethod == PaymentMethod.CREDIT && it.amountCents > 0L }
            .sortedWith(
                compareByDescending<Expense> { exp ->
                    entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"]?.installmentNumber ?: 0
                }.thenByDescending { it.occurredAt },
            )
            .forEach { exp ->
                val meta = entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"]
                val rawDesc = exp.displayDescription().orEmpty()
                val parsedPair =
                    if (meta?.installmentNumber != null && meta.totalInstallments != null) {
                        meta.installmentNumber to meta.totalInstallments
                    } else {
                        OpenFinanceTransactionMapper.parseInstallmentFraction(meta?.descriptionRaw ?: rawDesc)
                            ?: OpenFinanceTransactionMapper.parseInstallmentFraction(rawDesc)
                            ?: return@forEach
                    }
                val num = parsedPair.first
                val total = parsedPair.second
                if (total < 2 || total > 48 || num < 1 || num >= total) return@forEach

                val cleanName =
                    OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                        raw = rawDesc,
                        installmentNumber = num,
                        totalInstallments = total,
                    ).ifBlank { rawDesc }
                val normName = normalizeTransactionText(cleanName)
                val txMonth = FinancialCycle.cycleMonthForDate(exp.occurredAt, cycleConfig)
                val startMonth = txMonth.plusMonths(-(num - 1))
                val endMonth = startMonth.plusMonths(total - 1)
                if (endMonth < currentMonth) return@forEach

                val groupKey =
                    meta?.installmentGroupKey
                        ?: OpenFinanceTransactionMapper.buildInstallmentGroupKey(
                            cardScope = exp.creditCardId ?: meta?.cardLastDigits ?: meta?.accountName,
                            purchaseDate = meta?.purchaseDate,
                            totalInstallments = total,
                            feeType = meta?.feeType,
                            startYearMonth = startMonth,
                        )
                val amountTol = maxOf(200L, (exp.amountCents * 2L) / 100L)
                val alreadyTracked =
                    existingTracked.any { (existingPlan, existingMeta, existingName) ->
                        val amountMatches = abs(existingPlan.monthlyAmountCents - exp.amountCents) <= amountTol
                        if (!amountMatches) return@any false
                        val structuredMatch =
                            !groupKey.isNullOrBlank() && groupKey == existingMeta?.installmentGroupKey
                        val purchaseDateMatch =
                            meta?.purchaseDate != null &&
                                meta.purchaseDate == existingMeta?.purchaseDate &&
                                existingPlan.totalInstallments == total &&
                                !meta.feeType.equals("ANNUAL_FEE", ignoreCase = true)
                        val nameMatch =
                            existingName == normName ||
                                (
                                    existingName.length >= 4 &&
                                        normName.length >= 4 &&
                                        (existingName.contains(normName) || normName.contains(existingName))
                                )
                        structuredMatch || purchaseDateMatch || nameMatch
                    }
                if (alreadyTracked) return@forEach

                val duplicateInBatch =
                    candidates.any { existing ->
                        val amountMatches = abs(existing.monthlyAmountCents - exp.amountCents) <= amountTol
                        if (!amountMatches || existing.totalInstallments != total) return@any false
                        if (!groupKey.isNullOrBlank() && groupKey == existing.installmentGroupKey) return@any true
                        val existingNormName = normalizeTransactionText(existing.name)
                        val nameOverlap =
                            existingNormName == normName ||
                                (
                                    existingNormName.length >= 4 &&
                                        normName.length >= 4 &&
                                        (existingNormName.contains(normName) || normName.contains(existingNormName))
                                )
                        val sameCard =
                            existing.creditCardId == null ||
                                exp.creditCardId == null ||
                                existing.creditCardId == exp.creditCardId
                        val startDelta =
                            abs(
                                (existing.startYearMonth.year * 12 + existing.startYearMonth.month) -
                                    (startMonth.year * 12 + startMonth.month),
                            )
                        nameOverlap && sameCard && startDelta <= 1
                    }
                if (duplicateInBatch) return@forEach

                val remaining =
                    ((endMonth.year - currentMonth.year) * 12 + (endMonth.month - currentMonth.month) + 1)
                        .coerceIn(1, total)
                val key = groupKey?.let { "$it|${exp.amountCents / 1000L}" } ?: "$normName|$total|${exp.amountCents}"
                candidates +=
                    DetectedOpenFinanceInstallment(
                        key = key,
                        name = cleanName,
                        monthlyAmountCents = exp.amountCents,
                        currentInstallment = num,
                        totalInstallments = total,
                        remainingInstallments = remaining,
                        startYearMonth = startMonth,
                        endYearMonth = endMonth,
                        categoryId = exp.categoryId,
                        creditCardId = exp.creditCardId,
                        installmentGroupKey = groupKey,
                        sourceExternalId = meta?.externalId,
                    )
            }
        return candidates
    }

    fun computeOpenCardBills(
        cards: List<CreditCard>,
        expenses: List<Expense>,
        openFinanceAccounts: List<OpenFinanceAccount>,
        today: LocalDate,
        creditBills: List<OpenFinanceCreditBill> = emptyList(),
        selectedMonth: YearMonth = FinancialCycle.cycleMonthForDate(today, FinancialCycleConfig()),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        selectedMonthSchedules: List<PaymentScheduleItem> = emptyList(),
        installments: List<InstallmentPlan> = emptyList(),
        subscriptions: List<Subscription> = emptyList(),
        entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
        cardLookupExpenses: List<Expense> = expenses,
        plannedExpenses: List<PlannedExpense> = emptyList(),
    ): List<OpenCardBillSummary> {
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(selectedMonth, cycleConfig)
        val activeCycleMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
        val isFutureMonth = selectedMonth > activeCycleMonth
        val isOpenOrFutureMonth = selectedMonth >= activeCycleMonth
        val creditAccounts =
            openFinanceAccounts
                .filter { it.enabled && it.type == OpenFinanceAccountType.CREDIT && it.mappedCreditCardId != null }
        val creditAccountByCardId = creditAccounts.associateBy { it.mappedCreditCardId!! }
        val billsByAccountId = creditBills.groupBy { it.accountId }
        val activeCards = cards.filter { it.active }
        val cardNameCounts = activeCards.groupingBy { normalizeTransactionText(it.name) }.eachCount()
        val projectedByCardId =
            if (isOpenOrFutureMonth && selectedMonthSchedules.isNotEmpty()) {
                computeProjectedCardSchedules(
                    selectedMonthSchedules = selectedMonthSchedules,
                    installments = installments,
                    subscriptions = subscriptions,
                    creditAccounts = creditAccounts,
                    entityMetadata = entityMetadata,
                    cardLookupExpenses = cardLookupExpenses,
                    explicitCardOnly = !isFutureMonth,
                )
            } else {
                emptyMap()
            }
        val activePlannedById = plannedExpenses.filter { it.active }.associateBy { it.id }
        val plannedCardItemsByCardId = mutableMapOf<String, Pair<Long, Int>>()
        val manualPartialByCardId = mutableMapOf<String, Triple<Long, Long, String>>()
        if (isOpenOrFutureMonth && selectedMonthSchedules.isNotEmpty() && activePlannedById.isNotEmpty()) {
            selectedMonthSchedules
                .filter { it.kind == ScheduleKind.PLANNED && it.status == ScheduleStatus.DUE }
                .forEach { sched ->
                    val planned = activePlannedById[sched.refId] ?: return@forEach
                    val cardId = planned.creditCardId ?: return@forEach
                    if (planned.isCardBillPartial) {
                        val prev = manualPartialByCardId[cardId]
                        if (prev == null || sched.amountCents > prev.first) {
                            manualPartialByCardId[cardId] = Triple(sched.amountCents, planned.amountCents, planned.id)
                        }
                    } else if (sched.amountCents > 0L) {
                        val prev = plannedCardItemsByCardId[cardId] ?: (0L to 0)
                        plannedCardItemsByCardId[cardId] = (prev.first + sched.amountCents) to (prev.second + 1)
                    }
                }
        }
        val trackedFutureInstallmentsByCardId =
            computeTrackedFutureInstallmentsByCardId(
                installments = installments,
                activeCycleMonth = activeCycleMonth,
                creditAccounts = creditAccounts,
                entityMetadata = entityMetadata,
                cardLookupExpenses = cardLookupExpenses,
            )

        return activeCards.map { card ->
            val linkedAccount = creditAccountByCardId[card.id]
            val accountBills = linkedAccount?.let { billsByAccountId[it.id] }.orEmpty()
            val matchedBill =
                accountBills
                    .filter { FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig) == selectedMonth }
                    .maxByOrNull { it.dueDate }
            val latestBill = accountBills.maxByOrNull { it.dueDate }

            val effectiveClosingDay =
                matchedBill?.closingDate?.day
                    ?: latestBill?.closingDate?.day
                    ?: linkedAccount?.creditClosingDay
                    ?: card.closingDay
            val effectiveDueDay =
                matchedBill?.dueDate?.day
                    ?: latestBill?.dueDate?.day
                    ?: linkedAccount?.creditDueDay
                    ?: card.dueDay

            val cycleSpend =
                expenses
                    .filter {
                        it.creditCardId == card.id &&
                            it.paymentMethod == PaymentMethod.CREDIT &&
                            it.occurredAt >= cycleStart &&
                            it.occurredAt <= cycleEnd
                    }
                    .sumOf { it.amountCents }

            val openBillAmount = matchedBill?.totalAmountCents?.takeIf { it > 0L }
            val (projectedCents, projectedCount) =
                if (isOpenOrFutureMonth && openBillAmount == null) {
                    projectedByCardId[card.id] ?: (0L to 0)
                } else {
                    0L to 0
                }
            val (plannedCardCents, plannedCardCount) =
                if (isOpenOrFutureMonth && openBillAmount == null) {
                    plannedCardItemsByCardId[card.id] ?: (0L to 0)
                } else {
                    0L to 0
                }
            val partialInfo =
                if (isOpenOrFutureMonth && openBillAmount == null) {
                    manualPartialByCardId[card.id]
                } else {
                    null
                }
            val manualPartialCents = partialInfo?.first ?: 0L
            val manualPartialTotalCents = partialInfo?.second
            val manualPartialPlannedId = partialInfo?.third

            val hasScheduleEvidence =
                matchedBill != null ||
                    latestBill != null ||
                    linkedAccount == null ||
                    linkedAccount.creditClosingDay != null ||
                    linkedAccount.creditDueDay != null ||
                    cycleSpend > 0L ||
                    projectedCents > 0L ||
                    plannedCardCents > 0L ||
                    manualPartialCents > 0L

            val billDueDate: LocalDate? =
                when {
                    matchedBill != null -> matchedBill.dueDate
                    !hasScheduleEvidence -> null
                    else -> resolveDueDateInCycle(selectedMonth, cycleStart, cycleEnd, effectiveDueDay)
                }
            val billClosingDate: LocalDate? =
                when {
                    matchedBill?.closingDate != null -> matchedBill.closingDate
                    billDueDate == null -> null
                    effectiveClosingDay < effectiveDueDay ->
                        OpenFinanceTransactionMapper.dateForMonthDay(YearMonth.fromDate(billDueDate), effectiveClosingDay)
                    else ->
                        OpenFinanceTransactionMapper.dateForMonthDay(
                            YearMonth.fromDate(billDueDate).plusMonths(-1),
                            effectiveClosingDay,
                        )
                }

            // Collect payments across this account's bills that fell within [closing - 10d .. due + 10d]
            // (captures banks like Nubank / Mercado Pago that attach early payday payments to the prior bill).
            val windowPayments =
                if (billClosingDate != null && billDueDate != null) {
                    val windowStart = billClosingDate.minus(DatePeriod(days = BILL_PAYMENT_WINDOW_DAYS))
                    val windowEnd = billDueDate.plus(DatePeriod(days = BILL_PAYMENT_WINDOW_DAYS))
                    accountBills
                        .flatMap { bill ->
                            val isMatchedBill = matchedBill != null && bill.id == matchedBill.id
                            val priorBillGraceEnd = bill.dueDate.plus(DatePeriod(days = BILL_PAYMENT_WINDOW_DAYS))
                            bill.payments.filter { payment ->
                                if (isMatchedBill) {
                                    payment.paymentDate >= windowStart && payment.paymentDate <= windowEnd
                                } else {
                                    // Allow early payday payments attached by banks (e.g. Nubank / Mercado Pago)
                                    // to the prior bill (well after that prior bill's own due window), while
                                    // excluding payments that actually settled the prior bill itself.
                                    payment.paymentDate >= windowStart &&
                                        payment.paymentDate <= windowEnd &&
                                        (
                                            bill.dueDate >= billClosingDate ||
                                                payment.paymentDate >= billClosingDate ||
                                                payment.paymentDate > priorBillGraceEnd
                                        )
                                }
                            }
                        }
                } else {
                    matchedBill?.payments.orEmpty()
                }
            // Deduplicate payments across bills (e.g. when a bank attaches an early payment to the prior
            // bill while a synthetic TX_PAYMENT also exists on the matched bill with the same date/amount).
            val dedupedWindowPayments =
                buildList<com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment> {
                    windowPayments
                        .sortedBy { if (it.valueType.equals("TX_PAYMENT", ignoreCase = true)) 1 else 0 }
                        .forEach { candidate ->
                            val duplicate =
                                any { kept ->
                                    abs(kept.paymentDate.toEpochDays() - candidate.paymentDate.toEpochDays()) <= 3 &&
                                        abs(kept.amountCents - candidate.amountCents) <= 100L
                                }
                            if (!duplicate) add(candidate)
                        }
                }
            val paidInWindowCents = dedupedWindowPayments.sumOf { it.amountCents }
            val hasFullPayment =
                matchedBill?.hasFullPaymentFlag == true ||
                    dedupedWindowPayments.any { it.valueType.equals("FULL_PAYMENT", ignoreCase = true) }

            val referenceAmount = openBillAmount ?: cycleSpend
            val isClosed = billClosingDate != null && billClosingDate < today
            val zeroedClosedBill =
                matchedBill != null &&
                    matchedBill.totalAmountCents == 0L &&
                    (matchedBill.closingDate ?: matchedBill.dueDate) <= today &&
                    (cycleSpend > 0L || paidInWindowCents > 0L || matchedBill.dueDate <= today)
            val isPaid =
                (referenceAmount > 0L && (hasFullPayment || paidInWindowCents >= (referenceAmount * 95L) / 100L)) ||
                    zeroedClosedBill
            val canSetPartial = isOpenOrFutureMonth && openBillAmount == null && !isPaid && !isClosed

            val liveBalance = linkedAccount?.balanceCents?.let(::abs)?.takeIf { it > 0L }
            val isDuplicateName = (cardNameCounts[normalizeTransactionText(card.name)] ?: 0) > 1
            val ownerFirst =
                linkedAccount?.ownerName
                    ?.trim()
                    ?.split(' ')
                    ?.firstOrNull { it.length >= 2 }
                    ?.lowercase()
                    ?.replaceFirstChar { it.titlecase() }
            val lastDigits = linkedAccount?.number?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }
            OpenCardBillSummary(
                cardId = card.id,
                cardName = card.name,
                closingDay = effectiveClosingDay,
                dueDay = effectiveDueDay,
                cycleSpendCents = cycleSpend,
                liveBalanceCents = liveBalance,
                daysUntilClosing =
                    billClosingDate?.let { (it.toEpochDays() - today.toEpochDays()).toInt().coerceAtLeast(0) } ?: 0,
                daysUntilDue =
                    billDueDate?.let { (it.toEpochDays() - today.toEpochDays()).toInt().coerceAtLeast(0) } ?: 0,
                openBillAmountCents = openBillAmount,
                institutionName = linkedAccount?.institutionName,
                ownerLabel = if (isDuplicateName) ownerFirst else null,
                cardLastDigits = lastDigits,
                creditLimitCents = linkedAccount?.creditLimitCents?.takeIf { it > 0L },
                availableCreditLimitCents = linkedAccount?.availableCreditLimitCents?.takeIf { it >= 0L },
                closingDate = billClosingDate,
                dueDate = billDueDate,
                paidAmountCents = paidInWindowCents,
                isPaid = isPaid,
                isClosed = isClosed,
                projectedScheduleCents = projectedCents,
                projectedItemsCount = projectedCount + plannedCardCount,
                manualPartialCents = manualPartialCents,
                manualPartialTotalCents = manualPartialTotalCents,
                manualPartialPlannedId = manualPartialPlannedId,
                plannedCardItemsCents = plannedCardCents,
                trackedFutureInstallmentsCents = trackedFutureInstallmentsByCardId[card.id] ?: 0L,
                canSetManualPartial = canSetPartial,
            )
        }
    }

    private data class CommitmentMatcher(
        val canonicalKey: String,
        val normalizedName: String,
        val strongTokens: Set<String>,
        val amountCents: Long,
    ) {
        companion object {
            fun from(
                name: String,
                amountCents: Long,
            ): CommitmentMatcher {
                val canonical = MerchantCleaner.canonicalMerchantKey(name)
                val normalized = normalizeTransactionText(name)
                val tokens =
                    normalized
                        .split(' ')
                        .filter { it.length >= 4 && it !in GENERIC_COMMITMENT_TOKENS }
                        .toSet()
                return CommitmentMatcher(canonical, normalized, tokens, amountCents)
            }
        }
    }

    private fun isFixedOrInstallmentExpense(
        expense: Expense,
        fixedCategoryIds: Set<String>,
        activeSubMatchers: List<CommitmentMatcher>,
        installmentMatchers: List<CommitmentMatcher>,
        metadata: OpenFinanceEntityMetadata?,
    ): Boolean {
        if (expense.scheduleItemId != null) return true
        if (expense.recurrenceType != RecurrenceType.ONE_TIME) return true
        if (expense.categoryId in fixedCategoryIds) return true
        if (metadata?.installmentNumber != null || metadata?.totalInstallments != null) return true

        val rawDesc = metadata?.descriptionRaw ?: expense.displayDescription().orEmpty()
        val displayDesc = expense.displayDescription().orEmpty()
        if (OpenFinanceTransactionMapper.parseInstallmentFraction(rawDesc) != null ||
            OpenFinanceTransactionMapper.parseInstallmentFraction(displayDesc) != null
        ) {
            return true
        }

        val expCanonical = MerchantCleaner.canonicalMerchantKey(rawDesc.ifBlank { displayDesc })
        val expNorm = normalizeTransactionText("$rawDesc $displayDesc")
        val matchesInstallment =
            installmentMatchers.any { matcher ->
                val tol = maxOf(500L, (matcher.amountCents * 15L) / 100L)
                abs(expense.amountCents - matcher.amountCents) <= tol &&
                    matchesCommitmentName(expCanonical, expNorm, matcher)
            }
        if (matchesInstallment) return true

        return activeSubMatchers.any { matcher ->
            val tol = maxOf(1_000L, (matcher.amountCents * 40L) / 100L)
            abs(expense.amountCents - matcher.amountCents) <= tol &&
                matchesCommitmentName(expCanonical, expNorm, matcher)
        }
    }

    fun computeCycleSpendBreakdown(
        expenses: List<Expense>,
        subscriptions: List<Subscription> = emptyList(),
        installments: List<InstallmentPlan> = emptyList(),
        categories: List<Category> = emptyList(),
        entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    ): CycleSpendBreakdown {
        if (expenses.isEmpty()) return CycleSpendBreakdown(contractedCents = 0L, discretionaryCents = 0L)
        val fixedCategoryIds =
            categories
                .filter { it.type == CategoryType.FIXED }
                .mapTo(mutableSetOf()) { it.id }
        val activeSubMatchers =
            subscriptions
                .filter { it.active }
                .flatMap { sub ->
                    buildList {
                        add(CommitmentMatcher.from(sub.name, sub.amountCents))
                        sub.matchKeyword?.takeIf(String::isNotBlank)?.let { kw ->
                            add(CommitmentMatcher.from(kw, sub.amountCents))
                        }
                    }
                }
        val installmentMatchers =
            installments.map { CommitmentMatcher.from(it.name, it.monthlyAmountCents) }

        var contracted = 0L
        var discretionary = 0L
        expenses.forEach { exp ->
            val isContracted =
                isFixedOrInstallmentExpense(
                    expense = exp,
                    fixedCategoryIds = fixedCategoryIds,
                    activeSubMatchers = activeSubMatchers,
                    installmentMatchers = installmentMatchers,
                    metadata = entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"],
                )
            if (isContracted) {
                contracted += exp.amountCents
            } else {
                discretionary += exp.amountCents
            }
        }
        return CycleSpendBreakdown(contractedCents = contracted, discretionaryCents = discretionary)
    }

    fun computeCategoryInstallmentSplit(
        expenses: List<Expense>,
        installments: List<InstallmentPlan> = emptyList(),
        entityMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    ): Map<String, CategoryInstallmentSplit> {
        if (expenses.isEmpty()) return emptyMap()
        val installmentMatchers =
            installments.map { CommitmentMatcher.from(it.name, it.monthlyAmountCents) }
        val byCategory = mutableMapOf<String, Pair<Long, Long>>()
        expenses.forEach { exp ->
            val metadata = entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"]
            val isInstallment = isInstallmentExpense(exp, installmentMatchers, metadata)
            val prev = byCategory[exp.categoryId] ?: (0L to 0L)
            byCategory[exp.categoryId] =
                if (isInstallment) {
                    prev.first to (prev.second + exp.amountCents)
                } else {
                    (prev.first + exp.amountCents) to prev.second
                }
        }
        return byCategory.mapValues { (_, pair) ->
            CategoryInstallmentSplit(newSpendCents = pair.first, installmentCents = pair.second)
        }
    }

    private fun isInstallmentExpense(
        expense: Expense,
        installmentMatchers: List<CommitmentMatcher>,
        metadata: OpenFinanceEntityMetadata?,
    ): Boolean {
        if (metadata?.installmentNumber != null || metadata?.totalInstallments != null) return true
        val rawDesc = metadata?.descriptionRaw ?: expense.displayDescription().orEmpty()
        val displayDesc = expense.displayDescription().orEmpty()
        if (OpenFinanceTransactionMapper.parseInstallmentFraction(rawDesc) != null ||
            OpenFinanceTransactionMapper.parseInstallmentFraction(displayDesc) != null
        ) {
            return true
        }
        val expCanonical = MerchantCleaner.canonicalMerchantKey(rawDesc.ifBlank { displayDesc })
        val expNorm = normalizeTransactionText("$rawDesc $displayDesc")
        return installmentMatchers.any { matcher ->
            val tol = maxOf(500L, (matcher.amountCents * 15L) / 100L)
            abs(expense.amountCents - matcher.amountCents) <= tol &&
                matchesCommitmentName(expCanonical, expNorm, matcher)
        }
    }

    private fun computeProjectedCardSchedules(
        selectedMonthSchedules: List<PaymentScheduleItem>,
        installments: List<InstallmentPlan>,
        subscriptions: List<Subscription>,
        creditAccounts: List<OpenFinanceAccount>,
        entityMetadata: Map<String, OpenFinanceEntityMetadata>,
        cardLookupExpenses: List<Expense>,
        explicitCardOnly: Boolean = false,
    ): Map<String, Pair<Long, Int>> {
        val activeInstallmentsById = installments.filter { it.active }.associateBy { it.id }
        val activeSubsById = subscriptions.filter { it.active }.associateBy { it.id }
        val sortedLookupExpenses = cardLookupExpenses.sortedByDescending { it.occurredAt }
        val totals = mutableMapOf<String, Pair<Long, Int>>()

        selectedMonthSchedules
            .filter { it.status == ScheduleStatus.DUE && it.amountCents > 0L }
            .forEach { sched ->
                val cardId =
                    when (sched.kind) {
                        ScheduleKind.INSTALLMENT -> {
                            val plan = activeInstallmentsById[sched.refId] ?: return@forEach
                            plan.creditCardId?.takeIf(String::isNotBlank)
                                ?: if (explicitCardOnly) {
                                    null
                                } else {
                                    resolveCommitmentCreditCardId(
                                        entityKind = OpenFinanceEntityKind.INSTALLMENT,
                                        refId = plan.id,
                                        commitmentName = plan.name,
                                        amountCents = sched.amountCents,
                                        creditAccounts = creditAccounts,
                                        entityMetadata = entityMetadata,
                                        sortedLookupExpenses = sortedLookupExpenses,
                                    )
                                }
                        }
                        ScheduleKind.SUBSCRIPTION -> {
                            val sub = activeSubsById[sched.refId] ?: return@forEach
                            when (sub.billingMode) {
                                SubscriptionBillingMode.ACCOUNT -> null
                                SubscriptionBillingMode.CARD -> sub.creditCardId?.takeIf(String::isNotBlank)
                                SubscriptionBillingMode.AUTO -> {
                                    if (explicitCardOnly) {
                                        null
                                    } else {
                                        resolveCommitmentCreditCardId(
                                            entityKind = null,
                                            refId = sub.id,
                                            commitmentName = listOfNotNull(sub.name, sub.matchKeyword).joinToString(" "),
                                            amountCents = sched.amountCents,
                                            creditAccounts = creditAccounts,
                                            entityMetadata = entityMetadata,
                                            sortedLookupExpenses = sortedLookupExpenses,
                                        )
                                    }
                                }
                            }
                        }
                        ScheduleKind.PLANNED -> null
                    } ?: return@forEach

                val prev = totals[cardId] ?: (0L to 0)
                totals[cardId] = (prev.first + sched.amountCents) to (prev.second + 1)
            }
        return totals
    }

    private fun computeTrackedFutureInstallmentsByCardId(
        installments: List<InstallmentPlan>,
        activeCycleMonth: YearMonth,
        creditAccounts: List<OpenFinanceAccount>,
        entityMetadata: Map<String, OpenFinanceEntityMetadata>,
        cardLookupExpenses: List<Expense>,
    ): Map<String, Long> {
        if (installments.isEmpty()) return emptyMap()
        val sortedLookupExpenses = cardLookupExpenses.sortedByDescending { it.occurredAt }
        val totals = mutableMapOf<String, Long>()
        installments
            .filter { it.active && it.monthlyAmountCents > 0L && it.endYearMonth >= activeCycleMonth }
            .forEach { plan ->
                val cardId =
                    plan.creditCardId?.takeIf(String::isNotBlank)
                        ?: if (creditAccounts.isEmpty()) {
                            null
                        } else {
                            resolveCommitmentCreditCardId(
                                entityKind = OpenFinanceEntityKind.INSTALLMENT,
                                refId = plan.id,
                                commitmentName = plan.name,
                                amountCents = plan.monthlyAmountCents,
                                creditAccounts = creditAccounts,
                                entityMetadata = entityMetadata,
                                sortedLookupExpenses = sortedLookupExpenses,
                            )
                        } ?: return@forEach
                val firstUnpaidMonth = maxOf(plan.startYearMonth, activeCycleMonth)
                val remainingMonths =
                    (
                        (plan.endYearMonth.year * 12 + plan.endYearMonth.month) -
                            (firstUnpaidMonth.year * 12 + firstUnpaidMonth.month) + 1
                    ).coerceAtLeast(0)
                if (remainingMonths > 0) {
                    totals[cardId] = (totals[cardId] ?: 0L) + plan.monthlyAmountCents * remainingMonths.toLong()
                }
            }
        return totals
    }

    private fun resolveCommitmentCreditCardId(
        entityKind: OpenFinanceEntityKind?,
        refId: String,
        commitmentName: String,
        amountCents: Long,
        creditAccounts: List<OpenFinanceAccount>,
        entityMetadata: Map<String, OpenFinanceEntityMetadata>,
        sortedLookupExpenses: List<Expense>,
    ): String? {
        val meta = entityKind?.let { entityMetadata["${it.name}:$refId"] }
        if (meta != null) {
            val digits = meta.cardLastDigits?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }
            if (digits != null) {
                val byDigits =
                    creditAccounts.firstOrNull { acc ->
                        acc.number?.filter(Char::isDigit)?.takeLast(4) == digits
                    }
                if (byDigits?.mappedCreditCardId != null) return byDigits.mappedCreditCardId
            }
            val metaInst = meta.institutionName?.let(::normalizeTransactionText)
            val metaAcc = meta.accountName?.let(::normalizeTransactionText)
            if (!metaInst.isNullOrBlank() && !metaAcc.isNullOrBlank()) {
                val byName =
                    creditAccounts.firstOrNull { acc ->
                        normalizeTransactionText(acc.institutionName) == metaInst &&
                            normalizeTransactionText(acc.name) == metaAcc
                    }
                if (byName?.mappedCreditCardId != null) return byName.mappedCreditCardId
            }
        }

        val matcher = CommitmentMatcher.from(commitmentName, amountCents)
        val tol = maxOf(500L, (amountCents * 25L) / 100L)
        val latestMatch =
            sortedLookupExpenses.firstOrNull { exp ->
                abs(exp.amountCents - amountCents) <= tol &&
                    run {
                        val expMeta = entityMetadata["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"]
                        val raw = expMeta?.descriptionRaw ?: exp.displayDescription().orEmpty()
                        val disp = exp.displayDescription().orEmpty()
                        matchesCommitmentName(
                            expCanonical = MerchantCleaner.canonicalMerchantKey(raw.ifBlank { disp }),
                            expNorm = normalizeTransactionText("$raw $disp"),
                            matcher = matcher,
                        )
                    }
            }
        return if (latestMatch?.paymentMethod == PaymentMethod.CREDIT) {
            latestMatch.creditCardId
        } else {
            null
        }
    }

    private fun matchesCommitmentName(
        expCanonical: String,
        expNorm: String,
        matcher: CommitmentMatcher,
    ): Boolean {
        if (expCanonical.length >= 3 && matcher.canonicalKey.length >= 3 &&
            (
                expCanonical == matcher.canonicalKey ||
                    expCanonical.contains(matcher.canonicalKey) ||
                    matcher.canonicalKey.contains(expCanonical)
            )
        ) {
            return true
        }
        if (expNorm.length >= 4 && matcher.normalizedName.length >= 4 &&
            (expNorm.contains(matcher.normalizedName) || matcher.normalizedName.contains(expNorm))
        ) {
            return true
        }
        if (matcher.strongTokens.isNotEmpty()) {
            val expTokens = expNorm.split(' ').filter { it.length >= 4 && it !in GENERIC_COMMITMENT_TOKENS }.toSet()
            if (expTokens.any { it in matcher.strongTokens }) return true
        }
        return false
    }

    private fun sumDiscretionaryExcludingOutliers(discretionary: List<Expense>): Long {
        if (discretionary.isEmpty()) return 0L
        if (discretionary.size < MIN_CYCLE_ITEMS_FOR_OUTLIER_FILTER) {
            return discretionary.sumOf { it.amountCents }
        }

        // Collapse split PIX / bank transfer bursts (e.g. PIX daily-limit legs when buying a car)
        // into single logical purchases BEFORE computing medianTx so split legs cannot skew the median.
        val groupedIds = mutableSetOf<String>()
        val logicalUnits = mutableListOf<List<Expense>>()
        val largeTransfers =
            discretionary.filter { exp ->
                exp.amountCents >= SPLIT_TRANSFER_LEG_MIN_CENTS &&
                    (exp.paymentMethod == PaymentMethod.PIX || exp.paymentMethod == PaymentMethod.TRANSFER)
            }
        // Group 1: same-day large PIX/transfer burst (e.g. 7x R$ 5.000 on car purchase day)
        largeTransfers
            .groupBy { it.occurredAt }
            .values
            .forEach { sameDayGroup ->
                if (sameDayGroup.size >= 2) {
                    logicalUnits += sameDayGroup
                    sameDayGroup.forEach { groupedIds += it.id }
                }
            }
        // Group 2: same normalized counterparty/description across nearby days (e.g. 2-5 days PIX limit)
        largeTransfers
            .filter { it.id !in groupedIds }
            .groupBy { normalizeTransactionText(it.displayDescription().orEmpty()) }
            .forEach { (normKey, group) ->
                if (normKey.length >= 5 && normKey !in GENERIC_NON_RECURRING_DESCRIPTIONS && group.size >= 2) {
                    val sorted = group.sortedBy { it.occurredAt }
                    val spanDays = (sorted.last().occurredAt.toEpochDays() - sorted.first().occurredAt.toEpochDays()).toInt()
                    if (spanDays <= 5) {
                        logicalUnits += sorted
                        sorted.forEach { groupedIds += it.id }
                    }
                }
            }
        discretionary
            .filterNot { it.id in groupedIds }
            .forEach { logicalUnits += listOf(it) }

        if (logicalUnits.size < MIN_CYCLE_ITEMS_FOR_OUTLIER_FILTER) {
            return discretionary.sumOf { it.amountCents }
        }

        val unitTotals = logicalUnits.map { unit -> unit.sumOf { it.amountCents } }
        val sortedTotals = unitTotals.sorted()
        val medianTx = sortedTotals[sortedTotals.size / 2].coerceAtLeast(1L)
        val outlierCutoff = maxOf(EXTRAORDINARY_OUTLIER_FLOOR_CENTS, medianTx * EXTRAORDINARY_OUTLIER_MULTIPLIER)

        return unitTotals
            .filter { it < outlierCutoff }
            .sum()
    }

    private const val MIN_CYCLE_ITEMS_FOR_OUTLIER_FILTER = 3
    private const val EXTRAORDINARY_OUTLIER_FLOOR_CENTS = 500_000L
    private const val EXTRAORDINARY_OUTLIER_MULTIPLIER = 15L
    private const val SPLIT_TRANSFER_LEG_MIN_CENTS = 100_000L

    private val SALARY_KEYWORDS =
        setOf("salario", "pagamento", "remuneracao", "provento", "folha", "holerite", "vencimento")
    private val THIRTEENTH_KEYWORDS =
        setOf("13", "decimo terceiro", "gratificacao natalina")
    private val GENERIC_INCOME_TOKENS =
        setOf("pix", "ted", "doc", "transferencia", "recebida", "recebido", "credito", "conta", "valor", "para", "pelo")

    private val GENERIC_COMMITMENT_TOKENS =
        setOf(
            "pagamento",
            "compra",
            "debito",
            "credito",
            "transferencia",
            "recebida",
            "enviada",
            "enviado",
            "fatura",
            "conta",
            "mensal",
            "assinatura",
            "subscription",
            "premium",
            "parcela",
            "google",
            "apple",
            "brasil",
            "servicos",
            "ltda",
            "pagamentos",
            "instituicao",
            "banco",
            "loja",
            "lojas",
        )

    private fun resolveDueDateInCycle(
        selectedMonth: YearMonth,
        cycleStart: LocalDate,
        cycleEnd: LocalDate,
        dueDay: Int,
    ): LocalDate {
        val candidates =
            listOf(
                OpenFinanceTransactionMapper.dateForMonthDay(selectedMonth, dueDay),
                OpenFinanceTransactionMapper.dateForMonthDay(selectedMonth.plusMonths(-1), dueDay),
                OpenFinanceTransactionMapper.dateForMonthDay(selectedMonth.plusMonths(1), dueDay),
            )
        return candidates.firstOrNull { it >= cycleStart && it <= cycleEnd } ?: candidates.first()
    }

    /**
     * Pure domain progress, monthly budget contribution, ETA, and target-date feasibility calculator
     * for all active [SavingsGoal]s (strictly integer [Long] cents).
     */
    fun computeGoalProgress(
        goals: List<SavingsGoal>,
        reserves: List<SavingsReserve>,
        monthlyIncomeCents: Long,
        currentCycleMonth: YearMonth,
    ): List<GoalProgressSummary> {
        val reservesByGoal =
            reserves
                .filter { it.active && it.linkedGoalId != null }
                .groupBy { it.linkedGoalId!! }
                .mapValues { (_, list) -> list.sumOf { it.balanceCents.coerceAtLeast(0L) } }
        val safeIncome = monthlyIncomeCents.coerceAtLeast(0L)

        return goals
            .filter { it.active }
            .sortedWith(compareBy<SavingsGoal> { it.priority }.thenBy { it.createdAt })
            .map { goal ->
                val linkedCents = reservesByGoal[goal.id] ?: 0L
                val savedCents = (goal.allocatedCents + linkedCents).coerceAtLeast(0L)
                val targetCents = goal.targetAmountCents.coerceAtLeast(0L)
                val remainingCents = (targetCents - savedCents).coerceAtLeast(0L)
                val progress =
                    if (targetCents <= 0L) {
                        1f
                    } else {
                        (savedCents.toFloat() / targetCents.toFloat()).coerceIn(0f, 1f)
                    }
                val monthlyContribution =
                    if (goal.monthlyAllocationPercentBps > 0 && safeIncome > 0L) {
                        (safeIncome * goal.monthlyAllocationPercentBps.coerceIn(0, 10_000).toLong()) / 10_000L
                    } else {
                        0L
                    }
                val estimatedMonths =
                    when {
                        remainingCents == 0L -> 0
                        monthlyContribution <= 0L -> null
                        else -> ((remainingCents + monthlyContribution - 1L) / monthlyContribution).toInt()
                    }
                val estimatedCompletion = estimatedMonths?.let { currentCycleMonth.plusMonths(it) }

                val targetMonth = goal.targetMonth
                val requiredMonthly =
                    if (targetMonth != null && remainingCents > 0L) {
                        val monthsLeft =
                            ((targetMonth.year - currentCycleMonth.year) * 12 + (targetMonth.month - currentCycleMonth.month))
                                .coerceAtLeast(1)
                        (remainingCents + monthsLeft - 1L) / monthsLeft.toLong()
                    } else if (targetMonth != null) {
                        0L
                    } else {
                        null
                    }
                val monthlyGap = requiredMonthly?.let { req -> (req - monthlyContribution).coerceAtLeast(0L) }
                val onTrack = requiredMonthly?.let { req -> remainingCents == 0L || monthlyContribution >= req }

                GoalProgressSummary(
                    goal = goal,
                    linkedReservesCents = linkedCents,
                    currentSavedCents = savedCents,
                    remainingCents = remainingCents,
                    progressRatio = progress,
                    monthlyContributionCents = monthlyContribution,
                    estimatedMonthsToReach = estimatedMonths,
                    estimatedCompletionMonth = estimatedCompletion,
                    requiredMonthlyCentsForTargetDate = requiredMonthly,
                    monthlyGapCents = monthlyGap,
                    onTrackForTargetDate = onTrack,
                )
            }
    }

    /**
     * Pure domain breakdown of enabled connected bank accounts and their balances (in [Long] cents),
     * sorted from largest balance to smallest, disambiguating duplicate banks by owner first name
     * (when distinct) or last 4 digits.
     */
    fun computeBankAccountBalances(
        accounts: List<OpenFinanceAccount>,
        items: List<OpenFinanceItemInfo> = emptyList(),
    ): List<BankAccountBalanceSummary> {
        val itemsById = items.associateBy { it.itemId }
        val bankAccounts =
            accounts.filter { it.enabled && it.type == OpenFinanceAccountType.BANK && it.balanceCents != null }
        if (bankAccounts.isEmpty()) return emptyList()

        val baseLabelFor: (OpenFinanceAccount) -> String = { acc ->
            val item = itemsById[acc.itemId]
            item?.displayLabel?.takeIf(String::isNotBlank)
                ?: acc.institutionName.takeIf(String::isNotBlank)
                ?: acc.name
        }
        val ownerFirstFor: (OpenFinanceAccount) -> String? = { acc ->
            acc.ownerName
                ?.trim()
                ?.split(' ')
                ?.firstOrNull { it.length >= 2 }
                ?.lowercase()
                ?.replaceFirstChar { it.titlecase() }
        }
        val groupedByNormLabel = bankAccounts.groupBy { normalizeTransactionText(baseLabelFor(it)) }
        val totalPositiveCents = bankAccounts.filter { (it.balanceCents ?: 0L) > 0L }.sumOf { it.balanceCents ?: 0L }

        return bankAccounts
            .map { acc ->
                val item = itemsById[acc.itemId]
                val baseLabel = baseLabelFor(acc)
                val normLabel = normalizeTransactionText(baseLabel)
                val sameLabelGroup = groupedByNormLabel[normLabel].orEmpty()
                val isDuplicateBank = sameLabelGroup.size > 1
                val distinctOwners =
                    if (isDuplicateBank) {
                        sameLabelGroup.mapNotNull(ownerFirstFor).distinct().size == sameLabelGroup.size
                    } else {
                        false
                    }
                val ownerLabel = if (isDuplicateBank && distinctOwners) ownerFirstFor(acc) else null
                val rawLastDigits = acc.number?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }
                val disambiguatingDigits = if (isDuplicateBank && ownerLabel == null) rawLastDigits else null
                val balance = acc.balanceCents ?: 0L
                val shareBps =
                    if (balance > 0L && totalPositiveCents > 0L) {
                        ((balance * 10_000L) / totalPositiveCents).toInt().coerceIn(0, 10_000)
                    } else {
                        0
                    }
                BankAccountBalanceSummary(
                    accountId = acc.id,
                    itemId = acc.itemId,
                    institutionName = item?.institutionName ?: acc.institutionName,
                    displayLabel = baseLabel,
                    brandId = item?.brandId,
                    lastDigits = disambiguatingDigits,
                    ownerLabel = ownerLabel,
                    balanceCents = balance,
                    positiveShareBps = shareBps,
                    status = item?.status ?: "UPDATED",
                    lastUpdatedAtIso = item?.lastUpdatedAtIso,
                )
            }
            .sortedWith(
                compareByDescending<BankAccountBalanceSummary> { it.balanceCents }
                    .thenBy { it.displayName.lowercase() },
            )
    }

    /**
     * Detects active subscriptions whose latest matched charge exceeded [Subscription.amountCents]
     * by at least 5% AND at least R$ 5,00 (`500L` cents).
     */
    fun detectSubscriptionPriceHikes(
        subscriptions: List<Subscription>,
        expenses: List<Expense>,
    ): List<SubscriptionPriceHikeAlert> {
        if (subscriptions.isEmpty() || expenses.isEmpty()) return emptyList()
        return subscriptions
            .asSequence()
            .filter { it.active && it.amountCents > 0L }
            .mapNotNull { sub ->
                val keywords =
                    buildList {
                        sub.matchKeyword?.trim()?.takeIf(String::isNotBlank)?.let(::add)
                        add(sub.name)
                    }.map { normalizeTransactionText(it) }.filter(String::isNotBlank).distinct()
                val canonicalSub = MerchantCleaner.canonicalMerchantKey(sub.name)
                val latestMatch =
                    expenses
                        .filter { exp ->
                            if (exp.amountCents <= 0L) return@filter false
                            val desc = exp.displayDescription().orEmpty()
                            val rawText = normalizeTransactionText(desc)
                            val merchantText = normalizeTransactionText(exp.merchant.orEmpty())
                            val noteText = normalizeTransactionText(exp.note.orEmpty())
                            val canonicalExp = MerchantCleaner.canonicalMerchantKey(desc)
                            val keywordHit =
                                keywords.any { kw ->
                                    kw.length >= 3 &&
                                        (rawText.contains(kw) || merchantText.contains(kw) || noteText.contains(kw))
                                }
                            val canonicalHit =
                                canonicalSub.length >= 4 && canonicalExp.isNotBlank() && canonicalSub == canonicalExp
                            keywordHit || canonicalHit
                        }
                        .maxWithOrNull(compareBy<Expense> { it.occurredAt }.thenBy { it.createdAt })
                        ?: return@mapNotNull null

                val deltaCents = latestMatch.amountCents - sub.amountCents
                val meetsMinAmount = deltaCents >= SUBSCRIPTION_HIKE_MIN_DELTA_CENTS
                val meetsMinPercent = deltaCents * 100L >= sub.amountCents * SUBSCRIPTION_HIKE_MIN_PERCENT.toLong()
                if (!meetsMinAmount || !meetsMinPercent) return@mapNotNull null

                val deltaPercent = ((deltaCents * 100L) / sub.amountCents).toInt()
                SubscriptionPriceHikeAlert(
                    subscriptionId = sub.id,
                    subscriptionName = sub.name,
                    previousCents = sub.amountCents,
                    currentCents = latestMatch.amountCents,
                    deltaCents = deltaCents,
                    deltaPercent = deltaPercent,
                    expenseDate = latestMatch.occurredAt,
                )
            }
            .sortedWith(
                compareByDescending<SubscriptionPriceHikeAlert> { it.deltaPercent }
                    .thenByDescending { it.deltaCents },
            )
            .toList()
    }

    /**
     * Detects potential duplicate charges sharing the same normalized merchant/description and
     * exact positive amount within 48 hours (`<= 2` days), excluding installments (e.g. `1/10` vs `2/10`).
     */
    fun detectDuplicateCharges(expenses: List<Expense>): List<DuplicateChargeAlert> {
        if (expenses.size < 2) return emptyList()
        val nonInstallment =
            expenses.filter { exp ->
                val desc = exp.displayDescription().orEmpty()
                exp.amountCents > 0L &&
                    !hasInstallmentMarker(desc) &&
                    !hasInstallmentMarker(exp.note.orEmpty())
            }
        val grouped =
            nonInstallment.groupBy { exp ->
                val normDesc =
                    normalizeTransactionText(
                        exp.merchant?.takeIf(String::isNotBlank) ?: exp.displayDescription().orEmpty(),
                    )
                normDesc to exp.amountCents
            }
        val alerts = mutableListOf<DuplicateChargeAlert>()
        grouped.forEach { (key, group) ->
            if (key.first.isBlank() || group.size < 2) return@forEach
            val sorted = group.sortedWith(compareBy<Expense> { it.occurredAt }.thenBy { it.createdAt }.thenBy { it.id })
            for (i in 0 until sorted.lastIndex) {
                val first = sorted[i]
                val second = sorted[i + 1]
                val daysApart = abs((second.occurredAt.toEpochDays() - first.occurredAt.toEpochDays()).toInt())
                if (daysApart <= DUPLICATE_CHARGE_MAX_DAYS_APART) {
                    alerts +=
                        DuplicateChargeAlert(
                            expenseIdA = first.id,
                            expenseIdB = second.id,
                            description = first.displayDescription().orEmpty(),
                            amountCents = first.amountCents,
                            dateA = first.occurredAt,
                            dateB = second.occurredAt,
                            daysApart = daysApart,
                        )
                }
            }
        }
        return alerts.sortedWith(
            compareByDescending<DuplicateChargeAlert> { it.dateB }
                .thenByDescending { it.amountCents },
        )
    }

    /**
     * Groups connected bank accounts, open credit card bills, and active reserves by `ownerLabel`,
     * assigning unlabeled records to [defaultOwnerLabel] (e.g. `"Principal"`).
     */
    fun computeHouseholdOwnerBreakdown(
        bankAccounts: List<BankAccountBalanceSummary>,
        openCardBills: List<OpenCardBillSummary>,
        reserves: List<SavingsReserve>,
        defaultOwnerLabel: String = DEFAULT_HOUSEHOLD_OWNER,
    ): HouseholdOwnerBreakdown {
        val activeReserves = reserves.filter { it.active }
        val resolveOwner: (String?) -> String = { raw ->
            raw?.trim()?.takeIf(String::isNotBlank) ?: defaultOwnerLabel
        }
        val accountsByOwner = bankAccounts.groupBy { resolveOwner(it.ownerLabel) }
        val cardsByOwner = openCardBills.groupBy { resolveOwner(it.ownerLabel) }
        val reservesByOwner = activeReserves.groupBy { resolveOwner(it.ownerLabel) }
        val allOwners = (accountsByOwner.keys + cardsByOwner.keys + reservesByOwner.keys).toSet()

        val summaries =
            allOwners
                .map { owner ->
                    val accs = accountsByOwner[owner].orEmpty()
                    val cards = cardsByOwner[owner].orEmpty()
                    val res = reservesByOwner[owner].orEmpty()
                    HouseholdOwnerSummary(
                        ownerLabel = owner,
                        bankBalanceCents = accs.sumOf { it.balanceCents },
                        openCardBillsCents = cards.sumOf { it.displayAmountCents },
                        reservesCents = res.sumOf { it.balanceCents },
                        accountCount = accs.size,
                        cardCount = cards.size,
                        reserveCount = res.size,
                    )
                }
                .sortedWith(
                    compareByDescending<HouseholdOwnerSummary> { it.ownerLabel.equals(defaultOwnerLabel, ignoreCase = true) }
                        .thenByDescending { it.totalAssetsCents }
                        .thenBy { it.ownerLabel.lowercase() },
                )

        return HouseholdOwnerBreakdown(
            owners = summaries,
            totalBankBalanceCents = bankAccounts.sumOf { it.balanceCents },
            totalOpenCardBillsCents = openCardBills.sumOf { it.displayAmountCents },
            totalReservesCents = activeReserves.sumOf { it.balanceCents },
        )
    }

    /**
     * Filters bank accounts, open card bills, and active reserves by [ownerLabel].
     * Passing `null`, blank, `"Todos"`, or `"All"` returns the full household view unfiltered.
     */
    fun filterByOwner(
        ownerLabel: String?,
        bankAccounts: List<BankAccountBalanceSummary>,
        openCardBills: List<OpenCardBillSummary>,
        reserves: List<SavingsReserve>,
        defaultOwnerLabel: String = DEFAULT_HOUSEHOLD_OWNER,
    ): HouseholdFilteredView {
        val activeReserves = reserves.filter { it.active }
        val trimmed = ownerLabel?.trim()
        if (trimmed.isNullOrBlank() ||
            trimmed.equals("Todos", ignoreCase = true) ||
            trimmed.equals("All", ignoreCase = true)
        ) {
            return HouseholdFilteredView(
                selectedOwner = null,
                bankAccounts = bankAccounts,
                openCardBills = openCardBills,
                reserves = activeReserves,
            )
        }
        val matches: (String?) -> Boolean = { raw ->
            val resolved = raw?.trim()?.takeIf(String::isNotBlank) ?: defaultOwnerLabel
            resolved.equals(trimmed, ignoreCase = true)
        }
        return HouseholdFilteredView(
            selectedOwner = trimmed,
            bankAccounts = bankAccounts.filter { matches(it.ownerLabel) },
            openCardBills = openCardBills.filter { matches(it.ownerLabel) },
            reserves = activeReserves.filter { matches(it.ownerLabel) },
        )
    }

    /**
     * Computes a [NetWorthSnapshot] for [yearMonth]:
     * `netWorth = totalReserves + totalBankBalance - remainingInstallments`.
     */
    fun computeNetWorthSnapshot(
        yearMonth: YearMonth,
        reserves: List<SavingsReserve>,
        bankAccounts: List<BankAccountBalanceSummary>,
        installments: List<InstallmentPlan>,
        capturedAt: Instant,
    ): NetWorthSnapshot {
        val totalReservesCents = reserves.filter { it.active }.sumOf { it.balanceCents }
        val totalBankBalanceCents = bankAccounts.sumOf { it.balanceCents }
        val remainingInstallmentsCents =
            installments
                .filter { it.active && yearMonth <= it.endYearMonth && it.monthlyAmountCents > 0L }
                .sumOf { plan ->
                    val effectiveStart = if (yearMonth > plan.startYearMonth) yearMonth else plan.startYearMonth
                    val remainingMonths =
                        (
                            (plan.endYearMonth.year - effectiveStart.year) * 12 +
                                (plan.endYearMonth.month - effectiveStart.month) + 1
                        )
                            .coerceIn(0, plan.totalInstallments)
                    remainingMonths.toLong() * plan.monthlyAmountCents
                }
        val netWorthCents = totalReservesCents + totalBankBalanceCents - remainingInstallmentsCents
        return NetWorthSnapshot(
            yearMonth = yearMonth,
            totalReservesCents = totalReservesCents,
            totalBankBalanceCents = totalBankBalanceCents,
            remainingInstallmentsCents = remainingInstallmentsCents,
            netWorthCents = netWorthCents,
            capturedAt = capturedAt,
        )
    }

    /**
     * Compares prepaying [remainingInstallments] of [monthlyAmountCents] at [annualDiscountRateBps]
     * vs keeping the prepayment cash invested at net CDI (`annualCdiRateBps * netCdiFactorBps / 10000`)
     * while withdrawing [monthlyAmountCents] every month.
     *
     * All returned amounts are strictly in [Long] cents.
     */
    fun simulateInstallmentPrepayment(
        monthlyAmountCents: Long,
        remainingInstallments: Int,
        annualDiscountRateBps: Int,
        annualCdiRateBps: Int = DEFAULT_ANNUAL_CDI_BPS,
        netCdiFactorBps: Int = DEFAULT_NET_CDI_FACTOR_BPS,
    ): InstallmentPrepaymentComparison {
        if (monthlyAmountCents <= 0L || remainingInstallments <= 0) {
            return InstallmentPrepaymentComparison(
                nominalRemainingCents = 0L,
                prepaymentCostCents = 0L,
                discountSavedCents = 0L,
                cdiYieldIfInvestedCents = 0L,
                netAdvantagePrepayCents = 0L,
                recommendPrepay = false,
            )
        }
        val nominalRemainingCents = monthlyAmountCents * remainingInstallments.toLong()
        val annualDiscountRate = annualDiscountRateBps.coerceAtLeast(0).toDouble() / 10_000.0
        val monthlyDiscountRate = (1.0 + annualDiscountRate).pow(1.0 / 12.0) - 1.0

        var pv = 0.0
        for (k in 1..remainingInstallments) {
            pv += monthlyAmountCents.toDouble() / (1.0 + monthlyDiscountRate).pow(k.toDouble())
        }
        val prepaymentCostCents = pv.roundToLong().coerceIn(0L, nominalRemainingCents)
        val discountSavedCents = (nominalRemainingCents - prepaymentCostCents).coerceAtLeast(0L)

        val effectiveAnnualNetCdi =
            (annualCdiRateBps.coerceAtLeast(0).toDouble() / 10_000.0) *
                (netCdiFactorBps.coerceIn(0, 10_000).toDouble() / 10_000.0)
        val monthlyNetCdiRate = (1.0 + effectiveAnnualNetCdi).pow(1.0 / 12.0) - 1.0

        var investedBalance = prepaymentCostCents.toDouble()
        var totalNetYield = 0.0
        for (m in 1..remainingInstallments) {
            val monthYield = investedBalance * monthlyNetCdiRate
            totalNetYield += monthYield
            investedBalance += monthYield - monthlyAmountCents.toDouble()
        }
        val cdiYieldIfInvestedCents = totalNetYield.roundToLong().coerceAtLeast(0L)
        val netAdvantagePrepayCents = discountSavedCents - cdiYieldIfInvestedCents
        return InstallmentPrepaymentComparison(
            nominalRemainingCents = nominalRemainingCents,
            prepaymentCostCents = prepaymentCostCents,
            discountSavedCents = discountSavedCents,
            cdiYieldIfInvestedCents = cdiYieldIfInvestedCents,
            netAdvantagePrepayCents = netAdvantagePrepayCents,
            recommendPrepay = netAdvantagePrepayCents > 0L,
        )
    }

    private fun hasInstallmentMarker(text: String): Boolean {
        if (text.isBlank()) return false
        val slash = INSTALLMENT_REGEX.find(text)
        if (slash != null) {
            val n = (slash.groupValues[1].ifBlank { slash.groupValues[3] }).toIntOrNull()
            val d = (slash.groupValues[2].ifBlank { slash.groupValues[4] }).toIntOrNull()
            if (n != null && d != null && d in 2..48 && n in 1..d) return true
        }
        val de = INSTALLMENT_DE_REGEX.find(text)
        if (de != null) {
            val n = de.groupValues[1].toIntOrNull()
            val d = de.groupValues[2].toIntOrNull()
            if (n != null && d != null && d in 2..48 && n in 1..d) return true
        }
        return false
    }

    private const val MIN_PACE_DRIFT_DAYS = 3
    private const val BILL_PAYMENT_WINDOW_DAYS = 10
    private const val MIN_RECURRING_BILL_CENTS = 1_500L
    private const val SUBSCRIPTION_HIKE_MIN_DELTA_CENTS = 500L
    private const val SUBSCRIPTION_HIKE_MIN_PERCENT = 5
    private const val DUPLICATE_CHARGE_MAX_DAYS_APART = 2
    private const val DEFAULT_HOUSEHOLD_OWNER = "Principal"
    private const val DEFAULT_ANNUAL_CDI_BPS = 1050
    private const val DEFAULT_NET_CDI_FACTOR_BPS = 8250
    private val GENERIC_NON_RECURRING_DESCRIPTIONS =
        setOf("pix", "transferencia", "pagamento", "compra", "debito", "saque", "uber", "ifood", "mercado")
}
