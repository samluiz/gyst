package com.samluiz.gyst.data.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

actual fun compressDatabasePayload(rawBytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(rawBytes.size / 3)
    GZIPOutputStream(out).use { gzip ->
        gzip.write(rawBytes)
    }
    return out.toByteArray()
}

actual fun decompressDatabasePayloadIfNeeded(payload: ByteArray): ByteArray {
    if (!isGzipPayload(payload)) return payload
    return GZIPInputStream(ByteArrayInputStream(payload)).use { gzip ->
        gzip.readBytes()
    }
}
