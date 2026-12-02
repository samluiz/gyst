package com.samluiz.gyst.audit

import com.samluiz.gyst.data.openfinance.PluggyOpenFinanceClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

internal data class PluggyReplayDataset(
    val sourceLabel: String,
    val itemIds: List<String>,
    val itemsById: Map<String, JsonObject>,
    val accountsByItemId: Map<String, List<JsonObject>>,
    val billsByAccountId: Map<String, List<JsonObject>>,
    val transactionsByAccountId: Map<String, List<JsonObject>>,
    val investmentsByItemId: Map<String, List<JsonObject>>,
) {
    fun buildReplayClient(): PluggyOpenFinanceClient {
        val json = Json { ignoreUnknownKeys = true }
        val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        val mockEngine =
            MockEngine { request ->
                val path = request.url.encodedPath
                when {
                    path == "/auth" ->
                        respond("""{"apiKey":"replay-api-key"}""", HttpStatusCode.OK, jsonHeaders)
                    path.startsWith("/items/") -> {
                        val itemId = path.removePrefix("/items/").substringBefore("/")
                        val itemObj = itemsById[itemId]
                        if (itemObj != null) {
                            respond(itemObj.toString(), HttpStatusCode.OK, jsonHeaders)
                        } else {
                            respond("""{"message":"Not found"}""", HttpStatusCode.NotFound, jsonHeaders)
                        }
                    }
                    path == "/accounts" -> {
                        val itemId = request.url.parameters["itemId"].orEmpty()
                        val results = accountsByItemId[itemId].orEmpty()
                        val body = buildJsonObject { put("results", JsonArray(results)) }
                        respond(body.toString(), HttpStatusCode.OK, jsonHeaders)
                    }
                    path == "/bills" -> {
                        val accountId = request.url.parameters["accountId"].orEmpty()
                        val results = billsByAccountId[accountId].orEmpty()
                        val body = buildJsonObject { put("results", JsonArray(results)) }
                        respond(body.toString(), HttpStatusCode.OK, jsonHeaders)
                    }
                    path == "/investments" -> {
                        val itemId = request.url.parameters["itemId"].orEmpty()
                        val results = investmentsByItemId[itemId].orEmpty()
                        val body = buildJsonObject { put("results", JsonArray(results)) }
                        respond(body.toString(), HttpStatusCode.OK, jsonHeaders)
                    }
                    path == "/v2/transactions" || path == "/transactions" -> {
                        val accountId = request.url.parameters["accountId"].orEmpty()
                        val fromDate = request.url.parameters["from"]?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                        val toDate = request.url.parameters["to"]?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                        val filtered =
                            transactionsByAccountId[accountId].orEmpty().filter { tx ->
                                val rawDate = (tx["date"] as? JsonPrimitive)?.contentOrNull?.take(10) ?: return@filter true
                                val parsed = runCatching { LocalDate.parse(rawDate) }.getOrNull() ?: return@filter true
                                (fromDate == null || parsed >= fromDate) && (toDate == null || parsed <= toDate)
                            }
                        val body =
                            buildJsonObject {
                                put("results", JsonArray(filtered))
                                put("page", 1)
                                put("totalPages", 1)
                                put("total", filtered.size)
                            }
                        respond(body.toString(), HttpStatusCode.OK, jsonHeaders)
                    }
                    else -> respond("""{"message":"Unhandled path: $path"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        val httpClient =
            HttpClient(mockEngine) {
                install(ContentNegotiation) { json(json) }
            }
        return PluggyOpenFinanceClient(httpClient = httpClient)
    }

    companion object {
        fun loadFromPathOrBundled(customDumpPath: String?): PluggyReplayDataset {
            val (label, rawText) =
                if (!customDumpPath.isNullOrBlank()) {
                    val file = File(customDumpPath)
                    require(file.exists() && file.isFile) { "Pluggy dump not found: $customDumpPath" }
                    file.name to file.readText()
                } else {
                    val stream =
                        PluggyReplayDataset::class.java.classLoader
                            .getResourceAsStream("audit/sanitized_pluggy_fixture.json")
                            ?: error("Bundled sanitized_pluggy_fixture.json resource not found")
                    "sanitized_pluggy_fixture.json" to stream.bufferedReader().use { it.readText() }
                }
            return parse(label, rawText)
        }

        private fun parse(
            sourceLabel: String,
            rawJson: String,
        ): PluggyReplayDataset {
            val root = Json.parseToJsonElement(rawJson).jsonObject
            val itemsArray = root["items"]?.jsonArray ?: error("Missing 'items' array in $sourceLabel")
            val itemIds = mutableListOf<String>()
            val itemsById = linkedMapOf<String, JsonObject>()
            val accountsByItemId = linkedMapOf<String, List<JsonObject>>()
            val billsByAccountId = linkedMapOf<String, List<JsonObject>>()
            val transactionsByAccountId = linkedMapOf<String, List<JsonObject>>()
            val investmentsByItemId = linkedMapOf<String, List<JsonObject>>()

            itemsArray.forEach { elem ->
                val wrapper = elem as? JsonObject ?: return@forEach
                val itemObj = wrapper["item"] as? JsonObject ?: return@forEach
                val itemId = (itemObj["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                itemIds += itemId
                itemsById[itemId] = itemObj

                val accounts = mutableListOf<JsonObject>()
                (wrapper["accounts"] as? JsonArray).orEmpty().forEach { accElem ->
                    val accWrapper = accElem as? JsonObject ?: return@forEach
                    val accObj = accWrapper["account"] as? JsonObject ?: accWrapper
                    val accId = (accObj["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    accounts += accObj
                    billsByAccountId[accId] = (accWrapper["bills"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    transactionsByAccountId[accId] =
                        (accWrapper["transactions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                }
                accountsByItemId[itemId] = accounts
                investmentsByItemId[itemId] = (wrapper["investments"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            }

            return PluggyReplayDataset(
                sourceLabel = sourceLabel,
                itemIds = itemIds,
                itemsById = itemsById,
                accountsByItemId = accountsByItemId,
                billsByAccountId = billsByAccountId,
                transactionsByAccountId = transactionsByAccountId,
                investmentsByItemId = investmentsByItemId,
            )
        }
    }
}
