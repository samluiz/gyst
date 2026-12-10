package com.samluiz.gyst.android

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentKind
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickResult
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickerService
import com.samluiz.gyst.domain.service.classifyAdvisorAttachmentKind
import com.samluiz.gyst.domain.usecase.id
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

class AndroidAdvisorAttachmentPickerService(
    context: Context,
) : AdvisorAttachmentPickerService {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var openDocumentLauncher: ActivityResultLauncher<Array<String>>? = null
    private var pendingDeferred: CompletableDeferred<Uri?>? = null

    override val isAvailable: Boolean = true

    fun bind(activity: ComponentActivity) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "Advisor attachment picker binding must run on the main thread."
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

    override suspend fun pickAttachment(): AdvisorAttachmentPickResult {
        val deferred = CompletableDeferred<Uri?>()
        val launcher =
            synchronized(lock) {
                if (pendingDeferred != null) return AdvisorAttachmentPickResult.Failed("busy")
                val active = openDocumentLauncher ?: return AdvisorAttachmentPickResult.Failed("unavailable")
                pendingDeferred = deferred
                active
            }
        val launched =
            withContext(Dispatchers.Main.immediate) {
                runCatching { launcher.launch(MIME_TYPES) }.isSuccess
            }
        if (!launched) {
            synchronized(lock) { pendingDeferred = null }
            return AdvisorAttachmentPickResult.Failed("launch_failed")
        }
        val uri = deferred.await() ?: return AdvisorAttachmentPickResult.Cancelled
        return readUri(uri)
    }

    private suspend fun readUri(uri: Uri): AdvisorAttachmentPickResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val fileName = queryDisplayName(uri) ?: "anexo"
                val mime =
                    appContext.contentResolver.getType(uri)?.takeIf(String::isNotBlank)
                        ?: inferMimeFromName(fileName)
                val bytes = readBoundedBytes(uri)
                val kind = classifyAdvisorAttachmentKind(fileName, mime)
                val text = if (kind == AdvisorAttachmentKind.STATEMENT_TEXT) decodeText(bytes) else null
                AdvisorAttachmentPickResult.Selected(
                    AdvisorAttachment(
                        id = id("advisor-att"),
                        fileName = fileName,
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
                require(total <= MAX_ATTACHMENT_BYTES) { "File exceeds 10 MB limit" }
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

    private fun inferMimeFromName(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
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
        const val REGISTRY_KEY = "gyst_advisor_attachment_picker"
        const val MAX_ATTACHMENT_BYTES = 10L * 1024L * 1024L
        val MIME_TYPES =
            arrayOf(
                "image/*",
                "application/pdf",
                "text/csv",
                "text/comma-separated-values",
                "text/plain",
                "application/x-ofx",
                "application/octet-stream",
            )
    }
}
