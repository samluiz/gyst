package com.samluiz.gyst.domain.importer

import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.datetime.LocalDate

enum class StatementFormat { CSV, OFX }

enum class CsvMigrationFormat { GENERIC, MOBILLS, ORGANIZZE, NUBANK, INTER }

enum class StatementRowKind { EXPENSE, INCOME, REFUND }

data class ParsedStatementRow(
    val rowId: String,
    val date: LocalDate,
    val description: String,
    val amountCents: Long,
    val kind: StatementRowKind,
    val paymentMethod: PaymentMethod,
    val externalId: String? = null,
    val isCreditCardStatement: Boolean = false,
    val categoryHint: String? = null,
)

data class StatementParseResult(
    val format: StatementFormat,
    val rows: List<ParsedStatementRow>,
    val skippedLines: Int = 0,
    val detectedSource: CsvMigrationFormat = CsvMigrationFormat.GENERIC,
)

data class StatementFilePayload(
    val fileName: String,
    val content: String,
)

sealed interface StatementFilePickResult {
    data class Selected(val payload: StatementFilePayload) : StatementFilePickResult

    data object Cancelled : StatementFilePickResult

    data class Failed(val message: String) : StatementFilePickResult
}

interface StatementFilePickerService {
    val isAvailable: Boolean

    suspend fun pickStatementFile(): StatementFilePickResult
}

class UnsupportedStatementFilePickerService : StatementFilePickerService {
    override val isAvailable: Boolean = false

    override suspend fun pickStatementFile(): StatementFilePickResult =
        StatementFilePickResult.Failed("Statement import is not available on this platform.")
}

internal fun parseSignedMoneyCents(raw: String): Long? {
    val cleaned =
        raw.trim()
            .replace("\u00A0", "")
            .replace("R$", "", ignoreCase = true)
            .replace("BRL", "", ignoreCase = true)
            .replace("US$", "", ignoreCase = true)
            .replace("USD", "", ignoreCase = true)
            .replace("€", "")
            .replace("$", "")
            .replace(" ", "")
    if (cleaned.isEmpty()) return null
    val negative = cleaned.startsWith('-') || (cleaned.startsWith('(') && cleaned.endsWith(')'))
    val unsigned = cleaned.trimStart('+', '-', '(').trimEnd(')')
    if (unsigned.isEmpty() || !unsigned.all { it.isDigit() || it == '.' || it == ',' }) return null

    val lastComma = unsigned.lastIndexOf(',')
    val lastDot = unsigned.lastIndexOf('.')
    val decimalSepIndex =
        when {
            lastComma >= 0 && lastDot >= 0 -> maxOf(lastComma, lastDot)
            lastComma >= 0 -> if (unsigned.length - lastComma - 1 in 1..2) lastComma else -1
            lastDot >= 0 -> if (unsigned.length - lastDot - 1 in 1..2) lastDot else -1
            else -> -1
        }
    val wholePart: String
    val fracPart: String
    if (decimalSepIndex >= 0) {
        wholePart = unsigned.substring(0, decimalSepIndex).filter(Char::isDigit)
        fracPart = unsigned.substring(decimalSepIndex + 1).filter(Char::isDigit).padEnd(2, '0').take(2)
    } else {
        wholePart = unsigned.filter(Char::isDigit)
        fracPart = "00"
    }
    if (wholePart.isEmpty()) return null
    val whole = wholePart.toLongOrNull() ?: return null
    val frac = fracPart.toLongOrNull() ?: return null
    val cents = whole * 100L + frac
    return if (negative) -cents else cents
}

internal fun inferStatementPaymentMethod(
    description: String,
    isCreditCard: Boolean,
    ofxTrnType: String? = null,
): PaymentMethod {
    if (isCreditCard) return PaymentMethod.CREDIT
    val lower = description.lowercase()
    return when {
        Regex("\\bpix\\b").containsMatchIn(lower) -> PaymentMethod.PIX
        Regex("(?:cr[eé]dito|cart[aã]o\\s+de\\s+cr[eé]dito|fatura)").containsMatchIn(lower) -> PaymentMethod.CREDIT
        Regex("(?:ted|doc|transfer[eê]ncia|transf\\b)").containsMatchIn(lower) ||
            ofxTrnType.equals("XFER", ignoreCase = true) -> PaymentMethod.TRANSFER
        Regex("(?:saque|dinheiro|atm)").containsMatchIn(lower) ||
            ofxTrnType.equals("ATM", ignoreCase = true) ||
            ofxTrnType.equals("CASH", ignoreCase = true) -> PaymentMethod.CASH
        else -> PaymentMethod.DEBIT
    }
}

internal fun isRefundSignal(description: String): Boolean {
    val lower = description.lowercase()
    return Regex("(?:estorno|reembolso|cashback|devolu[cç][aã]o|refund|chargeback)").containsMatchIn(lower)
}
