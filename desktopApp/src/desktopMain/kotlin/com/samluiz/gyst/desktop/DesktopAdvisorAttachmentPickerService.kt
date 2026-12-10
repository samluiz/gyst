package com.samluiz.gyst.desktop

import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentKind
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickResult
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickerService
import com.samluiz.gyst.domain.service.classifyAdvisorAttachmentKind
import com.samluiz.gyst.domain.usecase.id
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.coroutines.resume

class DesktopAdvisorAttachmentPickerService : AdvisorAttachmentPickerService {
    private val mutex = Mutex()

    override val isAvailable: Boolean = !GraphicsEnvironment.isHeadless()

    override suspend fun pickAttachment(): AdvisorAttachmentPickResult =
        mutex.withLock {
            if (!isAvailable) {
                return@withLock AdvisorAttachmentPickResult.Failed("unavailable")
            }
            val selected = chooseFile() ?: return@withLock AdvisorAttachmentPickResult.Cancelled
            readFile(selected)
        }

    private suspend fun chooseFile(): File? =
        suspendCancellableCoroutine { continuation ->
            SwingUtilities.invokeLater {
                if (!continuation.isActive) return@invokeLater
                val chooser =
                    JFileChooser().apply {
                        isMultiSelectionEnabled = false
                        isAcceptAllFileFilterUsed = true
                        fileFilter =
                            FileNameExtensionFilter(
                                "PDF, Imagens (PNG/JPG/WebP), OFX, QFX, CSV, TXT",
                                "pdf",
                                "png",
                                "jpg",
                                "jpeg",
                                "webp",
                                "ofx",
                                "qfx",
                                "csv",
                                "txt",
                            )
                    }
                continuation.invokeOnCancellation {
                    SwingUtilities.invokeLater { chooser.cancelSelection() }
                }
                val result = chooser.showOpenDialog(null)
                if (continuation.isActive) {
                    continuation.resume(if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null)
                }
            }
        }

    private suspend fun readFile(file: File): AdvisorAttachmentPickResult =
        withContext(Dispatchers.IO) {
            runCatching {
                require(file.isFile) { "Selected file is not readable" }
                require(file.length() in 1..MAX_ATTACHMENT_BYTES) { "File exceeds 10 MB limit" }
                val bytes = file.readBytes()
                val mime = inferMimeType(file.name)
                val kind = classifyAdvisorAttachmentKind(file.name, mime)
                val text = if (kind == AdvisorAttachmentKind.STATEMENT_TEXT) decodeText(bytes) else null
                AdvisorAttachmentPickResult.Selected(
                    AdvisorAttachment(
                        id = id("advisor-att"),
                        fileName = file.name,
                        mimeType = mime,
                        kind = kind,
                        bytes = bytes,
                        extractedText = text,
                    ),
                )
            }.getOrElse { error ->
                AdvisorAttachmentPickResult.Failed(error.message ?: "io_error")
            }
        }

    private fun inferMimeType(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "csv" -> "text/csv"
            "ofx", "qfx" -> "application/x-ofx"
            else -> "text/plain"
        }

    private fun decodeText(bytes: ByteArray): String =
        try {
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            String(bytes, StandardCharsets.ISO_8859_1)
        }

    private companion object {
        const val MAX_ATTACHMENT_BYTES = 10L * 1024L * 1024L
    }
}
