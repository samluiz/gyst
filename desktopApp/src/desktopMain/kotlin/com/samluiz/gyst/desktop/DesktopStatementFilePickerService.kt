package com.samluiz.gyst.desktop

import com.samluiz.gyst.domain.importer.StatementFilePayload
import com.samluiz.gyst.domain.importer.StatementFilePickResult
import com.samluiz.gyst.domain.importer.StatementFilePickerService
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

class DesktopStatementFilePickerService : StatementFilePickerService {
    private val mutex = Mutex()

    override val isAvailable: Boolean = !GraphicsEnvironment.isHeadless()

    override suspend fun pickStatementFile(): StatementFilePickResult =
        mutex.withLock {
            if (!isAvailable) {
                return@withLock StatementFilePickResult.Failed("unavailable")
            }
            val selected = chooseFile() ?: return@withLock StatementFilePickResult.Cancelled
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
                        fileFilter = FileNameExtensionFilter("OFX, QFX, CSV", "ofx", "qfx", "csv")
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

    private suspend fun readFile(file: File): StatementFilePickResult =
        withContext(Dispatchers.IO) {
            runCatching {
                require(file.isFile) { "Selected file is not readable" }
                require(file.length() in 1..MAX_STATEMENT_BYTES) { "File exceeds 10 MB limit" }
                val bytes = file.readBytes()
                val content = decodeStatementText(bytes)
                StatementFilePickResult.Selected(StatementFilePayload(fileName = file.name, content = content))
            }.getOrElse { error ->
                StatementFilePickResult.Failed(error.message ?: "io_error")
            }
        }

    private fun decodeStatementText(bytes: ByteArray): String =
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
        const val MAX_STATEMENT_BYTES = 10L * 1024L * 1024L
    }
}
