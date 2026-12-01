package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import kotlinx.datetime.LocalDate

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

data class OpenCardBillSummary(
    val cardId: String,
    val cardName: String,
    val closingDay: Int,
    val dueDay: Int,
    val cycleSpendCents: Long,
    val liveBalanceCents: Long?,
    val daysUntilClosing: Int,
    val daysUntilDue: Int,
) {
    val displayAmountCents: Long
        get() = liveBalanceCents?.takeIf { it > 0L } ?: cycleSpendCents
}

/**
 * Pure domain analytics functions (strictly [Long] cents) powering Gyst v3.0 charts,
 * category drift signals, open credit card bills, and Open Finance installment auto-detection.
 */
object FinancialAnalytics {
    private val INSTALLMENT_REGEX = Regex("(?:\\((\\d{1,2})/(\\d{1,2})\\)|\\b(\\d{1,2})/(\\d{1,2})\\b)")

    fun computeCategoryDrift(
        currentMonthExpenses: List<Expense>,
        trailingMonthsExpenses: List<List<Expense>>,
    ): Map<String, CategoryDrift> {
        val currentByCat = currentMonthExpenses.groupBy { it.categoryId }.mapValues { (_, list) -> list.sumOf { it.amountCents } }
        val nonEmptyMonths = trailingMonthsExpenses.filter { it.isNotEmpty() }
        if (nonEmptyMonths.isEmpty()) return emptyMap()

        val result = mutableMapOf<String, CategoryDrift>()
        currentByCat.forEach { (catId, currentCents) ->
            if (currentCents <= 0L) return@forEach
            val monthTotals =
                nonEmptyMonths
                    .map { monthList -> monthList.filter { it.categoryId == catId }.sumOf { it.amountCents } }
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

    fun computeDailyBurnSeries(
        yearMonth: YearMonth,
        today: LocalDate,
        monthlyTargetCents: Long,
        currentMonthExpenses: List<Expense>,
        trailingMonthsExpenses: List<List<Expense>>,
    ): List<DailyBurnSample> {
        val lastDay = monthBounds(yearMonth).second.day
        val currentYm = YearMonth.fromDate(today)
        val actualCutoffDay =
            when {
                yearMonth < currentYm -> lastDay
                yearMonth == currentYm -> today.day.coerceIn(1, lastDay)
                else -> 0
            }

        val dailyActual = LongArray(lastDay + 1)
        currentMonthExpenses.forEach { exp ->
            val d = exp.occurredAt.day.coerceIn(1, lastDay)
            dailyActual[d] += exp.amountCents
        }

        val nonEmptyTrailing = trailingMonthsExpenses.filter { it.isNotEmpty() }
        val avgCumulative =
            if (nonEmptyTrailing.isNotEmpty()) {
                val sumByDay = LongArray(lastDay + 1)
                nonEmptyTrailing.forEach { monthExpenses ->
                    val monthDaily = LongArray(lastDay + 1)
                    monthExpenses.forEach { exp ->
                        val d = exp.occurredAt.day.coerceIn(1, lastDay)
                        monthDaily[d] += exp.amountCents
                    }
                    var running = 0L
                    for (d in 1..lastDay) {
                        running += monthDaily[d]
                        sumByDay[d] += running
                    }
                }
                LongArray(lastDay + 1) { d -> sumByDay[d] / nonEmptyTrailing.size.toLong() }
            } else {
                null
            }

        val target = monthlyTargetCents.coerceAtLeast(0L)
        var runningActual = 0L
        return (1..lastDay).map { day ->
            runningActual += dailyActual[day]
            DailyBurnSample(
                day = day,
                actualCumulativeCents = if (day <= actualCutoffDay) runningActual else null,
                idealTargetCents = (target * day.toLong()) / lastDay.toLong(),
                avgBaselineCents = avgCumulative?.get(day),
            )
        }
    }

    /**
     * Scans recent credit card expenses containing installment indicators (e.g. `Mercado Livre (3/10)`)
     * and suggests active [InstallmentPlan] entries not already tracked in [existingPlans].
     */
    fun detectOpenFinanceInstallments(
        recentExpenses: List<Expense>,
        existingPlans: List<InstallmentPlan>,
        currentMonth: YearMonth,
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
                val rawDesc = exp.displayDescription().orEmpty()
                val match = INSTALLMENT_REGEX.find(rawDesc) ?: return@forEach
                val num = (match.groupValues[1].ifBlank { match.groupValues[3] }).toIntOrNull() ?: return@forEach
                val total = (match.groupValues[2].ifBlank { match.groupValues[4] }).toIntOrNull() ?: return@forEach
                if (total < 2 || total > 48 || num < 1 || num >= total) return@forEach

                val cleanName =
                    rawDesc
                        .replace(match.value, "")
                        .replace(Regex("\\s{2,}"), " ")
                        .trim(' ', '-', '/', '(', ')')
                        .ifBlank { rawDesc }
                val normName = normalizeTransactionText(cleanName)
                val txMonth = YearMonth.fromDate(exp.occurredAt)
                val startMonth = txMonth.plusMonths(-(num - 1))
                val endMonth = startMonth.plusMonths(total - 1)
                if (endMonth < currentMonth) return@forEach

                val alreadyTracked =
                    existingNormNames.any { (existingName, existingAmount) ->
                        (existingName == normName || existingName.contains(normName) || normName.contains(existingName)) &&
                            kotlin.math.abs(existingAmount - exp.amountCents) <= 200L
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
    ): List<OpenCardBillSummary> {
        val creditAccountByCardId =
            openFinanceAccounts
                .filter { it.enabled && it.type == OpenFinanceAccountType.CREDIT && it.mappedCreditCardId != null }
                .associateBy { it.mappedCreditCardId!! }

        return cards.filter { it.active }.map { card ->
            val cycleStart = cycleStartDate(today, card.closingDay)
            val cycleSpend =
                expenses
                    .filter {
                        it.creditCardId == card.id &&
                            it.paymentMethod == PaymentMethod.CREDIT &&
                            it.occurredAt >= cycleStart &&
                            it.occurredAt <= today
                    }
                    .sumOf { it.amountCents }
            val nextClosing = nextOccurrenceOfDay(today, card.closingDay)
            val nextDue = nextOccurrenceOfDay(today, card.dueDay)
            val liveBalance = creditAccountByCardId[card.id]?.balanceCents?.let { kotlin.math.abs(it) }
            OpenCardBillSummary(
                cardId = card.id,
                cardName = card.name,
                closingDay = card.closingDay,
                dueDay = card.dueDay,
                cycleSpendCents = cycleSpend,
                liveBalanceCents = liveBalance,
                daysUntilClosing = (nextClosing.toEpochDays() - today.toEpochDays()).toInt().coerceAtLeast(0),
                daysUntilDue = (nextDue.toEpochDays() - today.toEpochDays()).toInt().coerceAtLeast(0),
            )
        }
    }

    private fun cycleStartDate(
        today: LocalDate,
        closingDay: Int,
    ): LocalDate {
        val currentMonth = YearMonth.fromDate(today)
        val thisMonthCloseDay = closingDay.coerceAtMost(monthBounds(currentMonth).second.day)
        return if (today.day > thisMonthCloseDay) {
            LocalDate(currentMonth.year, currentMonth.month, thisMonthCloseDay)
        } else {
            val prevMonth = currentMonth.plusMonths(-1)
            val prevCloseDay = closingDay.coerceAtMost(monthBounds(prevMonth).second.day)
            LocalDate(prevMonth.year, prevMonth.month, prevCloseDay)
        }
    }

    private fun nextOccurrenceOfDay(
        today: LocalDate,
        dayOfMonth: Int,
    ): LocalDate {
        val currentMonth = YearMonth.fromDate(today)
        val clampedCurrent = dayOfMonth.coerceAtMost(monthBounds(currentMonth).second.day)
        return if (today.day <= clampedCurrent) {
            LocalDate(currentMonth.year, currentMonth.month, clampedCurrent)
        } else {
            val nextMonth = currentMonth.plusMonths(1)
            val clampedNext = dayOfMonth.coerceAtMost(monthBounds(nextMonth).second.day)
            LocalDate(nextMonth.year, nextMonth.month, clampedNext)
        }
    }
}
