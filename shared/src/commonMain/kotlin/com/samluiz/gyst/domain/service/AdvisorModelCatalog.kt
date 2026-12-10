package com.samluiz.gyst.domain.service

data class AdvisorModelOption(
    val id: String,
    val displayName: String,
    val isFree: Boolean,
    val createdEpochSeconds: Long? = null,
    val supportsVision: Boolean = false,
)

enum class AdvisorModelTierFilter { ALL, FREE, PAID }

data class AdvisorModelCatalogResult(
    val models: List<AdvisorModelOption>,
    val isLiveFromApi: Boolean,
)

interface AdvisorModelCatalogService {
    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String?,
        providerId: String,
    ): AdvisorModelCatalogResult
}

private val versionNumberRegex = Regex("""(\d+)(?:\.(\d+))?(?:\.(\d+))?""")

fun classifyAndSortAdvisorModels(models: List<AdvisorModelOption>): List<AdvisorModelOption> =
    models
        .distinctBy { it.id.lowercase() }
        .sortedWith(
            compareByDescending<AdvisorModelOption> { it.isFree }
                .thenByDescending { it.createdEpochSeconds ?: 0L }
                .thenByDescending { extractModelVersionScore(it.id) }
                .thenBy { it.displayName.lowercase() },
        )

fun selectDefaultNewestFreeModel(models: List<AdvisorModelOption>): AdvisorModelOption? =
    classifyAndSortAdvisorModels(models).firstOrNull { it.isFree }
        ?: classifyAndSortAdvisorModels(models).firstOrNull()

fun inferModelIsFree(
    modelId: String,
    providerId: String,
    promptPriceZero: Boolean? = null,
    completionPriceZero: Boolean? = null,
): Boolean {
    if (promptPriceZero != null && completionPriceZero != null) {
        return promptPriceZero && completionPriceZero
    }
    val lower = modelId.lowercase()
    if (lower.endsWith(":free") || lower.endsWith("-free") || lower == "openrouter/free") return true
    return when (providerId.lowercase()) {
        "gemini" -> lower.contains("flash") || lower.contains("gemini-2.5") || lower.contains("gemini-3")
        "groq" -> true
        "opencode-zen" -> lower.contains("free")
        else -> false
    }
}

fun inferModelSupportsVision(
    modelId: String,
    inputModalities: List<String> = emptyList(),
): Boolean {
    if (inputModalities.any { it.equals("image", ignoreCase = true) }) return true
    val lower = modelId.lowercase()
    return lower.contains("vision") ||
        lower.contains("gpt-4o") ||
        lower.contains("gpt-4.1") ||
        lower.contains("gpt-5") ||
        lower.contains("claude-") ||
        lower.contains("gemini-") ||
        lower.contains("grok-") ||
        lower.contains("llama-4") ||
        lower.contains("pixtral") ||
        lower.contains("-vl")
}

fun isChatCapableModelId(modelId: String): Boolean {
    val lower = modelId.lowercase()
    val blocked =
        listOf(
            "embedding",
            "whisper",
            "tts",
            "dall-e",
            "moderation",
            "rerank",
            "audio-",
            "native-audio",
            "realtime",
            "-live",
            "live-",
            "transcribe",
            "imagen",
            "veo",
            "lyria",
            "genie",
            "omni-",
            "-omni",
            "deep-research",
            "robotics",
            "computer-use",
            "aqa",
            "babbage",
            "davinci",
            "text-search",
        )
    return blocked.none { lower.contains(it) }
}

fun curatedModelsForProvider(providerId: String): List<AdvisorModelOption> {
    val raw =
        when (providerId.lowercase()) {
            "gemini" ->
                listOf(
                    AdvisorModelOption(
                        "gemini-3.1-flash-lite",
                        "Gemini 3.1 Flash Lite",
                        isFree = true,
                        createdEpochSeconds = 1_772_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "gemini-2.5-flash",
                        "Gemini 2.5 Flash",
                        isFree = true,
                        createdEpochSeconds = 1_750_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "gemini-2.5-pro",
                        "Gemini 2.5 Pro",
                        isFree = true,
                        createdEpochSeconds = 1_748_000_000L,
                        supportsVision = true,
                    ),
                )
            "openrouter" ->
                listOf(
                    AdvisorModelOption(
                        "openrouter/free",
                        "OpenRouter Free Router",
                        isFree = true,
                        createdEpochSeconds = 1_775_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "google/gemini-2.5-flash:free",
                        "Gemini 2.5 Flash (Free)",
                        isFree = true,
                        createdEpochSeconds = 1_760_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "meta-llama/llama-4-maverick:free",
                        "Llama 4 Maverick (Free)",
                        isFree = true,
                        createdEpochSeconds = 1_755_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "anthropic/claude-sonnet-4",
                        "Claude Sonnet 4",
                        isFree = false,
                        createdEpochSeconds = 1_765_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "openai/gpt-4.1",
                        "GPT-4.1",
                        isFree = false,
                        createdEpochSeconds = 1_762_000_000L,
                        supportsVision = true,
                    ),
                )
            "groq" ->
                listOf(
                    AdvisorModelOption(
                        "openai/gpt-oss-120b",
                        "GPT-OSS 120B",
                        isFree = true,
                        createdEpochSeconds = 1_770_000_000L,
                        supportsVision = false,
                    ),
                    AdvisorModelOption(
                        "meta-llama/llama-4-scout-17b-16e-instruct",
                        "Llama 4 Scout 17B",
                        isFree = true,
                        createdEpochSeconds = 1_760_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "llama-3.3-70b-versatile",
                        "Llama 3.3 70B Versatile",
                        isFree = true,
                        createdEpochSeconds = 1_740_000_000L,
                        supportsVision = false,
                    ),
                )
            "opencode-zen" ->
                listOf(
                    AdvisorModelOption(
                        "deepseek-v4-flash-free",
                        "DeepSeek V4 Flash (Free)",
                        isFree = true,
                        createdEpochSeconds = 1_772_000_000L,
                        supportsVision = false,
                    ),
                    AdvisorModelOption(
                        "qwen-3-coder-free",
                        "Qwen 3 Coder (Free)",
                        isFree = true,
                        createdEpochSeconds = 1_765_000_000L,
                        supportsVision = false,
                    ),
                )
            "openai" ->
                listOf(
                    AdvisorModelOption(
                        "gpt-5.4-mini",
                        "GPT-5.4 Mini",
                        isFree = false,
                        createdEpochSeconds = 1_775_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption("gpt-5.4", "GPT-5.4", isFree = false, createdEpochSeconds = 1_775_000_000L, supportsVision = true),
                    AdvisorModelOption(
                        "gpt-4.1-mini",
                        "GPT-4.1 Mini",
                        isFree = false,
                        createdEpochSeconds = 1_750_000_000L,
                        supportsVision = true,
                    ),
                )
            "anthropic" ->
                listOf(
                    AdvisorModelOption(
                        "claude-haiku-5-5",
                        "Claude Haiku 5.5",
                        isFree = false,
                        createdEpochSeconds = 1_775_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "claude-sonnet-4-5",
                        "Claude Sonnet 4.5",
                        isFree = false,
                        createdEpochSeconds = 1_770_000_000L,
                        supportsVision = true,
                    ),
                )
            "xai" ->
                listOf(
                    AdvisorModelOption("grok-4.7", "Grok 4.7", isFree = false, createdEpochSeconds = 1_775_000_000L, supportsVision = true),
                    AdvisorModelOption(
                        "grok-3-mini",
                        "Grok 3 Mini",
                        isFree = false,
                        createdEpochSeconds = 1_750_000_000L,
                        supportsVision = false,
                    ),
                )
            "deepseek" ->
                listOf(
                    AdvisorModelOption(
                        "deepseek-flash",
                        "DeepSeek Flash",
                        isFree = false,
                        createdEpochSeconds = 1_772_000_000L,
                        supportsVision = true,
                    ),
                    AdvisorModelOption(
                        "deepseek-chat",
                        "DeepSeek Chat",
                        isFree = false,
                        createdEpochSeconds = 1_760_000_000L,
                        supportsVision = false,
                    ),
                    AdvisorModelOption(
                        "deepseek-reasoner",
                        "DeepSeek Reasoner",
                        isFree = false,
                        createdEpochSeconds = 1_760_000_000L,
                        supportsVision = false,
                    ),
                )
            else -> emptyList()
        }
    return classifyAndSortAdvisorModels(raw)
}

/**
 * Dynamically selects ordered fallback models from the provider's live catalog when the primary
 * model fails with a transient overload (HTTP 503/502/504) or rate limit (HTTP 429).
 *
 * Never upgrades a free-tier selection to a paid model, respects vision requirements when images
 * are attached, and prefers stable (non-preview/experimental) models over unstable previews.
 */
fun resolveFallbackModels(
    availableModels: List<AdvisorModelOption>,
    providerId: String,
    primaryModel: String,
    requireVision: Boolean = false,
    maxFallbacks: Int = 3,
): List<String> {
    if (availableModels.isEmpty() || maxFallbacks <= 0) return emptyList()
    val normalizedPrimary = primaryModel.trim()
    val primaryOption = availableModels.firstOrNull { it.id.equals(normalizedPrimary, ignoreCase = true) }
    val primaryIsFree = primaryOption?.isFree ?: inferModelIsFree(providerId, normalizedPrimary)

    return availableModels
        .asSequence()
        .filter { option ->
            !option.id.equals(normalizedPrimary, ignoreCase = true) &&
                isChatCapableModelId(option.id) &&
                (!requireVision || option.supportsVision) &&
                (!primaryIsFree || option.isFree)
        }
        .sortedWith(
            compareBy<AdvisorModelOption> { isPreviewOrExperimentalModelId(it.id) }
                .thenByDescending { extractModelVersionScore(it.id) }
                .thenByDescending { it.createdEpochSeconds ?: Long.MIN_VALUE }
                .thenBy { it.id.lowercase() },
        )
        .map { it.id }
        .distinct()
        .take(maxFallbacks)
        .toList()
}

private fun isPreviewOrExperimentalModelId(modelId: String): Boolean {
    val lower = modelId.lowercase()
    return lower.contains("preview") ||
        lower.contains("-exp") ||
        lower.contains("experimental") ||
        lower.contains("beta") ||
        lower.contains("alpha")
}

private fun extractModelVersionScore(modelId: String): Long {
    val matches = versionNumberRegex.findAll(modelId).toList()
    if (matches.isEmpty()) return 0L
    val best =
        matches.maxOf { match ->
            val major = match.groupValues[1].toLongOrNull()?.coerceAtMost(99L) ?: 0L
            val minor = match.groupValues[2].toLongOrNull()?.coerceAtMost(99L) ?: 0L
            val patch = match.groupValues[3].toLongOrNull()?.coerceAtMost(99L) ?: 0L
            major * 10_000L + minor * 100L + patch
        }
    return best
}
