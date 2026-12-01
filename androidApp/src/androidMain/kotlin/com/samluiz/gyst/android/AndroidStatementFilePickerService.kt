package com.samluiz.gyst.android

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.samluiz.gyst.domain.importer.StatementFilePayload
import com.samluiz.gyst.domain.importer.StatementFilePickResult
import com.samluiz.gyst.domain.importer.StatementFilePickerService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

class AndroidStatementFilePickerService(
    context: Context,
) : StatementFilePickerService {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var openDocumentLauncher: ActivityResultLauncher<Array<String>>? = null
    private var pendingDeferred: CompletableDeferred<Uri?>? = null

    override val isAvailable: Boolean = true

    fun bind(activity: ComponentActivity) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "Statement file picker binding must run on the main thread."
        }
        openDocumentLauncher?.unregister()
        openDocumentLauncher =
            activity.activityResultRegistry.register(
                REGISTRY_KEY,
                activity,
                ActivityResultContracts.OpenDocument(),
            ) { uri ->
                val deferred =
                    synchronized(lock) {
                        val current = pendingDeferred
                        pendingDeferred = null
                        current
                    }
                deferred?.complete(uri)
            }
    }

    override suspend fun pickStatementFile(): StatementFilePickResult {
        val deferred = CompletableDeferred<Uri?>()
        val launcher =
            synchronized(lock) {
                if (pendingDeferred != null) return StatementFilePickResult.Failed("busy")
                val active = openDocumentLauncher ?: return StatementFilePickResult.Failed("unavailable")
                pendingDeferred = deferred
                active
            }
        val launched =
            withContext(Dispatchers.Main.immediate) {
                runCatching { launcher.launch(MIME_TYPES) }.isSuccess
            }
        if (!launched) {
            synchronized(lock) { pendingDeferred = null }
            return StatementFilePickResult.Failed("launch_failed")
        }
        val uri = deferred.await() ?: return StatementFilePickResult.Cancelled
        return readStatementUri(uri)
    }

    private suspend fun readStatementUri(uri: Uri): StatementFilePickResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val fileName = queryDisplayName(uri) ?: "statement.csv"
                val bytes = readBoundedBytes(uri)
                val content = decodeStatementText(bytes)
                StatementFilePickResult.Selected(StatementFilePayload(fileName = fileName, content = content))
            }.getOrElse { error ->
                StatementFilePickResult.Failed(error.message ?: "io_error")
            }
        }

    private fun readBoundedBytes(uri: Uri): ByteArray {
        val input = appContext.contentResolver.openInputStream(uri) ?: error("Unable to open selected file")
        val output = ByteArrayOutputStream()
        input.use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_STATEMENT_BYTES) { "File exceeds 10 MB limit" }
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    private fun queryDisplayName(uri: Uri): String? {
        var name: String? = null
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) name = cursor.getString(idx)
            }
        }
        return name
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
        const val REGISTRY_KEY = "gyst.statement.open_document"
        const val MAX_STATEMENT_BYTES = 10L * 1024L * 1024L
        val MIME_TYPES =
            arrayOf(
                "text/csv",
                "text/comma-separated-values",
                "application/csv",
                "application/x-ofx",
                "application/vnd.intu.qfx",
                "text/plain",
                "application/octet-stream",
                "*/*",
            )
    }
}
