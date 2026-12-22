package com.samluiz.gyst.data.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SecretBackupPayload(
    val version: Int = CURRENT_VERSION,
    val exportedAtIso: String? = null,
    val pluggy: PluggySecretBackup? = null,
    val advisor: AdvisorSecretBackup? = null,
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

@Serializable
data class PluggySecretBackup(
    val clientId: String,
    val clientSecret: String? = null,
    val itemIds: List<String> = emptyList(),
)

@Serializable
data class AdvisorSecretBackup(
    val activeProfileId: String? = null,
    val profiles: List<AdvisorProfileSecretEntry> = emptyList(),
)

@Serializable
data class AdvisorProfileSecretEntry(
    val profileId: String,
    val providerId: String,
    val displayName: String,
    val baseUrl: String,
    val model: String,
    val apiFormat: String,
    val capabilities: List<String> = emptyList(),
    val apiKey: String? = null,
)

@Serializable
data class EncryptedSecretEnvelope(
    val format: String = SecretBackupCrypto.FORMAT_ID,
    val kdf: String = SecretBackupCrypto.KDF_ALGORITHM,
    val iterations: Int = SecretBackupCrypto.DEFAULT_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
)

class InvalidPassphraseOrCorruptBackupException(
    message: String = "Invalid passphrase or corrupted encrypted config backup.",
    cause: Throwable? = null,
) : Exception(message, cause)

expect object PlatformSecretCipher {
    fun encrypt(
        plaintext: ByteArray,
        passphrase: String,
        associatedData: ByteArray,
        iterations: Int,
    ): PlatformEncryptedBytes

    fun decrypt(
        encrypted: PlatformEncryptedBytes,
        passphrase: String,
        associatedData: ByteArray,
        iterations: Int,
    ): ByteArray
}

data class PlatformEncryptedBytes(
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
)

object SecretBackupCrypto {
    const val FORMAT_ID = "gyst-secrets-v1"
    const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val DEFAULT_ITERATIONS = 210_000

    private const val MIN_ITERATIONS = 10_000
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    fun encryptPayload(
        payload: SecretBackupPayload,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        require(passphrase.isNotBlank()) { "Passphrase must not be blank." }
        require(iterations >= MIN_ITERATIONS) { "KDF iterations must be at least $MIN_ITERATIONS." }
        val plaintext = json.encodeToString(payload).encodeToByteArray()
        return try {
            val aad = associatedData(FORMAT_ID, iterations)
            val encrypted = PlatformSecretCipher.encrypt(plaintext, passphrase, aad, iterations)
            val envelope =
                EncryptedSecretEnvelope(
                    format = FORMAT_ID,
                    kdf = KDF_ALGORITHM,
                    iterations = iterations,
                    saltBase64 = encrypted.saltBase64,
                    ivBase64 = encrypted.ivBase64,
                    ciphertextBase64 = encrypted.ciphertextBase64,
                )
            json.encodeToString(envelope).encodeToByteArray()
        } finally {
            plaintext.fill(0)
        }
    }

    fun decryptPayload(
        encryptedEnvelopeBytes: ByteArray,
        passphrase: String,
    ): SecretBackupPayload {
        require(passphrase.isNotBlank()) { "Passphrase must not be blank." }
        val envelope =
            runCatching {
                json.decodeFromString<EncryptedSecretEnvelope>(encryptedEnvelopeBytes.decodeToString())
            }.getOrElse { error ->
                throw InvalidPassphraseOrCorruptBackupException("Malformed encrypted config backup envelope.", error)
            }
        if (envelope.format != FORMAT_ID || envelope.kdf != KDF_ALGORITHM || envelope.iterations < MIN_ITERATIONS) {
            throw InvalidPassphraseOrCorruptBackupException("Unsupported encrypted config backup format.")
        }
        val aad = associatedData(envelope.format, envelope.iterations)
        val plaintext =
            PlatformSecretCipher.decrypt(
                encrypted =
                    PlatformEncryptedBytes(
                        saltBase64 = envelope.saltBase64,
                        ivBase64 = envelope.ivBase64,
                        ciphertextBase64 = envelope.ciphertextBase64,
                    ),
                passphrase = passphrase,
                associatedData = aad,
                iterations = envelope.iterations,
            )
        return try {
            runCatching {
                json.decodeFromString<SecretBackupPayload>(plaintext.decodeToString())
            }.getOrElse { error ->
                throw InvalidPassphraseOrCorruptBackupException("Decrypted config backup payload is invalid.", error)
            }
        } finally {
            plaintext.fill(0)
        }
    }

    private fun associatedData(
        format: String,
        iterations: Int,
    ): ByteArray = "$format|$iterations".encodeToByteArray()
}
