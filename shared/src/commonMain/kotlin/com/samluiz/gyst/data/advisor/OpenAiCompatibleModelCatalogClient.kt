package com.samluiz.gyst.data.advisor

import com.samluiz.gyst.domain.service.AdvisorModelCatalogResult
import com.samluiz.gyst.domain.service.AdvisorModelCatalogService
import com.samluiz.gyst.domain.service.AdvisorModelOption
import com.samluiz.gyst.domain.service.classifyAndSortAdvisorModels
import com.samluiz.gyst.domain.service.curatedModelsForProvider
import com.samluiz.gyst.domain.service.inferModelIsFree
import com.samluiz.gyst.domain.service.inferModelSupportsVision
import com.samluiz.gyst.domain.service.isChatCapableModelId
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class OpenAiCompatibleModelCatalogClient(
    providedClient: HttpClient? = null,
) : AdvisorModelCatalogService {
    private val json = Json { ignoreUnknownKeys = true }
    private val client =
        providedClient ?: HttpClient {
            install(HttpTimeout) {
                requestTimeoutMillis = 12_000L
                connectTimeoutMillis = 8_000L
                socketTimeoutMillis = 12_000L
            }
        }

    override suspend fun fetchModels(
        baseUrl: String,
        apiKey: String?,
        providerId: String,
    ): AdvisorModelCatalogResult {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("https://") && !cleanBase.startsWith("http://localhost")) {
            return AdvisorModelCatalogResult(curatedModelsForProvider(providerId), isLiveFromApi = false)
        }
        val endpoint = "$cleanBase/models"
        val fetched =
            runCatching {
                val response =
                    client.get(endpoint) {
                        val trimmedKey = apiKey?.trim().orEmpty()
                        if (trimmedKey.isNotEmpty()) {
                            if (providerId.equals("anthropic", ignoreCase = true)) {
                                header("x-api-key", trimmedKey)
                                header("anthropic-version", "2023-06-01")
                            } else {
                                bearerAuth(trimmedKey)
                            }
                        }
                    }
                if (!response.status.isSuccess()) return@runCatching emptyList()
                parseModelsResponse(response.bodyAsText(), providerId)
            }.getOrDefault(emptyList())

        return if (fetched.isNotEmpty()) {
            AdvisorModelCatalogResult(
                models = classifyAndSortAdvisorModels(fetched),
                isLiveFromApi = true,
            )
        } else {
            AdvisorModelCatalogResult(
                models = curatedModelsForProvider(providerId),
                isLiveFromApi = false,
            )
        }
    }

    internal fun parseModelsResponse(
        rawJson: String,
        providerId: String,
    ): List<AdvisorModelOption> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { element ->
            val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val rawId = obj["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val id = rawId.removePrefix("models/")
            if (!isChatCapableModelId(id)) return@mapNotNull null
            val displayName =
                obj["display_name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                    ?: obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                    ?: id
            val created = obj["created"]?.jsonPrimitive?.longOrNull
            val (promptZero, completionZero) = parsePricingZeroFlags(obj)
            val modalities =
                runCatching {
                    obj["architecture"]?.jsonObject?.get("input_modalities")?.jsonArray?.mapNotNull {
                        it.jsonPrimitive.contentOrNull
                    }
                }.getOrNull().orEmpty()
            AdvisorModelOption(
                id = id,
                displayName = displayName,
                isFree = inferModelIsFree(id, providerId, promptZero, completionZero),
                createdEpochSeconds = created,
                supportsVision = inferModelSupportsVision(id, modalities),
            )
        }
    }

    private fun parsePricingZeroFlags(obj: JsonObject): Pair<Boolean?, Boolean?> {
        val pricing = runCatching { obj["pricing"]?.jsonObject }.getOrNull() ?: return null to null
        val prompt =
            pricing["prompt"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                ?: pricing["prompt"]?.jsonPrimitive?.doubleOrNull
        val completion =
            pricing["completion"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                ?: pricing["completion"]?.jsonPrimitive?.doubleOrNull
        if (prompt == null || completion == null) return null to null
        return (prompt == 0.0) to (completion == 0.0)
    }
}
