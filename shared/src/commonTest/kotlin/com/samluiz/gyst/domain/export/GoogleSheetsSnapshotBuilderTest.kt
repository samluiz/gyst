package com.samluiz.gyst.domain.export

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.ForecastMonth
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class GoogleSheetsSnapshotBuilderTest {
    @Test
    fun buildsFullHistoryFourTabPortugueseWorkbookWithExactCentsAndFormulas() {
        val categories = listOf(Category("cat-food", "Alimentação", CategoryType.VARIABLE))
        val cards = listOf(CreditCard("card-nu", "Nubank", 25, 5, true))
        val expenses =
            listOf(
                Expense(
                    id = "e1",
                    occurredAt = LocalDate(2026, 7, 10),
                    amountCents = 4_590L,
                    categoryId = "cat-food",
                    note = "Mercado Central",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = Instant.parse("2026-07-10T10:00:00Z"),
                    creditCardId = "card-nu",
                ),
            )
        val incomes =
            listOf(
                IncomeEntry(
                    id = "i1",
                    receivedAt = LocalDate(2026, 7, 5),
                    amountCents = 500_000L,
                    description = "Salário",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-07-05T08:00:00Z"),
                ),
            )
        val subscriptions =
            listOf(
                Subscription("s1", "Internet", 12_990L, 10, "cat-food", true, YearMonth(2026, 1)),
            )
        val installments =
            listOf(
                InstallmentPlan(
                    id = "inst-1",
                    name = "Notebook",
                    totalInstallments = 10,
                    totalAmountCents = 300_000L,
                    monthlyAmountCents = 30_000L,
                    startYearMonth = YearMonth(2026, 3),
                    endYearMonth = YearMonth(2026, 12),
                    categoryId = "cat-food",
                    active = true,
                ),
            )
        val summaries =
            listOf(
                MonthlySummary(
                    yearMonth = YearMonth(2026, 7),
                    totalIncomeCents = 500_000L,
                    plannedTotalCents = 0L,
                    spentTotalCents = 4_590L,
                    remainingTotalCents = 452_420L,
                    commitmentsCents = 42_990L,
                    perCategory = emptyList(),
                ),
            )
        val forecast =
            listOf(
                ForecastMonth(YearMonth(2026, 7), 500_000L, 0L, 42_990L, 0L, 47_580L, 452_420L),
            )

        val workbook =
            GoogleSheetsSnapshotBuilder.build(
                expenses = expenses,
                incomes = incomes,
                categories = categories,
                creditCards = cards,
                subscriptions = subscriptions,
                installments = installments,
                monthlySummaries = summaries,
                forecast = forecast,
                languageCode = "pt",
            )

        assertEquals("Gyst — Finanças", workbook.title)
        assertEquals(listOf("Resumo", "Lançamentos", "Compromissos", "Projeção 12M"), workbook.tabs.map { it.title })

        val summaryRow = workbook.tabs[0].rows[1]
        assertEquals(SheetCell.Text("2026-07"), summaryRow[0])
        assertEquals(SheetCell.CurrencyCents(500_000L), summaryRow[1])
        assertEquals(SheetCell.Formula("=IF(B2>0,E2/B2,0)"), summaryRow[5])

        val transactions = workbook.tabs[1].rows
        assertEquals(3, transactions.size) // header + 1 expense + 1 income
        assertEquals(SheetCell.Text("Nubank"), transactions[1][6])
        assertEquals(SheetCell.CurrencyCents(-4_590L), transactions[1][7])
        assertEquals(SheetCell.CurrencyCents(500_000L), transactions[2][7])

        val commitments = workbook.tabs[2].rows
        assertEquals(3, commitments.size) // header + 1 sub + 1 installment
        assertEquals(SheetCell.CurrencyCents(12_990L), commitments[1][3])
        assertEquals(SheetCell.CurrencyCents(30_000L), commitments[2][3])
    }

    @Test
    fun formatsExactDecimalLiteralsWithoutFloatingPoint() {
        assertEquals("0.00", centsToExactDecimalLiteral(0L))
        assertEquals("5000.00", centsToExactDecimalLiteral(500_000L))
        assertEquals("-45.90", centsToExactDecimalLiteral(-4_590L))
        assertEquals("-0.05", centsToExactDecimalLiteral(-5L))
    }
}
