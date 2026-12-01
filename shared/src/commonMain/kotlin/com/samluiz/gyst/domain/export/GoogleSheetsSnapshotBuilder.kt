package com.samluiz.gyst.domain.export

import com.samluiz.gyst.domain.model.Category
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
import com.samluiz.gyst.domain.model.displayDescription
import kotlin.math.abs

sealed interface SheetCell {
    data class Text(val value: String) : SheetCell

    data class CurrencyCents(val cents: Long) : SheetCell

    data class Formula(val expression: String) : SheetCell
}

data class ManagedSheetTab(
    val title: String,
    val rows: List<List<SheetCell>>,
    val currencyColumnIndices: Set<Int> = emptySet(),
    val percentColumnIndices: Set<Int> = emptySet(),
)

data class GoogleSheetsWorkbookSnapshot(
    val title: String,
    val tabs: List<ManagedSheetTab>,
)

/**
 * Pure domain builder that converts Gyst's full historical ledger + 12-month forecast into a
 * 4-tab Google Sheets workbook snapshot. All monetary math remains strictly in [Long] cents.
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
        languageCode: String,
    ): GoogleSheetsWorkbookSnapshot {
        val pt = languageCode.lowercase().startsWith("pt")
        val categoryById = categories.associateBy { it.id }
        val cardById = creditCards.associateBy { it.id }

        val summaryTab = buildSummaryTab(monthlySummaries, pt)
        val transactionsTab = buildTransactionsTab(expenses, incomes, categoryById, cardById, pt)
        val commitmentsTab = buildCommitmentsTab(subscriptions, installments, categoryById, pt)
        val forecastTab = buildForecastTab(forecast, pt)

        return GoogleSheetsWorkbookSnapshot(
            title = if (pt) "Gyst — Finanças" else "Gyst — Finances",
            tabs = listOf(summaryTab, transactionsTab, commitmentsTab, forecastTab),
        )
    }

    private fun buildSummaryTab(
        summaries: List<MonthlySummary>,
        pt: Boolean,
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Mês", "Receitas", "Despesas", "Compromissos", "Saldo Livre", "Poupança (%)")
            } else {
                listOf("Month", "Income", "Expenses", "Commitments", "Free Balance", "Savings (%)")
            }.map(SheetCell::Text)

        val ordered = summaries.sortedByDescending { it.yearMonth.year * 100 + it.yearMonth.month }
        val dataRows =
            ordered.mapIndexed { index, summary ->
                val rowNum = index + 2
                listOf(
                    SheetCell.Text(summary.yearMonth.toString()),
                    SheetCell.CurrencyCents(summary.totalIncomeCents),
                    SheetCell.CurrencyCents(summary.spentTotalCents),
                    SheetCell.CurrencyCents(summary.commitmentsCents),
                    SheetCell.CurrencyCents(summary.remainingTotalCents),
                    SheetCell.Formula("=IF(B$rowNum>0,E$rowNum/B$rowNum,0)"),
                )
            }
        return ManagedSheetTab(
            title = if (pt) "Resumo" else "Summary",
            rows = listOf(header) + dataRows,
            currencyColumnIndices = setOf(1, 2, 3, 4),
            percentColumnIndices = setOf(5),
        )
    }

    private fun buildTransactionsTab(
        expenses: List<Expense>,
        incomes: List<IncomeEntry>,
        categoryById: Map<String, Category>,
        cardById: Map<String, CreditCard>,
        pt: Boolean,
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
                            date = expense.occurredAt.toString(),
                            yearMonth = YearMonth.fromDate(expense.occurredAt).toString(),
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
                            date = income.receivedAt.toString(),
                            yearMonth = YearMonth.fromDate(income.receivedAt).toString(),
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
                    SheetCell.Text(row.date),
                    SheetCell.Text(row.yearMonth),
                    SheetCell.Text(row.type),
                    SheetCell.Text(row.description),
                    SheetCell.Text(row.category),
                    SheetCell.Text(row.payment),
                    SheetCell.Text(row.card),
                    SheetCell.CurrencyCents(row.signedAmountCents),
                )
            }
        return ManagedSheetTab(
            title = if (pt) "Lançamentos" else "Transactions",
            rows = listOf(header) + dataRows,
            currencyColumnIndices = setOf(7),
        )
    }

    private fun buildCommitmentsTab(
        subscriptions: List<Subscription>,
        installments: List<InstallmentPlan>,
        categoryById: Map<String, Category>,
        pt: Boolean,
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Tipo", "Nome", "Categoria", "Valor Mensal", "Detalhe", "Início", "Fim", "Status")
            } else {
                listOf("Type", "Name", "Category", "Monthly Amount", "Details", "Start", "End", "Status")
            }.map(SheetCell::Text)

        val rows =
            buildList {
                subscriptions.sortedByDescending { it.active }.forEach { sub ->
                    val status = statusLabel(sub.active, pt)
                    val detail = if (pt) "Dia ${sub.billingDay}" else "Day ${sub.billingDay}"
                    add(
                        listOf(
                            SheetCell.Text(if (pt) "Assinatura" else "Subscription"),
                            SheetCell.Text(sub.name),
                            SheetCell.Text(categoryById[sub.categoryId]?.name.orEmpty()),
                            SheetCell.CurrencyCents(sub.amountCents),
                            SheetCell.Text(detail),
                            SheetCell.Text(sub.startYearMonth.toString()),
                            SheetCell.Text(""),
                            SheetCell.Text(status),
                        ),
                    )
                }
                installments.sortedByDescending { it.active }.forEach { inst ->
                    val status = statusLabel(inst.active, pt)
                    val detail = "${inst.totalInstallments}x"
                    add(
                        listOf(
                            SheetCell.Text(if (pt) "Parcelamento" else "Installment"),
                            SheetCell.Text(inst.name),
                            SheetCell.Text(categoryById[inst.categoryId]?.name.orEmpty()),
                            SheetCell.CurrencyCents(inst.monthlyAmountCents),
                            SheetCell.Text(detail),
                            SheetCell.Text(inst.startYearMonth.toString()),
                            SheetCell.Text(inst.endYearMonth.toString()),
                            SheetCell.Text(status),
                        ),
                    )
                }
            }
        return ManagedSheetTab(
            title = if (pt) "Compromissos" else "Commitments",
            rows = listOf(header) + rows,
            currencyColumnIndices = setOf(3),
        )
    }

    private fun buildForecastTab(
        forecast: List<ForecastMonth>,
        pt: Boolean,
    ): ManagedSheetTab {
        val header =
            if (pt) {
                listOf("Mês", "Renda Prevista", "Compromissos", "Recorrentes", "Gasto Previsto", "Saldo Livre")
            } else {
                listOf("Month", "Expected Income", "Commitments", "Recurring", "Expected Spend", "Expected Free")
            }.map(SheetCell::Text)

        val dataRows =
            forecast.map { month ->
                listOf(
                    SheetCell.Text(month.yearMonth.toString()),
                    SheetCell.CurrencyCents(month.incomeCents),
                    SheetCell.CurrencyCents(month.commitmentsCents),
                    SheetCell.CurrencyCents(month.recurringCents),
                    SheetCell.CurrencyCents(month.expectedSpendCents),
                    SheetCell.CurrencyCents(month.expectedFreeBalanceCents),
                )
            }
        return ManagedSheetTab(
            title = if (pt) "Projeção 12M" else "Forecast 12M",
            rows = listOf(header) + dataRows,
            currencyColumnIndices = setOf(1, 2, 3, 4, 5),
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

    private fun statusLabel(
        active: Boolean,
        pt: Boolean,
    ): String =
        when {
            active && pt -> "Ativo"
            active -> "Active"
            pt -> "Inativo"
            else -> "Inactive"
        }

    private data class TransactionSheetRow(
        val sortKey: String,
        val date: String,
        val yearMonth: String,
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
