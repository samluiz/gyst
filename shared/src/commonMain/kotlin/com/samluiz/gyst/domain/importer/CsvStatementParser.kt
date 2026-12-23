package com.samluiz.gyst.domain.importer

import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.model.sha256
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/**
 * Offline CSV bank & credit-card statement parser supporting common Brazilian bank & app exports
 * (Mobills, Organizze, Nubank, Banco Inter, Itaú, C6, BTG, Bradesco, Santander) as well as generic CSV files.
 */
class CsvStatementParser {
    fun detectSource(
        content: String,
        fileName: String = "",
    ): CsvMigrationFormat {
        val stripped = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val rawLines = stripped.lines().filter { it.isNotBlank() }
        if (rawLines.isEmpty()) return CsvMigrationFormat.GENERIC
        val delimiter = detectDelimiter(rawLines.take(10))
        val parsedLines = rawLines.take(10).map { parseCsvLine(it, delimiter) }
        val headerIndex = findHeaderRowIndex(parsedLines)
        val header = if (headerIndex >= 0) parsedLines[headerIndex] else emptyList()
        return detectMigrationFormat(header, fileName)
    }

    fun parse(
        content: String,
        fileName: String = "",
    ): StatementParseResult {
        val stripped = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val rawLines = stripped.lines().filter { it.isNotBlank() }
        if (rawLines.isEmpty()) {
            return StatementParseResult(format = StatementFormat.CSV, rows = emptyList())
        }

        val delimiter = detectDelimiter(rawLines.take(10))
        val parsedLines = rawLines.map { parseCsvLine(it, delimiter) }
        val headerIndex = findHeaderRowIndex(parsedLines)
        val header = if (headerIndex >= 0) parsedLines[headerIndex] else emptyList()
        val detectedSource = detectMigrationFormat(header, fileName)
        val mapping =
            if (headerIndex >= 0) {
                resolveColumns(header)
            } else {
                guessColumnsWithoutHeader(parsedLines.first())
            }
        val isCreditCard = isLikelyCreditCardCsv(fileName, header)
        val dataRows = if (headerIndex >= 0) parsedLines.drop(headerIndex + 1) else parsedLines

        val rows = mutableListOf<ParsedStatementRow>()
        var skipped = 0
        dataRows.forEachIndexed { index, cols ->
            val parsed = parseRow(cols, mapping, isCreditCard, index)
            if (parsed != null) {
                rows += parsed
            } else {
                skipped++
            }
        }
        return StatementParseResult(
            format = StatementFormat.CSV,
            rows = rows,
            skippedLines = skipped,
            detectedSource = detectedSource,
        )
    }

    private fun parseRow(
        cols: List<String>,
        mapping: CsvColumnMapping,
        isCreditCard: Boolean,
        index: Int,
    ): ParsedStatementRow? {
        val dateRaw = cols.getOrNull(mapping.dateIndex)?.trim() ?: return null
        val date = parseFlexibleDate(dateRaw) ?: return null
        val description =
            cols.getOrNull(mapping.descriptionIndex)
                ?.trim()
                ?.replace(whitespace, " ")
                ?.take(120)
                ?.takeIf(String::isNotEmpty)
                ?: mapping.fallbackDescriptionIndex
                    ?.let { cols.getOrNull(it)?.trim()?.replace(whitespace, " ")?.take(120) }
                    ?.takeIf(String::isNotEmpty)
                ?: return null

        val signedCents = resolveSignedAmount(cols, mapping) ?: return null
        if (signedCents == 0L) return null

        val kind =
            if (isCreditCard) {
                if (signedCents > 0L) StatementRowKind.EXPENSE else StatementRowKind.REFUND
            } else {
                when {
                    signedCents < 0L -> StatementRowKind.EXPENSE
                    isRefundSignal(description) -> StatementRowKind.REFUND
                    else -> StatementRowKind.INCOME
                }
            }
        val amountCents = kotlin.math.abs(signedCents)
        val paymentMethod = inferStatementPaymentMethod(description, isCreditCard)
        val externalId = mapping.externalIdIndex?.let { cols.getOrNull(it)?.trim()?.takeIf(String::isNotEmpty) }
        val categoryHint = mapping.categoryIndex?.let { cols.getOrNull(it)?.trim()?.takeIf(String::isNotEmpty) }
        val rowKey = externalId ?: "$index|$date|$amountCents|$description"
        val rowId = "csv-${sha256(rowKey.encodeToByteArray()).take(16)}"

        return ParsedStatementRow(
            rowId = rowId,
            date = date,
            description = description,
            amountCents = amountCents,
            kind = kind,
            paymentMethod = paymentMethod,
            externalId = externalId,
            isCreditCardStatement = isCreditCard,
            categoryHint = categoryHint,
        )
    }

    private fun resolveSignedAmount(
        cols: List<String>,
        mapping: CsvColumnMapping,
    ): Long? {
        if (mapping.amountIndex != null) {
            val raw = cols.getOrNull(mapping.amountIndex)?.trim().orEmpty()
            val parsed = parseSignedMoneyCents(raw) ?: return null
            val typeSignal = mapping.typeIndex?.let { cols.getOrNull(it)?.trim()?.lowercase() }
            return when {
                typeSignal == null || parsed < 0L -> parsed
                typeSignal in setOf("d", "debito", "débito", "debit", "saida", "saída", "despesa") -> -parsed
                else -> parsed
            }
        }
        val debit = mapping.debitIndex?.let { cols.getOrNull(it) }?.let(::parseSignedMoneyCents)?.let(::abs)
        val credit = mapping.creditIndex?.let { cols.getOrNull(it) }?.let(::parseSignedMoneyCents)?.let(::abs)
        return when {
            debit != null && debit > 0L -> -debit
            credit != null && credit > 0L -> credit
            else -> null
        }
    }

    private fun detectDelimiter(sampleLines: List<String>): Char {
        var semicolons = 0
        var commas = 0
        sampleLines.forEach { line ->
            var inQuotes = false
            line.forEach { ch ->
                when {
                    ch == '"' -> inQuotes = !inQuotes
                    !inQuotes && ch == ';' -> semicolons++
                    !inQuotes && ch == ',' -> commas++
                }
            }
        }
        return if (semicolons > 0 && semicolons >= commas) ';' else ','
    }

    private fun detectMigrationFormat(
        header: List<String>,
        fileName: String,
    ): CsvMigrationFormat {
        val normalized = header.map(::normalizeHeader).toSet()
        val lowerName = fileName.lowercase()
        val hasCategory = normalized.any { it in CATEGORY_HEADERS }
        val hasAccount = normalized.any { it in ACCOUNT_HEADERS }
        val hasStatus = normalized.any { it in STATUS_HEADERS }
        val hasId = normalized.any { it in ID_HEADERS }
        val hasTitle = "title" in normalized || "titulo" in normalized
        val hasInterDate = "data lancamento" in normalized
        val hasHistorico = "historico" in normalized

        return when {
            lowerName.contains("mobills") || (hasCategory && hasAccount && !hasStatus) ->
                CsvMigrationFormat.MOBILLS
            lowerName.contains("organizze") || (hasCategory && hasStatus) ->
                CsvMigrationFormat.ORGANIZZE
            lowerName.contains("nubank") || lowerName.startsWith("nu_") || hasId || (hasTitle && !hasCategory) ->
                CsvMigrationFormat.NUBANK
            lowerName.contains("inter") || (hasInterDate && hasHistorico) ->
                CsvMigrationFormat.INTER
            else -> CsvMigrationFormat.GENERIC
        }
    }

    private fun findHeaderRowIndex(lines: List<List<String>>): Int {
        lines.take(8).forEachIndexed { idx, row ->
            val normalized = row.map(::normalizeHeader)
            val hasDate = normalized.any { it in DATE_HEADERS }
            val hasDesc = normalized.any { it in DESCRIPTION_HEADERS }
            val hasAmount = normalized.any { it in AMOUNT_HEADERS || it in DEBIT_HEADERS || it in CREDIT_HEADERS }
            if (hasDate && (hasDesc || hasAmount)) return idx
        }
        return -1
    }

    private fun resolveColumns(header: List<String>): CsvColumnMapping {
        val normalized = header.map(::normalizeHeader)
        val dateIdx = normalized.indexOfFirst { it in DATE_HEADERS }.takeIf { it >= 0 } ?: 0
        val explicitDescIdx = normalized.indexOfFirst { it == "descricao" || it == "description" }.takeIf { it >= 0 }
        val descIdx =
            explicitDescIdx
                ?: normalized.indexOfFirst { it in DESCRIPTION_HEADERS }.takeIf { it >= 0 }
                ?: normalized.indices.firstOrNull { it != dateIdx } ?: 1
        val fallbackDescIdx =
            if (explicitDescIdx != null) {
                normalized.indexOfFirst { it == "historico" || it == "memo" }.takeIf { it >= 0 && it != descIdx }
            } else {
                null
            }
        val amountIdx = normalized.indexOfFirst { it in AMOUNT_HEADERS }.takeIf { it >= 0 }
        val debitIdx = normalized.indexOfFirst { it in DEBIT_HEADERS }.takeIf { it >= 0 }
        val creditIdx = normalized.indexOfFirst { it in CREDIT_HEADERS }.takeIf { it >= 0 }
        val typeIdx = normalized.indexOfFirst { it in TYPE_HEADERS }.takeIf { it >= 0 }
        val idIdx = normalized.indexOfFirst { it in ID_HEADERS }.takeIf { it >= 0 }
        val categoryIdx = normalized.indexOfFirst { it in CATEGORY_HEADERS }.takeIf { it >= 0 }
        val resolvedAmountIdx =
            if (amountIdx != null || debitIdx != null || creditIdx != null) {
                amountIdx
            } else {
                normalized.indices.lastOrNull { it != dateIdx && it != descIdx }
            }
        return CsvColumnMapping(
            dateIndex = dateIdx,
            descriptionIndex = descIdx,
            fallbackDescriptionIndex = fallbackDescIdx,
            amountIndex = resolvedAmountIdx,
            debitIndex = debitIdx,
            creditIndex = creditIdx,
            typeIndex = typeIdx,
            externalIdIndex = idIdx,
            categoryIndex = categoryIdx,
        )
    }

    private fun guessColumnsWithoutHeader(firstRow: List<String>): CsvColumnMapping {
        val dateIdx = firstRow.indexOfFirst { parseFlexibleDate(it.trim()) != null }.takeIf { it >= 0 } ?: 0
        val amountIdx =
            firstRow.indices.lastOrNull { it != dateIdx && parseSignedMoneyCents(firstRow[it]) != null }
                ?: (firstRow.lastIndex.coerceAtLeast(1))
        val descIdx = firstRow.indices.firstOrNull { it != dateIdx && it != amountIdx } ?: 1
        return CsvColumnMapping(
            dateIndex = dateIdx,
            descriptionIndex = descIdx,
            amountIndex = amountIdx,
        )
    }

    private fun isLikelyCreditCardCsv(
        fileName: String,
        header: List<String>,
    ): Boolean {
        val lowerName = fileName.lowercase()
        if (lowerName.contains("fatura") || lowerName.contains("cartao") || lowerName.contains("credit")) {
            return true
        }
        val normalized = header.map(::normalizeHeader)
        // Nubank credit card CSV exports exactly: date,title,amount (or data,categoria,titulo,valor)
        val hasTitle = normalized.contains("title") || normalized.contains("titulo")
        val hasId = normalized.contains("identificador") || normalized.contains("id")
        return hasTitle && !hasId
    }

    private fun normalizeHeader(raw: String): String =
        normalizeTransactionText(raw)
            .replace("(", "")
            .replace(")", "")
            .replace("r$", "")
            .trim()

    private fun parseFlexibleDate(raw: String): LocalDate? {
        val cleaned = raw.trim().substringBefore(' ').substringBefore('T')
        isoDateRegex.matchEntire(cleaned)?.let { match ->
            return runCatching {
                LocalDate(
                    match.groupValues[1].toInt(),
                    match.groupValues[2].toInt(),
                    match.groupValues[3].toInt(),
                )
            }.getOrNull()
        }
        brDateRegex.matchEntire(cleaned)?.let { match ->
            val rawYear = match.groupValues[3].toInt()
            val fullYear = if (rawYear < 100) 2000 + rawYear else rawYear
            return runCatching {
                LocalDate(
                    fullYear,
                    match.groupValues[2].toInt(),
                    match.groupValues[1].toInt(),
                )
            }.getOrNull()
        }
        return null
    }

    private fun parseCsvLine(
        line: String,
        delimiter: Char,
    ): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> {
                    result += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        result += current.toString()
        return result
    }

    private data class CsvColumnMapping(
        val dateIndex: Int,
        val descriptionIndex: Int,
        val fallbackDescriptionIndex: Int? = null,
        val amountIndex: Int? = null,
        val debitIndex: Int? = null,
        val creditIndex: Int? = null,
        val typeIndex: Int? = null,
        val externalIdIndex: Int? = null,
        val categoryIndex: Int? = null,
    )

    private companion object {
        val whitespace = Regex("\\s+")
        val isoDateRegex = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")
        val brDateRegex = Regex("(\\d{1,2})[/-](\\d{1,2})[/-](\\d{2,4})")

        val DATE_HEADERS =
            setOf(
                "data",
                "date",
                "data lancamento",
                "data da compra",
                "data compra",
                "data transacao",
                "dt",
                "data movimentacao",
            )
        val DESCRIPTION_HEADERS =
            setOf(
                "descricao",
                "description",
                "title",
                "titulo",
                "historico",
                "estabelecimento",
                "lancamento",
                "memo",
                "merchant",
                "nome",
                "detalhe",
            )
        val AMOUNT_HEADERS =
            setOf(
                "valor",
                "amount",
                "value",
                "quantia",
                "preco",
                "valor em r$",
                "valor r$",
            )
        val DEBIT_HEADERS = setOf("debito", "debit", "saida", "despesa")
        val CREDIT_HEADERS = setOf("credito", "credit", "entrada", "receita")
        val TYPE_HEADERS = setOf("tipo", "type", "natureza", "dc")
        val ID_HEADERS = setOf("identificador", "id", "fitid", "codigo")
        val CATEGORY_HEADERS = setOf("categoria", "category", "cat")
        val ACCOUNT_HEADERS = setOf("conta", "account", "carteira")
        val STATUS_HEADERS = setOf("situacao", "status")
    }
}
