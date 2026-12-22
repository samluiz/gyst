package com.samluiz.gyst.data.sync

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

actual object PlatformSecretCipher {
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    actual fun encrypt(
        plaintext: ByteArray,
        passphrase: String,
        associatedData: ByteArray,
        iterations: Int,
    ): PlatformEncryptedBytes {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val keyBytes = deriveKeyBytes(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(associatedData)
            val ciphertext = cipher.doFinal(plaintext)
            PlatformEncryptedBytes(
                saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
                ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP),
                ciphertextBase64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP),
            )
        } finally {
            keyBytes.fill(0)
        }
    }

    actual fun decrypt(
        encrypted: PlatformEncryptedBytes,
        passphrase: String,
        associatedData: ByteArray,
        iterations: Int,
    ): ByteArray {
        val salt =
            runCatching { Base64.decode(encrypted.saltBase64, Base64.NO_WRAP) }
                .getOrElse { throw InvalidPassphraseOrCorruptBackupException("Invalid salt encoding.", it) }
        val iv =
            runCatching { Base64.decode(encrypted.ivBase64, Base64.NO_WRAP) }
                .getOrElse { throw InvalidPassphraseOrCorruptBackupException("Invalid IV encoding.", it) }
        val ciphertext =
            runCatching { Base64.decode(encrypted.ciphertextBase64, Base64.NO_WRAP) }
                .getOrElse { throw InvalidPassphraseOrCorruptBackupException("Invalid ciphertext encoding.", it) }
        val keyBytes = deriveKeyBytes(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(associatedData)
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw InvalidPassphraseOrCorruptBackupException("Invalid passphrase or corrupted encrypted config backup.", error)
        } catch (error: Throwable) {
            throw InvalidPassphraseOrCorruptBackupException("Unable to decrypt encrypted config backup.", error)
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun deriveKeyBytes(
        passphrase: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
