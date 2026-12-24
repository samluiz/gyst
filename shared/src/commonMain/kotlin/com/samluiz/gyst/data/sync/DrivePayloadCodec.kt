package com.samluiz.gyst.data.sync

/**
 * Compresses database bytes with GZIP when supported by the platform.
 * Backward-compatible: [decompressDatabasePayloadIfNeeded] inspects the GZIP magic header
 * (`0x1F 0x8B`) so legacy uncompressed `.db` backups restore seamlessly.
 */
expect fun compressDatabasePayload(rawBytes: ByteArray): ByteArray

expect fun decompressDatabasePayloadIfNeeded(payload: ByteArray): ByteArray

internal fun isGzipPayload(bytes: ByteArray): Boolean =
    bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()
