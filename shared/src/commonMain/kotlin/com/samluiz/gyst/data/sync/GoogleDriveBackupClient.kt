package com.samluiz.gyst.data.sync

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.formUrlEncode
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.time.Instant

data class DriveBackupFile(
    val id: String,
    val modifiedAt: Instant?,
)

data class GoogleUserProfile(
    val name: String?,
    val email: String?,
    val photoUrl: String?,
)

/**
 * Shared Ktor Google Drive `appDataFolder` backup client used by both Android and Desktop.
 */
class GoogleDriveBackupClient(
    private val backupFileName: String = DEFAULT_BACKUP_FILE_NAME,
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

    suspend fun fetchUserProfile(accessToken: String): GoogleUserProfile {
        val response =
            httpClient.get("https://www.googleapis.com/oauth2/v3/userinfo") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
            }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Google API error (${response.status.value})")
        }
        val payload = json.decodeFromString<UserInfoPayload>(response.bodyAsText())
        return GoogleUserProfile(
            name = payload.name?.takeIf(String::isNotBlank),
            email = payload.email?.takeIf(String::isNotBlank),
            photoUrl = payload.picture?.takeIf(String::isNotBlank),
        )
    }

    suspend fun findBackupFile(accessToken: String): DriveBackupFile? = findFile(accessToken, backupFileName)

    suspend fun findFile(
        accessToken: String,
        fileName: String,
    ): DriveBackupFile? {
        val query = "name='$fileName' and 'appDataFolder' in parents and trashed=false"
        val response =
            httpClient.get("https://www.googleapis.com/drive/v3/files") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                parameter("q", query)
                parameter("spaces", "appDataFolder")
                parameter("orderBy", "modifiedTime desc")
                parameter("fields", "files(id,name,modifiedTime)")
            }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Google API error (${response.status.value})")
        }
        val parsed = json.decodeFromString<DriveFileListPayload>(response.bodyAsText())
        val candidates =
            parsed.files.mapNotNull { file ->
                val id = file.id?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val modifiedAt = file.modifiedTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
                DriveBackupFile(id = id, modifiedAt = modifiedAt)
            }
        if (candidates.isEmpty()) return null
        return candidates.maxWithOrNull(compareBy<DriveBackupFile> { it.modifiedAt ?: Instant.DISTANT_PAST })
    }

    suspend fun createBackupFile(
        accessToken: String,
        content: ByteArray,
    ): DriveBackupFile? =
        createFile(
            accessToken = accessToken,
            fileName = backupFileName,
            content = content,
            contentTypeHeader = "application/x-sqlite3",
        )

    suspend fun createFile(
        accessToken: String,
        fileName: String,
        content: ByteArray,
        contentTypeHeader: String = "application/octet-stream",
    ): DriveBackupFile? {
        val metadata = """{"name":"$fileName","parents":["appDataFolder"]}"""
        return multipartUpload(
            url = "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,modifiedTime",
            isCreate = true,
            accessToken = accessToken,
            metadataJson = metadata,
            content = content,
            contentTypeHeader = contentTypeHeader,
        )
    }

    suspend fun updateBackupFile(
        accessToken: String,
        fileId: String,
        content: ByteArray,
    ): DriveBackupFile? =
        updateFile(
            accessToken = accessToken,
            fileId = fileId,
            fileName = backupFileName,
            content = content,
            contentTypeHeader = "application/x-sqlite3",
        )

    suspend fun updateFile(
        accessToken: String,
        fileId: String,
        fileName: String,
        content: ByteArray,
        contentTypeHeader: String = "application/octet-stream",
    ): DriveBackupFile? {
        val metadata = """{"name":"$fileName"}"""
        return multipartUpload(
            url = "https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=multipart&fields=id,name,modifiedTime",
            isCreate = false,
            accessToken = accessToken,
            metadataJson = metadata,
            content = content,
            contentTypeHeader = contentTypeHeader,
        )
    }

    suspend fun downloadBackupFile(
        accessToken: String,
        fileId: String,
    ): ByteArray {
        val response =
            httpClient.get("https://www.googleapis.com/drive/v3/files/$fileId") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                parameter("alt", "media")
            }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Google API error (${response.status.value})")
        }
        return response.bodyAsBytes()
    }

    suspend fun revokeToken(token: String) {
        val form = Parameters.build { append("token", token) }.formUrlEncode().encodeToByteArray()
        runCatching {
            httpClient.post("https://oauth2.googleapis.com/revoke") {
                setBody(ByteArrayContent(form, ContentType.Application.FormUrlEncoded))
            }
        }
    }

    private suspend fun multipartUpload(
        url: String,
        isCreate: Boolean,
        accessToken: String,
        metadataJson: String,
        content: ByteArray,
        contentTypeHeader: String = "application/x-sqlite3",
    ): DriveBackupFile? {
        val boundary = "gyst_boundary_${Random.nextLong().toString().removePrefix("-")}"
        val prefix =
            buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadataJson).append("\r\n")
                append("--").append(boundary).append("\r\n")
                append("Content-Type: ").append(contentTypeHeader).append("\r\n\r\n")
            }.encodeToByteArray()
        val suffix = "\r\n--$boundary--\r\n".encodeToByteArray()
        val payload = ByteArray(prefix.size + content.size + suffix.size)
        prefix.copyInto(payload, destinationOffset = 0)
        content.copyInto(payload, destinationOffset = prefix.size)
        suffix.copyInto(payload, destinationOffset = prefix.size + content.size)
        val contentType = ContentType.parse("multipart/related; boundary=$boundary")
        try {
            val response =
                if (isCreate) {
                    httpClient.post(url) {
                        header(HttpHeaders.Authorization, "Bearer $accessToken")
                        header(HttpHeaders.Accept, "application/json")
                        setBody(ByteArrayContent(payload, contentType))
                    }
                } else {
                    httpClient.patch(url) {
                        header(HttpHeaders.Authorization, "Bearer $accessToken")
                        header(HttpHeaders.Accept, "application/json")
                        setBody(ByteArrayContent(payload, contentType))
                    }
                }
            if (!response.status.isSuccess()) {
                throw IllegalStateException("Google API error (${response.status.value})")
            }
            return runCatching {
                val item = json.decodeFromString<DriveFileItem>(response.bodyAsText())
                val id = item.id?.takeIf(String::isNotBlank) ?: return@runCatching null
                val modifiedAt = item.modifiedTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
                DriveBackupFile(id = id, modifiedAt = modifiedAt)
            }.getOrNull()
        } finally {
            payload.fill(0)
        }
    }

    companion object {
        const val DEFAULT_BACKUP_FILE_NAME = "gyst-backup.db"
        const val DEFAULT_SECRETS_BACKUP_FILE_NAME = "gyst-secrets-backup.enc"
    }
}

@Serializable
private data class UserInfoPayload(
    val name: String? = null,
    val email: String? = null,
    val picture: String? = null,
)

@Serializable
private data class DriveFileListPayload(
    val files: List<DriveFileItem> = emptyList(),
)

@Serializable
private data class DriveFileItem(
    val id: String? = null,
    val name: String? = null,
    val modifiedTime: String? = null,
)
