package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.model.ProviderCapabilities
import com.samluiz.gyst.domain.model.ProviderProfile
import com.samluiz.gyst.domain.repository.ProviderProfileRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class EncryptedConfigBackupTest {
    @Test
    fun encryptDecryptRoundTripPreservesPluggyAndAdvisorSecrets() {
        val payload =
            SecretBackupPayload(
                version = SecretBackupPayload.CURRENT_VERSION,
                exportedAtIso = "2026-12-22T00:00:00Z",
                pluggy =
                    PluggySecretBackup(
                        clientId = "pluggy-client-id-123",
                        clientSecret = "pluggy-super-secret-456",
                        itemIds = listOf("item-aaa", "item-bbb"),
                    ),
                advisor =
                    AdvisorSecretBackup(
                        activeProfileId = "profile-openai",
                        profiles =
                            listOf(
                                AdvisorProfileSecretEntry(
                                    profileId = "profile-openai",
                                    providerId = "openai",
                                    displayName = "OpenAI Prod",
                                    baseUrl = "https://api.openai.com/v1",
                                    model = "gpt-4.1",
                                    apiFormat = "RESPONSES",
                                    capabilities = listOf("TEXT_GENERATION", "STREAMING"),
                                    apiKey = "sk-openai-secret-key",
                                ),
                                AdvisorProfileSecretEntry(
                                    profileId = "profile-gemini",
                                    providerId = "gemini",
                                    displayName = "Gemini Backup",
                                    baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                                    model = "gemini-2.5-pro",
                                    apiFormat = "CHAT_COMPLETIONS",
                                    capabilities = listOf("TEXT_GENERATION"),
                                    apiKey = "AIza-gemini-secret-key",
                                ),
                            ),
                    ),
            )

        val encrypted =
            SecretBackupCrypto.encryptPayload(
                payload = payload,
                passphrase = "correct-horse-battery-staple",
                iterations = 10_000,
            )

        val envelopeText = encrypted.decodeToString()
        assertFalse(envelopeText.contains("pluggy-super-secret-456"))
        assertFalse(envelopeText.contains("sk-openai-secret-key"))
        assertFalse(envelopeText.contains("AIza-gemini-secret-key"))

        val decrypted =
            SecretBackupCrypto.decryptPayload(
                encryptedEnvelopeBytes = encrypted,
                passphrase = "correct-horse-battery-staple",
            )
        assertEquals(payload, decrypted)
    }

    @Test
    fun wrongPassphraseIsRejected() {
        val payload =
            SecretBackupPayload(
                pluggy = PluggySecretBackup(clientId = "id", clientSecret = "secret"),
            )
        val encrypted =
            SecretBackupCrypto.encryptPayload(
                payload = payload,
                passphrase = "right-passphrase",
                iterations = 10_000,
            )

        assertFailsWith<InvalidPassphraseOrCorruptBackupException> {
            SecretBackupCrypto.decryptPayload(encrypted, "wrong-passphrase")
        }
    }

    @Test
    fun tamperedCiphertextOrMetadataFailsAuthentication() {
        val json = Json { ignoreUnknownKeys = true }
        val payload =
            SecretBackupPayload(
                pluggy = PluggySecretBackup(clientId = "id", clientSecret = "secret"),
            )
        val encrypted =
            SecretBackupCrypto.encryptPayload(
                payload = payload,
                passphrase = "strong-passphrase",
                iterations = 10_000,
            )
        val envelope = json.decodeFromString<EncryptedSecretEnvelope>(encrypted.decodeToString())

        val tamperedMetadata =
            json.encodeToString(
                EncryptedSecretEnvelope.serializer(),
                envelope.copy(iterations = envelope.iterations + 1),
            ).encodeToByteArray()
        assertFailsWith<InvalidPassphraseOrCorruptBackupException> {
            SecretBackupCrypto.decryptPayload(tamperedMetadata, "strong-passphrase")
        }

        val badCiphertext = envelope.ciphertextBase64.replaceFirstChar { if (it == 'A') 'B' else 'A' }
        assertNotEquals(envelope.ciphertextBase64, badCiphertext)
        val tamperedCiphertext =
            json.encodeToString(
                EncryptedSecretEnvelope.serializer(),
                envelope.copy(ciphertextBase64 = badCiphertext),
            ).encodeToByteArray()
        assertFailsWith<InvalidPassphraseOrCorruptBackupException> {
            SecretBackupCrypto.decryptPayload(tamperedCiphertext, "strong-passphrase")
        }
    }

    @Test
    fun blankPassphraseIsRejectedOnEncryptAndDecrypt() {
        val payload = SecretBackupPayload()
        assertFailsWith<IllegalArgumentException> {
            SecretBackupCrypto.encryptPayload(payload, "   ")
        }
        assertFailsWith<IllegalArgumentException> {
            SecretBackupCrypto.decryptPayload("{}".encodeToByteArray(), "")
        }
    }

    @Test
    fun encryptedConfigBackupDefaultsToOptInOff() =
        runTest {
            val manager =
                EncryptedConfigBackupManager(
                    settingsRepository = InMemorySettingsRepository(),
                    providerProfileRepository = InMemoryProviderProfileRepository(),
                    secretStore = InMemorySecretStore(),
                )

            assertFalse(manager.isEnabled())
            manager.setEnabled(true)
            assertTrue(manager.isEnabled())
            manager.setEnabled(false)
            assertFalse(manager.isEnabled())
        }

    @Test
    fun managerRoundTripRestoresPluggyAndAdvisorAcrossCleanState() =
        runTest {
            val sourceSettings = InMemorySettingsRepository()
            val sourceProfiles = InMemoryProviderProfileRepository()
            val sourceSecrets = InMemorySecretStore()

            sourceSettings.setString(EncryptedConfigBackupManager.KEY_PLUGGY_CLIENT_ID, "pluggy-cid")
            sourceSettings.setString(EncryptedConfigBackupManager.KEY_PLUGGY_ITEM_IDS, "item-1\nitem-2")
            sourceSecrets.writeApiKey(EncryptedConfigBackupManager.PLUGGY_SECRET_SLOT, "pluggy-secret")

            val profile =
                ProviderProfile(
                    id = "prof-1",
                    providerId = "openai",
                    displayName = "My OpenAI",
                    baseUrl = "https://api.openai.com/v1",
                    model = "gpt-4.1-mini",
                    apiFormat = "CHAT_COMPLETIONS",
                    capabilities = ProviderCapabilities(textGeneration = true, streaming = true),
                    active = true,
                    createdAt = Instant.parse("2026-01-01T00:00:00Z"),
                    updatedAt = Instant.parse("2026-01-02T00:00:00Z"),
                )
            sourceProfiles.upsert(profile)
            sourceSecrets.writeApiKey("prof-1", "sk-my-key")
            sourceSettings.setString(EncryptedConfigBackupManager.KEY_ADVISOR_PROFILE_ID, "prof-1")

            val sourceManager = EncryptedConfigBackupManager(sourceSettings, sourceProfiles, sourceSecrets)
            val encrypted = sourceManager.encryptCurrentConfig("my-passphrase", iterations = 10_000)

            val targetSettings = InMemorySettingsRepository()
            val targetProfiles = InMemoryProviderProfileRepository()
            val targetSecrets = InMemorySecretStore()
            val targetManager = EncryptedConfigBackupManager(targetSettings, targetProfiles, targetSecrets)

            val result = targetManager.decryptAndRestore(encrypted, "my-passphrase")

            assertTrue(result.restoredPluggy)
            assertEquals(1, result.restoredAdvisorProfiles)
            assertEquals("pluggy-cid", targetSettings.getString(EncryptedConfigBackupManager.KEY_PLUGGY_CLIENT_ID))
            assertEquals("item-1\nitem-2", targetSettings.getString(EncryptedConfigBackupManager.KEY_PLUGGY_ITEM_IDS))
            assertEquals("pluggy-secret", targetSecrets.readApiKey(EncryptedConfigBackupManager.PLUGGY_SECRET_SLOT))
            assertEquals("prof-1", targetSettings.getString(EncryptedConfigBackupManager.KEY_ADVISOR_PROFILE_ID))
            assertEquals("gpt-4.1-mini", targetSettings.getString(EncryptedConfigBackupManager.KEY_ADVISOR_MODEL))
            assertEquals("sk-my-key", targetSecrets.readApiKey("prof-1"))
            val restoredProfile = targetProfiles.get("prof-1")
            assertEquals("My OpenAI", restoredProfile?.displayName)
            assertTrue(restoredProfile?.active == true)
            assertTrue(restoredProfile.capabilities.streaming)
        }

    @Test
    fun managerRestoreKeepsSecondaryAdvisorProfilesActive() =
        runTest {
            val sourceSettings = InMemorySettingsRepository()
            val sourceProfiles = InMemoryProviderProfileRepository()
            val sourceSecrets = InMemorySecretStore()

            val primaryProfile =
                ProviderProfile(
                    id = "prof-primary",
                    providerId = "openai",
                    displayName = "Primary OpenAI",
                    baseUrl = "https://api.openai.com/v1",
                    model = "gpt-4.1",
                    apiFormat = "CHAT_COMPLETIONS",
                    capabilities = ProviderCapabilities(textGeneration = true, visionInput = true),
                    active = true,
                    createdAt = Instant.parse("2026-01-01T00:00:00Z"),
                    updatedAt = Instant.parse("2026-01-02T00:00:00Z"),
                )
            val secondaryProfile =
                ProviderProfile(
                    id = "prof-secondary",
                    providerId = "gemini",
                    displayName = "Secondary Gemini",
                    baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                    model = "gemini-2.5-pro",
                    apiFormat = "CHAT_COMPLETIONS",
                    capabilities = ProviderCapabilities(textGeneration = true, visionInput = true),
                    active = true,
                    createdAt = Instant.parse("2026-01-01T00:00:00Z"),
                    updatedAt = Instant.parse("2026-01-03T00:00:00Z"),
                )
            sourceProfiles.upsert(primaryProfile)
            sourceProfiles.upsert(secondaryProfile)
            sourceSecrets.writeApiKey("prof-primary", "sk-primary")
            sourceSecrets.writeApiKey("prof-secondary", "AIza-secondary")
            sourceSettings.setString(EncryptedConfigBackupManager.KEY_ADVISOR_PROFILE_ID, "prof-primary")

            val sourceManager = EncryptedConfigBackupManager(sourceSettings, sourceProfiles, sourceSecrets)
            val encrypted = sourceManager.encryptCurrentConfig("my-passphrase", iterations = 10_000)

            val targetSettings = InMemorySettingsRepository()
            val targetProfiles = InMemoryProviderProfileRepository()
            val targetSecrets = InMemorySecretStore()
            val targetManager = EncryptedConfigBackupManager(targetSettings, targetProfiles, targetSecrets)

            val result = targetManager.decryptAndRestore(encrypted, "my-passphrase")

            assertEquals(2, result.restoredAdvisorProfiles)
            assertEquals("prof-primary", targetSettings.getString(EncryptedConfigBackupManager.KEY_ADVISOR_PROFILE_ID))
            assertTrue(targetProfiles.get("prof-primary")?.active == true)
            assertTrue(targetProfiles.get("prof-secondary")?.active == true)
            assertEquals(2, targetProfiles.listVisionCapable().size)
            assertEquals("AIza-secondary", targetSecrets.readApiKey("prof-secondary"))
        }

    @Test
    fun wrongPassphraseRestoreDoesNotOverwriteExistingLocalSecrets() =
        runTest {
            val settings = InMemorySettingsRepository()
            val profiles = InMemoryProviderProfileRepository()
            val secrets = InMemorySecretStore()
            secrets.writeApiKey(EncryptedConfigBackupManager.PLUGGY_SECRET_SLOT, "existing-secret")
            settings.setString(EncryptedConfigBackupManager.KEY_PLUGGY_CLIENT_ID, "existing-client")

            val encrypted =
                SecretBackupCrypto.encryptPayload(
                    payload = SecretBackupPayload(pluggy = PluggySecretBackup("new-client", "new-secret")),
                    passphrase = "correct-passphrase",
                    iterations = 10_000,
                )

            val manager = EncryptedConfigBackupManager(settings, profiles, secrets)
            assertFailsWith<InvalidPassphraseOrCorruptBackupException> {
                manager.decryptAndRestore(encrypted, "wrong-passphrase")
            }

            assertEquals("existing-client", settings.getString(EncryptedConfigBackupManager.KEY_PLUGGY_CLIENT_ID))
            assertEquals("existing-secret", secrets.readApiKey(EncryptedConfigBackupManager.PLUGGY_SECRET_SLOT))
        }
}

private class InMemorySettingsRepository : SettingsRepository {
    private val data = mutableMapOf<String, String>()

    override suspend fun getString(key: String): String? = data[key]

    override suspend fun setString(
        key: String,
        value: String,
    ) {
        data[key] = value
    }
}

private class InMemoryProviderProfileRepository : ProviderProfileRepository {
    private val profiles = linkedMapOf<String, ProviderProfile>()

    override suspend fun upsert(profile: ProviderProfile) {
        profiles[profile.id] = profile
    }

    override suspend fun get(id: String): ProviderProfile? = profiles[id]

    override suspend fun list(): List<ProviderProfile> = profiles.values.toList()

    override suspend fun listVisionCapable(): List<ProviderProfile> = profiles.values.filter { it.active && it.capabilities.visionInput }

    override suspend fun listSupporting(required: ProviderCapabilities): List<ProviderProfile> =
        profiles.values.filter { it.active && it.capabilities.supports(required) }

    override suspend fun deactivate(
        id: String,
        updatedAt: Instant,
    ) {
        profiles[id]?.let { existing ->
            profiles[id] = existing.copy(active = false, updatedAt = updatedAt)
        }
    }
}

private class InMemorySecretStore : AdvisorSecretStore {
    private val keys = mutableMapOf<String, String>()

    override suspend fun readApiKey(): String? = readApiKey("default")

    override suspend fun writeApiKey(apiKey: String) = writeApiKey("default", apiKey)

    override suspend fun clearApiKey() = clearApiKey("default")

    override suspend fun readApiKey(profileId: String): String? = keys[profileId]

    override suspend fun writeApiKey(
        profileId: String,
        apiKey: String,
    ) {
        keys[profileId] = apiKey
    }

    override suspend fun clearApiKey(profileId: String) {
        keys.remove(profileId)
    }

    override suspend fun clearAllApiKeys() {
        keys.clear()
    }
}
