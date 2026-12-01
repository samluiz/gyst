package com.samluiz.gyst.domain.service

sealed interface LedgerExportResult {
    data class Exported(val destination: String) : LedgerExportResult

    data object Cancelled : LedgerExportResult

    data class Failed(val message: String) : LedgerExportResult
}

interface LedgerExportService {
    val isAvailable: Boolean

    suspend fun exportCsv(
        suggestedFileName: String,
        csvContent: String,
    ): LedgerExportResult
}

class UnsupportedLedgerExportService : LedgerExportService {
    override val isAvailable: Boolean = false

    override suspend fun exportCsv(
        suggestedFileName: String,
        csvContent: String,
    ): LedgerExportResult = LedgerExportResult.Failed("Export is not available on this platform.")
}
