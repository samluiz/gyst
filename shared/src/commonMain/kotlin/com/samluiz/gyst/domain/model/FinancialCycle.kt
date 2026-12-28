package com.samluiz.gyst.domain.model

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

/**
 * Brazilian national & FEBRABAN banking holidays (fixed + movable Gregorian Easter-based holidays),
 * used to compute exact business-day payday cycles (e.g. penultimate business day, 5th business day).
 */
object BrazilianHolidays {
    fun holidaysForYear(year: Int): Set<LocalDate> {
        val easter = gregorianEasterSunday(year)
        return setOf(
            // Fixed Brazilian national holidays: Jan 1, Apr 21, May 1, Sep 7, Oct 12, Nov 2, Nov 15, Nov 20, Dec 25
            LocalDate(year, 1, 1),
            LocalDate(year, 4, 21),
            LocalDate(year, 5, 1),
            LocalDate(year, 9, 7),
            LocalDate(year, 10, 12),
            LocalDate(year, 11, 2),
            LocalDate(year, 11, 15),
            LocalDate(year, 11, 20),
            LocalDate(year, 12, 25),
            // Movable FEBRABAN / national banking holidays: Carnival Mon/Tue, Good Friday, Corpus Christi
            easter.minus(DatePeriod(days = 48)),
            easter.minus(DatePeriod(days = 47)),
            easter.minus(DatePeriod(days = 2)),
            easter.plus(DatePeriod(days = 60)),
        )
    }

    fun isHoliday(date: LocalDate): Boolean = date in holidaysForYear(date.year)

    fun isBusinessDay(date: LocalDate): Boolean {
        val dow = date.dayOfWeek
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false
        return !isHoliday(date)
    }

    /** Returns the Nth Brazilian business day of [yearMonth] (1-indexed, e.g. 5 for 5th business day). */
    fun nthBusinessDay(
        yearMonth: YearMonth,
        n: Int,
    ): LocalDate {
        require(n >= 1)
        val lastDay = daysInMonth(yearMonth.year, yearMonth.month)
        var count = 0
        var lastFound = LocalDate(yearMonth.year, yearMonth.month, 1)
        for (day in 1..lastDay) {
            val candidate = LocalDate(yearMonth.year, yearMonth.month, day)
            if (isBusinessDay(candidate)) {
                count++
                lastFound = candidate
                if (count == n) return candidate
            }
        }
        return lastFound
    }

    /** Returns the last Brazilian business day of [yearMonth]. */
    fun lastBusinessDay(yearMonth: YearMonth): LocalDate {
        val lastDay = daysInMonth(yearMonth.year, yearMonth.month)
        for (day in lastDay downTo 1) {
            val candidate = LocalDate(yearMonth.year, yearMonth.month, day)
            if (isBusinessDay(candidate)) return candidate
        }
        return LocalDate(yearMonth.year, yearMonth.month, lastDay)
    }

    /**
     * Returns the penultimate (second-to-last) Brazilian business day of [yearMonth].
     * Example: Nov 2026 -> Nov 30 (Mon) is last business day, Nov 27 (Fri) is penultimate business day.
     */
    fun penultimateBusinessDay(yearMonth: YearMonth): LocalDate {
        val lastDay = daysInMonth(yearMonth.year, yearMonth.month)
        var found = 0
        for (day in lastDay downTo 1) {
            val candidate = LocalDate(yearMonth.year, yearMonth.month, day)
            if (isBusinessDay(candidate)) {
                found++
                if (found == 2) return candidate
            }
        }
        return LocalDate(yearMonth.year, yearMonth.month, 1)
    }

    /**
     * Returns [date] if it is a Brazilian business day, otherwise walks backwards to the nearest
     * preceding business day (standard Brazilian payroll anticipation rule).
     */
    fun previousOrSameBusinessDay(date: LocalDate): LocalDate {
        var cursor = date
        repeat(10) {
            if (isBusinessDay(cursor)) return cursor
            cursor = cursor.minus(DatePeriod(days = 1))
        }
        return date
    }

    /** Anonymous Gregorian algorithm (Meeus/Jones/Butcher) for Easter Sunday. */
    internal fun gregorianEasterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate(year, month, day)
    }

    internal fun daysInMonth(
        year: Int,
        month: Int,
    ): Int =
        when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
            else -> 30
        }
}

object FinanceSettingKeys {
    const val CYCLE_MODE = "finance.cycle_mode"
    const val CYCLE_CUSTOM_DAY = "finance.cycle_custom_day"
    const val INCLUDE_REFUNDS_AS_INCOME = "finance.include_refunds_as_income"
}

enum class BudgetCycleMode(val id: String) {
    CALENDAR_MONTH("calendar_month"),
    PENULTIMATE_BUSINESS_DAY("penultimate_business_day"),
    LAST_BUSINESS_DAY("last_business_day"),
    LAST_CALENDAR_DAY("last_calendar_day"),
    FIFTH_BUSINESS_DAY("fifth_business_day"),
    DAY_25_BUSINESS("day_25_business"),
    DAY_20_BUSINESS("day_20_business"),
    DAY_15_BUSINESS("day_15_business"),
    DAY_10_BUSINESS("day_10_business"),
    DAY_5_BUSINESS("day_5_business"),
    CUSTOM_DAY("custom_day"),
    ;

    companion object {
        fun fromId(raw: String?): BudgetCycleMode = entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CALENDAR_MONTH
    }
}

data class FinancialCycleConfig(
    val mode: BudgetCycleMode = BudgetCycleMode.CALENDAR_MONTH,
    val customDay: Int = 1,
) {
    val isCustomCycle: Boolean
        get() = mode != BudgetCycleMode.CALENDAR_MONTH
}

/**
 * Pure domain resolver mapping logical budget/salary cycles (`YearMonth`) to concrete inclusive
 * date ranges `[startDate, endDate]`.
 *
 * End-of-month paydays (penultimate business day, last business day, last day, day 20/25, or
 * custom day >= 20) anchor Cycle `M` starting at the payday of month `M - 1` so the salary paid
 * at the end of `M - 1` and all bills paid across the month boundary belong cleanly to Cycle `M`.
 * Early-month paydays (5th business day, day 5/10/15, custom day < 20) anchor Cycle `M` starting
 * at the payday of month `M`.
 */
object FinancialCycle {
    fun cycleStartDate(
        yearMonth: YearMonth,
        config: FinancialCycleConfig,
    ): LocalDate =
        when (config.mode) {
            BudgetCycleMode.CALENDAR_MONTH -> LocalDate(yearMonth.year, yearMonth.month, 1)
            BudgetCycleMode.PENULTIMATE_BUSINESS_DAY ->
                BrazilianHolidays.penultimateBusinessDay(yearMonth.plusMonths(-1))
            BudgetCycleMode.LAST_BUSINESS_DAY ->
                BrazilianHolidays.lastBusinessDay(yearMonth.plusMonths(-1))
            BudgetCycleMode.LAST_CALENDAR_DAY -> {
                val prev = yearMonth.plusMonths(-1)
                LocalDate(prev.year, prev.month, BrazilianHolidays.daysInMonth(prev.year, prev.month))
            }
            BudgetCycleMode.FIFTH_BUSINESS_DAY ->
                BrazilianHolidays.nthBusinessDay(yearMonth, 5)
            BudgetCycleMode.DAY_25_BUSINESS ->
                fixedBusinessPayday(yearMonth.plusMonths(-1), 25)
            BudgetCycleMode.DAY_20_BUSINESS ->
                fixedBusinessPayday(yearMonth.plusMonths(-1), 20)
            BudgetCycleMode.DAY_15_BUSINESS ->
                fixedBusinessPayday(yearMonth, 15)
            BudgetCycleMode.DAY_10_BUSINESS ->
                fixedBusinessPayday(yearMonth, 10)
            BudgetCycleMode.DAY_5_BUSINESS ->
                fixedBusinessPayday(yearMonth, 5)
            BudgetCycleMode.CUSTOM_DAY -> {
                val day = config.customDay.coerceIn(1, 31)
                val anchorMonth = if (day >= 20) yearMonth.plusMonths(-1) else yearMonth
                val clamped = day.coerceAtMost(BrazilianHolidays.daysInMonth(anchorMonth.year, anchorMonth.month))
                LocalDate(anchorMonth.year, anchorMonth.month, clamped)
            }
        }

    fun bounds(
        yearMonth: YearMonth,
        config: FinancialCycleConfig = FinancialCycleConfig(),
    ): Pair<LocalDate, LocalDate> {
        if (config.mode == BudgetCycleMode.CALENDAR_MONTH) {
            val lastDay = BrazilianHolidays.daysInMonth(yearMonth.year, yearMonth.month)
            return LocalDate(yearMonth.year, yearMonth.month, 1) to LocalDate(yearMonth.year, yearMonth.month, lastDay)
        }
        val start = cycleStartDate(yearMonth, config)
        val nextStart = cycleStartDate(yearMonth.plusMonths(1), config)
        val end = nextStart.minus(DatePeriod(days = 1))
        return start to end
    }

    /** Resolves which logical financial cycle (`YearMonth`) contains [date]. */
    fun cycleMonthForDate(
        date: LocalDate,
        config: FinancialCycleConfig = FinancialCycleConfig(),
    ): YearMonth {
        val base = YearMonth.fromDate(date)
        if (config.mode == BudgetCycleMode.CALENDAR_MONTH) return base
        val candidates = listOf(base.plusMonths(-1), base, base.plusMonths(1))
        for (candidate in candidates) {
            val (start, end) = bounds(candidate, config)
            if (date >= start && date <= end) return candidate
        }
        return base
    }

    /**
     * Suggests a date for a new entry in cycle [yearMonth]: [today] when the cycle contains it,
     * otherwise the same day of the month inside the cycle (clamped in short months), or the
     * nearest cycle limit when that day falls outside it.
     */
    fun suggestedEntryDate(
        yearMonth: YearMonth,
        today: LocalDate,
        config: FinancialCycleConfig = FinancialCycleConfig(),
    ): LocalDate {
        val (start, end) = bounds(yearMonth, config)
        if (today in start..end) return today
        // A cycle can hold the same day twice, so the month that names the cycle comes first.
        return listOf(yearMonth, yearMonth.plusMonths(-1), yearMonth.plusMonths(1))
            .map { LocalDate(it.year, it.month, today.day.coerceAtMost(BrazilianHolidays.daysInMonth(it.year, it.month))) }
            .minBy { abs(it.toEpochDays() - it.coerceIn(start, end).toEpochDays()) }
            .coerceIn(start, end)
    }

    /** Returns `(elapsedDays, totalDays)` for [yearMonth] relative to [today]. */
    fun elapsedAndTotalDays(
        yearMonth: YearMonth,
        today: LocalDate,
        config: FinancialCycleConfig = FinancialCycleConfig(),
    ): Pair<Int, Int> {
        val (start, end) = bounds(yearMonth, config)
        val total = (end.toEpochDays() - start.toEpochDays()).toInt().coerceAtLeast(1) + 1
        val elapsed =
            when {
                today < start -> 0
                today > end -> total
                else -> (today.toEpochDays() - start.toEpochDays()).toInt() + 1
            }
        return elapsed to total
    }

    private fun fixedBusinessPayday(
        anchorMonth: YearMonth,
        day: Int,
    ): LocalDate {
        val clamped = day.coerceAtMost(BrazilianHolidays.daysInMonth(anchorMonth.year, anchorMonth.month))
        return BrazilianHolidays.previousOrSameBusinessDay(LocalDate(anchorMonth.year, anchorMonth.month, clamped))
    }
}
