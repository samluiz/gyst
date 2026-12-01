package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.importer.MerchantCategoryMatcher
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.importer.inferStatementPaymentMethod
import com.samluiz.gyst.domain.importer.isRefundSignal
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/**
 * Pure domain mapper that turns raw Open Finance transactions into deduplicated, categorized,
 * noise-filtered review items ready for direct import or user confirmation.
 */
object OpenFinanceTransactionMapper {
    fun buildReviewItems(
        transactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        alreadyImportedExternalIds: Set<String>,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
    ): List<OpenFinanceReviewItem> {
        val matcher = MerchantCategoryMatcher(existingExpenses, categories)
        val fallbackCategoryId = categories.firstOrNull()?.id
        val seenExternalIds = alreadyImportedExternalIds.toMutableSet()

        return transactions
            .filter { it.amountCents > 0L }
            .sortedByDescending { it.date }
            .mapNotNull { tx ->
                if (!seenExternalIds.add(tx.externalId)) return@mapNotNull null

                val account = accountsById[tx.accountId]
                val isCreditAccount = tx.accountType == OpenFinanceAccountType.CREDIT
                val displayDescription = formatDisplayDescription(tx)
                val kind = classifyKind(tx, isCreditAccount)
                val invoiceNoise = isInvoicePaymentNoise(tx, isCreditAccount, hasConnectedCreditCard)
                val duplicate = isHeuristicDuplicate(tx, displayDescription, kind, existingExpenses, existingIncomes)
                val paymentMethod =
                    if (isCreditAccount) {
                        PaymentMethod.CREDIT
                    } else {
                        inferStatementPaymentMethod(displayDescription, isCreditCard = false)
                    }
                val categoryId =
                    if (kind == StatementRowKind.EXPENSE) {
                        matcher.matchCategoryId(description = displayDescription)
                            ?: matchProviderCategory(tx.providerCategory, categories)
                            ?: fallbackCategoryId
                    } else {
                        null
                    }
                val creditCardId =
                    if (isCreditAccount && kind == StatementRowKind.EXPENSE) {
                        account?.mappedCreditCardId
                    } else {
                        null
                    }

                OpenFinanceReviewItem(
                    transaction = tx.copy(description = displayDescription),
                    selected = !duplicate && !invoiceNoise,
                    kind = kind,
                    categoryId = categoryId,
                    paymentMethod = paymentMethod,
                    creditCardId = creditCardId,
                    isPossibleDuplicate = duplicate,
                    isInvoiceNoise = invoiceNoise,
                )
            }
    }

    internal fun formatDisplayDescription(tx: OpenFinanceTransaction): String {
        val base = tx.description.trim().ifBlank { tx.institutionName }
        val num = tx.installmentNumber
        val total = tx.totalInstallments
        if (num == null || total == null || total <= 1) return base
        val suffix = "$num/$total"
        return if (base.contains(suffix)) base else "$base ($suffix)"
    }

    private fun classifyKind(
        tx: OpenFinanceTransaction,
        isCreditAccount: Boolean,
    ): StatementRowKind =
        when (tx.direction) {
            OpenFinanceDirection.DEBIT -> StatementRowKind.EXPENSE
            OpenFinanceDirection.CREDIT ->
                if (isCreditAccount || isRefundSignal(tx.description)) {
                    StatementRowKind.REFUND
                } else {
                    StatementRowKind.INCOME
                }
        }

    internal fun isInvoicePaymentNoise(
        tx: OpenFinanceTransaction,
        isCreditAccount: Boolean,
        hasConnectedCreditCard: Boolean,
    ): Boolean {
        val normalized = normalizeTransactionText(tx.description)
        if (isCreditAccount && tx.direction == OpenFinanceDirection.CREDIT) {
            return CREDIT_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
        }
        if (!isCreditAccount && hasConnectedCreditCard && tx.direction == OpenFinanceDirection.DEBIT) {
            return BANK_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
        }
        return false
    }

    private fun isHeuristicDuplicate(
        tx: OpenFinanceTransaction,
        description: String,
        kind: StatementRowKind,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
    ): Boolean {
        val normalizedDesc = normalizeTransactionText(description)
        return when (kind) {
            StatementRowKind.EXPENSE ->
                existingExpenses.any { existing ->
                    existing.amountCents == tx.amountCents &&
                        daysApart(existing.occurredAt, tx.date) <= 1 &&
                        (
                            existing.occurredAt == tx.date ||
                                normalizeTransactionText(existing.displayDescription().orEmpty()) == normalizedDesc
                        )
                }
            StatementRowKind.INCOME, StatementRowKind.REFUND ->
                existingIncomes.any { existing ->
                    existing.amountCents == tx.amountCents &&
                        daysApart(existing.receivedAt, tx.date) <= 1
                }
        }
    }

    internal fun matchProviderCategory(
        providerCategory: String?,
        categories: List<Category>,
    ): String? {
        val raw = providerCategory?.trim()?.takeIf(String::isNotBlank) ?: return null
        val normalizedProvider = normalizeTransactionText(raw)
        categories.firstOrNull { cat ->
            val normalizedCat = normalizeTransactionText(cat.name)
            normalizedCat == normalizedProvider ||
                normalizedProvider.contains(normalizedCat) ||
                normalizedCat.contains(normalizedProvider)
        }?.let { return it.id }

        val targetKeywords =
            PROVIDER_CATEGORY_SYNONYMS.entries
                .firstOrNull { (key, _) -> normalizedProvider.contains(key) }
                ?.value
                ?: return null

        return categories.firstOrNull { cat ->
            val normalizedCat = normalizeTransactionText(cat.name)
            targetKeywords.any { keyword -> normalizedCat.contains(keyword) }
        }?.id
    }

    private fun daysApart(
        a: LocalDate,
        b: LocalDate,
    ): Int = abs((a.toEpochDays() - b.toEpochDays()).toInt())

    private val CREDIT_INVOICE_PAYMENT_SIGNALS =
        listOf(
            "pagamento recebido",
            "pagamento de fatura",
            "pagamento fatura",
            "pagamento efetuado",
            "pagto fatura",
            "credit card payment",
            "payment received",
        )

    private val BANK_INVOICE_PAYMENT_SIGNALS =
        listOf(
            "pagamento de fatura",
            "pagamento fatura",
            "pagto fatura",
            "fatura cartao",
            "fatura do cartao",
            "pagamento cartao",
            "credit card payment",
        )

    private val PROVIDER_CATEGORY_SYNONYMS =
        mapOf(
            "groceries" to listOf("mercado", "supermercado", "alimentacao", "grocery"),
            "supermarket" to listOf("mercado", "supermercado", "alimentacao", "grocery"),
            "eating out" to listOf("lanche", "restaurante", "delivery", "alimentacao", "food"),
            "food delivery" to listOf("delivery", "lanche", "restaurante", "alimentacao"),
            "restaurant" to listOf("restaurante", "lanche", "alimentacao", "food"),
            "pharmacy" to listOf("saude", "farmacia", "health"),
            "healthcare" to listOf("saude", "medico", "health"),
            "health" to listOf("saude", "health"),
            "housing" to listOf("moradia", "casa", "aluguel", "housing"),
            "utilities" to listOf("moradia", "contas", "casa", "utilities"),
            "telecommunications" to listOf("internet", "celular", "moradia", "telecom"),
            "internet" to listOf("internet", "moradia"),
            "transportation" to listOf("carro", "transporte", "uber", "combustivel", "transport"),
            "automotive" to listOf("carro", "transporte", "combustivel", "auto"),
            "gas" to listOf("carro", "combustivel", "transporte"),
            "entertainment" to listOf("lazer", "entretenimento", "entertainment"),
            "shopping" to listOf("vestuario", "compras", "shopping"),
            "clothing" to listOf("vestuario", "roupa", "shopping"),
            "digital services" to listOf("assinatura", "tecnologia", "produtividade", "digital"),
            "software" to listOf("tecnologia", "produtividade", "assinatura"),
            "pets" to listOf("pet", "veterinario"),
            "investments" to listOf("investimento", "reserva", "investment"),
            "education" to listOf("educacao", "curso", "education"),
        )
}

/**
 * Exact decimal string (e.g. `"-45.9"`, `"1200.50"`, `"100"`) to signed [Long] cents without
 * ever using floating-point arithmetic.
 */
internal fun parseExactJsonDecimalToCents(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val negative = trimmed.startsWith('-')
    val unsigned = trimmed.trimStart('+', '-')
    if (unsigned.isEmpty()) return null
    val dotIndex = unsigned.indexOf('.')
    val wholeStr = if (dotIndex >= 0) unsigned.substring(0, dotIndex) else unsigned
    val fracStr = if (dotIndex >= 0) unsigned.substring(dotIndex + 1) else ""
    if (wholeStr.isEmpty() || !wholeStr.all(Char::isDigit) || !fracStr.all(Char::isDigit)) return null
    val whole = wholeStr.toLongOrNull() ?: return null
    val paddedFrac = fracStr.padEnd(2, '0')
    val baseFrac = paddedFrac.take(2).toLongOrNull() ?: return null
    val roundUp = if (fracStr.length > 2 && fracStr[2] >= '5') 1L else 0L
    val cents = whole * 100L + baseFrac + roundUp
    return if (negative) -cents else cents
}

/** Parses one-per-line or comma/semicolon-separated Pluggy Item IDs cleanly. */
fun parseOpenFinanceItemIds(raw: String): List<String> =
    raw
        .split('\n', '\r', ',', ';', ' ')
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()
