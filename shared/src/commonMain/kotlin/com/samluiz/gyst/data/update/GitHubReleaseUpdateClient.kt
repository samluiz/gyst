package com.samluiz.gyst.data.update

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GitHubReleaseAsset(
    val name: String = "",
    @SerialName("browser_download_url")
    val downloadUrl: String = "",
)

@Serializable
data class GitHubReleaseInfo(
    @SerialName("tag_name")
    val tagName: String = "",
    @SerialName("html_url")
    val htmlUrl: String? = null,
    @SerialName("published_at")
    val publishedAt: String? = null,
    val body: String? = null,
    val assets: List<GitHubReleaseAsset> = emptyList(),
)

/**
 * Shared Ktor client for checking GitHub Releases with ETag caching to avoid hitting the
 * unauthenticated GitHub API rate limit across repeated startup checks.
 */
class GitHubReleaseUpdateClient(
    private val userAgent: String,
    private val httpClient: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 15_000
                socketTimeoutMillis = 15_000
            }
        },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var cachedEtag: String? = null
    private var cachedRelease: GitHubReleaseInfo? = null

    suspend fun fetchLatestRelease(apiUrl: String): GitHubReleaseInfo {
        val response =
            httpClient.get(apiUrl) {
                header(HttpHeaders.Accept, "application/vnd.github+json")
                header(HttpHeaders.UserAgent, userAgent)
                cachedEtag?.let { header(HttpHeaders.IfNoneMatch, it) }
            }
        if (response.status == HttpStatusCode.NotModified) {
            cachedRelease?.let { return it }
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Update API error (${response.status.value})")
        }
        val parsed = json.decodeFromString<GitHubReleaseInfo>(response.bodyAsText())
        cachedEtag = response.headers[HttpHeaders.ETag]
        cachedRelease = parsed
        return parsed
    }
}
