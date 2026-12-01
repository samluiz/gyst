package com.samluiz.gyst.desktop

import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.client.util.store.FileDataStoreFactory
import com.samluiz.gyst.data.repository.DatabaseRuntimeController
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import kotlin.io.path.exists
import kotlin.io.path.pathString
import kotlin.time.Clock
import kotlin.time.Instant

private const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
private const val OPENID_SCOPE = "openid"
private const val EMAIL_SCOPE = "email"
private const val PROFILE_SCOPE = "profile"
private const val BACKUP_FILE_NAME = "gyst-backup.db"
private const val OAUTH_USER_ID = "gyst-desktop-user"

class DesktopGoogleAuthSyncService(
    private val dbPath: Path,
    private val backupPath: Path,
    private val databaseRuntimeController: DatabaseRuntimeController,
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
                        requiresAppRestart = false,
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
            val profile = runCatching { fetchProfile(token) }.getOrNull()
            val remoteBackup = runCatching { findBackupFile(token) }.getOrNull()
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
                    requiresAppRestart = false,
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

            val profile = runCatching { fetchProfile(token) }.getOrNull()
            val remoteBackup = runCatching { findBackupFile(token) }.getOrNull()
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
                    requiresAppRestart = false,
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
                        revokeToken(token)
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
                    requiresAppRestart = false,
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
                requiresAppRestart = false,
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
                val remote = findBackupFile(token)

                if (!localExists && remote == null) error("No local data available to sync.")

                val localUpdatedAt = if (localExists) fileUpdatedAt(dbPath) else null
                val remoteUpdatedAt = remote?.modifiedAt

                when {
                    remote == null && localExists -> {
                        AppLogger.i(TAG, "Sync path: LOCAL_TO_CLOUD create")
                        val localBytes = readDatabaseBytes()
                        try {
                            createBackupFile(token, localBytes)
                        } finally {
                            localBytes.fill(0)
                        }
                        val syncedCloudIso = findBackupFile(token)?.modifiedAt?.toString() ?: Clock.System.now().toString()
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
                        val remoteBytes = downloadBackupFile(token, remote.id)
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
                                requiresAppRestart = false,
                                lastError = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                    remoteUpdatedAt != null && localUpdatedAt != null && remoteUpdatedAt > localUpdatedAt -> {
                        AppLogger.w(TAG, "Sync conflict resolved by cloud newer timestamp")
                        val remoteBytes = downloadBackupFile(token, remote.id)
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
                                requiresAppRestart = false,
                                lastError = null,
                                lastErrorCode = null,
                            )
                        }
                    }
                    else -> {
                        AppLogger.i(TAG, "Sync path: LOCAL_TO_CLOUD update")
                        val localBytes = readDatabaseBytes()
                        try {
                            updateBackupFile(token, remote!!.id, localBytes)
                        } finally {
                            localBytes.fill(0)
                        }
                        val syncedCloudIso = findBackupFile(token)?.modifiedAt?.toString() ?: Clock.System.now().toString()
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
                val remote = findBackupFile(token) ?: error("No backup found on Google Drive.")
                val remoteBytes = downloadBackupFile(token, remote.id)
                try {
                    writeDatabaseBytes(remoteBytes)
                } finally {
                    remoteBytes.fill(0)
                }
                val syncedCloudIso = remote.modifiedAt?.toString() ?: Clock.System.now().toString()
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
                        requiresAppRestart = false,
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
                listOf(DRIVE_APPDATA_SCOPE, OPENID_SCOPE, EMAIL_SCOPE, PROFILE_SCOPE),
            )
                .setDataStoreFactory(FileDataStoreFactory(tokenStoreDir.toFile()))
                .setAccessType("offline")
                .build()
        flow = created
        return created
    }

    private fun requireAccessToken(flow: GoogleAuthorizationCodeFlow): String {
        val credential =
            flow.loadCredential(OAUTH_USER_ID)
                ?: error("You are not signed in with Google.")
        if (credential.accessToken.isNullOrBlank() || (credential.expiresInSeconds ?: 0) <= 60L) {
            val refreshed = credential.refreshToken()
            if (!refreshed && credential.accessToken.isNullOrBlank()) {
                error("Failed to refresh Google access token.")
            }
        }
        return credential.accessToken ?: error("Google access token is missing.")
    }

    private fun parseDesktopOAuthConfig(raw: String): DesktopOAuthConfig? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val section = root["installed"]?.jsonObject ?: root["web"]?.jsonObject ?: return null
        val clientId = section["client_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val clientSecret = section["client_secret"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return DesktopOAuthConfig(clientId = clientId, clientSecret = clientSecret)
    }

    private fun loadDesktopOAuthJson(): String? {
        val envPath = System.getenv("GYST_GOOGLE_DESKTOP_OAUTH_PATH")?.trim().orEmpty()
        if (envPath.isNotEmpty()) {
            val file = Path.of(envPath)
            if (Files.exists(file)) return Files.readString(file)
        }

        val envInline = System.getenv("GYST_GOOGLE_DESKTOP_OAUTH_JSON")?.trim().orEmpty()
        if (envInline.isNotEmpty()) return envInline

        val localFile = googleDir.resolve("desktop_oauth_client.json")
        if (Files.exists(localFile)) return Files.readString(localFile)

        val resource = javaClass.classLoader.getResourceAsStream("desktop_oauth_client.json")
        return resource?.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun fetchProfile(token: String): GoogleProfile {
        val response =
            requestText(
                url = "https://www.googleapis.com/oauth2/v2/userinfo",
                method = "GET",
                token = token,
            )
        val root = json.parseToJsonElement(response).jsonObject
        return GoogleProfile(
            name = root["name"]?.jsonPrimitive?.contentOrNull,
            email = root["email"]?.jsonPrimitive?.contentOrNull,
            photoUrl = root["picture"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private fun findBackupFile(token: String): RemoteBackupFile? {
        val query = "name='$BACKUP_FILE_NAME' and 'appDataFolder' in parents and trashed=false"
        val url =
            buildGoogleApiUrl(
                base = "https://www.googleapis.com/drive/v3/files",
                params =
                    listOf(
                        "q" to query,
                        "spaces" to "appDataFolder",
                        "orderBy" to "modifiedTime desc",
                        "fields" to "files(id,name,modifiedTime)",
                    ),
            )
        val response = requestText(url = url, method = "GET", token = token)
        val files = json.parseToJsonElement(response).jsonObject["files"] ?: return null
        val candidates =
            files.jsonArray.mapNotNull { item ->
                val obj = item.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val modified =
                    obj["modifiedTime"]?.jsonPrimitive?.contentOrNull
                        ?.let { runCatching { Instant.parse(it) }.getOrNull() }
                RemoteBackupFile(id = id, modifiedAt = modified)
            }
        if (candidates.isEmpty()) return null
        return candidates.maxWithOrNull(
            compareBy<RemoteBackupFile> { it.modifiedAt ?: Instant.DISTANT_PAST }
                .thenBy { it.id },
        )
    }

    private fun createBackupFile(
        token: String,
        data: ByteArray,
    ) {
        val metadata = """{"name":"$BACKUP_FILE_NAME","parents":["appDataFolder"]}"""
        multipartUpload(
            url = "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
            method = "POST",
            token = token,
            metadataJson = metadata,
            media = data,
        )
    }

    private fun updateBackupFile(
        token: String,
        fileId: String,
        data: ByteArray,
    ) {
        val metadata = """{"name":"$BACKUP_FILE_NAME"}"""
        multipartUpload(
            url = "https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=multipart",
            method = "POST",
            token = token,
            metadataJson = metadata,
            media = data,
            extraHeaders = mapOf("X-HTTP-Method-Override" to "PATCH"),
        )
    }

    private fun downloadBackupFile(
        token: String,
        fileId: String,
    ): ByteArray {
        val url = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
        return requestBytes(url = url, method = "GET", token = token, contentType = null, body = null)
    }

    private fun multipartUpload(
        url: String,
        method: String,
        token: String,
        metadataJson: String,
        media: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val boundary = "gyst-${System.currentTimeMillis()}"
        val newline = "\r\n"
        val body =
            ByteArrayOutputStream().apply {
                write("--$boundary$newline".toByteArray())
                write("Content-Type: application/json; charset=UTF-8$newline$newline".toByteArray())
                write(metadataJson.toByteArray())
                write(newline.toByteArray())
                write("--$boundary$newline".toByteArray())
                write("Content-Type: application/octet-stream$newline$newline".toByteArray())
                write(media)
                write(newline.toByteArray())
                write("--$boundary--$newline".toByteArray())
            }.toByteArray()

        try {
            requestBytes(
                url = url,
                method = method,
                token = token,
                contentType = "multipart/related; boundary=$boundary",
                body = body,
                extraHeaders = extraHeaders,
            )
        } finally {
            body.fill(0)
        }
    }

    private fun requestText(
        url: String,
        method: String,
        token: String,
    ): String {
        val bytes = requestBytes(url, method, token, contentType = null, body = null)
        return bytes.toString(Charsets.UTF_8)
    }

    private fun requestBytes(
        url: String,
        method: String,
        token: String?,
        contentType: String?,
        body: ByteArray?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): ByteArray {
        val connection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 25_000
                token?.let { setRequestProperty("Authorization", "Bearer $it") }
                setRequestProperty("Accept", "application/json")
                contentType?.let { setRequestProperty("Content-Type", it) }
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                doInput = true
            }

        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body) }
        }

        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.use { it.readAllBytes() } ?: ByteArray(0)
        if (code !in 200..299) {
            AppLogger.e(
                TAG,
                "HTTP $code from ${url.substringBefore('?')}: ${response.toString(Charsets.UTF_8).take(1200)}",
            )
            error("Google API error ($code): ${response.toString(Charsets.UTF_8)}")
        }
        return response
    }

    private fun revokeToken(token: String) {
        val formBody = "token=${encodeUrlParam(token)}".toByteArray(Charsets.UTF_8)
        runCatching {
            requestBytes(
                url = "https://oauth2.googleapis.com/revoke",
                method = "POST",
                token = null,
                contentType = "application/x-www-form-urlencoded",
                body = formBody,
            )
        }
    }

    private fun buildGoogleApiUrl(
        base: String,
        params: List<Pair<String, String>>,
    ): String {
        if (params.isEmpty()) return base
        val query = params.joinToString("&") { (key, value) -> "$key=${encodeUrlParam(value)}" }
        return "$base?$query"
    }

    private fun encodeUrlParam(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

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
                commit = { Files.deleteIfExists(previous) },
            )
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    private fun verifyRestorableDatabase(path: Path) {
        DriverManager.getConnection("jdbc:sqlite:${path.toAbsolutePath()}").use { connection ->
            val healthy =
                connection.createStatement().use { statement ->
                    statement.executeQuery("PRAGMA quick_check(1)").use { result ->
                        result.next() && result.getString(1).equals("ok", ignoreCase = true)
                    }
                }
            check(healthy) { "Invalid backup database integrity" }
            val schemaVersion =
                connection.createStatement().use { statement ->
                    statement.executeQuery("PRAGMA user_version").use { result ->
                        if (result.next()) result.getLong(1) else 0L
                    }
                }
            check(schemaVersion > 0L) { "Invalid backup schema version" }
            check(schemaVersion <= GystDatabase.Schema.version) {
                "Backup schema version $schemaVersion is newer than this app supports"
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

private data class RemoteBackupFile(
    val id: String,
    val modifiedAt: Instant?,
)

private data class DesktopOAuthConfig(
    val clientId: String,
    val clientSecret: String,
)

private data class GoogleProfile(
    val name: String?,
    val email: String?,
    val photoUrl: String?,
)

private fun classifyDesktopError(
    t: Throwable,
    isRestore: Boolean = false,
): GoogleSyncErrorCode {
    val msg = t.message.orEmpty().lowercase()
    return when {
        "oauth" in msg && ("not found" in msg || "invalid" in msg || "desktop app" in msg) -> GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED
        "signed in" in msg || "not authenticated" in msg -> GoogleSyncErrorCode.ACCOUNT_NOT_AUTHENTICATED
        "refresh google access token" in msg || "access token" in msg && "missing" in msg -> GoogleSyncErrorCode.ACCESS_TOKEN_FAILED
        "session expired" in msg || "token" in msg && "expired" in msg -> GoogleSyncErrorCode.SESSION_EXPIRED
        "no backup found" in msg -> GoogleSyncErrorCode.BACKUP_NOT_FOUND
        "local database was not found" in msg || "no local data available to sync" in msg -> GoogleSyncErrorCode.LOCAL_DATA_MISSING
        "invalid backup" in msg || "backup schema version" in msg || "not a valid sqlite" in msg -> {
            GoogleSyncErrorCode.INVALID_BACKUP
        }
        "api error" in msg || "google api error" in msg || "http 4" in msg || "http 5" in msg -> GoogleSyncErrorCode.API
        "timeout" in msg || "network" in msg || "connection" in msg -> GoogleSyncErrorCode.NETWORK
        else -> if (isRestore) GoogleSyncErrorCode.RESTORE_FAILED else GoogleSyncErrorCode.SYNC_FAILED
    }
}
