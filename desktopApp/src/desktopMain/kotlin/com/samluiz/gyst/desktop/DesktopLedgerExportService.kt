package com.samluiz.gyst.desktop

import com.samluiz.gyst.domain.service.LedgerExportResult
import com.samluiz.gyst.domain.service.LedgerExportService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.io.File
import java.nio.charset.StandardCharsets
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.coroutines.resume

class DesktopLedgerExportService : LedgerExportService {
    override val isAvailable: Boolean = !GraphicsEnvironment.isHeadless()

    override suspend fun exportCsv(
        suggestedFileName: String,
        csvContent: String,
    ): LedgerExportResult {
        if (!isAvailable) return LedgerExportResult.Failed("unavailable")
        val target = chooseDestination(suggestedFileName) ?: return LedgerExportResult.Cancelled
        val finalFile =
            if (target.name.endsWith(".csv", ignoreCase = true)) {
                target
            } else {
                File(target.parentFile, "${target.name}.csv")
            }
        return withContext(Dispatchers.IO) {
            runCatching {
                finalFile.writeText(csvContent, StandardCharsets.UTF_8)
                LedgerExportResult.Exported(finalFile.absolutePath)
            }.getOrElse { error ->
                LedgerExportResult.Failed(error.message ?: "export_failed")
            }
        }
    }

    private suspend fun chooseDestination(suggestedFileName: String): File? =
        suspendCancellableCoroutine { continuation ->
            SwingUtilities.invokeLater {
                if (!continuation.isActive) return@invokeLater
                val chooser =
                    JFileChooser().apply {
                        selectedFile = File(suggestedFileName)
                        fileFilter = FileNameExtensionFilter("CSV", "csv")
                    }
                continuation.invokeOnCancellation {
                    SwingUtilities.invokeLater { chooser.cancelSelection() }
                }
                val result = chooser.showSaveDialog(null)
                if (continuation.isActive) {
                    continuation.resume(if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null)
                }
            }
        }
}
