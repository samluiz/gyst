package com.samluiz.gyst.desktop

import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.client.util.store.FileDataStoreFactory
import com.samluiz.gyst.data.repository.DatabaseRuntimeController
import com.samluiz.gyst.data.sync.GoogleDriveBackupClient
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSyncErrorCode
import com.samluiz.gyst.domain.service.GoogleSyncState
import com.samluiz.gyst.domain.service.SyncPolicy
import com.samluiz.gyst.domain.service.SyncSource
import com.samluiz.gyst.logging.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import kotlin.io.path.exists
import kotlin.io.path.pathString
import kotlin.time.Clock
import kotlin.time.Instant

private const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
private const val OPENID_SCOPE = "openid"
private const val EMAIL_SCOPE = "email"
private const val PROFILE_SCOPE = "profile"
private const val OAUTH_USER_ID = "gyst-desktop-user"

class DesktopGoogleAuthSyncService(
    private val dbPath: Path,
    private val backupPath: Path,
    private val databaseRuntimeController: DatabaseRuntimeController,
    private val driveClient: GoogleDriveBackupClient = GoogleDriveBackupClient(),
) : GoogleAuthSyncService {
    private companion object {
        const val TAG = "DesktopGoogleSync"
    }

    private val internal =
        MutableStateFlow(
            GoogleSyncState(
                isAvailable = false,
                isSignedIn = false,
            ),
        )
    override val state: StateFlow<GoogleSyncState> = internal.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val googleDir: Path = dbPath.parent.resolve("google")
    private val tokenStoreDir: Path = googleDir.resolve("tokens")

    @Volatile
    private var flow: GoogleAuthorizationCodeFlow? = null

    @Volatile
    private var initError: String? = null

    override suspend fun initialize() {
        AppLogger.i(TAG, "Initialize requested")
        withContext(Dispatchers.IO) {
            val authFlow =
                runCatching { ensureFlow() }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Initialize failed: OAuth flow unavailable", throwable)
                    initError = throwable.message ?: "Desktop Google OAuth is not configured."
                    internal.update {
                        it.copy(
                            isAvailable = false,
                            isSignedIn = false,
                            isAuthInProgress = false,
                            isSyncing = false,
                            accountName = null,
                            accountEmail = null,
                            accountPhotoUrl = null,
                            lastError = initError,
                            lastErrorCode = GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED,
                        )
                    }
                    return@withContext
                }

            val credential = authFlow.loadCredential(OAUTH_USER_ID)
            if (credential?.accessToken.isNullOrBlank()) {
                internal.update {
                    it.copy(
                        isAvailable = true,
                        isSignedIn = false,
                        isAuthInProgress = false,
                        isSyncing = false,
                        accountName = null,
                        accountEmail = null,
                        accountPhotoUrl = null,
                        lastError = null,
                        lastErrorCode = null,
                    )
                }
                return@withContext
            }

            val token =
                runCatching { requireAccessToken(authFlow) }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Initialize failed: token refresh", throwable)
                    internal.update {
                        it.copy(
                            isAvailable = true,
                            isSignedIn = false,
                            isAuthInProgress = false,
                            isSyncing = false,
                            accountName = null,
                            accountEmail = null,
                            accountPhotoUrl = null,
                            lastError = throwable.message ?: "Failed to refresh Google session.",
                            lastErrorCode = GoogleSyncErrorCode.SESSION_EXPIRED,
                        )
                    }
                    return@withContext
                }
            val profile = runCatching { driveClient.fetchUserProfile(token) }.getOrNull()
            val remoteBackup = runCatching { driveClient.findBackupFile(token) }.getOrNull()
            AppLogger.i(TAG, "Initialize completed. signedIn=${profile != null}")
            internal.update {
                it.copy(
                    isAvailable = true,
                    isSignedIn = true,
                    accountName = profile?.name,
                    accountEmail = profile?.email,
                    accountPhotoUrl = profile?.photoUrl,
                    lastCloudBackupAtIso = remoteBackup?.modifiedAt?.toString(),
                    isAuthInProgress = false,
                    isSyncing = false,
                    lastError = null,
                    lastErrorCode = null,
                )
            }
        }
    }

    override suspend fun signIn() {
        AppLogger.i(TAG, "Sign-in requested")
        internal.update { it.copy(isAuthInProgress = true, lastError = null, lastErrorCode = null, statusMessage = null) }
        withContext(Dispatchers.IO) {
            val authFlow =
                runCatching { ensureFlow() }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Sign-in failed: OAuth flow unavailable", throwable)
                    internal.update {
                        it.copy(
                            isAvailable = false,
                            isSignedIn = false,
                            isAuthInProgress = false,
                            lastError = throwable.message ?: "Desktop Google OAuth is not configured.",
                            lastErrorCode = GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED,
                        )
                    }
                    return@withContext
                }

            val receiver =
                LocalServerReceiver.Builder()
                    .setHost("127.0.0.1")
                    .setPort(findAvailablePort())
                    .build()

            val authResult =
                runCatching {
                    AuthorizationCodeInstalledApp(authFlow, receiver).authorize(OAUTH_USER_ID)
                }
            receiver.stop()
            authResult.onFailure { throwable ->
                AppLogger.e(TAG, "Sign-in failed during authorization", throwable)
                internal.update {
                    it.copy(
                        isAvailable = true,
                        isAuthInProgress = false,
                        lastError = throwable.message ?: "Google sign-in failed.",
                        lastErrorCode = classifyDesktopError(throwable),
                    )
                }
                return@withContext
            }

            val token =
                runCatching { requireAccessToken(authFlow) }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Sign-in failed during token fetch", throwable)
                    internal.update {
                        it.copy(
                            isAvailable = true,
                            isSignedIn = false,
                            isAuthInProgress = false,
                            lastError = throwable.message ?: "Failed to complete Google sign-in.",
                            lastErrorCode = GoogleSyncErrorCode.ACCESS_TOKEN_FAILED,
                        )
                    }
                    return@withContext
                }

            val profile = runCatching { driveClient.fetchUserProfile(token) }.getOrNull()
            val remoteBackup = runCatching { driveClient.findBackupFile(token) }.getOrNull()
            AppLogger.i(TAG, "Sign-in completed")
            internal.update {
                it.copy(
                    isAvailable = true,
                    isSignedIn = true,
                    accountName = profile?.name,
                    accountEmail = profile?.email,
                    accountPhotoUrl = profile?.photoUrl,
                    lastCloudBackupAtIso = remoteBackup?.modifiedAt?.toString(),
                    isAuthInProgress = false,
                    lastError = null,
                    lastErrorCode = null,
                )
            }
        }
    }

    override suspend fun signOut() {
        AppLogger.i(TAG, "Sign-out requested")
        withContext(Dispatchers.IO) {
            val authFlow = flow
            if (authFlow != null) {
                runCatching {
                    val credential = authFlow.loadCredential(OAUTH_USER_ID)
                    val token = credential?.accessToken
                    if (!token.isNullOrBlank()) {
                        driveClient.revokeToken(token)
                    }
                    authFlow.credentialDataStore.delete(OAUTH_USER_ID)
                }
            }
            internal.update {
                it.copy(
                    isSignedIn = false,
                    accountName = null,
                    accountEmail = null,
                    accountPhotoUrl = null,
                    lastCloudBackupAtIso = null,
                    isAuthInProgress = false,
                    isSyncing = false,
                    statusMessage = null,
                    lastError = null,
                    lastErrorCode = null,
                )
            }
        }
    }

    override suspend fun syncNow() {
        AppLogger.i(TAG, "Sync requested")
        internal.update {
            it.copy(
                isSyncing = true,
                lastError = null,
                lastErrorCode = null,
                statusMessage = null,
            )
        }
        withContext(Dispatchers.IO) {
            val authFlow =
                runCatching { ensureFlow() }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Sync failed: OAuth flow unavailable", throwable)
                    internal.update {
                        it.copy(
                            isSyncing = false,
                            lastError = throwable.message ?: "Google OAuth not configured.",
                            lastErrorCode = GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED,
                        )
                    }
                    return@withContext
                }
            val token =
                runCatching { requireAccessToken(authFlow) }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Sync failed: token unavailable", throwable)
                    internal.update {
                        it.copy(
                            isSyncing = false,
                            lastError = throwable.message ?: "Google session expired.",
                            lastErrorCode = GoogleSyncErrorCode.SESSION_EXPIRED,
                        )
                    }
                    return@withContext
                }
            runCatching {
                Files.createDirectories(backupPath.parent)
                val localExists = dbPath.exists()
                val remote = driveClient.findBackupFile(token)

                if (!localExists && remote == null) error("No local data available to sync.")

                val localUpdatedAt = if (localExists) fileUpdatedAt(dbPath) else null
                val remoteUpdatedAt = remote?.modifiedAt

                when {
                    remote == null && localExists -> {
                        AppLogger.i(TAG, "Sync path: LOCAL_TO_CLOUD create")
                        val localBytes = readDatabaseBytes()
                        try {
                            driveClient.createBackupFile(token, localBytes)
                        } finally {
                            localBytes.fill(0)
                        }
                        val syncedCloudIso =
                            driveClient.findBackupFile(token)?.modifiedAt?.toString() ?: Clock.System.now().toString()
                        Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING)
                        internal.update {
                            it.copy(
                                isSyncing = false,
                                lastSyncAtIso = syncedCloudIso,
                                lastCloudBackupAtIso = syncedCloudIso,
                                lastSyncSource = SyncSource.LOCAL_TO_CLOUD,
                                lastSyncPolicy = SyncPolicy.NEWEST_WINS,
                                hadSyncConflict = false,
                                statusMessage = "Uploaded local data to Google Drive.",
                                lastError = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                    localUpdatedAt == null && remote != null -> {
                        AppLogger.i(TAG, "Sync path: CLOUD_TO_LOCAL local missing")
                        val remoteBytes = driveClient.downloadBackupFile(token, remote.id)
                        try {
                            writeDatabaseBytes(remoteBytes)
                        } finally {
                            remoteBytes.fill(0)
                        }
                        val syncedCloudIso = remoteUpdatedAt.toString()
                        Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING)
                        internal.update {
                            it.copy(
                                isSyncing = false,
                                lastSyncAtIso = syncedCloudIso,
                                lastCloudBackupAtIso = syncedCloudIso,
                                lastSyncSource = SyncSource.CLOUD_TO_LOCAL,
                                lastSyncPolicy = SyncPolicy.NEWEST_WINS,
                                hadSyncConflict = false,
                                statusMessage = "Recovered local data from Google Drive.",
                                lastError = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                    remoteUpdatedAt != null && localUpdatedAt != null && remoteUpdatedAt > localUpdatedAt -> {
                        AppLogger.w(TAG, "Sync conflict resolved by cloud newer timestamp")
                        val remoteBytes = driveClient.downloadBackupFile(token, remote.id)
                        try {
                            writeDatabaseBytes(remoteBytes)
                        } finally {
                            remoteBytes.fill(0)
                        }
                        val syncedCloudIso = remoteUpdatedAt.toString()
                        Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING)
                        internal.update {
                            it.copy(
                                isSyncing = false,
                                lastSyncAtIso = syncedCloudIso,
                                lastCloudBackupAtIso = syncedCloudIso,
                                lastSyncSource = SyncSource.CLOUD_TO_LOCAL,
                                lastSyncPolicy = SyncPolicy.NEWEST_WINS,
                                hadSyncConflict = true,
                                statusMessage = "Conflict resolved by timestamp: cloud data applied.",
                                lastError = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                    else -> {
                        AppLogger.i(TAG, "Sync path: LOCAL_TO_CLOUD update")
                        val localBytes = readDatabaseBytes()
                        try {
                            driveClient.updateBackupFile(token, remote!!.id, localBytes)
                        } finally {
                            localBytes.fill(0)
                        }
                        val syncedCloudIso =
                            driveClient.findBackupFile(token)?.modifiedAt?.toString() ?: Clock.System.now().toString()
                        Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING)
                        internal.update {
                            it.copy(
                                isSyncing = false,
                                lastSyncAtIso = syncedCloudIso,
                                lastCloudBackupAtIso = syncedCloudIso,
                                lastSyncSource = SyncSource.LOCAL_TO_CLOUD,
                                lastSyncPolicy = SyncPolicy.NEWEST_WINS,
                                hadSyncConflict = false,
                                statusMessage = "Synced local data to Google Drive.",
                                lastError = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                }
            }.onFailure { throwable ->
                AppLogger.e(TAG, "Sync failed", throwable)
                internal.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        lastError = throwable.message ?: "Google Drive sync failed",
                        lastErrorCode = classifyDesktopError(throwable, isRestore = false),
                    )
                }
            }
        }
    }

    override suspend fun restoreFromCloud(overwriteLocal: Boolean) {
        AppLogger.i(TAG, "Restore requested overwriteLocal=$overwriteLocal")
        if (!overwriteLocal) {
            internal.update { it.copy(lastError = "Restore canceled.", lastErrorCode = GoogleSyncErrorCode.RESTORE_CANCELED) }
            return
        }
        internal.update { it.copy(isSyncing = true, lastError = null, lastErrorCode = null, statusMessage = null) }
        withContext(Dispatchers.IO) {
            val authFlow =
                runCatching { ensureFlow() }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Restore failed: OAuth flow unavailable", throwable)
                    internal.update {
                        it.copy(
                            isSyncing = false,
                            lastError = throwable.message ?: "Google OAuth not configured.",
                            lastErrorCode = GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED,
                        )
                    }
                    return@withContext
                }
            val token =
                runCatching { requireAccessToken(authFlow) }.getOrElse { throwable ->
                    AppLogger.e(TAG, "Restore failed: token unavailable", throwable)
                    internal.update {
                        it.copy(
                            isSyncing = false,
                            lastError = throwable.message ?: "Google session expired.",
                            lastErrorCode = GoogleSyncErrorCode.SESSION_EXPIRED,
                        )
                    }
                    return@withContext
                }
            runCatching {
                val remote = driveClient.findBackupFile(token) ?: error("No backup found on Google Drive.")
                val remoteBytes = driveClient.downloadBackupFile(token, remote.id)
                try {
                    writeDatabaseBytes(remoteBytes)
                } finally {
                    remoteBytes.fill(0)
                }
                val syncedCloudIso = remote.modifiedAt?.toString() ?: Clock.System.now().toString()
                Files.createDirectories(backupPath.parent)
                Files.copy(dbPath, backupPath, StandardCopyOption.REPLACE_EXISTING)
                internal.update {
                    it.copy(
                        isSyncing = false,
                        lastSyncAtIso = syncedCloudIso,
                        lastCloudBackupAtIso = syncedCloudIso,
                        lastSyncSource = SyncSource.CLOUD_TO_LOCAL,
                        lastSyncPolicy = SyncPolicy.OVERWRITE_LOCAL,
                        hadSyncConflict = false,
                        statusMessage = "Backup restored from cloud.",
                        lastError = null,
                        lastErrorCode = null,
                    )
                }
            }.onFailure { throwable ->
                AppLogger.e(TAG, "Restore failed", throwable)
                internal.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        lastError = throwable.message ?: "Google Drive restore failed",
                        lastErrorCode = classifyDesktopError(throwable, isRestore = true),
                    )
                }
            }
        }
    }

    private fun ensureFlow(): GoogleAuthorizationCodeFlow {
        flow?.let { return it }
        Files.createDirectories(googleDir)
        Files.createDirectories(tokenStoreDir)

        val configJson =
            loadDesktopOAuthJson()
                ?: error(
                    "Desktop Google OAuth client JSON not found. " +
                        "Set GYST_GOOGLE_DESKTOP_OAUTH_PATH or place desktop_oauth_client.json in ${googleDir.pathString}.",
                )
        val config =
            parseDesktopOAuthConfig(configJson)
                ?: error("Invalid desktop OAuth JSON. Use an OAuth Client ID of type 'Desktop app'.")

        val created =
            GoogleAuthorizationCodeFlow.Builder(
                GoogleNetHttpTransport.newTrustedTransport(),
                GsonFactory.getDefaultInstance(),
                config.clientId,
                config.clientSecret,
                listOf(DRIVE_APPDATA_SCOPE, DRIVE_FILE_SCOPE, OPENID_SCOPE, EMAIL_SCOPE, PROFILE_SCOPE),
            )
                .setDataStoreFactory(FileDataStoreFactory(tokenStoreDir.toFile()))
                .setAccessType("offline")
                .build()
        flow = created
        return created
    }

    override suspend fun getAccessToken(interactive: Boolean): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val authFlow = ensureFlow()
                requireAccessToken(authFlow)
            }.getOrNull()
        }

    override suspend fun uploadEncryptedConfig(content: ByteArray): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val authFlow = ensureFlow()
                val token = requireAccessToken(authFlow)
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
                val authFlow = ensureFlow()
                val token = requireAccessToken(authFlow)
                val file =
                    driveClient.findFile(token, GoogleDriveBackupClient.DEFAULT_SECRETS_BACKUP_FILE_NAME)
                        ?: return@runCatching null
                driveClient.downloadBackupFile(token, file.id)
            }.onFailure { error ->
                AppLogger.e(TAG, "Encrypted config backup download failed", error)
            }
        }

    private fun requireAccessToken(authFlow: GoogleAuthorizationCodeFlow): String {
        val credential = authFlow.loadCredential(OAUTH_USER_ID) ?: error("Not signed in with Google.")
        val expiresIn = credential.expiresInSeconds
        if (credential.accessToken.isNullOrBlank() || (expiresIn != null && expiresIn <= 60L)) {
            val refreshed = credential.refreshToken()
            if (!refreshed && credential.accessToken.isNullOrBlank()) {
                error("Google session expired. Please sign in again.")
            }
        }
        return credential.accessToken ?: error("Google access token is unavailable.")
    }

    private fun parseDesktopOAuthConfig(rawJson: String): DesktopOAuthConfig? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val section = root["installed"]?.jsonObject ?: root["web"]?.jsonObject ?: return null
        val clientId = section["client_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val clientSecret = section["client_secret"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return DesktopOAuthConfig(clientId = clientId, clientSecret = clientSecret)
    }

    private fun loadDesktopOAuthJson(): String? {
        val envPath = System.getenv("GYST_GOOGLE_DESKTOP_OAUTH_PATH")?.takeIf { it.isNotBlank() }
        if (envPath != null) {
            val candidate = Path.of(envPath)
            if (Files.exists(candidate)) return Files.readString(candidate)
        }

        val localFile = googleDir.resolve("desktop_oauth_client.json")
        if (Files.exists(localFile)) return Files.readString(localFile)

        val resource = javaClass.classLoader.getResourceAsStream("desktop_oauth_client.json")
        return resource?.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun readDatabaseBytes(): ByteArray {
        if (!dbPath.exists()) error("Local database was not found")
        checkpointWal()
        return Files.readAllBytes(dbPath)
    }

    private fun checkpointWal() {
        runCatching {
            DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("PRAGMA wal_checkpoint(FULL)").use { }
                }
            }
        }
    }

    private suspend fun writeDatabaseBytes(content: ByteArray) {
        verifySqliteContent(content)
        Files.createDirectories(dbPath.parent)
        val tmp = dbPath.resolveSibling("${dbPath.fileName}.tmp")
        val previous = dbPath.resolveSibling("${dbPath.fileName}.bak")
        var previousDatabaseMoved = false
        var replacementDatabaseMoved = false

        Files.write(tmp, content)
        try {
            verifyRestorableDatabase(tmp)
            databaseRuntimeController.replaceDatabase(
                install = {
                    deleteDatabaseSidecars()
                    Files.deleteIfExists(previous)
                    if (Files.exists(dbPath)) {
                        Files.move(dbPath, previous, StandardCopyOption.REPLACE_EXISTING)
                        previousDatabaseMoved = true
                    }
                    Files.move(tmp, dbPath, StandardCopyOption.REPLACE_EXISTING)
                    replacementDatabaseMoved = true
                },
                rollback = {
                    deleteDatabaseSidecars()
                    if (replacementDatabaseMoved) Files.deleteIfExists(dbPath)
                    if (previousDatabaseMoved && Files.exists(previous)) {
                        Files.move(previous, dbPath, StandardCopyOption.REPLACE_EXISTING)
                    }
                },
                commit = {
                    Files.deleteIfExists(previous)
                },
            )
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    private fun verifyRestorableDatabase(file: Path) {
        DriverManager.getConnection("jdbc:sqlite:${file.toAbsolutePath()}").use { connection ->
            val healthy =
                connection.createStatement().use { statement ->
                    statement.executeQuery("PRAGMA quick_check(1)").use { result ->
                        result.next() && result.getString(1).equals("ok", ignoreCase = true)
                    }
                }
            if (!healthy) error("Invalid backup database integrity")
            val schemaVersion =
                connection.createStatement().use { statement ->
                    statement.executeQuery("PRAGMA user_version").use { result ->
                        if (result.next()) result.getLong(1) else 0L
                    }
                }
            if (schemaVersion <= 0L) error("Invalid backup schema version")
            if (schemaVersion > GystDatabase.Schema.version) {
                error("Backup schema version $schemaVersion is newer than this app supports")
            }
        }
    }

    private fun deleteDatabaseSidecars() {
        Files.deleteIfExists(dbPath.resolveSibling("${dbPath.fileName}-wal"))
        Files.deleteIfExists(dbPath.resolveSibling("${dbPath.fileName}-shm"))
    }

    private fun verifySqliteContent(bytes: ByteArray) {
        val signature = "SQLite format 3".encodeToByteArray()
        if (bytes.size < signature.size) error("Invalid backup format")
        for (index in signature.indices) {
            if (bytes[index] != signature[index]) error("Backup is not a valid SQLite database")
        }
    }

    private fun fileUpdatedAt(path: Path): Instant {
        val walPath = path.resolveSibling("${path.fileName}-wal")
        val dbMillis = Files.getLastModifiedTime(path).toMillis()
        val latestMillis =
            if (Files.exists(walPath)) {
                maxOf(dbMillis, Files.getLastModifiedTime(walPath).toMillis())
            } else {
                dbMillis
            }
        return Instant.fromEpochMilliseconds(latestMillis)
    }

    private fun findAvailablePort(): Int = ServerSocket(0).use { it.localPort }
}

private data class DesktopOAuthConfig(
    val clientId: String,
    val clientSecret: String,
)

private fun classifyDesktopError(
    t: Throwable,
    isRestore: Boolean = false,
): GoogleSyncErrorCode {
    val msg = t.message.orEmpty().lowercase()
    return when {
        "oauth" in msg && ("not found" in msg || "invalid" in msg || "desktop app" in msg) -> GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED
        "signed in" in msg || "not authenticated" in msg -> GoogleSyncErrorCode.ACCOUNT_NOT_AUTHENTICATED
        "expired" in msg -> GoogleSyncErrorCode.SESSION_EXPIRED
        "access token" in msg -> GoogleSyncErrorCode.ACCESS_TOKEN_FAILED
        "cancel" in msg || "access_denied" in msg -> GoogleSyncErrorCode.SIGN_IN_CANCELED
        "no backup found" in msg -> GoogleSyncErrorCode.BACKUP_NOT_FOUND
        "no local data" in msg -> GoogleSyncErrorCode.LOCAL_DATA_MISSING
        "invalid backup" in msg ||
            "backup schema version" in msg ||
            "not a valid sqlite" in msg -> GoogleSyncErrorCode.INVALID_BACKUP
        "timeout" in msg || "unknownhost" in msg || "connect" in msg || "network" in msg -> GoogleSyncErrorCode.NETWORK
        "google api error" in msg -> GoogleSyncErrorCode.API
        else -> if (isRestore) GoogleSyncErrorCode.RESTORE_FAILED else GoogleSyncErrorCode.SYNC_FAILED
    }
}
