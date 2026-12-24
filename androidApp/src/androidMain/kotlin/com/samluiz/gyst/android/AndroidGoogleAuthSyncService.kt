package com.samluiz.gyst.android

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.samluiz.gyst.data.repository.DatabaseRuntimeController
import com.samluiz.gyst.data.sync.DefaultDriveBackupTransport
import com.samluiz.gyst.data.sync.DriveSyncMetadata
import com.samluiz.gyst.data.sync.DriveSyncMetadataStore
import com.samluiz.gyst.data.sync.DriveSyncResult
import com.samluiz.gyst.data.sync.GoogleDriveBackupClient
import com.samluiz.gyst.data.sync.GoogleDriveSyncCoordinator
import com.samluiz.gyst.data.sync.LocalDatabaseAccess
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSyncErrorCode
import com.samluiz.gyst.domain.service.GoogleSyncState
import com.samluiz.gyst.domain.service.SyncConflictResolution
import com.samluiz.gyst.domain.service.SyncOutcome
import com.samluiz.gyst.domain.service.SyncPolicy
import com.samluiz.gyst.domain.service.SyncSource
import com.samluiz.gyst.logging.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Clock
import kotlin.time.Instant

private const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
private const val OPENID_SCOPE = "openid"
private const val USERINFO_EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
private const val USERINFO_PROFILE_SCOPE = "https://www.googleapis.com/auth/userinfo.profile"
private const val GOOGLE_ACCOUNT_TYPE = "com.google"

class AndroidGoogleAuthSyncService(
    private val appContext: Context,
    private val databaseRuntimeController: DatabaseRuntimeController,
    private val driveClient: GoogleDriveBackupClient = GoogleDriveBackupClient(),
) : GoogleAuthSyncService {
    private companion object {
        const val TAG = "AndroidGoogleSync"
        const val PREFS_NAME = "gyst_drive_sync_meta"
    }

    private val syncMutex = Mutex()
    private val metadataStore: DriveSyncMetadataStore = AndroidDriveSyncMetadataStore(appContext)
    private val syncCoordinator: GoogleDriveSyncCoordinator =
        GoogleDriveSyncCoordinator(
            transport = DefaultDriveBackupTransport(driveClient),
            metadataStore = metadataStore,
            localDb =
                object : LocalDatabaseAccess {
                    override suspend fun readDatabaseBytesOrNull(): ByteArray? {
                        val dbFile = localDbFile()
                        if (!dbFile.exists()) return null
                        return readDatabaseBytes(dbFile)
                    }

                    override suspend fun writeDatabaseBytes(rawSqliteBytes: ByteArray) {
                        this@AndroidGoogleAuthSyncService.writeDatabaseBytes(rawSqliteBytes, localDbFile())
                    }
                },
        )

    private val internal =
        MutableStateFlow(
            run {
                val meta = metadataStore.load()
                GoogleSyncState(
                    isAvailable = true,
                    isSignedIn = false,
                    autoSyncEnabled = meta.autoSyncEnabled,
                    lastSyncAtIso = meta.lastSyncAtIso,
                    lastCloudBackupAtIso = meta.lastCloudBackupAtIso,
                    pendingConflict = meta.pendingConflict,
                    pendingConflictRemoteModifiedAtIso = meta.pendingConflictRemoteModifiedAtIso,
                )
            },
        )
    override val state: StateFlow<GoogleSyncState> = internal.asStateFlow()

    private val requestedScopes =
        listOf(
            Scope(DRIVE_APPDATA_SCOPE),
            Scope(DRIVE_FILE_SCOPE),
            Scope(OPENID_SCOPE),
            Scope(USERINFO_EMAIL_SCOPE),
            Scope(USERINFO_PROFILE_SCOPE),
        )
    private val authorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(requestedScopes)
            .build()

    private val authorizationClient = runCatching { Identity.getAuthorizationClient(appContext) }.getOrNull()

    private var boundActivityHash: Int? = null
    private var authorizationLauncher: ActivityResultLauncher<IntentSenderRequest>? = null
    private var pendingAuthorization: ((Result<AuthorizationResult>) -> Unit)? = null

    fun bind(activity: ComponentActivity) {
        val activityHash = System.identityHashCode(activity)
        if (boundActivityHash == activityHash && authorizationLauncher != null) return
        val launcher =
            activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                val callback = pendingAuthorization ?: return@registerForActivityResult
                pendingAuthorization = null
                val data = result.data
                if (result.resultCode != Activity.RESULT_OK || data == null) {
                    callback(Result.failure(GoogleAuthorizationCancelledException()))
                    return@registerForActivityResult
                }
                runCatching { requireNotNull(authorizationClient).getAuthorizationResultFromIntent(data) }
                    .onSuccess { callback(Result.success(it)) }
                    .onFailure { callback(Result.failure(it)) }
            }
        boundActivityHash = activityHash
        authorizationLauncher = launcher
        activity.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    if (boundActivityHash == activityHash) {
                        authorizationLauncher = null
                        boundActivityHash = null
                    }
                    owner.lifecycle.removeObserver(this)
                }
            },
        )
    }

    override suspend fun initialize() {
        runCatching {
            val result = requestAuthorization(interactive = false)
            activateAuthorization(result)
        }.onFailure {
            if (it is GoogleAuthorizationRequiredException) {
                updateSignedOutState()
            } else {
                AppLogger.e(TAG, "Initialize failed", it)
                internal.update { state ->
                    state.copy(
                        isAvailable = authorizationClient != null,
                        isSignedIn = false,
                        isAuthInProgress = false,
                        isSyncing = false,
                        lastError = it.message,
                        lastErrorCode = GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED,
                    )
                }
            }
        }
        if (internal.value.isSignedIn) {
            runCatching {
                val token = requireAccessToken()
                driveClient.findBackupFile(token)?.modifiedAt?.toString()
            }.onSuccess { remoteTs ->
                val updated = syncCoordinator.recordRemoteBackupTimestamp(remoteTs)
                applyMetadataToState(updated)
            }
        }
    }

    override suspend fun signIn() {
        AppLogger.i(TAG, "Sign-in requested")
        internal.update { it.copy(lastError = null, lastErrorCode = null, statusMessage = null, isAuthInProgress = true) }
        if (authorizationClient == null) {
            internal.update {
                it.copy(
                    isAvailable = false,
                    isAuthInProgress = false,
                    lastError = "Google Sign-In unavailable on this device/build.",
                    lastErrorCode = GoogleSyncErrorCode.SIGN_IN_UNAVAILABLE,
                )
            }
            return
        }
        try {
            val authorization = requestAuthorization(interactive = true)
            activateAuthorization(authorization)
            runCatching {
                val token = requireAccessToken()
                driveClient.findBackupFile(token)?.modifiedAt?.toString()
            }.onSuccess { remoteTs ->
                val updated = syncCoordinator.recordRemoteBackupTimestamp(remoteTs)
                applyMetadataToState(updated)
            }
        } catch (t: Throwable) {
            AppLogger.e(TAG, "Sign-in failed", t)
            internal.update {
                it.copy(
                    lastError = t.message,
                    lastErrorCode = classifyGoogleError(t),
                    statusMessage = null,
                    isAuthInProgress = false,
                )
            }
        }
    }

    override suspend fun signOut() {
        val client = authorizationClient
        val email = internal.value.accountEmail
        if (client != null && !email.isNullOrBlank()) {
            val request =
                RevokeAccessRequest.builder()
                    .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                    .setScopes(requestedScopes)
                    .build()
            client.revokeAccess(request).awaitResult()
        }
        metadataStore.clearSyncAnchors()
        updateSignedOutState()
    }

    override suspend fun setAutoSyncEnabled(enabled: Boolean) {
        val updated = syncCoordinator.setAutoSyncEnabled(enabled)
        applyMetadataToState(updated)
    }

    override suspend fun syncNow() {
        performSync(silentAuto = false, forceCheckRemote = true)
    }

    override suspend fun syncIfAutoEnabled(forceCheckRemote: Boolean): SyncOutcome {
        val snapshot = internal.value
        if (!snapshot.isSignedIn || !snapshot.autoSyncEnabled) return SyncOutcome.SKIPPED
        return performSync(silentAuto = true, forceCheckRemote = forceCheckRemote)
    }

    private suspend fun performSync(
        silentAuto: Boolean,
        forceCheckRemote: Boolean,
    ): SyncOutcome =
        syncMutex.withLock {
            AppLogger.i(TAG, "Sync requested silentAuto=$silentAuto forceCheckRemote=$forceCheckRemote")
            internal.update { it.copy(isSyncing = true, statusMessage = null, lastError = null, lastErrorCode = null) }
            try {
                val token = requireAccessToken()
                val result =
                    withContext(Dispatchers.IO) {
                        syncCoordinator.sync(
                            accessToken = token,
                            silentAuto = silentAuto,
                            forceCheckRemote = forceCheckRemote,
                        )
                    }
                applySyncResult(result)
                result.outcome
            } catch (t: Throwable) {
                AppLogger.e(TAG, "Sync failed", t)
                internal.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        lastError = if (silentAuto) it.lastError else t.message,
                        lastErrorCode = if (silentAuto) it.lastErrorCode else classifyGoogleError(t, isRestore = false),
                    )
                }
                SyncOutcome.FAILED
            }
        }

    override suspend fun resolveSyncConflict(resolution: SyncConflictResolution) {
        syncMutex.withLock {
            AppLogger.i(TAG, "Conflict resolution requested: $resolution")
            internal.update { it.copy(isSyncing = true, statusMessage = null, lastError = null, lastErrorCode = null) }
            try {
                val token = requireAccessToken()
                val result =
                    withContext(Dispatchers.IO) {
                        syncCoordinator.resolveConflict(token, resolution)
                    }
                applySyncResult(result)
            } catch (t: Throwable) {
                AppLogger.e(TAG, "Conflict resolution failed", t)
                internal.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        lastError = t.message,
                        lastErrorCode = classifyGoogleError(t, isRestore = resolution == SyncConflictResolution.USE_CLOUD),
                    )
                }
            }
        }
    }

    override suspend fun restoreFromCloud(overwriteLocal: Boolean) {
        if (!overwriteLocal) {
            internal.update {
                it.copy(
                    lastError = "Restore canceled",
                    lastErrorCode = GoogleSyncErrorCode.RESTORE_CANCELED,
                )
            }
            return
        }
        syncMutex.withLock {
            AppLogger.i(TAG, "Restore requested overwriteLocal=$overwriteLocal")
            internal.update { it.copy(isSyncing = true, statusMessage = null, lastError = null, lastErrorCode = null) }
            try {
                val token = requireAccessToken()
                val result =
                    withContext(Dispatchers.IO) {
                        syncCoordinator.restoreFromCloud(token)
                    }
                applySyncResult(result)
            } catch (t: Throwable) {
                AppLogger.e(TAG, "Restore failed", t)
                internal.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        lastError = t.message,
                        lastErrorCode = classifyGoogleError(t, isRestore = true),
                    )
                }
            }
        }
    }

    private fun applyMetadataToState(meta: DriveSyncMetadata) {
        internal.update {
            it.copy(
                autoSyncEnabled = meta.autoSyncEnabled,
                lastSyncAtIso = meta.lastSyncAtIso,
                lastCloudBackupAtIso = meta.lastCloudBackupAtIso,
                pendingConflict = meta.pendingConflict,
                pendingConflictRemoteModifiedAtIso = meta.pendingConflictRemoteModifiedAtIso,
            )
        }
    }

    private fun applySyncResult(result: DriveSyncResult) {
        val meta = result.metadata
        internal.update {
            it.copy(
                isSyncing = false,
                autoSyncEnabled = meta.autoSyncEnabled,
                lastSyncAtIso = meta.lastSyncAtIso,
                lastCloudBackupAtIso = meta.lastCloudBackupAtIso,
                lastSyncSource = result.source ?: it.lastSyncSource,
                lastSyncPolicy = result.policy,
                hadSyncConflict = result.outcome == SyncOutcome.CONFLICT_PENDING,
                pendingConflict = meta.pendingConflict,
                pendingConflictRemoteModifiedAtIso = meta.pendingConflictRemoteModifiedAtIso,
                statusMessage = result.statusMessage,
                lastError = null,
                lastErrorCode = null,
            )
        }
    }

    private suspend fun requestAuthorization(interactive: Boolean): AuthorizationResult {
        val client = authorizationClient ?: throw IllegalStateException("Google authorization is unavailable")
        val initial = client.authorize(authorizationRequest).awaitResult()
        if (!initial.hasResolution()) return initial
        if (!interactive) throw GoogleAuthorizationRequiredException()
        val pendingIntent = initial.pendingIntent ?: throw IllegalStateException("Google authorization resolution is missing")
        val launcher = authorizationLauncher ?: throw IllegalStateException("Google authorization is not bound to Activity")
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                pendingAuthorization = { result ->
                    result
                        .onSuccess { continuation.resume(it) }
                        .onFailure { continuation.resumeWithException(it) }
                }
                launcher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                continuation.invokeOnCancellation { pendingAuthorization = null }
            }
        }
    }

    private suspend fun activateAuthorization(result: AuthorizationResult) {
        val token =
            result.accessToken?.takeIf(String::isNotBlank)
                ?: throw IllegalStateException("Google authorization did not return an access token")
        val profile = driveClient.fetchUserProfile(token)
        val email =
            profile.email?.takeIf(String::isNotBlank)
                ?: throw IllegalStateException("Google account email is unavailable")
        internal.update {
            it.copy(
                isAvailable = true,
                isSignedIn = true,
                accountName = profile.name,
                accountEmail = email,
                accountPhotoUrl = profile.photoUrl,
                isAuthInProgress = false,
                hadSyncConflict = false,
                lastError = null,
                lastErrorCode = null,
            )
        }
    }

    override suspend fun getAccessToken(interactive: Boolean): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val result = requestAuthorization(interactive = interactive)
                val token = result.accessToken?.takeIf(String::isNotBlank)
                if (token != null && !internal.value.isSignedIn) {
                    activateAuthorization(result)
                }
                token
            }.getOrNull()
        }

    override suspend fun uploadEncryptedConfig(content: ByteArray): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val token = requireAccessToken()
                val fileName = GoogleDriveBackupClient.DEFAULT_SECRETS_BACKUP_FILE_NAME
                val existing = driveClient.findFile(token, fileName)
                if (existing == null) {
                    driveClient.createFile(
                        accessToken = token,
                        fileName = fileName,
                        content = content,
                        contentTypeHeader = "application/octet-stream",
                    )
                } else {
                    driveClient.updateFile(
                        accessToken = token,
                        fileId = existing.id,
                        fileName = fileName,
                        content = content,
                        contentTypeHeader = "application/octet-stream",
                    )
                }
                AppLogger.i(TAG, "Encrypted config backup uploaded")
            }.onFailure { error ->
                AppLogger.e(TAG, "Encrypted config backup upload failed", error)
            }
        }

    override suspend fun downloadEncryptedConfig(): Result<ByteArray?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val token = requireAccessToken()
                val file =
                    driveClient.findFile(token, GoogleDriveBackupClient.DEFAULT_SECRETS_BACKUP_FILE_NAME)
                        ?: return@runCatching null
                driveClient.downloadBackupFile(token, file.id)
            }.onFailure { error ->
                AppLogger.e(TAG, "Encrypted config backup download failed", error)
            }
        }

    private suspend fun requireAccessToken(): String {
        val result = requestAuthorization(interactive = false)
        val token =
            result.accessToken?.takeIf(String::isNotBlank)
                ?: throw IllegalStateException("Google authorization did not return an access token")
        if (!internal.value.isSignedIn) activateAuthorization(result)
        return token
    }

    private fun updateSignedOutState() {
        internal.update {
            it.copy(
                isAvailable = authorizationClient != null,
                isSignedIn = false,
                accountName = null,
                accountEmail = null,
                accountPhotoUrl = null,
                lastSyncAtIso = null,
                lastCloudBackupAtIso = null,
                pendingConflict = false,
                pendingConflictRemoteModifiedAtIso = null,
                isAuthInProgress = false,
                isSyncing = false,
                statusMessage = null,
                lastError = null,
                lastErrorCode = null,
            )
        }
    }

    private fun localDbFile(): File = appContext.getDatabasePath("gyst.db")

    private fun localDbLastModified(dbFile: File): Instant {
        val walFile = File("${dbFile.path}-wal")
        val latestMillis =
            if (walFile.exists()) {
                maxOf(dbFile.lastModified(), walFile.lastModified())
            } else {
                dbFile.lastModified()
            }
        return Instant.fromEpochMilliseconds(latestMillis)
    }

    private fun readDatabaseBytes(dbFile: File = localDbFile()): ByteArray {
        if (!dbFile.exists()) throw IllegalStateException("Local database was not found")
        checkpointWal(dbFile)
        return dbFile.readBytes()
    }

    private suspend fun writeDatabaseBytes(
        content: ByteArray,
        dbFile: File = localDbFile(),
    ) {
        verifySqliteContent(content)
        dbFile.parentFile?.mkdirs()
        val tmp = File(dbFile.parentFile, "${dbFile.name}.tmp")
        val backup = File(dbFile.parentFile, "${dbFile.name}.bak")
        var previousDatabaseMoved = false
        var replacementDatabaseMoved = false
        tmp.writeBytes(content)
        try {
            verifyRestorableDatabase(tmp)
            databaseRuntimeController.replaceDatabase(
                install = {
                    deleteDatabaseSidecars(dbFile)
                    if (backup.exists() && !backup.delete()) {
                        throw IllegalStateException("Failed to clear stale local backup")
                    }
                    if (dbFile.exists() && !dbFile.renameTo(backup)) {
                        throw IllegalStateException("Failed to create local backup before restore")
                    }
                    previousDatabaseMoved = backup.exists()
                    if (!tmp.renameTo(dbFile)) {
                        throw IllegalStateException("Failed to move downloaded database into place")
                    }
                    replacementDatabaseMoved = true
                },
                rollback = {
                    deleteDatabaseSidecars(dbFile)
                    if (replacementDatabaseMoved && dbFile.exists()) dbFile.delete()
                    if (previousDatabaseMoved && backup.exists() && !backup.renameTo(dbFile)) {
                        throw IllegalStateException("Failed to restore the previous local database")
                    }
                },
                commit = {
                    if (backup.exists()) backup.delete()
                },
            )
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun verifyRestorableDatabase(file: File) {
        SQLiteDatabase
            .openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
            .use { database ->
                val healthy =
                    database.rawQuery("PRAGMA quick_check(1)", null).use { cursor ->
                        cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
                    }
                if (!healthy) throw IllegalStateException("Invalid backup database integrity")
                val schemaVersion =
                    database.rawQuery("PRAGMA user_version", null).use { cursor ->
                        if (cursor.moveToFirst()) cursor.getLong(0) else 0L
                    }
                if (schemaVersion <= 0L) {
                    throw IllegalStateException("Invalid backup schema version")
                }
                if (schemaVersion > GystDatabase.Schema.version) {
                    throw IllegalStateException(
                        "Backup schema version $schemaVersion is newer than this app supports",
                    )
                }
            }
    }

    private fun deleteDatabaseSidecars(dbFile: File) {
        File("${dbFile.path}-wal").delete()
        File("${dbFile.path}-shm").delete()
    }

    private fun verifySqliteContent(bytes: ByteArray) {
        val signature = "SQLite format 3".encodeToByteArray()
        if (bytes.size < signature.size) {
            throw IllegalStateException("Invalid backup format")
        }
        for (index in signature.indices) {
            if (bytes[index] != signature[index]) {
                throw IllegalStateException("Backup is not a valid SQLite database")
            }
        }
    }

    private fun checkpointWal(dbFile: File) {
        SQLiteDatabase
            .openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
            .use { db ->
                runCatching {
                    db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { }
                }
            }
    }
}

private class AndroidDriveSyncMetadataStore(
    context: Context,
) : DriveSyncMetadataStore {
    private val prefs = context.getSharedPreferences("gyst_drive_sync_meta", Context.MODE_PRIVATE)

    override fun load(): DriveSyncMetadata =
        DriveSyncMetadata(
            autoSyncEnabled = prefs.getBoolean(KEY_AUTO_SYNC, true),
            lastSyncAtIso = prefs.getString(KEY_LAST_SYNC_AT, null),
            lastSyncedRemoteModifiedAtIso = prefs.getString(KEY_LAST_SYNCED_REMOTE_AT, null),
            lastSyncedSha256 = prefs.getString(KEY_LAST_SYNCED_SHA256, null),
            lastCloudBackupAtIso = prefs.getString(KEY_LAST_CLOUD_AT, null),
            pendingConflict = prefs.getBoolean(KEY_PENDING_CONFLICT, false),
            pendingConflictRemoteModifiedAtIso = prefs.getString(KEY_PENDING_CONFLICT_REMOTE_AT, null),
        )

    override fun save(metadata: DriveSyncMetadata) {
        prefs.edit()
            .putBoolean(KEY_AUTO_SYNC, metadata.autoSyncEnabled)
            .putString(KEY_LAST_SYNC_AT, metadata.lastSyncAtIso)
            .putString(KEY_LAST_SYNCED_REMOTE_AT, metadata.lastSyncedRemoteModifiedAtIso)
            .putString(KEY_LAST_SYNCED_SHA256, metadata.lastSyncedSha256)
            .putString(KEY_LAST_CLOUD_AT, metadata.lastCloudBackupAtIso)
            .putBoolean(KEY_PENDING_CONFLICT, metadata.pendingConflict)
            .putString(KEY_PENDING_CONFLICT_REMOTE_AT, metadata.pendingConflictRemoteModifiedAtIso)
            .apply()
    }

    private companion object {
        const val KEY_AUTO_SYNC = "auto_sync_enabled"
        const val KEY_LAST_SYNC_AT = "last_sync_at_iso"
        const val KEY_LAST_SYNCED_REMOTE_AT = "last_synced_remote_at_iso"
        const val KEY_LAST_SYNCED_SHA256 = "last_synced_sha256"
        const val KEY_LAST_CLOUD_AT = "last_cloud_at_iso"
        const val KEY_PENDING_CONFLICT = "pending_conflict"
        const val KEY_PENDING_CONFLICT_REMOTE_AT = "pending_conflict_remote_at_iso"
    }
}

private class GoogleAuthorizationRequiredException : IllegalStateException("Google Drive authorization is required")

private class GoogleAuthorizationCancelledException : IllegalStateException("Google authorization was canceled")

private suspend fun <T> Task<T>.awaitResult(): T =
    suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { value ->
            if (continuation.isActive) continuation.resume(value)
        }
        addOnFailureListener { failure ->
            if (continuation.isActive) continuation.resumeWithException(failure)
        }
        addOnCanceledListener {
            if (continuation.isActive) continuation.resumeWithException(GoogleAuthorizationCancelledException())
        }
    }

private fun classifyGoogleError(
    t: Throwable,
    isRestore: Boolean = false,
): GoogleSyncErrorCode {
    if (t is GoogleAuthorizationCancelledException) return GoogleSyncErrorCode.SIGN_IN_CANCELED
    if (t is GoogleAuthorizationRequiredException) return GoogleSyncErrorCode.ACCOUNT_NOT_AUTHENTICATED
    if (t is ApiException) {
        return when (t.statusCode) {
            7 -> GoogleSyncErrorCode.NETWORK
            10 -> GoogleSyncErrorCode.SIGN_IN_CONFIG_MISMATCH
            16, 12501 -> GoogleSyncErrorCode.SIGN_IN_CANCELED
            12500, 12502 -> GoogleSyncErrorCode.SIGN_IN_FAILED
            else -> GoogleSyncErrorCode.SIGN_IN_FAILED
        }
    }
    val msg = t.message.orEmpty().lowercase()
    return when {
        "not authenticated" in msg -> GoogleSyncErrorCode.ACCOUNT_NOT_AUTHENTICATED
        "access token" in msg || "token" in msg && "failed" in msg -> GoogleSyncErrorCode.ACCESS_TOKEN_FAILED
        "no backup found" in msg -> GoogleSyncErrorCode.BACKUP_NOT_FOUND
        "invalid backup" in msg ||
            "backup schema version" in msg ||
            "not a valid sqlite" in msg ||
            "invalid backup format" in msg -> GoogleSyncErrorCode.INVALID_BACKUP
        "network" in msg || "timeout" in msg || "unable to resolve host" in msg -> GoogleSyncErrorCode.NETWORK
        "api error" in msg || "drive api" in msg -> GoogleSyncErrorCode.API
        else -> if (isRestore) GoogleSyncErrorCode.RESTORE_FAILED else GoogleSyncErrorCode.SYNC_FAILED
    }
}
