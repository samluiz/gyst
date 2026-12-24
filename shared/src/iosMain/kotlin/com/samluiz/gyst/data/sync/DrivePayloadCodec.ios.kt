package com.samluiz.gyst.data.sync

actual fun compressDatabasePayload(rawBytes: ByteArray): ByteArray = rawBytes

actual fun decompressDatabasePayloadIfNeeded(payload: ByteArray): ByteArray = payload
