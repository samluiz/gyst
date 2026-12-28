package com.samluiz.gyst.domain.model

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SuggestedEntryDateTest {
    private val calendar = FinancialCycleConfig()
    private val day20 = FinancialCycleConfig(BudgetCycleMode.CUSTOM_DAY, customDay = 20)

    @Test
    fun usesTodayWhenOpenCycleStartedInThePreviousYear() {
        assertSuggested("2026-12-28", YearMonth(2027, 1), today = "2026-12-28", day20)
        assertSuggested("2027-01-19", YearMonth(2027, 1), today = "2027-01-19", day20)
    }

    @Test
    fun calendarCycleKeepsDayAndClampsShortMonths() {
        assertSuggested("2026-12-28", YearMonth(2026, 12), today = "2026-12-28", calendar)
        assertSuggested("2027-01-28", YearMonth(2027, 1), today = "2026-12-28", calendar)
        assertSuggested("2027-02-28", YearMonth(2027, 2), today = "2026-12-31", calendar)
        assertSuggested("2028-02-29", YearMonth(2028, 2), today = "2026-12-31", calendar)
    }

    @Test
    fun pastAndFutureCyclesUseSameDayOnWhicheverSideOfTheMonthTurnFits() {
        assertSuggested("2026-10-28", YearMonth(2026, 11), today = "2026-12-28", day20)
        assertSuggested("2027-02-28", YearMonth(2027, 3), today = "2026-12-28", day20)
        assertSuggested("2027-03-10", YearMonth(2027, 3), today = "2026-12-10", day20)
    }

    @Test
    fun customCycleClampsMissingDayInShortMonth() {
        assertSuggested("2027-02-28", YearMonth(2027, 3), today = "2026-12-31", day20)
    }

    @Test
    fun prefersNamedMonthWhenCycleHoldsTheSameDayTwice() {
        val payday = FinancialCycleConfig(BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        assertSuggested("2026-12-28", YearMonth(2026, 12), today = "2027-01-28", payday)
    }

    @Test
    fun usesNearestLimitWhenTheDayDoesNotExistInsideTheCycle() {
        val fifthBusinessDay = FinancialCycleConfig(BudgetCycleMode.FIFTH_BUSINESS_DAY)
        val (start, end) = FinancialCycle.bounds(YearMonth(2027, 1), fifthBusinessDay)
        assertEquals(LocalDate(2027, 1, 8), start)
        assertEquals(LocalDate(2027, 2, 4), end)
        assertSuggested("2027-02-04", YearMonth(2027, 1), today = "2026-10-05", fifthBusinessDay)
        assertSuggested("2027-01-08", YearMonth(2027, 1), today = "2026-10-07", fifthBusinessDay)
    }

    @Test
    fun suggestionAlwaysBelongsToTheRequestedCycle() {
        val todays = (0..400 step 3).map { LocalDate.fromEpochDays(LocalDate(2026, 1, 1).toEpochDays() + it) }
        val configs =
            BudgetCycleMode.entries.map { FinancialCycleConfig(it, customDay = 31) } +
                (1..31).map { FinancialCycleConfig(BudgetCycleMode.CUSTOM_DAY, it) }
        configs.forEach { config ->
            (0..14).map { YearMonth(2026, 1).plusMonths(it) }.forEach { cycle ->
                val (start, end) = FinancialCycle.bounds(cycle, config)
                todays.forEach { today ->
                    val date = FinancialCycle.suggestedEntryDate(cycle, today, config)
                    assertTrue(date in start..end, "$date outside $cycle ($start..$end) for $today, $config")
                }
            }
        }
    }

    private fun assertSuggested(
        expected: String,
        cycle: YearMonth,
        today: String,
        config: FinancialCycleConfig,
    ) = assertEquals(LocalDate.parse(expected), FinancialCycle.suggestedEntryDate(cycle, LocalDate.parse(today), config))
}
