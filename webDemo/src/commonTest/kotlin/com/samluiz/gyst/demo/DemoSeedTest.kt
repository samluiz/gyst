package com.samluiz.gyst.demo

import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.ForecastMonth
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.repository.listForCycle
import com.samluiz.gyst.domain.usecase.ComputeCashFlowForecastUseCase
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import com.samluiz.gyst.domain.usecase.ReplanScenario
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.simulateReplan
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class DemoSeedTest {
    @Test
    fun everyOpeningDateShowsAMidCycleMonthWithBillsStillToPay() =
        runTest {
            everyDayOfALeapAndACommonYear().forEach { today ->
                val demo = seededDemo(today)
                val (elapsed, total) = FinancialCycle.elapsedAndTotalDays(demo.cycle, today, demo.config)
                assertTrue(elapsed >= 7 && total - elapsed >= 4, "$today opens on day $elapsed of $total")

                val due = demo.ledger.schedule.listForCycle(demo.cycle, demo.config).filter { it.status == ScheduleStatus.DUE }
                assertEquals(6, due.size, "$today")
                assertTrue(due.all { it.dueDate > today }, "$today has overdue bills")
                assertTrue(demo.ledger.expenses.listAll().all { it.occurredAt <= today }, "$today has expenses in the future")
                val currentCycleExpenses = demo.ledger.expenses.byDateRange(FinancialCycle.bounds(demo.cycle, demo.config).first, today)
                assertTrue(currentCycleExpenses.size >= 6, "$today lists only ${currentCycleExpenses.size} expenses")
            }
        }

    @Test
    fun summaryAndForecastAgreeOnTheCurrentAndNextCycles() =
        runTest {
            everyDayOfALeapAndACommonYear().filter { it.day % 5 == 0 }.forEach { today ->
                val demo = seededDemo(today)
                val forecast = demo.forecast()
                assertEquals(12, forecast.size)
                assertTrue(forecast.all { it.expectedFreeBalanceCents > 0L }, "$today projects a negative month")
                listOf(0, 1, 2).forEach { offset ->
                    assertEquals(
                        demo.summary(offset).remainingTotalCents,
                        forecast[offset].expectedFreeBalanceCents,
                        "$today, cycle +$offset",
                    )
                }
            }
        }

    @Test
    fun simulatedPurchaseIsSpreadOverTheForecastWithoutTouchingTheLedger() =
        runTest {
            val demo = seededDemo(LocalDate(2027, 3, 18))
            val before = demo.forecast()
            val result = simulateReplan(demo.summary(0), before, ReplanScenario(extraExpenseCents = 300_000L, installments = 6), 18)

            assertEquals(List(6) { -50_000L } + List(6) { 0L }, result.months.map { it.deltaCents })
            assertEquals(before, demo.forecast())
        }

    @Test
    fun switchingLanguageRelabelsSeededRowsAndKeepsWhatTheVisitorTyped() =
        runTest {
            val demo = seededDemo(LocalDate(2027, 3, 18))
            val typed = demo.ledger.expenses.listAll().first().copy(id = "typed", note = "Presente da Ana", merchant = null)
            demo.ledger.expenses.upsert(typed)

            assertTrue(demo.ledger.switchLabelsTo(LANGUAGE_EN))

            val expenses = demo.ledger.expenses.listAll()
            assertEquals("Presente da Ana", expenses.first { it.id == "typed" }.note)
            assertTrue(expenses.filter { it.id != "typed" }.all { row -> DemoLabel.entries.any { it.en == row.note } })
            assertTrue(demo.ledger.categories.list().any { it.name == "Groceries" })

            assertTrue(demo.ledger.switchLabelsTo(LANGUAGE_PT))
            val relabelled = demo.ledger.expenses.listAll().filter { it.id != "typed" }
            assertTrue(relabelled.all { row -> DemoLabel.entries.any { it.pt == row.note } })
        }

    private class SeededDemo(
        val ledger: InMemoryLedger,
        private val today: LocalDate,
        private val now: Instant,
    ) {
        val config = demoCycleConfig(today)
        val cycle = FinancialCycle.cycleMonthForDate(today, config)

        suspend fun summary(offset: Int): MonthlySummary =
            ComputeMonthlySummaryUseCase(
                ledger.budgets,
                ledger.expenses,
                ledger.schedule,
                ledger.incomes,
                now = { now },
                plannedIncomeRepository = ledger.plannedIncomes,
            )(cycle.plusMonths(offset), config, GOAL_PERCENT_BPS)

        suspend fun forecast(): List<ForecastMonth> =
            ComputeCashFlowForecastUseCase(
                ledger.budgets,
                ledger.schedule,
                ledger.recurringExpenses,
                ledger.expenses,
                ledger.incomes,
                ledger.plannedIncomes,
                now = { now },
            )(today, 12, config, goalAllocationPercentBps = GOAL_PERCENT_BPS)
    }

    private suspend fun seededDemo(today: LocalDate): SeededDemo {
        val now = today.atTime(LocalTime(12, 0)).toInstant(TimeZone.currentSystemDefault())
        val ledger = InMemoryLedger(labelLanguage = LANGUAGE_PT, now = { now })
        DemoSeed(ledger, today, now, LANGUAGE_PT).populate()
        val demo = SeededDemo(ledger, today, now)
        // The store extends bill schedules over the forecast horizon when it starts.
        ledger.subscriptions.listActive().forEach { bill ->
            UpsertSubscriptionUseCase(ledger.subscriptions, ledger.schedule)(bill, 24, demo.cycle, persistSubscription = false)
        }
        return demo
    }

    private fun everyDayOfALeapAndACommonYear(): List<LocalDate> = List(731) { LocalDate(2027, 1, 1).plus(DatePeriod(days = it)) }

    private companion object {
        const val GOAL_PERCENT_BPS = 1_500
    }
}
