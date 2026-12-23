package com.samluiz.gyst.domain.export

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.CycleLifecycle
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.effectiveCycleMonth
import com.samluiz.gyst.domain.model.ForecastMonth
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import kotlinx.datetime.LocalDate
import kotlin.math.abs

sealed interface SheetCell {
    data class Text(val value: String) : SheetCell

    data class Integer(val value: Long) : SheetCell

    data class CurrencyCents(val cents: Long) : SheetCell

    data class FullDate(val date: LocalDate) : SheetCell

    data class MonthDate(val yearMonth: YearMonth) : SheetCell

    /**
     * Locale-safe formula cell. Multi-argument functions (e.g. `IF`, `SUMIF`) render with `;` on
     * comma-decimal spreadsheets (`pt_BR`, `de_DE`, `fr_FR`, etc.) and `,` on dot-decimal locales
     * (`en_US`, etc.).
     */
    data class Formula(
        val functionName: String? = null,
        val arguments: List<String> = emptyList(),
        val rawExpression: String? = null,
    ) : SheetCell {
        fun render(argSeparator: String): String =
            when {
                rawExpression != null -> rawExpression
                functionName != null -> "=$functionName(${arguments.joinToString(argSeparator)})"
                else -> ""
            }

        companion object {
            fun raw(expression: String): Formula = Formula(rawExpression = expression)

            fun call(
                functionName: String,
                vararg arguments: String,
            ): Formula = Formula(functionName = functionName, arguments = arguments.toList())
        }
    }
}

data class SheetRgbColor(
    val red: Double,
    val green: Double,
    val blue: Double,
)

enum class SheetTabRole {
    SUMMARY,
    TRANSACTIONS,
    CATEGORIES,
    COMMITMENTS,
    FORECAST,
}

data class ManagedSheetTab(
    val role: SheetTabRole,
    val title: String,
    val tabColor: SheetRgbColor,
    val headerRowIndex: Int,
    val rows: List<List<SheetCell>>,
    val totalRowIndex: Int? = null,
    val secondaryHeaderRowIndex: Int? = null,
    val secondaryCurrencyColumnIndices: Set<Int> = emptySet(),
    val currencyColumnIndices: Set<Int> = emptySet(),
    val percentColumnIndices: Set<Int> = emptySet(),
    val fullDateColumnIndices: Set<Int> = emptySet(),
    val monthDateColumnIndices: Set<Int> = emptySet(),
    val integerColumnIndices: Set<Int> = emptySet(),
    val signedBalanceColumnIndex: Int? = null,
    val statusColumnIndex: Int? = null,
    val enableBasicFilter: Boolean = false,
)

data class GoogleSheetsWorkbookSnapshot(
    val title: String,
    val languageCode: String,
    val generatedAtLabel: String,
    val tabs: List<ManagedSheetTab>,
)

/**
 * Pure domain builder that converts Gyst's full historical ledger + 12-month forecast into a
 * 5-tab designed Google Sheets workbook snapshot. All monetary math remains strictly in [Long] cents.
 */
object GoogleSheetsSnapshotBuilder {
    fun build(
        expenses: List<Expense>,
        incomes: List<IncomeEntry>,
        categories: List<Category>,
        creditCards: List<CreditCard>,
        subscriptions: List<Subscription>,
        installments: List<InstallmentPlan>,
        monthlySummaries: List<MonthlySummary>,
        forecast: List<ForecastMonth>,
        currentMonth: YearMonth,
        generatedAtLabel: String,
        languageCode: String,
        openFinanceAccounts: List<OpenFinanceAccount> = emptyList(),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        openCardBills: List<OpenCardBillSummary> = emptyList(),
    ): GoogleSheetsWorkbookSnapshot {
        val pt = languageCode.lowercase().startsWith("pt")
        val categoryById = categories.associateBy { it.id }
        val cardById = creditCards.associateBy { it.id }

        val summaryTab =
            buildSummaryTab(
                summaries = monthlySummaries,
                currentMonth = currentMonth,
                generatedAtLabel = generatedAtLabel,
                pt = pt,
                openFinanceAccounts = openFinanceAccounts,
                cycleConfig = cycleConfig,
                openCardBills = openCardBills,
            )
        val transactionsTab = buildTransactionsTab(expenses, incomes, categoryById, cardById, pt, cycleConfig)
        val categoriesTab = buildCategoriesTab(expenses, categories, currentMonth, pt, cycleConfig)
        val commitmentsTab = buildCommitmentsTab(subscriptions, installments, categoryById, currentMonth, pt)
        val forecastTab = buildForecastTab(forecast, pt)

        return GoogleSheetsWorkbookSnapshot(
            title = if (pt) "Gyst — Finanças" else "Gyst — Finances",
            languageCode = if (pt) "pt" else "en",
            generatedAtLabel = generatedAtLabel,
            tabs = listOf(summaryTab, transactionsTab, categoriesTab, commitmentsTab, forecastTab),
        )
    }

    private fun buildSummaryTab(
        summaries: List<MonthlySummary>,
        currentMonth: YearMonth,
        generatedAtLabel: String,
        pt: Boolean,
        openFinanceAccounts: List<OpenFinanceAccount> = emptyList(),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        openCardBills: List<OpenCardBillSummary> = emptyList(),
    ): ManagedSheetTab {
        val nonEmpty =
            summaries
                .filter {
                    it.yearMonth == currentMonth ||
                        it.totalIncomeCents != 0L ||
                        it.spentTotalCents != 0L ||
                        it.commitmentsCents != 0L
                }
                .sortedByDescending { it.yearMonth.year * 100 + it.yearMonth.month }

        val headerRowIdx = 6
        val firstDataRowNum = headerRowIdx + 2 // 1-based row 8
        val currentIdx = nonEmpty.indexOfFirst { it.yearMonth == currentMonth }.coerceAtLeast(0)
        val currentRowNum = firstDataRowNum + currentIdx

        val bannerTitle = if (pt) "GYST — RESUMO FINANCEIRO" else "GYST — FINANCIAL SUMMARY"
        val cycleWindowLabel =
            if (cycleConfig.isCustomCycle) {
                val (s, e) = FinancialCycle.bounds(currentMonth, cycleConfig)
                val fmt: (LocalDate) -> String = { d ->
                    val ym = YearMonth.fromDate(d)
                    "${d.day.toString().padStart(2, '0')}/${ym.month.toString().padStart(2, '0')}"
                }
                if (pt) " • Ciclo ${fmt(s)}–${fmt(e)}" else " • Cycle ${fmt(s)}–${fmt(e)}"
            } else {
                ""
            }
        val bannerSubtitle =
            if (pt) {
                "Atualizado em $generatedAtLabel$cycleWindowLabel • Fonte única de verdade: Gyst"
            } else {
                "Updated $generatedAtLabel$cycleWindowLabel • Single source of truth: Gyst"
            }

        val summaryCols = 10
        val kpiLabels =
            if (pt) {
                listOf(
                    SheetCell.Text("RECEITA BASE ($currentMonth)"),
                    SheetCell.Text(""),
                    SheetCell.Text("SAÍDAS + METAS ($currentMonth)"),
                    SheetCell.Text(""),
                    SheetCell.Text("SALDO LIVRE ($currentMonth)"),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                )
            } else {
                listOf(
                    SheetCell.Text("BASE INCOME ($currentMonth)"),
                    SheetCell.Text(""),
                    SheetCell.Text("OUTFLOWS + GOALS ($currentMonth)"),
                    SheetCell.Text(""),
                    SheetCell.Text("FREE BALANCE ($currentMonth)"),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                )
            }
        val kpiValues =
            if (nonEmpty.isNotEmpty()) {
                listOf(
                    SheetCell.Formula.raw("=B$currentRowNum"),
                    SheetCell.Text(""),
                    SheetCell.Formula.raw("=C$currentRowNum+D$currentRowNum+E$currentRowNum"),
                    SheetCell.Text(""),
                    SheetCell.Formula.raw("=F$currentRowNum"),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                )
            } else {
                listOf(
                    SheetCell.CurrencyCents(0L),
                    SheetCell.Text(""),
                    SheetCell.CurrencyCents(0L),
                    SheetCell.Text(""),
                    SheetCell.CurrencyCents(0L),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                    SheetCell.Text(""),
                )
            }

        val header =
            if (pt) {
                listOf(
                    "Mês",
                    "Receitas",
                    "Despesas",
                    "Compromissos",
                    "Metas",
                    "Saldo Livre",
                    "Poupança (%)",
                    "Receita Planejada",
                    "Receita Realizada",
                    "Status",
                )
            } else {
                listOf(
                    "Month",
                    "Income",
                    "Expenses",
                    "Commitments",
                    "Goals",
                    "Free Balance",
                    "Savings (%)",
                    "Planned Income",
                    "Actual Income",
                    "Status",
                )
            }.map(SheetCell::Text)

        val dataRows =
            nonEmpty.mapIndexed { index, summary ->
                val rowNum = firstDataRowNum + index
                val plannedColCents =
                    when (summary.cycleLifecycle) {
                        CycleLifecycle.CLOSED -> summary.explicitPlannedIncomeCents ?: 0L
                        CycleLifecycle.ACTIVE, CycleLifecycle.FUTURE -> summary.plannedIncomeCents
                    }
                val statusLabel =
                    when (summary.cycleLifecycle) {
                        CycleLifecycle.CLOSED -> if (pt) "Fechado" else "Closed"
                        CycleLifecycle.ACTIVE -> if (pt) "Em andamento" else "Active"
                        CycleLifecycle.FUTURE -> if (pt) "Previsto" else "Forecast"
                    }
                listOf(
                    SheetCell.MonthDate(summary.yearMonth),
                    SheetCell.CurrencyCents(summary.totalIncomeCents),
                    SheetCell.CurrencyCents(summary.spentTotalCents),
                    SheetCell.CurrencyCents(summary.commitmentsCents),
                    SheetCell.CurrencyCents(summary.goalAllocationCents),
                    SheetCell.CurrencyCents(summary.remainingTotalCents),
                    SheetCell.Formula.call("IF", "B$rowNum>0", "(E$rowNum+F$rowNum)/B$rowNum", "0"),
                    SheetCell.CurrencyCents(plannedColCents),
                    SheetCell.CurrencyCents(summary.loggedIncomeCents),
                    SheetCell.Text(statusLabel),
                )
            }

        val emptyRow = List(summaryCols) { SheetCell.Text("") }
        val topRows =
            listOf(
                listOf(SheetCell.Text(bannerTitle)) + List(summaryCols - 1) { SheetCell.Text("") },
                listOf(SheetCell.Text(bannerSubtitle)) + List(summaryCols - 1) { SheetCell.Text("") },
                emptyRow,
                kpiLabels,
                kpiValues,
                emptyRow,
                header,
            )

        val mainRows =
            if (dataRows.isNotEmpty()) {
                val lastDataRowNum = firstDataRowNum + dataRows.lastIndex
                val totalRowNum = lastDataRowNum + 1
                val totalRow =
                    listOf(
                        SheetCell.Text("Total"),
                        SheetCell.Formula.call("SUM", "B$firstDataRowNum:B$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "C$firstDataRowNum:C$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "D$firstDataRowNum:D$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "E$firstDataRowNum:E$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "F$firstDataRowNum:F$lastDataRowNum"),
                        SheetCell.Formula.call("IF", "B$totalRowNum>0", "(E$totalRowNum+F$totalRowNum)/B$totalRowNum", "0"),
                        SheetCell.Formula.call("SUM", "H$firstDataRowNum:H$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "I$firstDataRowNum:I$lastDataRowNum"),
                        SheetCell.Text(""),
                    )
                topRows + dataRows + listOf(totalRow)
            } else {
                topRows
            }

        val totalRowIdx = if (dataRows.isNotEmpty()) mainRows.lastIndex else null
        val activeBalanceAccounts =
            openFinanceAccounts
                .filter { it.enabled && (it.balanceCents != null || it.type == OpenFinanceAccountType.CREDIT) }
                .sortedWith(compareBy<OpenFinanceAccount> { it.type == OpenFinanceAccountType.CREDIT }.thenBy { it.name.lowercase() })
        val cardBillByCardId = openCardBills.associateBy { it.cardId }

        val secondaryHeaderIdx: Int?
        val allRows: List<List<SheetCell>>
        if (activeBalanceAccounts.isNotEmpty()) {
            secondaryHeaderIdx = mainRows.size + 1
            val accountsHeader =
                if (pt) {
                    listOf("Contas & Cartões", "Banco", "Tipo", "Saldo / Fatura do mês", "Final", "Status", "", "", "", "")
                } else {
                    listOf("Accounts & Cards", "Bank", "Type", "Balance / Monthly Bill", "Ending", "Status", "", "", "", "")
                }.map(SheetCell::Text)
            val accountRows =
                activeBalanceAccounts.map { account ->
                    val typeLabel =
                        when (account.type) {
                            OpenFinanceAccountType.CREDIT -> if (pt) "Cartão" else "Credit Card"
                            OpenFinanceAccountType.BANK -> if (pt) "Conta" else "Bank"
                            OpenFinanceAccountType.OTHER -> if (pt) "Outro" else "Other"
                        }
                    val ending =
                        account.number
                            ?.filter(Char::isDigit)
                            ?.takeIf(String::isNotBlank)
                            ?.takeLast(4)
                            ?.let { "•••• $it" }
                            ?: "—"
                    val matchedBill =
                        if (account.type == OpenFinanceAccountType.CREDIT) {
                            account.mappedCreditCardId?.let { cardBillByCardId[it] }
                        } else {
                            null
                        }
                    val displayedAmountCents =
                        if (account.type == OpenFinanceAccountType.CREDIT) {
                            // Never fall back to account.balanceCents (total used credit limit across
                            // future installments): strictly mirror the app's monthly bill source of truth.
                            matchedBill?.displayAmountCents ?: 0L
                        } else {
                            account.balanceCents ?: 0L
                        }
                    val statusLabel =
                        if (account.type == OpenFinanceAccountType.CREDIT) {
                            when {
                                displayedAmountCents <= 0L -> if (pt) "Sem fatura" else "No statement"
                                matchedBill?.isPaid == true -> if (pt) "Paga" else "Paid"
                                matchedBill?.isClosed == true -> if (pt) "Fechada" else "Closed"
                                matchedBill?.hasManualPartial == true -> if (pt) "Parcial" else "Partial"
                                matchedBill?.isProjected == true -> if (pt) "Prevista" else "Forecast"
                                else -> if (pt) "Em aberto" else "Open"
                            }
                        } else {
                            if (pt) "Conectado" else "Connected"
                        }
                    listOf(
                        SheetCell.Text(account.name),
                        SheetCell.Text(account.institutionName.ifBlank { "Open Finance" }),
                        SheetCell.Text(typeLabel),
                        SheetCell.CurrencyCents(displayedAmountCents),
                        SheetCell.Text(ending),
                        SheetCell.Text(statusLabel),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                    )
                }
            allRows = mainRows + listOf(emptyRow, accountsHeader) + accountRows
        } else {
            secondaryHeaderIdx = null
            allRows = mainRows
        }

        return ManagedSheetTab(
            role = SheetTabRole.SUMMARY,
            title = if (pt) "Resumo" else "Summary",
            tabColor = SheetRgbColor(0.09, 0.09, 0.11),
            headerRowIndex = headerRowIdx,
            rows = allRows,
            totalRowIndex = totalRowIdx,
            secondaryHeaderRowIndex = secondaryHeaderIdx,
            secondaryCurrencyColumnIndices = if (secondaryHeaderIdx != null) setOf(3) else emptySet(),
            currencyColumnIndices = setOf(1, 2, 3, 4, 5, 7, 8),
            percentColumnIndices = setOf(6),
            monthDateColumnIndices = setOf(0),
            signedBalanceColumnIndex = 5,
        )
    }

    private fun buildTransactionsTab(
        expenses: List<Expense>,
        incomes: List<IncomeEntry>,
        categoryById: Map<String, Category>,
        cardById: Map<String, CreditCard>,
        pt: Boolean,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Data", "Mês", "Tipo", "Descrição", "Categoria", "Pagamento", "Cartão", "Valor")
            } else {
                listOf("Date", "Month", "Type", "Description", "Category", "Payment", "Card", "Amount")
            }.map(SheetCell::Text)

        val entries =
            buildList {
                expenses.forEach { expense ->
                    add(
                        TransactionSheetRow(
                            sortKey = "${expense.occurredAt}|${expense.createdAt}",
                            date = expense.occurredAt,
                            yearMonth = FinancialCycle.cycleMonthForDate(expense.occurredAt, cycleConfig),
                            type = if (pt) "Despesa" else "Expense",
                            description = expense.displayDescription().orEmpty(),
                            category = categoryById[expense.categoryId]?.name.orEmpty(),
                            payment = paymentLabel(expense.paymentMethod, pt),
                            card = expense.creditCardId?.let { cardById[it]?.name }.orEmpty(),
                            signedAmountCents = -expense.amountCents,
                        ),
                    )
                }
                incomes.forEach { income ->
                    add(
                        TransactionSheetRow(
                            sortKey = "${income.receivedAt}|${income.createdAt}",
                            date = income.receivedAt,
                            yearMonth = income.effectiveCycleMonth(cycleConfig),
                            type = incomeKindLabel(income.kind, pt),
                            description = income.description,
                            category = "",
                            payment = "",
                            card = "",
                            signedAmountCents = income.amountCents,
                        ),
                    )
                }
            }.sortedByDescending { it.sortKey }

        val dataRows =
            entries.map { row ->
                listOf(
                    SheetCell.FullDate(row.date),
                    SheetCell.MonthDate(row.yearMonth),
                    SheetCell.Text(row.type),
                    SheetCell.Text(row.description),
                    SheetCell.Text(row.category),
                    SheetCell.Text(row.payment),
                    SheetCell.Text(row.card),
                    SheetCell.CurrencyCents(row.signedAmountCents),
                )
            }
        return ManagedSheetTab(
            role = SheetTabRole.TRANSACTIONS,
            title = if (pt) "Lançamentos" else "Transactions",
            tabColor = SheetRgbColor(0.20, 0.25, 0.33),
            headerRowIndex = 0,
            rows = listOf(header) + dataRows,
            currencyColumnIndices = setOf(7),
            fullDateColumnIndices = setOf(0),
            monthDateColumnIndices = setOf(1),
            signedBalanceColumnIndex = 7,
            enableBasicFilter = dataRows.isNotEmpty(),
        )
    }

    private fun buildCategoriesTab(
        expenses: List<Expense>,
        categories: List<Category>,
        currentMonth: YearMonth,
        pt: Boolean,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Categoria", "Mês Atual", "Total Histórico", "% Histórico", "Lançamentos")
            } else {
                listOf("Category", "Current Month", "All-Time Total", "% Share", "Count")
            }.map(SheetCell::Text)

        val categoryNameById = categories.associate { it.id to it.name }
        val grouped =
            expenses
                .groupBy { it.categoryId }
                .map { (categoryId, items) ->
                    val name = categoryNameById[categoryId] ?: if (pt) "Sem categoria" else "Uncategorized"
                    val currentCents =
                        items
                            .filter { FinancialCycle.cycleMonthForDate(it.occurredAt, cycleConfig) == currentMonth }
                            .sumOf { it.amountCents }
                    val totalCents = items.sumOf { it.amountCents }
                    CategoryAggregate(name, currentCents, totalCents, items.size.toLong())
                }
                .filter { it.totalCents > 0L }
                .sortedByDescending { it.totalCents }

        val totalRowNum = grouped.size + 2
        val dataRows =
            grouped.mapIndexed { index, item ->
                val rowNum = index + 2
                listOf(
                    SheetCell.Text(item.name),
                    SheetCell.CurrencyCents(item.currentMonthCents),
                    SheetCell.CurrencyCents(item.totalCents),
                    SheetCell.Formula.call("IF", "C\$$totalRowNum>0", "C$rowNum/C\$$totalRowNum", "0"),
                    SheetCell.Integer(item.count),
                )
            }
        val rows =
            if (dataRows.isNotEmpty()) {
                val lastDataRowNum = grouped.size + 1
                val totalRow =
                    listOf(
                        SheetCell.Text("Total"),
                        SheetCell.Formula.call("SUM", "B2:B$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "C2:C$lastDataRowNum"),
                        SheetCell.Formula.call("IF", "C$totalRowNum>0", "1", "0"),
                        SheetCell.Formula.call("SUM", "E2:E$lastDataRowNum"),
                    )
                listOf(header) + dataRows + listOf(totalRow)
            } else {
                listOf(header)
            }

        return ManagedSheetTab(
            role = SheetTabRole.CATEGORIES,
            title = if (pt) "Categorias" else "Categories",
            tabColor = SheetRgbColor(0.31, 0.27, 0.90),
            headerRowIndex = 0,
            rows = rows,
            totalRowIndex = if (dataRows.isNotEmpty()) rows.lastIndex else null,
            currencyColumnIndices = setOf(1, 2),
            percentColumnIndices = setOf(3),
            integerColumnIndices = setOf(4),
        )
    }

    private fun buildCommitmentsTab(
        subscriptions: List<Subscription>,
        installments: List<InstallmentPlan>,
        categoryById: Map<String, Category>,
        currentMonth: YearMonth,
        pt: Boolean,
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Tipo", "Nome", "Categoria", "Valor Mensal", "Detalhe", "Início", "Fim", "Status")
            } else {
                listOf("Type", "Name", "Category", "Monthly Amount", "Details", "Start", "End", "Status")
            }.map(SheetCell::Text)

        val entries =
            buildList {
                subscriptions.forEach { sub ->
                    val status =
                        when {
                            !sub.active -> CommitmentStatus.CANCELLED
                            sub.endYearMonth != null && sub.endYearMonth < currentMonth -> CommitmentStatus.COMPLETED
                            sub.startYearMonth > currentMonth -> CommitmentStatus.UPCOMING
                            else -> CommitmentStatus.ACTIVE
                        }
                    add(
                        CommitmentSheetRow(
                            status = status,
                            cells =
                                listOf(
                                    SheetCell.Text(if (pt) "Assinatura" else "Subscription"),
                                    SheetCell.Text(sub.name),
                                    SheetCell.Text(categoryById[sub.categoryId]?.name.orEmpty()),
                                    SheetCell.CurrencyCents(sub.amountCents),
                                    SheetCell.Text(if (pt) "Dia ${sub.billingDay}" else "Day ${sub.billingDay}"),
                                    SheetCell.MonthDate(sub.startYearMonth),
                                    sub.endYearMonth?.let(SheetCell::MonthDate) ?: SheetCell.Text(""),
                                    SheetCell.Text(commitmentStatusLabel(status, pt)),
                                ),
                        ),
                    )
                }
                installments.forEach { inst ->
                    val status =
                        when {
                            !inst.active -> CommitmentStatus.CANCELLED
                            inst.endYearMonth < currentMonth -> CommitmentStatus.COMPLETED
                            inst.startYearMonth > currentMonth -> CommitmentStatus.UPCOMING
                            else -> CommitmentStatus.ACTIVE
                        }
                    add(
                        CommitmentSheetRow(
                            status = status,
                            cells =
                                listOf(
                                    SheetCell.Text(if (pt) "Parcelamento" else "Installment"),
                                    SheetCell.Text(inst.name),
                                    SheetCell.Text(categoryById[inst.categoryId]?.name.orEmpty()),
                                    SheetCell.CurrencyCents(inst.monthlyAmountCents),
                                    SheetCell.Text("${inst.totalInstallments}x"),
                                    SheetCell.MonthDate(inst.startYearMonth),
                                    SheetCell.MonthDate(inst.endYearMonth),
                                    SheetCell.Text(commitmentStatusLabel(status, pt)),
                                ),
                        ),
                    )
                }
            }.sortedBy { it.status.sortRank }

        val dataRows = entries.map { it.cells }
        val activeWord = commitmentStatusLabel(CommitmentStatus.ACTIVE, pt)
        val rows =
            if (dataRows.isNotEmpty()) {
                val lastDataRowNum = dataRows.size + 1
                val totalRow =
                    listOf(
                        SheetCell.Text(if (pt) "Total Ativos" else "Active Total"),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                        SheetCell.Formula.call("SUMIF", "H2:H$lastDataRowNum", "\"$activeWord\"", "D2:D$lastDataRowNum"),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                        SheetCell.Text(""),
                    )
                listOf(header) + dataRows + listOf(totalRow)
            } else {
                listOf(header)
            }

        return ManagedSheetTab(
            role = SheetTabRole.COMMITMENTS,
            title = if (pt) "Compromissos" else "Commitments",
            tabColor = SheetRgbColor(0.85, 0.47, 0.02),
            headerRowIndex = 0,
            rows = rows,
            totalRowIndex = if (dataRows.isNotEmpty()) rows.lastIndex else null,
            currencyColumnIndices = setOf(3),
            monthDateColumnIndices = setOf(5, 6),
            statusColumnIndex = 7,
        )
    }

    private fun buildForecastTab(
        forecast: List<ForecastMonth>,
        pt: Boolean,
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Mês", "Renda Prevista", "Compromissos", "Recorrentes", "Metas", "Gasto Previsto", "Saldo Livre")
            } else {
                listOf("Month", "Expected Income", "Commitments", "Recurring", "Goals", "Expected Spend", "Expected Free")
            }.map(SheetCell::Text)

        val dataRows =
            forecast.map { month ->
                listOf(
                    SheetCell.MonthDate(month.yearMonth),
                    SheetCell.CurrencyCents(month.incomeCents),
                    SheetCell.CurrencyCents(month.commitmentsCents),
                    SheetCell.CurrencyCents(month.recurringCents),
                    SheetCell.CurrencyCents(month.goalAllocationCents),
                    SheetCell.CurrencyCents(month.expectedSpendCents),
                    SheetCell.CurrencyCents(month.expectedFreeBalanceCents),
                )
            }
        val rows =
            if (dataRows.isNotEmpty()) {
                val lastDataRowNum = dataRows.size + 1
                val totalRow =
                    listOf(
                        SheetCell.Text(if (pt) "Total 12M" else "12M Total"),
                        SheetCell.Formula.call("SUM", "B2:B$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "C2:C$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "D2:D$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "E2:E$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "F2:F$lastDataRowNum"),
                        SheetCell.Formula.call("SUM", "G2:G$lastDataRowNum"),
                    )
                listOf(header) + dataRows + listOf(totalRow)
            } else {
                listOf(header)
            }

        return ManagedSheetTab(
            role = SheetTabRole.FORECAST,
            title = if (pt) "Projeção 12M" else "Forecast 12M",
            tabColor = SheetRgbColor(0.02, 0.59, 0.41),
            headerRowIndex = 0,
            rows = rows,
            totalRowIndex = if (dataRows.isNotEmpty()) rows.lastIndex else null,
            currencyColumnIndices = setOf(1, 2, 3, 4, 5, 6),
            monthDateColumnIndices = setOf(0),
            signedBalanceColumnIndex = 6,
        )
    }

    private fun paymentLabel(
        method: PaymentMethod,
        pt: Boolean,
    ): String =
        when (method) {
            PaymentMethod.PIX -> "Pix"
            PaymentMethod.DEBIT -> if (pt) "Débito" else "Debit"
            PaymentMethod.CREDIT -> if (pt) "Crédito" else "Credit"
            PaymentMethod.CASH -> if (pt) "Dinheiro" else "Cash"
            PaymentMethod.TRANSFER -> if (pt) "Transferência" else "Transfer"
        }

    private fun incomeKindLabel(
        kind: IncomeKind,
        pt: Boolean,
    ): String =
        when (kind) {
            IncomeKind.INCOME -> if (pt) "Receita" else "Income"
            IncomeKind.REFUND -> if (pt) "Reembolso" else "Refund"
            IncomeKind.OTHER -> if (pt) "Outra entrada" else "Other inflow"
        }

    private fun commitmentStatusLabel(
        status: CommitmentStatus,
        pt: Boolean,
    ): String =
        when (status) {
            CommitmentStatus.ACTIVE -> if (pt) "Ativo" else "Active"
            CommitmentStatus.UPCOMING -> if (pt) "Futuro" else "Upcoming"
            CommitmentStatus.COMPLETED -> if (pt) "Concluído" else "Completed"
            CommitmentStatus.CANCELLED -> if (pt) "Cancelado" else "Cancelled"
        }

    private enum class CommitmentStatus(val sortRank: Int) {
        ACTIVE(0),
        UPCOMING(1),
        COMPLETED(2),
        CANCELLED(3),
    }

    private data class CategoryAggregate(
        val name: String,
        val currentMonthCents: Long,
        val totalCents: Long,
        val count: Long,
    )

    private data class CommitmentSheetRow(
        val status: CommitmentStatus,
        val cells: List<SheetCell>,
    )

    private data class TransactionSheetRow(
        val sortKey: String,
        val date: LocalDate,
        val yearMonth: YearMonth,
        val type: String,
        val description: String,
        val category: String,
        val payment: String,
        val card: String,
        val signedAmountCents: Long,
    )
}

internal fun centsToExactDecimalLiteral(cents: Long): String {
    val sign = if (cents < 0L) "-" else ""
    val absolute = abs(cents)
    val whole = absolute / 100L
    val frac = (absolute % 100L).toString().padStart(2, '0')
    return "$sign$whole.$frac"
}

/** Days since 1899-12-30 (Google Sheets / Lotus serial date epoch). */
internal fun localDateToSheetsSerial(date: LocalDate): Long = date.toEpochDays() - SHEETS_EPOCH_DAYS

private val SHEETS_EPOCH_DAYS: Long = LocalDate(1899, 12, 30).toEpochDays()
