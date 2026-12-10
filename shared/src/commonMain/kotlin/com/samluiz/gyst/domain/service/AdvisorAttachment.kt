package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.importer.CsvStatementParser
import com.samluiz.gyst.domain.importer.OfxStatementParser
import com.samluiz.gyst.domain.importer.StatementRowKind

enum class AdvisorAttachmentKind {
    IMAGE,
    PDF,
    STATEMENT_TEXT,
}

data class AdvisorAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val kind: AdvisorAttachmentKind,
    val bytes: ByteArray,
    val extractedText: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AdvisorAttachment) return false
        return id == other.id && fileName == other.fileName && mimeType == other.mimeType && kind == other.kind
    }

    override fun hashCode(): Int = 31 * id.hashCode() + fileName.hashCode()
}

sealed interface AdvisorAttachmentPickResult {
    data class Selected(val attachment: AdvisorAttachment) : AdvisorAttachmentPickResult

    data object Cancelled : AdvisorAttachmentPickResult

    data class Failed(val reason: String) : AdvisorAttachmentPickResult
}

interface AdvisorAttachmentPickerService {
    val isAvailable: Boolean

    suspend fun pickAttachment(): AdvisorAttachmentPickResult
}

object UnsupportedAdvisorAttachmentPickerService : AdvisorAttachmentPickerService {
    override val isAvailable: Boolean = false

    override suspend fun pickAttachment(): AdvisorAttachmentPickResult = AdvisorAttachmentPickResult.Failed("unavailable")
}

fun classifyAdvisorAttachmentKind(
    fileName: String,
    mimeType: String,
): AdvisorAttachmentKind {
    val lowerName = fileName.lowercase()
    val lowerMime = mimeType.lowercase()
    return when {
        lowerMime.startsWith("image/") ||
            lowerName.endsWith(".png") ||
            lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") ||
            lowerName.endsWith(".webp") ||
            lowerName.endsWith(".heic") -> AdvisorAttachmentKind.IMAGE
        lowerMime == "application/pdf" || lowerName.endsWith(".pdf") -> AdvisorAttachmentKind.PDF
        else -> AdvisorAttachmentKind.STATEMENT_TEXT
    }
}

fun prepareAttachmentTextContext(attachment: AdvisorAttachment): String? {
    if (attachment.kind != AdvisorAttachmentKind.STATEMENT_TEXT) return null
    val raw = attachment.extractedText?.trim().orEmpty()
    if (raw.isBlank()) return null
    val lowerName = attachment.fileName.lowercase()
    val parsedTransactions =
        runCatching {
            val ofx = OfxStatementParser()
            val csv = CsvStatementParser()
            when {
                ofx.canParse(attachment.fileName, raw) -> ofx.parse(raw).rows
                lowerName.endsWith(".csv") -> csv.parse(raw).rows
                else -> emptyList()
            }
        }.getOrDefault(emptyList())

    if (parsedTransactions.isNotEmpty()) {
        val header = "Arquivo estruturado: ${attachment.fileName} (${parsedTransactions.size} lançamentos detectados)"
        val lines =
            parsedTransactions.take(120).joinToString("\n") { tx ->
                val sign = if (tx.kind == StatementRowKind.INCOME || tx.kind == StatementRowKind.REFUND) "+" else "-"
                val reais = tx.amountCents / 100
                val cents = (tx.amountCents % 100).toString().padStart(2, '0')
                "${tx.date} | ${sign}R$ $reais,$cents | ${tx.description}"
            }
        return "$header\n$lines"
    }

    val maxChars = 14_000
    val clipped = if (raw.length > maxChars) raw.take(maxChars) + "\n...[truncado]" else raw
    return "Arquivo anexado: ${attachment.fileName}\n$clipped"
}
