package com.samluiz.gyst.domain

import com.samluiz.gyst.domain.export.LedgerCsvExporter
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.ForecastMonth
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.usecase.ReplanScenario
import com.samluiz.gyst.domain.usecase.simulateReplan
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class ReplanAndExportTest {
    @Test
    fun replanSimulatorDistributesUnexpectedExpenseAcrossInstallmentsAndAppliesCuts() {
        val summary =
            MonthlySummary(
                yearMonth = YearMonth(2026, 7),
                totalIncomeCents = 500_000L,
                plannedTotalCents = 0L,
                spentTotalCents = 200_000L,
                remainingTotalCents = 200_000L,
                commitmentsCents = 100_000L,
                perCategory = emptyList(),
            )
        val forecast =
            listOf(
                ForecastMonth(YearMonth(2026, 7), 500_000L, 0L, 100_000L, 0L, 300_000L, 200_000L),
                ForecastMonth(YearMonth(2026, 8), 500_000L, 0L, 100_000L, 0L, 100_000L, 400_000L),
                ForecastMonth(YearMonth(2026, 9), 500_000L, 0L, 100_000L, 0L, 100_000L, 400_000L),
                ForecastMonth(YearMonth(2026, 10), 500_000L, 0L, 100_000L, 0L, 100_000L, 400_000L),
            )

        val result =
            simulateReplan(
                summary = summary,
                forecast = forecast,
                scenario =
                    ReplanScenario(
                        extraExpenseCents = 90_000L,
                        installments = 3,
                        monthlyReductionCents = 10_000L,
                        extraIncomeCents = 50_000L,
                    ),
                remainingDaysInMonth = 10,
            )

        // Month 0: 200_000 - 30_000 + 10_000 + 50_000 = 230_000
        assertEquals(230_000L, result.currentMonthSimulatedFreeCents)
        assertEquals(20_000L, result.baselineDailySafeCents)
        assertEquals(23_000L, result.simulatedDailySafeCents)
        // Month 1 & 2: 400_000 - 30_000 + 10_000 = 380_000
        assertEquals(380_000L, result.months[1].simulatedFreeCents)
        assertEquals(380_000L, result.months[2].simulatedFreeCents)
        // Month 3 (after 3x ends): 400_000 + 10_000 = 410_000
        assertEquals(410_000L, result.months[3].simulatedFreeCents)
        assertEquals(YearMonth(2026, 7), result.tightestMonth?.yearMonth)
    }

    @Test
    fun ledgerCsvExporterProducesEscapedUtf8CsvWithExpensesAndInflows() {
        val categories = listOf(Category("cat-1", "Alimentação", CategoryType.VARIABLE))
        val cards = listOf(CreditCard("card-1", "Nubank", 25, 5, true))
        val expenses =
            listOf(
                Expense(
                    id = "e1",
                    occurredAt = LocalDate(2026, 7, 10),
                    amountCents = 4_590L,
                    categoryId = "cat-1",
                    note = "Mercado, Centro",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = Instant.parse("2026-07-10T10:00:00Z"),
                    creditCardId = "card-1",
                ),
            )
        val incomes =
            listOf(
                IncomeEntry(
                    id = "i1",
                    receivedAt = LocalDate(2026, 7, 5),
                    amountCents = 500_000L,
                    description = "Salario",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-07-05T08:00:00Z"),
                ),
            )

        val csv = LedgerCsvExporter.formatCsv(expenses, incomes, categories, cards)
        assertTrue(csv.startsWith("\uFEFFdate,type,description,category,payment_method,credit_card,amount"))
        assertTrue(csv.contains("2026-07-10,EXPENSE,\"Mercado, Centro\",Alimentação,CREDIT,Nubank,-45.90"))
        assertTrue(csv.contains("2026-07-05,INCOME,Salario,,,,5000.00"))
    }
}
