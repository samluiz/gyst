package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.export.GoogleSheetsWorkbookSnapshot
import com.samluiz.gyst.domain.export.ManagedSheetTab
import com.samluiz.gyst.domain.export.SheetCell
import com.samluiz.gyst.domain.export.centsToExactDecimalLiteral
import com.samluiz.gyst.domain.service.GoogleSheetsErrorCode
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
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class SyncedSpreadsheetInfo(
    val spreadsheetId: String,
    val spreadsheetUrl: String,
)

class GoogleSheetsApiException(
    val code: GoogleSheetsErrorCode,
    override val message: String,
) : Exception(message)

/**
 * Shared Ktor client for Google Sheets API v4 using the non-sensitive `drive.file` scope.
 * Only clears and updates Gyst's managed tabs; any user-created tabs in the same spreadsheet
 * remain completely untouched.
 */
class GoogleSheetsClient(
    private val httpClient: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 45_000
                socketTimeoutMillis = 30_000
            }
        },
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun syncWorkbook(
        accessToken: String,
        existingSpreadsheetId: String?,
        workbook: GoogleSheetsWorkbookSnapshot,
    ): SyncedSpreadsheetInfo {
        val spreadsheet =
            existingSpreadsheetId
                ?.takeIf(String::isNotBlank)
                ?.let { fetchSpreadsheetOrNull(accessToken, it) }
                ?: createSpreadsheet(accessToken, workbook)

        val existingTabsByTitle = spreadsheet.sheets.associate { it.properties.title to it.properties.sheetId }
        val missingTabs = workbook.tabs.filter { it.title !in existingTabsByTitle }
        val sheetIdsByTitle =
            if (missingTabs.isNotEmpty()) {
                val added = addMissingTabs(accessToken, spreadsheet.spreadsheetId, missingTabs)
                existingTabsByTitle + added
            } else {
                existingTabsByTitle
            }

        clearManagedTabs(accessToken, spreadsheet.spreadsheetId, workbook.tabs)
        writeManagedTabs(accessToken, spreadsheet.spreadsheetId, workbook.tabs)
        formatManagedTabs(accessToken, spreadsheet.spreadsheetId, workbook.tabs, sheetIdsByTitle)

        return SyncedSpreadsheetInfo(
            spreadsheetId = spreadsheet.spreadsheetId,
            spreadsheetUrl =
                spreadsheet.spreadsheetUrl
                    ?: "https://docs.google.com/spreadsheets/d/${spreadsheet.spreadsheetId}/edit",
        )
    }

    private suspend fun fetchSpreadsheetOrNull(
        accessToken: String,
        spreadsheetId: String,
    ): SpreadsheetResponse? {
        val response =
            httpClient.get("$SHEETS_BASE_URL/$spreadsheetId") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                parameter("fields", "spreadsheetId,spreadsheetUrl,sheets.properties(sheetId,title)")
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
        val payload =
            buildJsonObject {
                putJsonObject("properties") {
                    put("title", workbook.title)
                    put("locale", "pt_BR")
                }
                putJsonArray("sheets") {
                    workbook.tabs.forEach { tab ->
                        add(
                            buildJsonObject {
                                putJsonObject("properties") {
                                    put("title", tab.title)
                                    putJsonObject("gridProperties") {
                                        put("frozenRowCount", 1)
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
                                            put("frozenRowCount", 1)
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

    private suspend fun clearManagedTabs(
        accessToken: String,
        spreadsheetId: String,
        tabs: List<ManagedSheetTab>,
    ) {
        val payload =
            buildJsonObject {
                putJsonArray("ranges") {
                    tabs.forEach { tab -> add(JsonPrimitive("'${escapeSheetTitle(tab.title)}'!A:Z")) }
                }
            }
        val response =
            httpClient.post("$SHEETS_BASE_URL/$spreadsheetId/values:batchClear") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw classifyHttpError(response.status, body)
    }

    private suspend fun writeManagedTabs(
        accessToken: String,
        spreadsheetId: String,
        tabs: List<ManagedSheetTab>,
    ) {
        val payload =
            buildJsonObject {
                put("valueInputOption", "USER_ENTERED")
                putJsonArray("data") {
                    tabs.forEach { tab ->
                        add(
                            buildJsonObject {
                                put("range", "'${escapeSheetTitle(tab.title)}'!A1")
                                put("majorDimension", "ROWS")
                                put(
                                    "values",
                                    buildJsonArray {
                                        tab.rows.forEach { row ->
                                            add(
                                                buildJsonArray {
                                                    row.forEach { cell -> add(cell.toJsonElement()) }
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
            }
        val response =
            httpClient.post("$SHEETS_BASE_URL/$spreadsheetId/values:batchUpdate") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw classifyHttpError(response.status, body)
    }

    private suspend fun formatManagedTabs(
        accessToken: String,
        spreadsheetId: String,
        tabs: List<ManagedSheetTab>,
        sheetIdsByTitle: Map<String, Int>,
    ) {
        val requests =
            buildJsonArray {
                tabs.forEach { tab ->
                    val sheetId = sheetIdsByTitle[tab.title] ?: return@forEach
                    val colCount = tab.rows.firstOrNull()?.size ?: 1
                    val rowCount = tab.rows.size.coerceAtLeast(1)

                    add(freezeHeaderRequest(sheetId))
                    add(headerStyleRequest(sheetId, colCount))
                    tab.currencyColumnIndices.forEach { col ->
                        add(numberFormatRequest(sheetId, col, rowCount, "CURRENCY", "R$ #,##0.00"))
                    }
                    tab.percentColumnIndices.forEach { col ->
                        add(numberFormatRequest(sheetId, col, rowCount, "PERCENT", "0.0%"))
                    }
                    add(autoResizeColumnsRequest(sheetId, colCount))
                }
            }
        if (requests.isEmpty()) return
        val payload = buildJsonObject { put("requests", requests) }
        val response =
            httpClient.post("$SHEETS_BASE_URL/$spreadsheetId:batchUpdate") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        if (!response.status.isSuccess()) {
            // Formatting is non-critical; data is already written cleanly.
            return
        }
    }

    private fun freezeHeaderRequest(sheetId: Int): JsonElement =
        buildJsonObject {
            putJsonObject("updateSheetProperties") {
                putJsonObject("properties") {
                    put("sheetId", sheetId)
                    putJsonObject("gridProperties") { put("frozenRowCount", 1) }
                }
                put("fields", "gridProperties.frozenRowCount")
            }
        }

    private fun headerStyleRequest(
        sheetId: Int,
        columnCount: Int,
    ): JsonElement =
        buildJsonObject {
            putJsonObject("repeatCell") {
                putJsonObject("range") {
                    put("sheetId", sheetId)
                    put("startRowIndex", 0)
                    put("endRowIndex", 1)
                    put("startColumnIndex", 0)
                    put("endColumnIndex", columnCount)
                }
                putJsonObject("cell") {
                    putJsonObject("userEnteredFormat") {
                        putJsonObject("backgroundColor") {
                            put("red", 0.11)
                            put("green", 0.11)
                            put("blue", 0.13)
                        }
                        putJsonObject("textFormat") {
                            put("bold", true)
                            putJsonObject("foregroundColor") {
                                put("red", 0.96)
                                put("green", 0.96)
                                put("blue", 0.97)
                            }
                        }
                    }
                }
                put("fields", "userEnteredFormat(backgroundColor,textFormat)")
            }
        }

    private fun numberFormatRequest(
        sheetId: Int,
        columnIndex: Int,
        rowCount: Int,
        type: String,
        pattern: String,
    ): JsonElement =
        buildJsonObject {
            putJsonObject("repeatCell") {
                putJsonObject("range") {
                    put("sheetId", sheetId)
                    put("startRowIndex", 1)
                    put("endRowIndex", rowCount.coerceAtLeast(2))
                    put("startColumnIndex", columnIndex)
                    put("endColumnIndex", columnIndex + 1)
                }
                putJsonObject("cell") {
                    putJsonObject("userEnteredFormat") {
                        putJsonObject("numberFormat") {
                            put("type", type)
                            put("pattern", pattern)
                        }
                    }
                }
                put("fields", "userEnteredFormat.numberFormat")
            }
        }

    private fun autoResizeColumnsRequest(
        sheetId: Int,
        columnCount: Int,
    ): JsonElement =
        buildJsonObject {
            putJsonObject("autoResizeDimensions") {
                putJsonObject("dimensions") {
                    put("sheetId", sheetId)
                    put("dimension", "COLUMNS")
                    put("startIndex", 0)
                    put("endIndex", columnCount)
                }
            }
        }

    @OptIn(ExperimentalSerializationApi::class)
    private fun SheetCell.toJsonElement(): JsonElement =
        when (this) {
            is SheetCell.Text -> JsonPrimitive(value)
            is SheetCell.Formula -> JsonPrimitive(expression)
            is SheetCell.CurrencyCents -> JsonUnquotedLiteral(centsToExactDecimalLiteral(cents))
        }

    private fun escapeSheetTitle(title: String): String = title.replace("'", "''")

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
        return GoogleSheetsApiException(code, "Google Sheets API error (${status.value})")
    }

    private companion object {
        const val SHEETS_BASE_URL = "https://sheets.googleapis.com/v4/spreadsheets"
    }
}

@Serializable
private data class SpreadsheetResponse(
    val spreadsheetId: String,
    val spreadsheetUrl: String? = null,
    val sheets: List<SheetEntry> = emptyList(),
)

@Serializable
private data class SheetEntry(
    val properties: SheetPropertiesResponse,
)

@Serializable
private data class SheetPropertiesResponse(
    val sheetId: Int,
    val title: String,
)

@Serializable
private data class BatchUpdateResponse(
    val replies: List<BatchUpdateReply> = emptyList(),
)

@Serializable
private data class BatchUpdateReply(
    val addSheet: SheetEntry? = null,
)
