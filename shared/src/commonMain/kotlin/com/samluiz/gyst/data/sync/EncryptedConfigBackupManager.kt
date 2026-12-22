package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.model.ProviderCapabilities
import com.samluiz.gyst.domain.model.ProviderProfile
import com.samluiz.gyst.domain.repository.ProviderProfileRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.service.AiCapability
import com.samluiz.gyst.domain.service.DEFAULT_ADVISOR_PROFILE_ID
import kotlin.time.Clock

data class EncryptedConfigRestoreResult(
    val restoredPluggy: Boolean,
    val restoredAdvisorProfiles: Int,
)

class EncryptedConfigBackupManager(
    private val settingsRepository: SettingsRepository,
    private val providerProfileRepository: ProviderProfileRepository,
    private val secretStore: AdvisorSecretStore,
) {
    suspend fun isEnabled(): Boolean = settingsRepository.getString(KEY_ENABLED) == "true"

    suspend fun setEnabled(enabled: Boolean) {
        settingsRepository.setString(KEY_ENABLED, enabled.toString())
    }

    suspend fun buildPayload(): SecretBackupPayload {
        val pluggyClientId = settingsRepository.getString(KEY_PLUGGY_CLIENT_ID)?.trim().orEmpty()
        val pluggySecret = runCatching { secretStore.readApiKey(PLUGGY_SECRET_SLOT) }.getOrNull()?.trim()?.takeIf(String::isNotBlank)
        val pluggyItemIds =
            settingsRepository.getString(KEY_PLUGGY_ITEM_IDS)
                .orEmpty()
                .lineSequence()
                .map(String::trim)
                .filter(String::isNotBlank)
                .distinct()
                .toList()
        val pluggy =
            if (pluggyClientId.isNotBlank() || pluggySecret != null || pluggyItemIds.isNotEmpty()) {
                PluggySecretBackup(
                    clientId = pluggyClientId,
                    clientSecret = pluggySecret,
                    itemIds = pluggyItemIds,
                )
            } else {
                null
            }

        val activeProfileId =
            settingsRepository.getString(KEY_ADVISOR_PROFILE_ID)
                ?.trim()
                ?.takeIf(String::isNotBlank)
        val persistedProfiles = providerProfileRepository.list()
        val profileEntries =
            persistedProfiles.map { profile ->
                val apiKey = runCatching { secretStore.readApiKey(profile.id) }.getOrNull()?.trim()?.takeIf(String::isNotBlank)
                AdvisorProfileSecretEntry(
                    profileId = profile.id,
                    providerId = profile.providerId,
                    displayName = profile.displayName,
                    baseUrl = profile.baseUrl,
                    model = profile.model,
                    apiFormat = profile.apiFormat,
                    capabilities = profile.capabilities.toCapabilityNames(),
                    apiKey = apiKey,
                )
            }.toMutableList()

        val activeBaseUrl = settingsRepository.getString(KEY_ADVISOR_BASE_URL)?.trim().orEmpty()
        val activeModel = settingsRepository.getString(KEY_ADVISOR_MODEL)?.trim().orEmpty()
        val fallbackProfileId = activeProfileId ?: DEFAULT_ADVISOR_PROFILE_ID
        if (profileEntries.none { it.profileId == fallbackProfileId } && (activeBaseUrl.isNotBlank() || activeModel.isNotBlank())) {
            val apiKey = runCatching { secretStore.readApiKey(fallbackProfileId) }.getOrNull()?.trim()?.takeIf(String::isNotBlank)
            val capabilities =
                settingsRepository.getString(KEY_ADVISOR_CAPABILITIES)
                    .orEmpty()
                    .split(',')
                    .map(String::trim)
                    .filter(String::isNotBlank)
            if (apiKey != null || activeModel.isNotBlank()) {
                profileEntries +=
                    AdvisorProfileSecretEntry(
                        profileId = fallbackProfileId,
                        providerId = settingsRepository.getString(KEY_ADVISOR_PROVIDER_ID)?.trim().orEmpty().ifBlank { "custom" },
                        displayName = settingsRepository.getString(KEY_ADVISOR_PROVIDER_ID)?.trim().orEmpty().ifBlank { "custom" },
                        baseUrl = activeBaseUrl,
                        model = activeModel,
                        apiFormat = settingsRepository.getString(KEY_ADVISOR_API_FORMAT)?.trim().orEmpty().ifBlank { "CHAT_COMPLETIONS" },
                        capabilities = capabilities,
                        apiKey = apiKey,
                    )
            }
        }

        val advisor =
            if (profileEntries.isNotEmpty() || activeProfileId != null) {
                AdvisorSecretBackup(
                    activeProfileId = activeProfileId ?: profileEntries.firstOrNull()?.profileId,
                    profiles = profileEntries,
                )
            } else {
                null
            }

        return SecretBackupPayload(
            version = SecretBackupPayload.CURRENT_VERSION,
            exportedAtIso = Clock.System.now().toString(),
            pluggy = pluggy,
            advisor = advisor,
        )
    }

    suspend fun encryptCurrentConfig(
        passphrase: String,
        iterations: Int = SecretBackupCrypto.DEFAULT_ITERATIONS,
    ): ByteArray {
        val payload = buildPayload()
        return SecretBackupCrypto.encryptPayload(
            payload = payload,
            passphrase = passphrase,
            iterations = iterations,
        )
    }

    suspend fun decryptAndRestore(
        encryptedBytes: ByteArray,
        passphrase: String,
    ): EncryptedConfigRestoreResult {
        val payload = SecretBackupCrypto.decryptPayload(encryptedBytes, passphrase)
        var restoredPluggy = false
        payload.pluggy?.let { pluggy ->
            if (pluggy.clientId.isNotBlank()) {
                settingsRepository.setString(KEY_PLUGGY_CLIENT_ID, pluggy.clientId.trim())
                restoredPluggy = true
            }
            if (pluggy.itemIds.isNotEmpty()) {
                settingsRepository.setString(
                    KEY_PLUGGY_ITEM_IDS,
                    pluggy.itemIds.map(String::trim).filter(String::isNotBlank).distinct().joinToString("\n"),
                )
                restoredPluggy = true
            }
            pluggy.clientSecret?.trim()?.takeIf(String::isNotBlank)?.let { secret ->
                secretStore.writeApiKey(PLUGGY_SECRET_SLOT, secret)
                restoredPluggy = true
            }
        }

        var restoredAdvisorProfiles = 0
        payload.advisor?.let { advisor ->
            val now = Clock.System.now()
            val targetActiveId =
                advisor.activeProfileId?.trim()?.takeIf(String::isNotBlank)
                    ?: advisor.profiles.firstOrNull()?.profileId
            advisor.profiles.forEach { entry ->
                val profileId = entry.profileId.trim().ifBlank { DEFAULT_ADVISOR_PROFILE_ID }
                val existing = providerProfileRepository.get(profileId)
                val profile =
                    ProviderProfile(
                        id = profileId,
                        providerId = entry.providerId.trim().ifBlank { "custom" },
                        displayName = entry.displayName.trim().ifBlank { entry.providerId.trim().ifBlank { "custom" } },
                        baseUrl = entry.baseUrl.trim().trimEnd('/'),
                        model = entry.model.trim(),
                        apiFormat = entry.apiFormat.trim().ifBlank { "CHAT_COMPLETIONS" },
                        capabilities = entry.capabilities.toProviderCapabilities(),
                        active = profileId == targetActiveId,
                        createdAt = existing?.createdAt ?: now,
                        updatedAt = now,
                        lastUsedAt = existing?.lastUsedAt,
                    )
                providerProfileRepository.upsert(profile)
                entry.apiKey?.trim()?.takeIf(String::isNotBlank)?.let { apiKey ->
                    secretStore.writeApiKey(profileId, apiKey)
                }
                if (profileId == targetActiveId) {
                    settingsRepository.setString(KEY_ADVISOR_PROFILE_ID, profile.id)
                    settingsRepository.setString(KEY_ADVISOR_PROVIDER_ID, profile.providerId)
                    settingsRepository.setString(KEY_ADVISOR_BASE_URL, profile.baseUrl)
                    settingsRepository.setString(KEY_ADVISOR_MODEL, profile.model)
                    settingsRepository.setString(KEY_ADVISOR_API_FORMAT, profile.apiFormat)
                    if (entry.capabilities.isNotEmpty()) {
                        settingsRepository.setString(
                            KEY_ADVISOR_CAPABILITIES,
                            entry.capabilities.map(String::trim).filter(String::isNotBlank).sorted().joinToString(","),
                        )
                    }
                }
                restoredAdvisorProfiles += 1
            }
        }

        return EncryptedConfigRestoreResult(
            restoredPluggy = restoredPluggy,
            restoredAdvisorProfiles = restoredAdvisorProfiles,
        )
    }

    private fun ProviderCapabilities.toCapabilityNames(): List<String> =
        buildList {
            if (textGeneration) add(AiCapability.TEXT_GENERATION.name)
            if (visionInput) add(AiCapability.VISION_INPUT.name)
            if (structuredOutput) add(AiCapability.STRUCTURED_OUTPUT.name)
            if (streaming) add(AiCapability.STREAMING.name)
            if (toolCalling) add(AiCapability.TOOL_CALLING.name)
        }

    private fun List<String>.toProviderCapabilities(): ProviderCapabilities {
        val normalized = map { it.trim().uppercase() }.toSet()
        return ProviderCapabilities(
            textGeneration = normalized.isEmpty() || AiCapability.TEXT_GENERATION.name in normalized,
            visionInput = AiCapability.VISION_INPUT.name in normalized,
            structuredOutput = AiCapability.STRUCTURED_OUTPUT.name in normalized,
            streaming = AiCapability.STREAMING.name in normalized,
            toolCalling = AiCapability.TOOL_CALLING.name in normalized,
        )
    }

    companion object {
        const val KEY_ENABLED = "backup.encrypted_config.enabled"
        const val PLUGGY_SECRET_SLOT = "open_finance_pluggy_secret"
        const val KEY_PLUGGY_CLIENT_ID = "openfinance.pluggy.client_id"
        const val KEY_PLUGGY_ITEM_IDS = "openfinance.pluggy.item_ids"
        const val KEY_ADVISOR_BASE_URL = "advisor.base_url"
        const val KEY_ADVISOR_MODEL = "advisor.model"
        const val KEY_ADVISOR_API_FORMAT = "advisor.api_format"
        const val KEY_ADVISOR_PROVIDER_ID = "advisor.provider_id"
        const val KEY_ADVISOR_PROFILE_ID = "advisor.profile_id"
        const val KEY_ADVISOR_CAPABILITIES = "advisor.capabilities"
    }
}
