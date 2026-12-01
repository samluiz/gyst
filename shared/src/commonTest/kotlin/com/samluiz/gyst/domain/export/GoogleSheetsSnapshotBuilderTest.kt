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
    fun buildsDesignedFiveTabWorkbookFilteringEmptyMonthsAndFixingInstallmentStatus() {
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
                    id = "inst-active",
                    name = "Notebook",
                    totalInstallments = 10,
                    totalAmountCents = 300_000L,
                    monthlyAmountCents = 30_000L,
                    startYearMonth = YearMonth(2026, 3),
                    endYearMonth = YearMonth(2026, 12),
                    categoryId = "cat-food",
                    active = true,
                ),
                InstallmentPlan(
                    id = "inst-done",
                    name = "Forno",
                    totalInstallments = 2,
                    totalAmountCents = 50_000L,
                    monthlyAmountCents = 25_000L,
                    startYearMonth = YearMonth(2026, 4),
                    endYearMonth = YearMonth(2026, 5),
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
                // Completely empty month should be omitted from Summary tab
                MonthlySummary(
                    yearMonth = YearMonth(2025, 8),
                    totalIncomeCents = 0L,
                    plannedTotalCents = 0L,
                    spentTotalCents = 0L,
                    remainingTotalCents = 0L,
                    commitmentsCents = 0L,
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
                currentMonth = YearMonth(2026, 7),
                generatedAtLabel = "2026-07-15 12:00",
                languageCode = "pt",
            )

        assertEquals("Gyst — Finanças", workbook.title)
        assertEquals(
            listOf("Resumo", "Lançamentos", "Categorias", "Compromissos", "Projeção 12M"),
            workbook.tabs.map { it.title },
        )

        val summaryTab = workbook.tabs[0]
        assertEquals(6, summaryTab.headerRowIndex)
        // 7 top rows (banner + subtitle + blank + kpi label + kpi value + blank + header) + 1 non-empty month + 1 total
        assertEquals(9, summaryTab.rows.size)
        val firstMonthRow = summaryTab.rows[7]
        assertEquals(SheetCell.MonthDate(YearMonth(2026, 7)), firstMonthRow[0])
        assertEquals(SheetCell.CurrencyCents(500_000L), firstMonthRow[1])
        assertEquals(SheetCell.Formula("=IF(B8>0,E8/B8,0)"), firstMonthRow[5])

        val transactions = workbook.tabs[1].rows
        assertEquals(3, transactions.size) // header + 1 expense + 1 income
        assertEquals(SheetCell.FullDate(LocalDate(2026, 7, 10)), transactions[1][0])
        assertEquals(SheetCell.Text("Nubank"), transactions[1][6])
        assertEquals(SheetCell.CurrencyCents(-4_590L), transactions[1][7])
        assertEquals(SheetCell.CurrencyCents(500_000L), transactions[2][7])

        val categoriesTab = workbook.tabs[2]
        assertEquals(3, categoriesTab.rows.size) // header + 1 category + total
        assertEquals(SheetCell.Text("Alimentação"), categoriesTab.rows[1][0])
        assertEquals(SheetCell.Formula("=IF(C\$3>0,C2/C\$3,0)"), categoriesTab.rows[1][3])

        val commitments = workbook.tabs[3].rows
        // header + 1 active sub + 1 active inst + 1 completed inst + total active row
        assertEquals(5, commitments.size)
        assertEquals(SheetCell.Text("Ativo"), commitments[1][7])
        assertEquals(SheetCell.Text("Ativo"), commitments[2][7])
        assertEquals(SheetCell.Text("Concluído"), commitments[3][7])
    }

    @Test
    fun formatsExactDecimalLiteralsAndSheetsSerialDates() {
        assertEquals("0.00", centsToExactDecimalLiteral(0L))
        assertEquals("5000.00", centsToExactDecimalLiteral(500_000L))
        assertEquals("-45.90", centsToExactDecimalLiteral(-4_590L))
        assertEquals("-0.05", centsToExactDecimalLiteral(-5L))
        assertEquals(46357L, localDateToSheetsSerial(LocalDate(2026, 12, 1)))
    }
}
