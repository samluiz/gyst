package com.samluiz.gyst.android

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.samluiz.gyst.domain.service.LedgerExportResult
import com.samluiz.gyst.domain.service.LedgerExportService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

class AndroidLedgerExportService(
    context: Context,
) : LedgerExportService {
    private val appContext = context.applicationContext

    override val isAvailable: Boolean = true

    override suspend fun exportCsv(
        suggestedFileName: String,
        csvContent: String,
    ): LedgerExportResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val exportsDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val safeName = suggestedFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val target = File(exportsDir, safeName)
                target.writeText(csvContent, StandardCharsets.UTF_8)
                val uri =
                    FileProvider.getUriForFile(
                        appContext,
                        "${appContext.packageName}.fileprovider",
                        target,
                    )
                val shareIntent =
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, safeName)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                val chooser =
                    Intent.createChooser(shareIntent, safeName).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                withContext(Dispatchers.Main.immediate) {
                    appContext.startActivity(chooser)
                }
                LedgerExportResult.Exported(safeName)
            }.getOrElse { error ->
                LedgerExportResult.Failed(error.message ?: "export_failed")
            }
        }
}
