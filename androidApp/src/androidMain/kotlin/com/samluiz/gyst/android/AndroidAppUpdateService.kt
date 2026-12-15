package com.samluiz.gyst.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.time.Clock

private const val DEFAULT_UPDATE_API_URL = "https://api.github.com/repos/samluiz/gyst/releases/latest"
private const val PLAY_STORE_PACKAGE = "com.android.vending"

class AndroidAppUpdateService(
    private val context: Context,
    private val releaseClient: GitHubReleaseUpdateClient = GitHubReleaseUpdateClient(userAgent = "gyst-android-updater"),
) : AppUpdateService {
    private var downloadedApk: File? = null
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
                val installedFromPlayStore = isInstalledFromPlayStore()
                val asset = if (installedFromPlayStore) null else pickAndroidAsset(release.assets)
                val playStoreUrl = "https://play.google.com/store/apps/details?id=${context.packageName}"
                val isUpdateAvailable =
                    latestVersion.isNotBlank() &&
                        compareSemVer(latestVersion, BuildInfo.VERSION_NAME) > 0

                val resolvedLatest = latestVersion.ifBlank { null }
                val previousLatest = internal.value.latestVersion
                if (resolvedLatest != previousLatest || !isUpdateAvailable) {
                    downloadedApk?.let { cached -> runCatching { cached.delete() } }
                    downloadedApk = null
                }

                internal.update {
                    val versionChanged = resolvedLatest != it.latestVersion || !isUpdateAvailable
                    it.copy(
                        isChecking = false,
                        latestVersion = resolvedLatest,
                        isUpdateAvailable = isUpdateAvailable,
                        isUpdateDownloaded = if (versionChanged) false else it.isUpdateDownloaded,
                        downloadUrl = if (installedFromPlayStore) playStoreUrl else (asset?.first ?: releasePageUrl),
                        downloadName = if (installedFromPlayStore) null else asset?.second,
                        releasePageUrl = if (installedFromPlayStore) playStoreUrl else releasePageUrl,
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
        if (internal.value.isDownloading) return

        if (isInstalledFromPlayStore()) {
            openPlayStoreListing()
            return
        }

        downloadedApk?.takeIf(File::isFile)?.let { apk ->
            launchInstaller(apk)
            return
        }

        val update = state.value
        val url = update.downloadUrl ?: update.releasePageUrl ?: return
        if (update.downloadName?.endsWith(".apk", ignoreCase = true) != true || !url.startsWith("https://")) {
            openExternalUrl(url)
            return
        }

        internal.update {
            it.copy(
                isDownloading = true,
                downloadProgressPercent = 0,
                isUpdateDownloaded = false,
                requiresInstallPermission = false,
                lastError = null,
            )
        }
        val result =
            withContext(Dispatchers.IO) {
                runCatching {
                    downloadAndVerifyApk(
                        url = url,
                        version = update.latestVersion.orEmpty(),
                    )
                }
            }
        result.onSuccess { apk ->
            downloadedApk = apk
            internal.update {
                it.copy(
                    isDownloading = false,
                    downloadProgressPercent = 100,
                    isUpdateDownloaded = true,
                    lastError = null,
                )
            }
            launchInstaller(apk)
        }.onFailure { error ->
            internal.update {
                it.copy(
                    isDownloading = false,
                    downloadProgressPercent = null,
                    isUpdateDownloaded = false,
                    lastError = error.message ?: "Update download failed",
                )
            }
        }
    }

    private fun isInstalledFromPlayStore(): Boolean =
        runCatching {
            val pm = context.packageManager
            val installer =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pm.getInstallSourceInfo(context.packageName).installingPackageName
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstallerPackageName(context.packageName)
                }
            installer == PLAY_STORE_PACKAGE
        }.getOrDefault(false)

    private suspend fun openPlayStoreListing() {
        withContext(Dispatchers.Main) {
            val marketIntent =
                Intent(Intent.ACTION_VIEW, "market://details?id=${context.packageName}".toUri()).apply {
                    setPackage(PLAY_STORE_PACKAGE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            runCatching {
                context.startActivity(marketIntent)
            }.onFailure {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        "https://play.google.com/store/apps/details?id=${context.packageName}".toUri(),
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }
    }

    private suspend fun openExternalUrl(url: String) {
        withContext(Dispatchers.Main) {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
    }

    private suspend fun launchInstaller(apk: File) {
        withContext(Dispatchers.Main) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                internal.update { it.copy(requiresInstallPermission = true) }
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        "package:${context.packageName}".toUri(),
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
                return@withContext
            }

            internal.update { it.copy(requiresInstallPermission = false) }
            val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, APK_MIME_TYPE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
            )
        }
    }

    private fun downloadAndVerifyApk(
        url: String,
        version: String,
    ): File {
        check(version.isNotBlank()) { "Update version is missing" }
        val updateDirectory = File(context.cacheDir, "updates")
        check(updateDirectory.isDirectory || updateDirectory.mkdirs()) { "Could not create the update directory" }
        val target = File(updateDirectory, "gyst-update.apk")
        val partial = File(updateDirectory, "${target.name}.part")
        partial.delete()

        try {
            downloadFile(url, partial)
            check(partial.length() > 0L) { "Downloaded update is empty" }
            verifyApk(partial)
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) { "Could not finalize downloaded update" }
            return target
        } catch (error: Throwable) {
            partial.delete()
            throw error
        }
    }

    private fun downloadFile(
        url: String,
        destination: File,
    ) {
        val connection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept", APK_MIME_TYPE)
                setRequestProperty("User-Agent", "gyst-android-updater")
            }
        try {
            val code = connection.responseCode
            check(code in 200..299) { "Update download failed ($code)" }
            val totalBytes = connection.contentLengthLong.takeIf { it > 0L }
            check(totalBytes == null || totalBytes <= MAX_APK_BYTES) { "Update file is unexpectedly large" }
            var downloadedBytes = 0L
            var lastProgress = -1
            connection.inputStream.buffered().use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloadedBytes += count
                        check(downloadedBytes <= MAX_APK_BYTES) { "Update file is unexpectedly large" }
                        val progress = totalBytes?.let { ((downloadedBytes * 100L) / it).toInt().coerceIn(0, 99) }
                        if (progress != null && progress != lastProgress) {
                            lastProgress = progress
                            internal.update { it.copy(downloadProgressPercent = progress) }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun verifyApk(apk: File) {
        val packageManager = context.packageManager
        val flags = signingCertificateFlags()

        @Suppress("DEPRECATION")
        val archive =
            packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
                ?: error("Downloaded file is not a valid APK")
        check(archive.packageName == context.packageName) { "Update package does not match Gyst" }
        check(compareSemVer(archive.versionName.orEmpty(), BuildInfo.VERSION_NAME) > 0) {
            "Downloaded APK is not newer than the installed version"
        }
        @Suppress("DEPRECATION")
        val installed = packageManager.getPackageInfo(context.packageName, flags)
        check(signingDigests(archive) == signingDigests(installed)) { "Update signature does not match Gyst" }
    }

    private fun signingCertificateFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun signingDigests(info: PackageInfo): Set<String> {
        @Suppress("DEPRECATION")
        val signatures =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = requireNotNull(info.signingInfo) { "APK signing information is missing" }
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            } else {
                info.signatures.orEmpty()
            }
        return signatures
            .map { signature ->
                MessageDigest.getInstance("SHA-256")
                    .digest(signature.toByteArray())
                    .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
            }.toSet()
            .also { check(it.isNotEmpty()) { "APK signing certificate is missing" } }
    }

    private fun resolveUpdateApiUrl(): String = BuildInfo.UPDATE_API_URL.ifBlank { DEFAULT_UPDATE_API_URL }

    private fun pickAndroidAsset(assets: List<GitHubReleaseAsset>): Pair<String, String>? {
        val asset =
            assets.firstOrNull { item ->
                item.name.endsWith(".apk", ignoreCase = true) && item.downloadUrl.startsWith("https://")
            } ?: return null
        return asset.downloadUrl to asset.name
    }
}

private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
private const val MAX_APK_BYTES = 250L * 1024L * 1024L
