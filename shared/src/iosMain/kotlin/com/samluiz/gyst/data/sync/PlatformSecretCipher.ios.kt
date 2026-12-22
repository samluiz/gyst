package com.samluiz.gyst.data.sync

actual object PlatformSecretCipher {
    actual fun encrypt(
        plaintext: ByteArray,
        passphrase: String,
        associatedData: ByteArray,
        iterations: Int,
    ): PlatformEncryptedBytes = throw UnsupportedOperationException("Encrypted config backup is not yet supported on iOS.")

    actual fun decrypt(
        encrypted: PlatformEncryptedBytes,
        passphrase: String,
        associatedData: ByteArray,
        iterations: Int,
    ): ByteArray = throw UnsupportedOperationException("Encrypted config backup is not yet supported on iOS.")
}
