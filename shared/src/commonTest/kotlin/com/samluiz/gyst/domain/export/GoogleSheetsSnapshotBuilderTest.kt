package com.samluiz.gyst.domain.export

import com.samluiz.gyst.data.sync.GoogleSheetsFormatting
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.ForecastMonth
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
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
        assertEquals(SheetCell.CurrencyCents(0L), firstMonthRow[4]) // Metas
        assertEquals(SheetCell.CurrencyCents(452_420L), firstMonthRow[5]) // Saldo Livre
        assertEquals(SheetCell.Formula.call("IF", "B8>0", "(E8+F8)/B8", "0"), firstMonthRow[6])
        assertEquals("=IF(B8>0;(E8+F8)/B8;0)", (firstMonthRow[6] as SheetCell.Formula).render(";"))
        assertEquals("=IF(B8>0,(E8+F8)/B8,0)", (firstMonthRow[6] as SheetCell.Formula).render(","))
        assertEquals(SheetCell.CurrencyCents(500_000L), firstMonthRow[7]) // Receita Planejada
        assertEquals(SheetCell.CurrencyCents(0L), firstMonthRow[8]) // Receita Realizada
        assertEquals(SheetCell.Text("Em andamento"), firstMonthRow[9]) // Status do ciclo

        val transactions = workbook.tabs[1].rows
        assertEquals(3, transactions.size) // header + 1 expense + 1 income
        assertEquals(SheetCell.FullDate(LocalDate(2026, 7, 10)), transactions[1][0])
        assertEquals(SheetCell.Text("Nubank"), transactions[1][6])
        assertEquals(SheetCell.CurrencyCents(-4_590L), transactions[1][7])
        assertEquals(SheetCell.CurrencyCents(500_000L), transactions[2][7])

        val categoriesTab = workbook.tabs[2]
        assertEquals(3, categoriesTab.rows.size) // header + 1 category + total
        assertEquals(SheetCell.Text("Alimentação"), categoriesTab.rows[1][0])
        assertEquals(SheetCell.Formula.call("IF", "C\$3>0", "C2/C\$3", "0"), categoriesTab.rows[1][3])

        val commitments = workbook.tabs[3].rows
        // header + 1 active sub + 1 active inst + 1 completed inst + total active row
        assertEquals(5, commitments.size)
        assertEquals(SheetCell.Text("Ativo"), commitments[1][7])
        assertEquals(SheetCell.Text("Ativo"), commitments[2][7])
        assertEquals(SheetCell.Text("Concluído"), commitments[3][7])
        assertEquals(
            "=SUMIF(H2:H4;\"Ativo\";D2:D4)",
            (commitments[4][3] as SheetCell.Formula).render(";"),
        )
    }

    @Test
    fun formatsExactDecimalLiteralsAndSheetsSerialDates() {
        assertEquals("0.00", centsToExactDecimalLiteral(0L))
        assertEquals("5000.00", centsToExactDecimalLiteral(500_000L))
        assertEquals("-45.90", centsToExactDecimalLiteral(-4_590L))
        assertEquals("-0.05", centsToExactDecimalLiteral(-5L))
        assertEquals(46357L, localDateToSheetsSerial(LocalDate(2026, 12, 1)))
    }

    @Test
    fun conditionalFormatRulesNeverSetUnsupportedFontFamilyOrFontSize() {
        val tab =
            ManagedSheetTab(
                role = SheetTabRole.SUMMARY,
                title = "Resumo",
                tabColor = SheetRgbColor(0.1, 0.1, 0.1),
                headerRowIndex = 6,
                rows = List(9) { List(6) { SheetCell.Text("x") } },
                totalRowIndex = 8,
                currencyColumnIndices = setOf(1, 2, 3, 4),
                percentColumnIndices = setOf(5),
                signedBalanceColumnIndex = 4,
            )
        val requests =
            buildJsonArray {
                GoogleSheetsFormatting.appendTabEnhancementRequests(this, sheetId = 1, tab = tab, pt = true)
            }
        val conditionalRules = requests.filter { "addConditionalFormatRule" in it.jsonObject }
        assertTrue(conditionalRules.isNotEmpty())
        conditionalRules.forEach { req ->
            val serialized = req.toString()
            assertFalse(serialized.contains("fontFamily"), "fontFamily is invalid inside conditional format rules")
            assertFalse(serialized.contains("fontSize"), "fontSize is invalid inside conditional format rules")
        }
    }

    @Test
    fun emitsValidSheetsBatchPayloadsForDataAndCharts() {
        val summaryTab =
            ManagedSheetTab(
                role = SheetTabRole.SUMMARY,
                title = "Resumo",
                tabColor = SheetRgbColor(0.1, 0.1, 0.1),
                headerRowIndex = 6,
                rows =
                    List(7) { List(7) { SheetCell.Text("hdr") } } +
                        listOf(
                            listOf(
                                SheetCell.MonthDate(YearMonth(2026, 7)),
                                SheetCell.CurrencyCents(500_000L),
                                SheetCell.CurrencyCents(4_590L),
                                SheetCell.CurrencyCents(0L),
                                SheetCell.CurrencyCents(50_000L),
                                SheetCell.CurrencyCents(445_410L),
                                SheetCell.Formula.call("IF", "B8>0", "(E8+F8)/B8", "0"),
                            ),
                            listOf(
                                SheetCell.MonthDate(YearMonth(2026, 6)),
                                SheetCell.CurrencyCents(400_000L),
                                SheetCell.CurrencyCents(10_000L),
                                SheetCell.CurrencyCents(0L),
                                SheetCell.CurrencyCents(0L),
                                SheetCell.CurrencyCents(390_000L),
                                SheetCell.Formula.call("IF", "B9>0", "(E9+F9)/B9", "0"),
                            ),
                            List(7) { SheetCell.Text("Total") },
                        ),
                totalRowIndex = 9,
                currencyColumnIndices = setOf(1, 2, 3, 4, 5),
                percentColumnIndices = setOf(6),
                monthDateColumnIndices = setOf(0),
                signedBalanceColumnIndex = 5,
            )
        val categoriesTab =
            ManagedSheetTab(
                role = SheetTabRole.CATEGORIES,
                title = "Categorias",
                tabColor = SheetRgbColor(0.3, 0.3, 0.9),
                headerRowIndex = 0,
                rows =
                    listOf(
                        List(5) { SheetCell.Text("hdr") },
                        listOf(
                            SheetCell.Text("Food"),
                            SheetCell.CurrencyCents(1_000L),
                            SheetCell.CurrencyCents(5_000L),
                            SheetCell.Formula.raw("=0.5"),
                            SheetCell.Integer(3L),
                        ),
                        listOf(
                            SheetCell.Text("Home"),
                            SheetCell.CurrencyCents(1_000L),
                            SheetCell.CurrencyCents(5_000L),
                            SheetCell.Formula.raw("=0.5"),
                            SheetCell.Integer(2L),
                        ),
                        List(5) { SheetCell.Text("Total") },
                    ),
                totalRowIndex = 3,
                currencyColumnIndices = setOf(1, 2),
                percentColumnIndices = setOf(3),
                integerColumnIndices = setOf(4),
            )

        val coreRequests =
            buildJsonArray {
                GoogleSheetsFormatting.appendTabCleanupRequests(
                    requests = this,
                    sheetId = 1,
                    existingChartIds = listOf(42),
                    existingConditionalFormatCount = 2,
                    hasBasicFilter = true,
                    minRowCount = 100,
                    minColCount = 16,
                    managedColCount = 6,
                )
                GoogleSheetsFormatting.appendTabDataAndStyleRequests(
                    requests = this,
                    sheetId = 1,
                    tab = summaryTab,
                    formulaArgSeparator = ";",
                )
            }
        val reparsedCore = Json.parseToJsonElement(coreRequests.toString()).jsonArray
        assertTrue(reparsedCore.isNotEmpty())
        assertTrue(coreRequests.toString().contains("\"numberValue\":5000.00"))
        assertTrue(coreRequests.toString().contains("\"formulaValue\":\"=IF(B8>0;(E8+F8)/B8;0)\""))

        assertEquals(";", GoogleSheetsFormatting.formulaArgumentSeparatorForLocale("pt_BR", "en"))
        assertEquals(",", GoogleSheetsFormatting.formulaArgumentSeparatorForLocale("en_US", "pt"))
        assertEquals(";", GoogleSheetsFormatting.formulaArgumentSeparatorForLocale("es_ES", "es"))
        assertEquals(",", GoogleSheetsFormatting.formulaArgumentSeparatorForLocale("es_MX", "es"))
        assertEquals(";", GoogleSheetsFormatting.formulaArgumentSeparatorForLocale(null, "pt"))
        assertEquals(",", GoogleSheetsFormatting.formulaArgumentSeparatorForLocale(null, "en"))

        val enhancements =
            buildJsonArray {
                GoogleSheetsFormatting.appendTabEnhancementRequests(this, sheetId = 1, tab = summaryTab, pt = true)
                GoogleSheetsFormatting.appendTabEnhancementRequests(this, sheetId = 2, tab = categoriesTab, pt = true)
            }
        val charts = enhancements.mapNotNull { it.jsonObject["addChart"]?.jsonObject?.get("chart")?.jsonObject }
        assertEquals(2, charts.size)
        val summaryChart = charts[0]
        val anchorCell =
            summaryChart["position"]!!.jsonObject["overlayPosition"]!!.jsonObject["anchorCell"]!!.jsonObject
        assertEquals(7, anchorCell["rowIndex"]!!.jsonPrimitive.int)
        val barSeriesAxis =
            charts[1]["spec"]!!.jsonObject["basicChart"]!!.jsonObject["series"]!!.jsonArray[0]
                .jsonObject["targetAxis"]!!.jsonPrimitive.content
        assertEquals("BOTTOM_AXIS", barSeriesAxis)
    }

    @Test
    fun appendsLiveOpenFinanceAccountsBlockBelowSummaryTotalWhenBalancesPresent() {
        val summaries =
            listOf(
                MonthlySummary(
                    yearMonth = YearMonth(2026, 7),
                    totalIncomeCents = 500_000L,
                    plannedTotalCents = 0L,
                    spentTotalCents = 100_000L,
                    remainingTotalCents = 400_000L,
                    commitmentsCents = 0L,
                    perCategory = emptyList(),
                ),
            )
        val accounts =
            listOf(
                OpenFinanceAccount(
                    id = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Itaú",
                    name = "Conta Corrente",
                    number = "0001-98765",
                    type = OpenFinanceAccountType.BANK,
                    balanceCents = 345_000L,
                    enabled = true,
                ),
                OpenFinanceAccount(
                    id = "acc-card",
                    itemId = "item-2",
                    institutionName = "Nubank",
                    name = "Cartão Ultravioleta",
                    number = "453200001234",
                    type = OpenFinanceAccountType.CREDIT,
                    // Total used limit across future installments — MUST NOT be displayed
                    balanceCents = 420_000L,
                    enabled = true,
                    mappedCreditCardId = "card-uv",
                ),
                OpenFinanceAccount(
                    id = "acc-card-zero",
                    itemId = "item-4",
                    institutionName = "Itaú",
                    name = "Cartão Luiza",
                    number = "8486",
                    type = OpenFinanceAccountType.CREDIT,
                    // 21x purchase limit used, 0 bill -> MUST display R$ 0,00
                    balanceCents = 388_899L,
                    enabled = true,
                    mappedCreditCardId = "card-luiza",
                ),
                OpenFinanceAccount(
                    id = "acc-disabled",
                    itemId = "item-3",
                    institutionName = "Caixa",
                    name = "Poupança Oculta",
                    type = OpenFinanceAccountType.BANK,
                    balanceCents = 50_000L,
                    enabled = false,
                ),
            )
        val openCardBills =
            listOf(
                OpenCardBillSummary(
                    cardId = "card-uv",
                    cardName = "Cartão Ultravioleta",
                    closingDay = 25,
                    dueDay = 5,
                    cycleSpendCents = 128_500L,
                    liveBalanceCents = 420_000L,
                    daysUntilClosing = 0,
                    daysUntilDue = 0,
                    openBillAmountCents = 128_500L,
                    isPaid = true,
                ),
                OpenCardBillSummary(
                    cardId = "card-luiza",
                    cardName = "Cartão Luiza",
                    closingDay = 25,
                    dueDay = 5,
                    cycleSpendCents = 0L,
                    liveBalanceCents = 388_899L,
                    daysUntilClosing = 0,
                    daysUntilDue = 0,
                    openBillAmountCents = null,
                    isPaid = false,
                ),
            )

        val workbook =
            GoogleSheetsSnapshotBuilder.build(
                expenses = emptyList(),
                incomes = emptyList(),
                categories = emptyList(),
                creditCards = emptyList(),
                subscriptions = emptyList(),
                installments = emptyList(),
                monthlySummaries = summaries,
                forecast = emptyList(),
                currentMonth = YearMonth(2026, 7),
                generatedAtLabel = "2026-07-15 12:00",
                languageCode = "pt",
                openFinanceAccounts = accounts,
                openCardBills = openCardBills,
            )

        val summaryTab = workbook.tabs.first()
        assertEquals(8, summaryTab.totalRowIndex)
        assertEquals(10, summaryTab.secondaryHeaderRowIndex)
        // 9 base rows + 1 spacer + 1 secondary header + 3 enabled accounts = 14
        assertEquals(14, summaryTab.rows.size)
        assertEquals(SheetCell.Text("Contas & Cartões"), summaryTab.rows[10][0])
        assertEquals(SheetCell.Text("Saldo / Fatura do mês"), summaryTab.rows[10][3])
        assertEquals(SheetCell.Text("Conta Corrente"), summaryTab.rows[11][0])
        assertEquals(SheetCell.CurrencyCents(345_000L), summaryTab.rows[11][3])
        assertEquals(SheetCell.Text("•••• 8765"), summaryTab.rows[11][4])
        assertEquals(SheetCell.Text("Cartão Luiza"), summaryTab.rows[12][0])
        assertEquals(SheetCell.CurrencyCents(0L), summaryTab.rows[12][3])
        assertEquals(SheetCell.Text("Sem fatura"), summaryTab.rows[12][5])
        assertEquals(SheetCell.Text("Cartão Ultravioleta"), summaryTab.rows[13][0])
        assertEquals(SheetCell.CurrencyCents(128_500L), summaryTab.rows[13][3])
        assertEquals(SheetCell.Text("•••• 1234"), summaryTab.rows[13][4])
        assertEquals(SheetCell.Text("Paga"), summaryTab.rows[13][5])

        val payloads =
            buildJsonArray {
                GoogleSheetsFormatting.appendTabDataAndStyleRequests(
                    requests = this,
                    sheetId = 1,
                    tab = summaryTab,
                    formulaArgSeparator = ";",
                )
            }
        assertTrue(payloads.toString().contains("3450.00"))
        assertTrue(payloads.toString().contains("1285.00"))
        assertFalse(payloads.toString().contains("3888.99"))
    }

    @Test
    fun alignsCategoriesAndTransactionsToCustomPaydayCycleAndShowsGoalsColumn() {
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        val categories = listOf(Category("cat-home", "Moradia", CategoryType.ESSENTIAL))
        // Nov 27 belongs to Cycle Dec 2026 (27 nov .. 29 dez)
        val expenses =
            listOf(
                Expense(
                    id = "e-nov27",
                    occurredAt = LocalDate(2026, 11, 27),
                    amountCents = 55_195L,
                    categoryId = "cat-home",
                    note = "Aluguel",
                    paymentMethod = PaymentMethod.DEBIT,
                    createdAt = Instant.parse("2026-11-27T12:00:00Z"),
                ),
                Expense(
                    id = "e-dec01",
                    occurredAt = LocalDate(2026, 12, 1),
                    amountCents = 10_000L,
                    categoryId = "cat-home",
                    note = "Conta",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-12-01T12:00:00Z"),
                ),
            )
        val summaries =
            listOf(
                MonthlySummary(
                    yearMonth = YearMonth(2026, 12),
                    totalIncomeCents = 1_000_000L,
                    plannedTotalCents = 0L,
                    spentTotalCents = 65_195L,
                    remainingTotalCents = 634_805L,
                    commitmentsCents = 100_000L,
                    perCategory = emptyList(),
                    goalAllocationCents = 200_000L,
                ),
            )
        val forecast =
            listOf(
                ForecastMonth(
                    yearMonth = YearMonth(2026, 12),
                    incomeCents = 1_000_000L,
                    plannedCents = 0L,
                    commitmentsCents = 100_000L,
                    recurringCents = 0L,
                    expectedSpendCents = 365_195L,
                    expectedFreeBalanceCents = 634_805L,
                    goalAllocationCents = 200_000L,
                ),
            )
        val workbook =
            GoogleSheetsSnapshotBuilder.build(
                expenses = expenses,
                incomes = emptyList(),
                categories = categories,
                creditCards = emptyList(),
                subscriptions = emptyList(),
                installments = emptyList(),
                monthlySummaries = summaries,
                forecast = forecast,
                currentMonth = YearMonth(2026, 12),
                generatedAtLabel = "2026-12-01 22:30",
                languageCode = "pt",
                cycleConfig = cycleConfig,
            )

        val subtitleText = (workbook.tabs[0].rows[1][0] as SheetCell.Text).value
        assertTrue(subtitleText.contains("Ciclo 27/11–29/12"), "Expected numeric month window, got: $subtitleText")
        assertFalse(subtitleText.contains("NOVEMBER"), "Month enum name must not leak into subtitle: $subtitleText")

        val summaryRow = workbook.tabs[0].rows[7]
        assertEquals(SheetCell.CurrencyCents(200_000L), summaryRow[4]) // Metas
        assertEquals(SheetCell.CurrencyCents(634_805L), summaryRow[5]) // Saldo Livre

        // Both Nov 27 and Dec 01 must carry Month = 2026-12 in Lançamentos and sum to R$ 651,95 in Categorias!
        val txRows = workbook.tabs[1].rows
        assertEquals(SheetCell.MonthDate(YearMonth(2026, 12)), txRows[1][1])
        assertEquals(SheetCell.MonthDate(YearMonth(2026, 12)), txRows[2][1])

        val categoriesRow = workbook.tabs[2].rows[1]
        assertEquals(SheetCell.CurrencyCents(65_195L), categoriesRow[1])

        val forecastRow = workbook.tabs[4].rows[1]
        assertEquals(SheetCell.CurrencyCents(200_000L), forecastRow[4]) // Metas
        assertEquals(SheetCell.CurrencyCents(634_805L), forecastRow[6]) // Saldo Livre
    }
}
