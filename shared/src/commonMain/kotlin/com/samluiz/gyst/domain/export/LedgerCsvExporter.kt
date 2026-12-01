package com.samluiz.gyst.domain.export

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.displayDescription
import kotlin.math.abs

/**
 * Formats Gyst ledger expenses and inflows into an RFC-4180 UTF-8 CSV (with BOM for spreadsheet
 * compatibility on Windows/Excel and Google Sheets).
 */
object LedgerCsvExporter {
    fun formatCsv(
        expenses: List<Expense>,
        incomes: List<IncomeEntry>,
        categories: List<Category>,
        creditCards: List<CreditCard>,
    ): String {
        val categoryById = categories.associateBy { it.id }
        val cardById = creditCards.associateBy { it.id }
        val rows =
            buildList {
                expenses.forEach { expense ->
                    add(
                        CsvExportRow(
                            date = expense.occurredAt.toString(),
                            type = "EXPENSE",
                            description = expense.displayDescription().orEmpty(),
                            category = categoryById[expense.categoryId]?.name.orEmpty(),
                            paymentMethod = expense.paymentMethod.name,
                            creditCard = expense.creditCardId?.let { cardById[it]?.name }.orEmpty(),
                            amountCents = -expense.amountCents,
                        ),
                    )
                }
                incomes.forEach { income ->
                    add(
                        CsvExportRow(
                            date = income.receivedAt.toString(),
                            type = income.kind.name,
                            description = income.description,
                            category = "",
                            paymentMethod = "",
                            creditCard = "",
                            amountCents = income.amountCents,
                        ),
                    )
                }
            }.sortedByDescending { it.date }

        return buildString {
            append('\uFEFF')
            appendLine("date,type,description,category,payment_method,credit_card,amount")
            rows.forEach { row ->
                append(csvCell(row.date)).append(',')
                append(csvCell(row.type)).append(',')
                append(csvCell(row.description)).append(',')
                append(csvCell(row.category)).append(',')
                append(csvCell(row.paymentMethod)).append(',')
                append(csvCell(row.creditCard)).append(',')
                appendLine(formatSignedDecimal(row.amountCents))
            }
        }
    }

    private fun csvCell(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (escaped.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"$escaped\""
        } else {
            escaped
        }
    }

    private fun formatSignedDecimal(cents: Long): String {
        val sign = if (cents < 0L) "-" else ""
        val absCents = abs(cents)
        val whole = absCents / 100L
        val frac = (absCents % 100L).toString().padStart(2, '0')
        return "$sign$whole.$frac"
    }

    private data class CsvExportRow(
        val date: String,
        val type: String,
        val description: String,
        val category: String,
        val paymentMethod: String,
        val creditCard: String,
        val amountCents: Long,
    )
}
