package com.samluiz.gyst.data.sync

import com.samluiz.gyst.domain.export.ManagedSheetTab
import com.samluiz.gyst.domain.export.SheetCell
import com.samluiz.gyst.domain.export.SheetRgbColor
import com.samluiz.gyst.domain.export.SheetTabRole
import com.samluiz.gyst.domain.export.centsToExactDecimalLiteral
import com.samluiz.gyst.domain.export.localDateToSheetsSerial
import kotlinx.datetime.LocalDate
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal object GoogleSheetsFormatting {
    private val COLOR_CHARCOAL = SheetRgbColor(0.094, 0.094, 0.106)
    private val COLOR_SUBHEADER = SheetRgbColor(0.153, 0.153, 0.165)
    private val COLOR_WHITE = SheetRgbColor(1.0, 1.0, 1.0)
    private val COLOR_ZEBRA = SheetRgbColor(0.980, 0.980, 0.984)
    private val COLOR_SURFACE = SheetRgbColor(0.957, 0.957, 0.965)
    private val COLOR_BORDER = SheetRgbColor(0.894, 0.894, 0.906)
    private val COLOR_MUTED_TEXT = SheetRgbColor(0.322, 0.322, 0.357)
    private val COLOR_SUBTITLE_TEXT = SheetRgbColor(0.831, 0.831, 0.847)
    private val COLOR_TEXT_DARK = SheetRgbColor(0.094, 0.094, 0.106)
    private val COLOR_POSITIVE_TEXT = SheetRgbColor(0.082, 0.502, 0.239)
    private val COLOR_POSITIVE_BG = SheetRgbColor(0.941, 0.992, 0.957)
    private val COLOR_NEGATIVE_TEXT = SheetRgbColor(0.725, 0.110, 0.110)
    private val COLOR_NEGATIVE_BG = SheetRgbColor(0.996, 0.949, 0.949)
    private val COLOR_INFO_TEXT = SheetRgbColor(0.027, 0.349, 0.522)
    private val COLOR_INFO_BG = SheetRgbColor(0.878, 0.949, 0.996)
    private val COLOR_BADGE_GREEN_BG = SheetRgbColor(0.863, 0.988, 0.906)
    private val COLOR_BADGE_GREEN_TEXT = SheetRgbColor(0.086, 0.396, 0.204)
    private val COLOR_BADGE_GRAY_BG = SheetRgbColor(0.957, 0.957, 0.961)
    private val COLOR_BADGE_GRAY_TEXT = SheetRgbColor(0.443, 0.443, 0.478)
    private val COLOR_CHART_EMERALD = SheetRgbColor(0.063, 0.725, 0.506)
    private val COLOR_CHART_SLATE = SheetRgbColor(0.200, 0.255, 0.333)
    private val COLOR_CHART_AMBER = SheetRgbColor(0.961, 0.620, 0.043)
    private val COLOR_CHART_INDIGO = SheetRgbColor(0.310, 0.275, 0.898)

    fun appendTabCleanupRequests(
        requests: JsonArrayBuilder,
        sheetId: Int,
        existingChartIds: List<Int>,
        existingConditionalFormatCount: Int,
        hasBasicFilter: Boolean,
        minRowCount: Int,
        minColCount: Int,
        managedColCount: Int,
    ) {
        existingChartIds.forEach { chartId ->
            requests.add(buildJsonObject { putJsonObject("deleteEmbeddedObject") { put("objectId", chartId) } })
        }
        for (idx in (existingConditionalFormatCount - 1) downTo 0) {
            requests.add(
                buildJsonObject {
                    putJsonObject("deleteConditionalFormatRule") {
                        put("sheetId", sheetId)
                        put("index", idx)
                    }
                },
            )
        }
        if (hasBasicFilter) {
            requests.add(buildJsonObject { putJsonObject("clearBasicFilter") { put("sheetId", sheetId) } })
        }
        requests.add(
            buildJsonObject {
                putJsonObject("updateSheetProperties") {
                    putJsonObject("properties") {
                        put("sheetId", sheetId)
                        putJsonObject("gridProperties") {
                            put("rowCount", minRowCount.coerceAtLeast(100))
                            put("columnCount", minColCount.coerceAtLeast(16))
                        }
                    }
                    put("fields", "gridProperties(rowCount,columnCount)")
                }
            },
        )
        requests.add(
            buildJsonObject {
                putJsonObject("unmergeCells") {
                    put("range", gridRange(sheetId, 0, 20, 0, managedColCount.coerceAtLeast(7)))
                }
            },
        )
        requests.add(
            buildJsonObject {
                putJsonObject("updateCells") {
                    put("range", gridRange(sheetId, 0, minRowCount.coerceAtLeast(100), 0, managedColCount))
                    put("fields", "userEnteredValue,userEnteredFormat")
                }
            },
        )
    }

    private val SEMICOLON_LOCALE_LANGUAGES =
        setOf(
            "pt",
            "fr",
            "de",
            "it",
            "nl",
            "pl",
            "ru",
            "tr",
            "cs",
            "da",
            "fi",
            "hu",
            "nb",
            "nn",
            "no",
            "ro",
            "sk",
            "sv",
            "uk",
            "vi",
            "id",
            "el",
            "bg",
            "hr",
            "sl",
            "sr",
            "et",
            "lv",
            "lt",
            "ca",
            "eu",
            "gl",
            "is",
            "af",
        )
    private val COMMA_SPANISH_REGIONS =
        setOf("mx", "us", "gt", "hn", "ni", "pa", "pe", "pr", "do", "sv", "cr", "419")

    fun formulaArgumentSeparatorForLocale(
        spreadsheetLocale: String?,
        fallbackLanguageCode: String,
    ): String {
        val effective =
            spreadsheetLocale?.takeIf(String::isNotBlank)
                ?: if (fallbackLanguageCode.lowercase().startsWith("pt")) "pt_BR" else "en_US"
        val normalized = effective.lowercase().replace('-', '_')
        val parts = normalized.split('_')
        val lang = parts.firstOrNull().orEmpty()
        val region = parts.getOrNull(1).orEmpty()
        return when {
            lang == "es" -> if (region in COMMA_SPANISH_REGIONS) "," else ";"
            lang in SEMICOLON_LOCALE_LANGUAGES -> ";"
            else -> ","
        }
    }

    fun appendTabDataAndStyleRequests(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
        formulaArgSeparator: String = ",",
    ) {
        val colCount = tab.rows.firstOrNull()?.size ?: 1
        val rowCount = tab.rows.size.coerceAtLeast(1)

        requests.add(sheetPropertiesRequest(sheetId, tab))
        requests.add(updateCellsRequest(sheetId, tab, formulaArgSeparator))

        if (tab.role == SheetTabRole.SUMMARY) {
            appendSummaryChromeRequests(requests, sheetId, colCount)
        }

        appendDimensionHeights(requests, sheetId, tab, rowCount)
        appendBordersRequests(requests, sheetId, tab, rowCount, colCount)

        if (tab.enableBasicFilter && rowCount > tab.headerRowIndex + 1) {
            requests.add(
                buildJsonObject {
                    putJsonObject("setBasicFilter") {
                        putJsonObject("filter") {
                            put("range", gridRange(sheetId, tab.headerRowIndex, rowCount, 0, colCount))
                        }
                    }
                },
            )
        }

        appendColumnWidths(requests, sheetId, tab)
    }

    fun appendTabEnhancementRequests(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
        pt: Boolean,
    ) {
        val rowCount = tab.rows.size.coerceAtLeast(1)
        appendConditionalFormatRequests(requests, sheetId, tab, rowCount, pt)
        appendChartIfApplicable(requests, sheetId, tab, pt)
    }

    private fun sheetPropertiesRequest(
        sheetId: Int,
        tab: ManagedSheetTab,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("updateSheetProperties") {
                putJsonObject("properties") {
                    put("sheetId", sheetId)
                    putJsonObject("tabColorStyle") { putRgbColor("rgbColor", tab.tabColor) }
                    putJsonObject("gridProperties") {
                        put("frozenRowCount", tab.headerRowIndex + 1)
                        put("hideGridlines", true)
                    }
                }
                put("fields", "tabColorStyle,gridProperties(frozenRowCount,hideGridlines)")
            }
        }

    @OptIn(ExperimentalSerializationApi::class)
    private fun updateCellsRequest(
        sheetId: Int,
        tab: ManagedSheetTab,
        formulaArgSeparator: String,
    ): JsonObject {
        val dataStart = tab.headerRowIndex + 1
        return buildJsonObject {
            putJsonObject("updateCells") {
                putJsonObject("start") {
                    put("sheetId", sheetId)
                    put("rowIndex", 0)
                    put("columnIndex", 0)
                }
                put("fields", "userEnteredValue,userEnteredFormat")
                putJsonArray("rows") {
                    tab.rows.forEachIndexed { rowIdx, cells ->
                        add(
                            buildJsonObject {
                                putJsonArray("values") {
                                    cells.forEachIndexed { colIdx, cell ->
                                        add(cellDataJson(tab, rowIdx, colIdx, dataStart, cell, formulaArgSeparator))
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun cellDataJson(
        tab: ManagedSheetTab,
        rowIdx: Int,
        colIdx: Int,
        dataStart: Int,
        cell: SheetCell,
        formulaArgSeparator: String,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("userEnteredValue") {
                when (cell) {
                    is SheetCell.Text -> put("stringValue", cell.value)
                    is SheetCell.Integer -> put("numberValue", cell.value)
                    is SheetCell.CurrencyCents ->
                        put("numberValue", JsonUnquotedLiteral(centsToExactDecimalLiteral(cell.cents)))
                    is SheetCell.FullDate -> put("numberValue", localDateToSheetsSerial(cell.date))
                    is SheetCell.MonthDate ->
                        put(
                            "numberValue",
                            localDateToSheetsSerial(LocalDate(cell.yearMonth.year, cell.yearMonth.month, 1)),
                        )
                    is SheetCell.Formula -> put("formulaValue", cell.render(formulaArgSeparator))
                }
            }
            put("userEnteredFormat", cellFormatJson(tab, rowIdx, colIdx, dataStart))
        }

    private fun cellFormatJson(
        tab: ManagedSheetTab,
        rowIdx: Int,
        colIdx: Int,
        dataStart: Int,
    ): JsonObject {
        val isSummaryBannerTitle = tab.role == SheetTabRole.SUMMARY && rowIdx == 0
        val isSummaryBannerSubtitle = tab.role == SheetTabRole.SUMMARY && rowIdx == 1
        val isSummaryKpiLabel = tab.role == SheetTabRole.SUMMARY && rowIdx == 3
        val isSummaryKpiValue = tab.role == SheetTabRole.SUMMARY && rowIdx == 4
        val isHeader = rowIdx == tab.headerRowIndex
        val isTotal = tab.totalRowIndex == rowIdx
        val secondaryHeader = tab.secondaryHeaderRowIndex
        val isSecondaryHeader = secondaryHeader != null && rowIdx == secondaryHeader
        val isSecondaryDataRow = secondaryHeader != null && rowIdx > secondaryHeader
        val isDataRow = rowIdx >= dataStart && !isTotal && (secondaryHeader == null || rowIdx < secondaryHeader - 1)

        return buildJsonObject {
            put("verticalAlignment", "MIDDLE")
            when {
                isSummaryBannerTitle -> {
                    putRgbColor("backgroundColor", COLOR_CHARCOAL)
                    put("horizontalAlignment", "LEFT")
                    putTextFormat(fontSize = 13, bold = true, color = COLOR_WHITE)
                }
                isSummaryBannerSubtitle -> {
                    putRgbColor("backgroundColor", COLOR_SUBHEADER)
                    put("horizontalAlignment", "LEFT")
                    putTextFormat(fontSize = 9, bold = false, color = COLOR_SUBTITLE_TEXT)
                }
                isSummaryKpiLabel -> {
                    putRgbColor("backgroundColor", COLOR_SURFACE)
                    put("horizontalAlignment", "LEFT")
                    putTextFormat(fontSize = 8, bold = true, color = COLOR_MUTED_TEXT)
                }
                isSummaryKpiValue -> {
                    putRgbColor("backgroundColor", COLOR_SURFACE)
                    put("horizontalAlignment", "LEFT")
                    putTextFormat(fontSize = 14, bold = true, color = COLOR_TEXT_DARK)
                    putNumberFormat("CURRENCY", "R$ #,##0.00")
                }
                isHeader -> {
                    putRgbColor("backgroundColor", COLOR_CHARCOAL)
                    put("horizontalAlignment", columnAlignment(tab, colIdx))
                    putTextFormat(fontSize = 10, bold = true, color = COLOR_WHITE)
                }
                isSecondaryHeader -> {
                    putRgbColor("backgroundColor", COLOR_SUBHEADER)
                    put("horizontalAlignment", if (colIdx in tab.secondaryCurrencyColumnIndices) "RIGHT" else "LEFT")
                    putTextFormat(fontSize = 10, bold = true, color = COLOR_WHITE)
                }
                isTotal -> {
                    putRgbColor("backgroundColor", COLOR_SURFACE)
                    put("horizontalAlignment", columnAlignment(tab, colIdx))
                    putTextFormat(fontSize = 10, bold = true, color = COLOR_TEXT_DARK)
                    putColumnNumberFormat(tab, colIdx)
                }
                isSecondaryDataRow -> {
                    val bg = if ((rowIdx - (secondaryHeader + 1)) % 2 == 1) COLOR_ZEBRA else COLOR_WHITE
                    putRgbColor("backgroundColor", bg)
                    put("horizontalAlignment", if (colIdx in tab.secondaryCurrencyColumnIndices) "RIGHT" else "LEFT")
                    putTextFormat(fontSize = 10, bold = false, color = COLOR_TEXT_DARK)
                    if (colIdx in tab.secondaryCurrencyColumnIndices) {
                        putNumberFormat("CURRENCY", "R$ #,##0.00")
                    }
                }
                isDataRow -> {
                    val bg = if ((rowIdx - dataStart) % 2 == 1) COLOR_ZEBRA else COLOR_WHITE
                    putRgbColor("backgroundColor", bg)
                    put("horizontalAlignment", columnAlignment(tab, colIdx))
                    putTextFormat(fontSize = 10, bold = false, color = COLOR_TEXT_DARK)
                    putColumnNumberFormat(tab, colIdx)
                }
                else -> {
                    putRgbColor("backgroundColor", COLOR_WHITE)
                }
            }
        }
    }

    private fun columnAlignment(
        tab: ManagedSheetTab,
        colIdx: Int,
    ): String =
        when {
            colIdx in tab.currencyColumnIndices || colIdx in tab.integerColumnIndices -> "RIGHT"
            colIdx in tab.percentColumnIndices ||
                colIdx in tab.fullDateColumnIndices ||
                colIdx in tab.monthDateColumnIndices ||
                colIdx == tab.statusColumnIndex -> "CENTER"
            else -> "LEFT"
        }

    private fun JsonObjectBuilder.putColumnNumberFormat(
        tab: ManagedSheetTab,
        colIdx: Int,
    ) {
        when {
            colIdx in tab.currencyColumnIndices -> putNumberFormat("CURRENCY", "R$ #,##0.00")
            colIdx in tab.percentColumnIndices -> putNumberFormat("PERCENT", "0.0%")
            colIdx in tab.fullDateColumnIndices -> putNumberFormat("DATE", "dd/mm/yyyy")
            colIdx in tab.monthDateColumnIndices -> putNumberFormat("DATE", "mmm/yyyy")
            colIdx in tab.integerColumnIndices -> putNumberFormat("NUMBER", "#,##0")
        }
    }

    private fun appendSummaryChromeRequests(
        requests: JsonArrayBuilder,
        sheetId: Int,
        colCount: Int = 7,
    ) {
        val safeCols = colCount.coerceAtLeast(6)
        // Merge banner title & subtitle across A:G
        requests.add(mergeCellsRequest(sheetId, 0, 1, 0, safeCols))
        requests.add(mergeCellsRequest(sheetId, 1, 2, 0, safeCols))
        // Merge 3 KPI cards across A:B, C:D, E:G for label row (3) and value row (4)
        listOf(0 to 2, 2 to 4, 4 to safeCols).forEach { (startCol, endCol) ->
            requests.add(mergeCellsRequest(sheetId, 3, 4, startCol, endCol))
            requests.add(mergeCellsRequest(sheetId, 4, 5, startCol, endCol))
            requests.add(
                buildJsonObject {
                    putJsonObject("updateBorders") {
                        put("range", gridRange(sheetId, 3, 5, startCol, endCol))
                        putBorder("top", COLOR_BORDER)
                        putBorder("bottom", COLOR_BORDER)
                        putBorder("left", COLOR_BORDER)
                        putBorder("right", COLOR_BORDER)
                    }
                },
            )
        }
    }

    private fun appendDimensionHeights(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
        rowCount: Int,
    ) {
        if (tab.role == SheetTabRole.SUMMARY) {
            requests.add(rowHeightRequest(sheetId, 0, 1, 40))
            requests.add(rowHeightRequest(sheetId, 1, 2, 22))
            requests.add(rowHeightRequest(sheetId, 2, 3, 10))
            requests.add(rowHeightRequest(sheetId, 3, 4, 22))
            requests.add(rowHeightRequest(sheetId, 4, 5, 34))
            requests.add(rowHeightRequest(sheetId, 5, 6, 12))
        }
        requests.add(rowHeightRequest(sheetId, tab.headerRowIndex, tab.headerRowIndex + 1, 34))
        val dataStart = tab.headerRowIndex + 1
        val dataEnd = tab.totalRowIndex ?: rowCount
        if (dataEnd > dataStart) {
            requests.add(rowHeightRequest(sheetId, dataStart, dataEnd, 26))
        }
        tab.totalRowIndex?.let { totalIdx ->
            requests.add(rowHeightRequest(sheetId, totalIdx, totalIdx + 1, 30))
        }
        tab.secondaryHeaderRowIndex?.let { secHeaderIdx ->
            requests.add(rowHeightRequest(sheetId, secHeaderIdx, secHeaderIdx + 1, 30))
            if (rowCount > secHeaderIdx + 1) {
                requests.add(rowHeightRequest(sheetId, secHeaderIdx + 1, rowCount, 26))
            }
        }
    }

    private fun appendBordersRequests(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
        rowCount: Int,
        colCount: Int,
    ) {
        val dataStart = tab.headerRowIndex + 1
        val dataEnd = tab.totalRowIndex ?: rowCount
        if (dataEnd > dataStart) {
            requests.add(
                buildJsonObject {
                    putJsonObject("updateBorders") {
                        put("range", gridRange(sheetId, dataStart, dataEnd, 0, colCount))
                        putBorder("innerHorizontal", COLOR_BORDER)
                        putBorder("bottom", COLOR_BORDER)
                    }
                },
            )
        }
        tab.totalRowIndex?.let { totalIdx ->
            requests.add(
                buildJsonObject {
                    putJsonObject("updateBorders") {
                        put("range", gridRange(sheetId, totalIdx, totalIdx + 1, 0, colCount))
                        putBorder("top", COLOR_CHARCOAL, style = "SOLID_MEDIUM")
                        putBorder("bottom", COLOR_BORDER)
                    }
                },
            )
        }
        tab.secondaryHeaderRowIndex?.let { secHeaderIdx ->
            if (rowCount > secHeaderIdx + 1) {
                requests.add(
                    buildJsonObject {
                        putJsonObject("updateBorders") {
                            put("range", gridRange(sheetId, secHeaderIdx + 1, rowCount, 0, colCount))
                            putBorder("innerHorizontal", COLOR_BORDER)
                            putBorder("bottom", COLOR_BORDER)
                        }
                    },
                )
            }
        }
    }

    private fun appendConditionalFormatRequests(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
        rowCount: Int,
        pt: Boolean,
    ) {
        val dataStart = tab.headerRowIndex + 1
        val dataEnd = tab.totalRowIndex ?: rowCount
        if (dataEnd <= dataStart) return

        tab.signedBalanceColumnIndex?.let { col ->
            val range = gridRange(sheetId, dataStart, dataEnd, col, col + 1)
            requests.add(
                conditionalRuleRequest(
                    range = range,
                    conditionType = "NUMBER_GREATER",
                    value = "0",
                    textColor = COLOR_POSITIVE_TEXT,
                    bgColor = COLOR_POSITIVE_BG,
                    bold = tab.role != SheetTabRole.TRANSACTIONS,
                ),
            )
            requests.add(
                conditionalRuleRequest(
                    range = range,
                    conditionType = "NUMBER_LESS",
                    value = "0",
                    textColor = COLOR_NEGATIVE_TEXT,
                    bgColor = COLOR_NEGATIVE_BG,
                    bold = tab.role != SheetTabRole.TRANSACTIONS,
                ),
            )
        }

        if (tab.role == SheetTabRole.SUMMARY) {
            val pctCol = tab.percentColumnIndices.firstOrNull() ?: 6
            val pctRange = gridRange(sheetId, dataStart, dataEnd, pctCol, pctCol + 1)
            requests.add(
                conditionalRuleRequest(
                    range = pctRange,
                    conditionType = "NUMBER_GREATER_THAN_EQ",
                    value = "20%",
                    textColor = COLOR_POSITIVE_TEXT,
                    bgColor = null,
                    bold = true,
                ),
            )
            requests.add(
                conditionalRuleRequest(
                    range = pctRange,
                    conditionType = "NUMBER_LESS",
                    value = "0",
                    textColor = COLOR_NEGATIVE_TEXT,
                    bgColor = null,
                    bold = true,
                ),
            )
        }

        tab.statusColumnIndex?.let { col ->
            val statusRange = gridRange(sheetId, dataStart, dataEnd, col, col + 1)
            requests.add(
                conditionalRuleRequest(
                    range = statusRange,
                    conditionType = "TEXT_EQ",
                    value = if (pt) "Ativo" else "Active",
                    textColor = COLOR_BADGE_GREEN_TEXT,
                    bgColor = COLOR_BADGE_GREEN_BG,
                    bold = true,
                ),
            )
            requests.add(
                conditionalRuleRequest(
                    range = statusRange,
                    conditionType = "TEXT_EQ",
                    value = if (pt) "Concluído" else "Completed",
                    textColor = COLOR_INFO_TEXT,
                    bgColor = COLOR_INFO_BG,
                    bold = false,
                ),
            )
            requests.add(
                conditionalRuleRequest(
                    range = statusRange,
                    conditionType = "TEXT_EQ",
                    value = if (pt) "Cancelado" else "Cancelled",
                    textColor = COLOR_BADGE_GRAY_TEXT,
                    bgColor = COLOR_BADGE_GRAY_BG,
                    bold = false,
                ),
            )
        }
    }

    private fun appendChartIfApplicable(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
        pt: Boolean,
    ) {
        val dataStart = tab.headerRowIndex + 1
        val dataEnd = tab.totalRowIndex ?: tab.rows.size
        if (dataEnd - dataStart < 2) return

        when (tab.role) {
            SheetTabRole.SUMMARY -> {
                val chartEnd = minOf(dataEnd, dataStart + 12)
                requests.add(
                    basicChartRequest(
                        sheetId = sheetId,
                        title = if (pt) "Receitas × Despesas × Compromissos" else "Income × Expenses × Commitments",
                        chartType = "COLUMN",
                        anchorRow = 7,
                        anchorCol = 8,
                        widthPx = 620,
                        heightPx = 360,
                        domainRange = gridRange(sheetId, tab.headerRowIndex, chartEnd, 0, 1),
                        series =
                            listOf(
                                ChartSeriesSpec(gridRange(sheetId, tab.headerRowIndex, chartEnd, 1, 2), COLOR_CHART_EMERALD),
                                ChartSeriesSpec(gridRange(sheetId, tab.headerRowIndex, chartEnd, 2, 3), COLOR_CHART_SLATE),
                                ChartSeriesSpec(gridRange(sheetId, tab.headerRowIndex, chartEnd, 3, 4), COLOR_CHART_AMBER),
                            ),
                    ),
                )
            }
            SheetTabRole.CATEGORIES -> {
                val chartEnd = minOf(dataEnd, dataStart + 10)
                requests.add(
                    basicChartRequest(
                        sheetId = sheetId,
                        title = if (pt) "Top Categorias (Histórico)" else "Top Categories (All-Time)",
                        chartType = "BAR",
                        anchorRow = 1,
                        anchorCol = 6,
                        widthPx = 560,
                        heightPx = 340,
                        domainRange = gridRange(sheetId, tab.headerRowIndex, chartEnd, 0, 1),
                        series =
                            listOf(
                                ChartSeriesSpec(gridRange(sheetId, tab.headerRowIndex, chartEnd, 2, 3), COLOR_CHART_INDIGO),
                            ),
                    ),
                )
            }
            SheetTabRole.FORECAST -> {
                val freeCol = tab.signedBalanceColumnIndex ?: 6
                requests.add(
                    basicChartRequest(
                        sheetId = sheetId,
                        title = if (pt) "Evolução do Saldo Livre (12 Meses)" else "Projected Free Balance (12M)",
                        chartType = "AREA",
                        anchorRow = 1,
                        anchorCol = 8,
                        widthPx = 580,
                        heightPx = 340,
                        domainRange = gridRange(sheetId, tab.headerRowIndex, dataEnd, 0, 1),
                        series =
                            listOf(
                                ChartSeriesSpec(gridRange(sheetId, tab.headerRowIndex, dataEnd, freeCol, freeCol + 1), COLOR_CHART_EMERALD),
                            ),
                    ),
                )
            }
            else -> Unit
        }
    }

    private fun appendColumnWidths(
        requests: JsonArrayBuilder,
        sheetId: Int,
        tab: ManagedSheetTab,
    ) {
        val widths =
            when (tab.role) {
                SheetTabRole.SUMMARY ->
                    mapOf(0 to 115, 1 to 135, 2 to 135, 3 to 135, 4 to 130, 5 to 140, 6 to 115, 7 to 140, 8 to 140, 9 to 120)
                SheetTabRole.TRANSACTIONS -> mapOf(0 to 110, 1 to 100, 2 to 105, 3 to 290, 4 to 150, 5 to 115, 6 to 125, 7 to 135)
                SheetTabRole.CATEGORIES -> mapOf(0 to 190, 1 to 135, 2 to 145, 3 to 115, 4 to 110)
                SheetTabRole.COMMITMENTS -> mapOf(0 to 125, 1 to 230, 2 to 145, 3 to 135, 4 to 95, 5 to 105, 6 to 105, 7 to 115)
                SheetTabRole.FORECAST -> mapOf(0 to 115, 1 to 135, 2 to 135, 3 to 125, 4 to 130, 5 to 135, 6 to 140)
            }
        widths.forEach { (col, px) ->
            requests.add(
                buildJsonObject {
                    putJsonObject("updateDimensionProperties") {
                        putJsonObject("range") {
                            put("sheetId", sheetId)
                            put("dimension", "COLUMNS")
                            put("startIndex", col)
                            put("endIndex", col + 1)
                        }
                        putJsonObject("properties") { put("pixelSize", px) }
                        put("fields", "pixelSize")
                    }
                },
            )
        }
    }

    private fun basicChartRequest(
        sheetId: Int,
        title: String,
        chartType: String,
        anchorRow: Int,
        anchorCol: Int,
        widthPx: Int,
        heightPx: Int,
        domainRange: JsonObject,
        series: List<ChartSeriesSpec>,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("addChart") {
                putJsonObject("chart") {
                    putJsonObject("spec") {
                        put("title", title)
                        putJsonObject("basicChart") {
                            put("chartType", chartType)
                            put("legendPosition", if (series.size > 1) "BOTTOM_LEGEND" else "NO_LEGEND")
                            put("headerCount", 1)
                            putJsonArray("domains") {
                                add(
                                    buildJsonObject {
                                        putJsonObject("domain") {
                                            putJsonObject("sourceRange") {
                                                putJsonArray("sources") { add(domainRange) }
                                            }
                                        }
                                    },
                                )
                            }
                            putJsonArray("series") {
                                series.forEach { spec ->
                                    add(
                                        buildJsonObject {
                                            putJsonObject("series") {
                                                putJsonObject("sourceRange") {
                                                    putJsonArray("sources") { add(spec.range) }
                                                }
                                            }
                                            put(
                                                "targetAxis",
                                                if (chartType == "BAR") "BOTTOM_AXIS" else "LEFT_AXIS",
                                            )
                                            putJsonObject("colorStyle") { putRgbColor("rgbColor", spec.color) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    putJsonObject("position") {
                        putJsonObject("overlayPosition") {
                            putJsonObject("anchorCell") {
                                put("sheetId", sheetId)
                                put("rowIndex", anchorRow)
                                put("columnIndex", anchorCol)
                            }
                            put("widthPixels", widthPx)
                            put("heightPixels", heightPx)
                        }
                    }
                }
            }
        }

    private fun conditionalRuleRequest(
        range: JsonObject,
        conditionType: String,
        value: String,
        textColor: SheetRgbColor,
        bgColor: SheetRgbColor?,
        bold: Boolean,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("addConditionalFormatRule") {
                putJsonObject("rule") {
                    putJsonArray("ranges") { add(range) }
                    putJsonObject("booleanRule") {
                        putJsonObject("condition") {
                            put("type", conditionType)
                            putJsonArray("values") {
                                add(buildJsonObject { put("userEnteredValue", value) })
                            }
                        }
                        putJsonObject("format") {
                            bgColor?.let { putRgbColor("backgroundColor", it) }
                            putJsonObject("textFormat") {
                                put("bold", bold)
                                putRgbColor("foregroundColor", textColor)
                            }
                        }
                    }
                }
                put("index", 0)
            }
        }

    private fun mergeCellsRequest(
        sheetId: Int,
        startRow: Int,
        endRow: Int,
        startCol: Int,
        endCol: Int,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("mergeCells") {
                put("range", gridRange(sheetId, startRow, endRow, startCol, endCol))
                put("mergeType", "MERGE_ALL")
            }
        }

    private fun rowHeightRequest(
        sheetId: Int,
        startRow: Int,
        endRow: Int,
        pixelSize: Int,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("updateDimensionProperties") {
                putJsonObject("range") {
                    put("sheetId", sheetId)
                    put("dimension", "ROWS")
                    put("startIndex", startRow)
                    put("endIndex", endRow)
                }
                putJsonObject("properties") { put("pixelSize", pixelSize) }
                put("fields", "pixelSize")
            }
        }

    private fun gridRange(
        sheetId: Int,
        startRow: Int,
        endRow: Int,
        startCol: Int,
        endCol: Int,
    ): JsonObject =
        buildJsonObject {
            put("sheetId", sheetId)
            put("startRowIndex", startRow)
            put("endRowIndex", endRow)
            put("startColumnIndex", startCol)
            put("endColumnIndex", endCol)
        }

    private fun JsonObjectBuilder.putTextFormat(
        fontSize: Int,
        bold: Boolean,
        color: SheetRgbColor,
    ) {
        putJsonObject("textFormat") {
            put("fontFamily", "Roboto")
            put("fontSize", fontSize)
            put("bold", bold)
            putRgbColor("foregroundColor", color)
        }
    }

    private fun JsonObjectBuilder.putNumberFormat(
        type: String,
        pattern: String,
    ) {
        putJsonObject("numberFormat") {
            put("type", type)
            put("pattern", pattern)
        }
    }

    private fun JsonObjectBuilder.putBorder(
        side: String,
        color: SheetRgbColor,
        style: String = "SOLID",
    ) {
        putJsonObject(side) {
            put("style", style)
            putRgbColor("color", color)
        }
    }

    private fun JsonObjectBuilder.putRgbColor(
        key: String,
        color: SheetRgbColor,
    ) {
        putJsonObject(key) {
            put("red", color.red)
            put("green", color.green)
            put("blue", color.blue)
        }
    }

    private data class ChartSeriesSpec(
        val range: JsonObject,
        val color: SheetRgbColor,
    )
}
