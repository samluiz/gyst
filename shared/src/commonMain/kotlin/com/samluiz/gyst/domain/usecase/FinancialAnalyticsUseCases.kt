package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthComparison
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.BrazilianMerchantBrain
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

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
)

data class DetectedRecurringBill(
    val key: String,
    val name: String,
    val averageAmountCents: Long,
    val typicalDay: Int,
    val occurrencesCount: Int,
    val categoryId: String,
)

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
    val closingDate: LocalDate? = null,
    val dueDate: LocalDate? = null,
    val paidAmountCents: Long = 0L,
    val isPaid: Boolean = false,
) {
    /**
     * Selected month's credit card bill total strictly from Pluggy's `/bills` or the cycle's
     * billed/open transactions (or recorded bill payment for zeroed historical closed bills).
     * NEVER falls back to [liveBalanceCents] (total used credit limit across future installments):
     * if Pluggy sends no bill and no transactions, this stays `0L`.
     */
    val displayAmountCents: Long
        get() =
            openBillAmountCents?.takeIf { it > 0L }
                ?: cycleSpendCents.takeIf { it > 0L }
                ?: paidAmountCents.takeIf { isPaid && it > 0L }
                ?: 0L

    val displayName: String
        get() =
            when {
                !ownerLabel.isNullOrBlank() && !cardName.contains(ownerLabel, ignoreCase = true) ->
                    "$cardName • $ownerLabel"
                !cardLastDigits.isNullOrBlank() && !cardName.contains(cardLastDigits) ->
                    "$cardName •••• $cardLastDigits"
                else -> cardName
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
        return MonthComparison(
            previousMonth = previousMonth,
            spentDeltaCents = currentTotal - previousTotal,
            commitmentsDeltaCents = currentCommitmentsCents - previousCommitmentsCents,
        )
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
     * trailing cycles so the 12-month realistic forecast reflects actual spending habits.
     */
    fun computeVariableSpendBaselineCents(trailingCyclesExpenses: List<List<Expense>>): Long {
        val totals =
            trailingCyclesExpenses
                .map { cycleList ->
                    cycleList
                        .filter { it.scheduleItemId == null }
                        .sumOf { it.amountCents }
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
     */
    fun computeTrailingMedianIncomeCents(trailingCyclesIncomes: List<Long>): Long {
        val positive = trailingCyclesIncomes.filter { it > 0L }.sorted()
        if (positive.isEmpty()) return 0L
        val mid = positive.size / 2
        return if (positive.size % 2 == 1) positive[mid] else (positive[mid - 1] + positive[mid]) / 2L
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
        val existingNormNames =
            existingPlans
                .filter { it.active }
                .map { normalizeTransactionText(it.name) to it.monthlyAmountCents }
        val bestByKey = linkedMapOf<String, DetectedOpenFinanceInstallment>()

        recentExpenses
            .filter { it.paymentMethod == PaymentMethod.CREDIT && it.amountCents > 0L }
            .sortedByDescending { it.occurredAt }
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
                    rawDesc
                        .replace(INSTALLMENT_REGEX, "")
                        .replace(INSTALLMENT_DE_REGEX, "")
                        .replace(Regex("\\s{2,}"), " ")
                        .trim(' ', '-', '/', '(', ')')
                        .ifBlank { rawDesc }
                val normName = normalizeTransactionText(cleanName)
                val txMonth = FinancialCycle.cycleMonthForDate(exp.occurredAt, cycleConfig)
                val startMonth = txMonth.plusMonths(-(num - 1))
                val endMonth = startMonth.plusMonths(total - 1)
                if (endMonth < currentMonth) return@forEach

                val alreadyTracked =
                    existingNormNames.any { (existingName, existingAmount) ->
                        (existingName == normName || existingName.contains(normName) || normName.contains(existingName)) &&
                            abs(existingAmount - exp.amountCents) <= 200L
                    }
                if (alreadyTracked) return@forEach

                val remaining =
                    ((endMonth.year - currentMonth.year) * 12 + (endMonth.month - currentMonth.month) + 1)
                        .coerceIn(1, total)
                val key = "$normName|$total|${exp.amountCents}"
                if (key !in bestByKey) {
                    bestByKey[key] =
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
                        )
                }
            }
        return bestByKey.values.toList()
    }

    fun computeOpenCardBills(
        cards: List<CreditCard>,
        expenses: List<Expense>,
        openFinanceAccounts: List<OpenFinanceAccount>,
        today: LocalDate,
        creditBills: List<OpenFinanceCreditBill> = emptyList(),
        selectedMonth: YearMonth = FinancialCycle.cycleMonthForDate(today, FinancialCycleConfig()),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): List<OpenCardBillSummary> {
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(selectedMonth, cycleConfig)
        val creditAccountByCardId =
            openFinanceAccounts
                .filter { it.enabled && it.type == OpenFinanceAccountType.CREDIT && it.mappedCreditCardId != null }
                .associateBy { it.mappedCreditCardId!! }
        val billsByAccountId = creditBills.groupBy { it.accountId }
        val activeCards = cards.filter { it.active }
        val cardNameCounts = activeCards.groupingBy { normalizeTransactionText(it.name) }.eachCount()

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

            val hasScheduleEvidence =
                matchedBill != null ||
                    latestBill != null ||
                    linkedAccount == null ||
                    linkedAccount.creditClosingDay != null ||
                    linkedAccount.creditDueDay != null ||
                    cycleSpend > 0L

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
                        .flatMap { it.payments }
                        .filter { it.paymentDate >= windowStart && it.paymentDate <= windowEnd }
                } else {
                    matchedBill?.payments.orEmpty()
                }
            val paidInWindowCents = windowPayments.sumOf { it.amountCents }
            val hasFullPayment =
                matchedBill?.hasFullPaymentFlag == true ||
                    windowPayments.any { it.valueType.equals("FULL_PAYMENT", ignoreCase = true) }

            val openBillAmount = matchedBill?.totalAmountCents?.takeIf { it > 0L }
            val referenceAmount = openBillAmount ?: cycleSpend
            val zeroedClosedBill =
                matchedBill != null &&
                    matchedBill.totalAmountCents == 0L &&
                    (matchedBill.closingDate ?: matchedBill.dueDate) <= today &&
                    (cycleSpend > 0L || paidInWindowCents > 0L)
            val isPaid =
                (referenceAmount > 0L && (hasFullPayment || paidInWindowCents >= (referenceAmount * 95L) / 100L)) ||
                    zeroedClosedBill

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
                closingDate = billClosingDate,
                dueDate = billDueDate,
                paidAmountCents = paidInWindowCents,
                isPaid = isPaid,
            )
        }
    }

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

    private const val MIN_PACE_DRIFT_DAYS = 3
    private const val BILL_PAYMENT_WINDOW_DAYS = 10
    private const val MIN_RECURRING_BILL_CENTS = 1_500L
    private val GENERIC_NON_RECURRING_DESCRIPTIONS =
        setOf("pix", "transferencia", "pagamento", "compra", "debito", "saque", "uber", "ifood", "mercado")
}
