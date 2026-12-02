package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.export.GoogleSheetsWorkbookSnapshot
import com.samluiz.gyst.domain.export.ManagedSheetTab
import com.samluiz.gyst.domain.service.GoogleSheetsErrorCode
import com.samluiz.gyst.logging.AppLogger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class SyncedSpreadsheetInfo(
    val spreadsheetId: String,
    val spreadsheetUrl: String,
)

interface GoogleSheetsWorkbookTransport {
    suspend fun syncWorkbook(
        accessToken: String,
        existingSpreadsheetId: String?,
        workbook: GoogleSheetsWorkbookSnapshot,
    ): SyncedSpreadsheetInfo
}

class GoogleSheetsApiException(
    val code: GoogleSheetsErrorCode,
    override val message: String,
) : Exception(message)

/**
 * Shared Ktor client for Google Sheets API v4 using the non-sensitive `drive.file` scope.
 * Uses `updateCells` with canonical `formulaValue` (locale-independent) and applies full
 * formatting, conditional rules, filters, and native charts ONLY to Gyst's managed tabs.
 * Any user-created custom tabs in the same spreadsheet remain completely untouched.
 */
class GoogleSheetsClient(
    private val httpClient: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 60_000
                socketTimeoutMillis = 45_000
            }
        },
) : GoogleSheetsWorkbookTransport {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun syncWorkbook(
        accessToken: String,
        existingSpreadsheetId: String?,
        workbook: GoogleSheetsWorkbookSnapshot,
    ): SyncedSpreadsheetInfo {
        val spreadsheet =
            existingSpreadsheetId
                ?.takeIf(String::isNotBlank)
                ?.let { fetchSpreadsheetOrNull(accessToken, it) }
                ?: createSpreadsheet(accessToken, workbook)

        val existingByTitle = spreadsheet.sheets.associateBy { it.properties.title }
        val missingTabs = workbook.tabs.filter { it.title !in existingByTitle }
        val addedByTitle =
            if (missingTabs.isNotEmpty()) {
                addMissingTabs(accessToken, spreadsheet.spreadsheetId, missingTabs)
            } else {
                emptyMap()
            }

        val pt = workbook.languageCode.lowercase().startsWith("pt")
        val formulaArgSeparator =
            GoogleSheetsFormatting.formulaArgumentSeparatorForLocale(
                spreadsheetLocale = spreadsheet.properties?.locale,
                fallbackLanguageCode = workbook.languageCode,
            )
        val coreRequests =
            buildJsonArray {
                workbook.tabs.forEach { tab ->
                    val existing = existingByTitle[tab.title]
                    val sheetId = existing?.properties?.sheetId ?: addedByTitle[tab.title] ?: return@forEach
                    val colCount = tab.rows.firstOrNull()?.size ?: 1
                    val minRowCount = maxOf(tab.rows.size + 40, existing?.properties?.gridProperties?.rowCount ?: 100)
                    val minColCount = maxOf(colCount + 8, existing?.properties?.gridProperties?.columnCount ?: 16, 16)

                    GoogleSheetsFormatting.appendTabCleanupRequests(
                        requests = this,
                        sheetId = sheetId,
                        existingChartIds = existing?.charts?.map { it.chartId }.orEmpty(),
                        existingConditionalFormatCount = existing?.conditionalFormats?.size ?: 0,
                        hasBasicFilter = existing?.basicFilter != null,
                        minRowCount = minRowCount,
                        minColCount = minColCount,
                        managedColCount = colCount,
                    )
                    GoogleSheetsFormatting.appendTabDataAndStyleRequests(
                        requests = this,
                        sheetId = sheetId,
                        tab = tab,
                        formulaArgSeparator = formulaArgSeparator,
                    )
                }
            }

        if (coreRequests.isNotEmpty()) {
            executeBatchUpdate(accessToken, spreadsheet.spreadsheetId, coreRequests)
        }

        val enhancementRequests =
            buildJsonArray {
                workbook.tabs.forEach { tab ->
                    val existing = existingByTitle[tab.title]
                    val sheetId = existing?.properties?.sheetId ?: addedByTitle[tab.title] ?: return@forEach
                    GoogleSheetsFormatting.appendTabEnhancementRequests(
                        requests = this,
                        sheetId = sheetId,
                        tab = tab,
                        pt = pt,
                    )
                }
            }

        if (enhancementRequests.isNotEmpty()) {
            runCatching { executeBatchUpdate(accessToken, spreadsheet.spreadsheetId, enhancementRequests) }
                .onFailure { error ->
                    AppLogger.w("GoogleSheetsClient", "Non-critical Sheets enhancements failed: ${error.message}")
                }
        }

        return SyncedSpreadsheetInfo(
            spreadsheetId = spreadsheet.spreadsheetId,
            spreadsheetUrl =
                spreadsheet.spreadsheetUrl
                    ?: "https://docs.google.com/spreadsheets/d/${spreadsheet.spreadsheetId}/edit",
        )
    }

    private suspend fun executeBatchUpdate(
        accessToken: String,
        spreadsheetId: String,
        requests: JsonElement,
    ) {
        val payload = buildJsonObject { put("requests", requests) }
        val response =
            httpClient.post("$SHEETS_BASE_URL/$spreadsheetId:batchUpdate") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw classifyHttpError(response.status, body)
    }

    private suspend fun fetchSpreadsheetOrNull(
        accessToken: String,
        spreadsheetId: String,
    ): SpreadsheetResponse? {
        val response =
            httpClient.get("$SHEETS_BASE_URL/$spreadsheetId") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                parameter(
                    "fields",
                    "spreadsheetId,spreadsheetUrl,properties(locale)," +
                        "sheets(properties(sheetId,title,gridProperties(rowCount,columnCount))," +
                        "charts(chartId),conditionalFormats,basicFilter)",
                )
            }
        if (response.status == HttpStatusCode.NotFound) return null
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw classifyHttpError(response.status, body)
        return json.decodeFromString<SpreadsheetResponse>(body)
    }

    private suspend fun createSpreadsheet(
        accessToken: String,
        workbook: GoogleSheetsWorkbookSnapshot,
    ): SpreadsheetResponse {
        val locale = if (workbook.languageCode.lowercase().startsWith("pt")) "pt_BR" else "en_US"
        val payload =
            buildJsonObject {
                putJsonObject("properties") {
                    put("title", workbook.title)
                    put("locale", locale)
                }
                putJsonArray("sheets") {
                    workbook.tabs.forEach { tab ->
                        add(
                            buildJsonObject {
                                putJsonObject("properties") {
                                    put("title", tab.title)
                                    putJsonObject("gridProperties") {
                                        put("rowCount", maxOf(tab.rows.size + 40, 100))
                                        put("columnCount", maxOf((tab.rows.firstOrNull()?.size ?: 6) + 8, 16))
                                        put("frozenRowCount", tab.headerRowIndex + 1)
                                        put("hideGridlines", true)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        val response =
            httpClient.post(SHEETS_BASE_URL) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw classifyHttpError(response.status, body)
        return json.decodeFromString<SpreadsheetResponse>(body)
    }

    private suspend fun addMissingTabs(
        accessToken: String,
        spreadsheetId: String,
        missingTabs: List<ManagedSheetTab>,
    ): Map<String, Int> {
        val payload =
            buildJsonObject {
                putJsonArray("requests") {
                    missingTabs.forEach { tab ->
                        add(
                            buildJsonObject {
                                putJsonObject("addSheet") {
                                    putJsonObject("properties") {
                                        put("title", tab.title)
                                        putJsonObject("gridProperties") {
                                            put("rowCount", maxOf(tab.rows.size + 40, 100))
                                            put("columnCount", maxOf((tab.rows.firstOrNull()?.size ?: 6) + 8, 16))
                                            put("frozenRowCount", tab.headerRowIndex + 1)
                                            put("hideGridlines", true)
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        val response =
            httpClient.post("$SHEETS_BASE_URL/$spreadsheetId:batchUpdate") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw classifyHttpError(response.status, body)
        val parsed = json.decodeFromString<BatchUpdateResponse>(body)
        return parsed.replies.mapNotNull { reply ->
            val props = reply.addSheet?.properties ?: return@mapNotNull null
            props.title to props.sheetId
        }.toMap()
    }

    private fun classifyHttpError(
        status: HttpStatusCode,
        body: String,
    ): GoogleSheetsApiException {
        val lower = body.lowercase()
        val code =
            when {
                status == HttpStatusCode.Unauthorized -> GoogleSheetsErrorCode.SESSION_EXPIRED
                status == HttpStatusCode.Forbidden &&
                    (
                        lower.contains("insufficient") ||
                            lower.contains("scope") ||
                            lower.contains("access_token_scope_insufficient")
                    ) -> GoogleSheetsErrorCode.SCOPE_REQUIRED
                status == HttpStatusCode.Forbidden &&
                    (lower.contains("has not been used") || lower.contains("disabled")) ->
                    GoogleSheetsErrorCode.API_NOT_ENABLED
                else -> GoogleSheetsErrorCode.API_ERROR
            }
        val apiMessage = extractApiErrorMessage(body)
        val detail = if (apiMessage != null) " (${status.value}: $apiMessage)" else " (${status.value})"
        AppLogger.e("GoogleSheetsClient", "Google Sheets API error$detail")
        return GoogleSheetsApiException(code, "Google Sheets API error$detail")
    }

    private fun extractApiErrorMessage(body: String): String? =
        runCatching {
            json.decodeFromString<GoogleApiErrorEnvelope>(body).error?.message?.take(240)
        }.getOrNull()

    private companion object {
        const val SHEETS_BASE_URL = "https://sheets.googleapis.com/v4/spreadsheets"
    }
}

@Serializable
private data class GoogleApiErrorEnvelope(
    val error: GoogleApiErrorBody? = null,
)

@Serializable
private data class GoogleApiErrorBody(
    val message: String? = null,
)

@Serializable
private data class SpreadsheetResponse(
    val spreadsheetId: String,
    val spreadsheetUrl: String? = null,
    val properties: SpreadsheetPropertiesResponse? = null,
    val sheets: List<SheetEntry> = emptyList(),
)

@Serializable
private data class SpreadsheetPropertiesResponse(
    val locale: String? = null,
)

@Serializable
private data class SheetEntry(
    val properties: SheetPropertiesResponse,
    val charts: List<EmbeddedChartSummary> = emptyList(),
    val conditionalFormats: List<JsonElement> = emptyList(),
    val basicFilter: JsonElement? = null,
)

@Serializable
private data class SheetPropertiesResponse(
    val sheetId: Int,
    val title: String,
    val gridProperties: GridPropertiesResponse? = null,
)

@Serializable
private data class GridPropertiesResponse(
    val rowCount: Int? = null,
    val columnCount: Int? = null,
)

@Serializable
private data class EmbeddedChartSummary(
    val chartId: Int,
)

@Serializable
private data class BatchUpdateResponse(
    val replies: List<BatchUpdateReply> = emptyList(),
)

@Serializable
private data class BatchUpdateReply(
    val addSheet: SheetEntry? = null,
)
