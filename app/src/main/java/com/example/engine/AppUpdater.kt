/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val versionTag: String,
    val normalizedVersion: String,
    val title: String,
    val changelog: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long,
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(val progress: Float, val downloadedBytes: Long, val totalBytes: Long) : DownloadState
    data class ReadyToInstall(val apkFile: File) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/**
 * Checks Cryndal Software's official GitHub Releases API for newer ButtonX APKs,
 * downloads with live progress, and launches Android's Package Installer via FileProvider.
 */
object AppUpdater {
    const val REPO_URL = "https://github.com/cryndal-software/ButtonX"
    const val WEBSITE_URL = "https://cryndal.xyz"
    const val REPORT_EMAIL = "report.cryndal@gmail.com"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/cryndal-software/ButtonX/releases/latest"

    private val ALLOWED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    suspend fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(LATEST_RELEASE_API)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "ButtonX-Updater/$currentVersion")
            }

            val code = connection.responseCode
            if (code == 404) {
                return@withContext UpdateCheckResult.UpToDate(currentVersion)
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("GitHub returned HTTP $code")
            }

            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isEmpty()) {
                return@withContext UpdateCheckResult.Error("Release tag missing")
            }

            val normalized = normalizeVersion(tagName)
            if (compareVersions(normalized, normalizeVersion(currentVersion)) <= 0) {
                return@withContext UpdateCheckResult.UpToDate(currentVersion)
            }

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val candidateUrl = asset.optString("browser_download_url", "")
                        if (isAllowedHttpsUrl(candidateUrl)) {
                            apkUrl = candidateUrl
                            apkName = name
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }
            }

            val htmlUrl = json.optString("html_url", REPO_URL).takeIf { isAllowedHttpsUrl(it) } ?: REPO_URL
            val releaseTitle = json.optString("name", "ButtonX $tagName").ifBlank { "ButtonX $tagName" }
            val changelog = json.optString("body", "Bug fixes and performance improvements.")
                .ifBlank { "Bug fixes and performance improvements." }

            UpdateCheckResult.UpdateAvailable(
                ReleaseInfo(
                    versionTag = tagName,
                    normalizedVersion = normalized,
                    title = releaseTitle,
                    changelog = changelog,
                    htmlUrl = htmlUrl,
                    apkDownloadUrl = apkUrl,
                    apkFileName = apkName,
                    apkSizeBytes = apkSize,
                )
            )
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Unable to reach update server")
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (progress: Float, downloaded: Long, total: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val downloadUrl = release.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("No APK asset attached to this release."))
        if (!isAllowedHttpsUrl(downloadUrl)) {
            return@withContext Result.failure(SecurityException("Untrusted download host."))
        }

        val targetDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.cacheDir, "updates").apply { mkdirs() }
        if (!targetDir.exists()) targetDir.mkdirs()

        val safeVersion = release.normalizedVersion.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outFile = File(targetDir, "ButtonX-$safeVersion.apk")

        var currentUrl = URL(downloadUrl)
        var redirects = 0
        var connection: HttpURLConnection? = null

        try {
            while (redirects < 5) {
                if (!isAllowedHttpsUrl(currentUrl.toString())) {
                    return@withContext Result.failure(SecurityException("Redirected to untrusted host."))
                }
                connection = (currentUrl.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 12000
                    readTimeout = 20000
                    setRequestProperty("User-Agent", "ButtonX-Updater/${BuildConfig.VERSION_NAME}")
                }
                val code = connection.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = connection.getHeaderField("Location")
                        ?: return@withContext Result.failure(IllegalStateException("Broken redirect."))
                    connection.disconnect()
                    currentUrl = URL(loc)
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("Download failed (HTTP $code)"))
                }
                break
            }

            val conn = connection ?: return@withContext Result.failure(IllegalStateException("Connection failed"))
            val totalBytes = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSizeBytes
            var downloaded = 0L

            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val progress = if (totalBytes > 0) (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else -1f
                        onProgress(progress, downloaded, totalBytes)
                    }
                    output.flush()
                }
            }

            if (outFile.length() == 0L) {
                outFile.delete()
                return@withContext Result.failure(IllegalStateException("Downloaded APK is empty."))
            }

            Result.success(outFile)
        } catch (e: Exception) {
            runCatching { if (outFile.exists()) outFile.delete() }
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(permIntent) }
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(installIntent)
            true
        }.getOrDefault(false)
    }

    fun openExternalUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openEmail(context: Context, email: String, subject: String) {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:$email")
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun isAllowedHttpsUrl(rawUrl: String): Boolean {
        return runCatching {
            val uri = Uri.parse(rawUrl)
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host?.lowercase() in ALLOWED_DOWNLOAD_HOSTS
        }.getOrDefault(false)
    }

    private fun normalizeVersion(raw: String): String {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .trim()
    }

    fun compareVersions(a: String, b: String): Int {
        val partsA = normalizeVersion(a).split('.').map { it.toIntOrNull() ?: 0 }
        val partsB = normalizeVersion(b).split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
