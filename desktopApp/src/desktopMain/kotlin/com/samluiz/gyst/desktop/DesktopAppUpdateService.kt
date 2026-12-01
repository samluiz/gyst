package com.samluiz.gyst.desktop

import com.samluiz.gyst.app.BuildInfo
import com.samluiz.gyst.data.update.GitHubReleaseAsset
import com.samluiz.gyst.data.update.GitHubReleaseUpdateClient
import com.samluiz.gyst.domain.service.AppUpdateService
import com.samluiz.gyst.domain.service.AppUpdateState
import com.samluiz.gyst.domain.service.compareSemVer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI
import kotlin.time.Clock

private const val DEFAULT_UPDATE_API_URL = "https://api.github.com/repos/samluiz/gyst/releases/latest"

class DesktopAppUpdateService(
    private val releaseClient: GitHubReleaseUpdateClient = GitHubReleaseUpdateClient(userAgent = "gyst-desktop-updater"),
) : AppUpdateService {
    private val internal =
        MutableStateFlow(
            AppUpdateState(
                isAvailable = true,
                currentVersion = BuildInfo.VERSION_NAME,
            ),
        )
    override val state: StateFlow<AppUpdateState> = internal.asStateFlow()

    override suspend fun checkForUpdates(silent: Boolean) {
        if (internal.value.isChecking) return
        internal.update { it.copy(isChecking = true, lastError = null) }
        withContext(Dispatchers.IO) {
            runCatching {
                val release = releaseClient.fetchLatestRelease(resolveUpdateApiUrl())
                val latestVersion = release.tagName.removePrefix("v")
                val releasePageUrl = release.htmlUrl?.takeIf(String::isNotBlank)
                val publishedAt = release.publishedAt?.takeIf(String::isNotBlank)
                val notes = release.body?.takeIf(String::isNotBlank)
                val asset = pickDesktopAsset(release.assets)
                val isUpdateAvailable =
                    latestVersion.isNotBlank() &&
                        compareSemVer(latestVersion, BuildInfo.VERSION_NAME) > 0
                internal.update {
                    it.copy(
                        isChecking = false,
                        latestVersion = latestVersion.ifBlank { null },
                        isUpdateAvailable = isUpdateAvailable,
                        downloadUrl = asset?.first ?: releasePageUrl,
                        downloadName = asset?.second,
                        releasePageUrl = releasePageUrl,
                        releasedAtIso = publishedAt,
                        lastCheckedAtIso = Clock.System.now().toString(),
                        notes = notes,
                        lastError = null,
                    )
                }
            }.onFailure { error ->
                internal.update {
                    it.copy(
                        isChecking = false,
                        lastCheckedAtIso = Clock.System.now().toString(),
                        lastError = if (silent) null else (error.message ?: "Update check failed"),
                    )
                }
            }
        }
    }

    override suspend fun startUpdate() {
        val url = state.value.downloadUrl ?: state.value.releasePageUrl ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI(url))
                } else {
                    error("Opening browser is not supported on this desktop environment")
                }
            }.onFailure { error ->
                internal.update { it.copy(lastError = error.message ?: "Failed to open update link") }
            }
        }
    }

    private fun resolveUpdateApiUrl(): String = BuildInfo.UPDATE_API_URL.ifBlank { DEFAULT_UPDATE_API_URL }

    private fun pickDesktopAsset(assets: List<GitHubReleaseAsset>): Pair<String, String>? {
        val os = System.getProperty("os.name").lowercase()
        val scored =
            assets.mapNotNull { asset ->
                val name = asset.name.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val url = asset.downloadUrl.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val score =
                    when {
                        os.contains("win") && name.endsWith(".msi", true) -> 100
                        os.contains("win") && name.endsWith(".exe", true) -> 90
                        os.contains("win") && name.contains("windows-portable", true) -> 80
                        os.contains("linux") && name.endsWith(".deb", true) -> 100
                        os.contains("linux") && name.contains("linux-portable", true) -> 80
                        os.contains("mac") && name.endsWith(".dmg", true) -> 100
                        os.contains("mac") && name.contains("macos-portable", true) -> 80
                        else -> 0
                    }
                if (score <= 0 || !url.startsWith("https://")) return@mapNotNull null
                Triple(url, name, score)
            }
        val best = scored.maxByOrNull { it.third } ?: return null
        return best.first to best.second
    }
}
