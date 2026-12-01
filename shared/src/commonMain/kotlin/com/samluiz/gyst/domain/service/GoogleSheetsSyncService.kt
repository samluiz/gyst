package com.samluiz.gyst.domain.service

import kotlinx.coroutines.flow.StateFlow

enum class GoogleSheetsErrorCode {
    NOT_SIGNED_IN,
    SCOPE_REQUIRED,
    SESSION_EXPIRED,
    API_NOT_ENABLED,
    NETWORK,
    API_ERROR,
}

data class GoogleSheetsSyncState(
    val isSyncing: Boolean = false,
    val spreadsheetId: String? = null,
    val spreadsheetUrl: String? = null,
    val lastSyncedAtIso: String? = null,
    val autoSyncEnabled: Boolean = false,
    val lastErrorCode: GoogleSheetsErrorCode? = null,
    val lastError: String? = null,
)

interface GoogleSheetsSyncService {
    val state: StateFlow<GoogleSheetsSyncState>

    suspend fun initialize()

    suspend fun setAutoSyncEnabled(enabled: Boolean)

    suspend fun syncNow(
        languageCode: String,
        interactive: Boolean = true,
    ): Boolean
}
