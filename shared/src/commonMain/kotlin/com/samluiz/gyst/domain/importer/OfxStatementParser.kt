package com.samluiz.gyst.domain.importer

import com.samluiz.gyst.domain.model.sha256
import kotlinx.datetime.LocalDate

/**
 * Offline parser for OFX/QFX 1.x (SGML) and 2.x (XML) bank and credit card statements.
 */
class OfxStatementParser {
    fun canParse(
        fileName: String,
        content: String,
    ): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "ofx" || ext == "qfx") return true
        val head = content.take(512).uppercase()
        return head.contains("OFXHEADER:") || head.contains("<OFX>") || head.contains("<STMTTRN>")
    }

    fun parse(content: String): StatementParseResult {
        val normalized = content.replace("\r\n", "\n").replace('\r', '\n')
        val isCreditCard =
            normalized.contains("<CCSTMTRS>", ignoreCase = true) ||
                normalized.contains("<CREDITCARDMSGSRSV1>", ignoreCase = true)
        val rows = mutableListOf<ParsedStatementRow>()
        var skipped = 0

        stmtTrnPattern.findAll(normalized).forEachIndexed { index, match ->
            val block = match.groupValues[1]
            val parsed = parseTransactionBlock(block, index, isCreditCard)
            if (parsed != null) {
                rows += parsed
            } else {
                skipped++
            }
        }
        return StatementParseResult(
            format = StatementFormat.OFX,
            rows = rows,
            skippedLines = skipped,
        )
    }

    private fun parseTransactionBlock(
        block: String,
        index: Int,
        isCreditCard: Boolean,
    ): ParsedStatementRow? {
        val date = extractTag(block, "DTPOSTED")?.let(::parseOfxDate) ?: return null
        val signedCents = extractTag(block, "TRNAMT")?.let(::parseSignedMoneyCents) ?: return null
        if (signedCents == 0L) return null

        val trnType = extractTag(block, "TRNTYPE")
        val name = extractTag(block, "NAME")?.cleanOfxText()
        val memo = extractTag(block, "MEMO")?.cleanOfxText()
        val fitId = extractTag(block, "FITID")?.trim()?.takeIf(String::isNotEmpty)
        val description = buildDescription(name, memo, trnType)

        val kind =
            when {
                signedCents < 0L -> StatementRowKind.EXPENSE
                isCreditCard || isRefundSignal(description) -> StatementRowKind.REFUND
                else -> StatementRowKind.INCOME
            }
        val amountCents = kotlin.math.abs(signedCents)
        val paymentMethod = inferStatementPaymentMethod(description, isCreditCard, trnType)
        val rowKey = fitId ?: "$index|$date|$amountCents|$description"
        val rowId = "ofx-${sha256(rowKey.encodeToByteArray()).take(16)}"

        return ParsedStatementRow(
            rowId = rowId,
            date = date,
            description = description,
            amountCents = amountCents,
            kind = kind,
            paymentMethod = paymentMethod,
            externalId = fitId,
            isCreditCardStatement = isCreditCard,
        )
    }

    private fun extractTag(
        block: String,
        tag: String,
    ): String? {
        val xmlMatch =
            Regex("<$tag>\\s*([^<]*?)\\s*</$tag>", RegexOption.IGNORE_CASE).find(block)
        if (xmlMatch != null) return xmlMatch.groupValues[1].trim().takeIf(String::isNotEmpty)
        val sgmlMatch =
            Regex("<$tag>([^<\\n]*)", RegexOption.IGNORE_CASE).find(block)
        return sgmlMatch?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
    }

    private fun parseOfxDate(raw: String): LocalDate? {
        val digits = raw.trim().takeWhile(Char::isDigit)
        if (digits.length < 8) return null
        val year = digits.substring(0, 4).toIntOrNull() ?: return null
        val month = digits.substring(4, 6).toIntOrNull() ?: return null
        val day = digits.substring(6, 8).toIntOrNull() ?: return null
        return runCatching { LocalDate(year, month, day) }.getOrNull()
    }

    private fun buildDescription(
        name: String?,
        memo: String?,
        trnType: String?,
    ): String {
        val primary =
            when {
                !name.isNullOrBlank() && !memo.isNullOrBlank() ->
                    if (memo.contains(name, ignoreCase = true)) {
                        memo
                    } else if (name.contains(memo, ignoreCase = true)) {
                        name
                    } else {
                        "$name - $memo"
                    }
                !memo.isNullOrBlank() -> memo
                !name.isNullOrBlank() -> name
                !trnType.isNullOrBlank() -> trnType
                else -> "OFX"
            }
        return primary.take(120)
    }

    private fun String.cleanOfxText(): String =
        replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(whitespace, " ")
            .trim()

    private companion object {
        val stmtTrnPattern =
            Regex("<STMTTRN>(.*?)</STMTTRN>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val whitespace = Regex("\\s+")
    }
}
