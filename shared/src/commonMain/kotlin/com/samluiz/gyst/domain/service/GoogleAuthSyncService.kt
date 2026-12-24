package com.samluiz.gyst.domain.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SyncPolicy {
    NEWEST_WINS,
    OVERWRITE_LOCAL,
    THREE_WAY_SAFE,
}

enum class SyncSource {
    LOCAL_TO_CLOUD,
    CLOUD_TO_LOCAL,
}

enum class SyncConflictResolution {
    KEEP_LOCAL,
    USE_CLOUD,
}

enum class SyncOutcome {
    PUSHED,
    PULLED,
    UP_TO_DATE,
    CONFLICT_PENDING,
    SKIPPED,
    FAILED,
}

enum class GoogleSyncErrorCode {
    OAUTH_NOT_CONFIGURED,
    SIGN_IN_UNAVAILABLE,
    SIGN_IN_CONFIG_MISMATCH,
    SIGN_IN_CANCELED,
    SIGN_IN_FAILED,
    SESSION_EXPIRED,
    ACCOUNT_NOT_AUTHENTICATED,
    ACCESS_TOKEN_FAILED,
    BACKUP_NOT_FOUND,
    LOCAL_DATA_MISSING,
    INVALID_BACKUP,
    NETWORK,
    API,
    RESTORE_CANCELED,
    SYNC_FAILED,
    RESTORE_FAILED,
    UNKNOWN,
}

data class GoogleSyncState(
    val isAvailable: Boolean,
    val isSignedIn: Boolean,
    val accountName: String? = null,
    val accountEmail: String? = null,
    val accountPhotoUrl: String? = null,
    val isAuthInProgress: Boolean = false,
    val isSyncing: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val lastSyncAtIso: String? = null,
    val lastCloudBackupAtIso: String? = null,
    val lastSyncSource: SyncSource? = null,
    val lastSyncPolicy: SyncPolicy = SyncPolicy.THREE_WAY_SAFE,
    val hadSyncConflict: Boolean = false,
    val pendingConflict: Boolean = false,
    val pendingConflictRemoteModifiedAtIso: String? = null,
    val statusMessage: String? = null,
    val lastErrorCode: GoogleSyncErrorCode? = null,
    val lastError: String? = null,
)

interface GoogleAuthSyncService {
    val state: StateFlow<GoogleSyncState>

    suspend fun initialize()

    suspend fun signIn()

    suspend fun signOut()

    suspend fun syncNow()

    suspend fun syncIfAutoEnabled(forceCheckRemote: Boolean = false): SyncOutcome = SyncOutcome.SKIPPED

    suspend fun setAutoSyncEnabled(enabled: Boolean) = Unit

    suspend fun resolveSyncConflict(resolution: SyncConflictResolution) = Unit

    suspend fun restoreFromCloud(overwriteLocal: Boolean = true)

    suspend fun getAccessToken(interactive: Boolean = false): String? = null

    suspend fun uploadEncryptedConfig(content: ByteArray): Result<Unit> =
        Result.failure(UnsupportedOperationException("Encrypted config backup is unavailable on this platform."))

    suspend fun downloadEncryptedConfig(): Result<ByteArray?> =
        Result.failure(UnsupportedOperationException("Encrypted config backup is unavailable on this platform."))
}

class NoOpGoogleAuthSyncService : GoogleAuthSyncService {
    private val internal =
        MutableStateFlow(
            GoogleSyncState(
                isAvailable = false,
                isSignedIn = false,
            ),
        )

    override val state: StateFlow<GoogleSyncState> = internal.asStateFlow()

    override suspend fun initialize() = Unit

    override suspend fun signIn() = Unit

    override suspend fun signOut() = Unit

    override suspend fun syncNow() = Unit

    override suspend fun restoreFromCloud(overwriteLocal: Boolean) = Unit
}
