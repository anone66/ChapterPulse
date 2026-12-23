package com.chapterpulse.player.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.chapterpulse.core.update.ReleaseInfo
import com.chapterpulse.core.update.UpdateCheckResult
import com.chapterpulse.core.update.VersionComparator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    FAILED,
}

/**
 * GitHub Releases 应用内更新器：
 * - 查询 `https://api.github.com/repos/anone66/ChapterPulse/releases/latest` 获取最新版本与 APK 资源；
 * - 支持断点/流式进度下载与取消，原子落盘至 `cacheDir/updates/`；
 * - 通过 FileProvider 安全拉起系统安装程序，自动适配 Android 8+「允许安装未知来源应用」权限引导。
 */
class AppUpdater(private val context: Context) {

    companion object {
        const val GITHUB_OWNER = "anone66"
        const val GITHUB_REPO = "ChapterPulse"
        const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_REDIRECTS = 6
    }

    suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val conn = openConnectionFollowingRedirects(
                urlString = LATEST_RELEASE_API,
                acceptHeader = "application/vnd.github+json",
                userAgent = "ChapterPulse-Android/$currentVersion",
            )
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    return@withContext UpdateCheckResult.UpToDate(
                        currentVersion = VersionComparator.normalizeVersion(currentVersion),
                        latestVersion = VersionComparator.normalizeVersion(currentVersion),
                    )
                }
                if (code !in 200..299) {
                    return@withContext UpdateCheckResult.Error("检查更新失败（HTTP $code），请稍后重试")
                }

                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(body)
                val tagName = json.optString("tag_name").trim()
                if (tagName.isEmpty()) {
                    return@withContext UpdateCheckResult.Error("未解析到有效的发布版本号")
                }

                val normalizedRemote = VersionComparator.normalizeVersion(tagName)
                val normalizedCurrent = VersionComparator.normalizeVersion(currentVersion)
                if (!VersionComparator.isNewerVersion(normalizedRemote, normalizedCurrent)) {
                    return@withContext UpdateCheckResult.UpToDate(
                        currentVersion = normalizedCurrent,
                        latestVersion = normalizedRemote,
                    )
                }

                val htmlUrl = json.optString("html_url").ifBlank { RELEASES_PAGE_URL }
                val title = json.optString("name").ifBlank { "聆章 $tagName" }
                val notes = json.optString("body").trim().ifBlank { "性能优化与问题修复。" }
                val publishedAt = json.optString("published_at")

                val assets = json.optJSONArray("assets")
                var apkUrl = ""
                var apkName = "ChapterPulse-$tagName.apk"
                var apkSize = 0L

                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url")
                            apkName = name
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }

                if (apkUrl.isBlank()) {
                    return@withContext UpdateCheckResult.Error("发现新版本 $tagName，但 Release 中暂未上传 APK 安装包")
                }

                UpdateCheckResult.UpdateAvailable(
                    ReleaseInfo(
                        tagName = tagName,
                        versionName = normalizedRemote,
                        title = title,
                        releaseNotes = notes,
                        apkDownloadUrl = apkUrl,
                        apkFileName = apkName,
                        apkSizeBytes = apkSize,
                        htmlUrl = htmlUrl,
                        publishedAt = publishedAt,
                    ),
                )
            } finally {
                conn.disconnect()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            UpdateCheckResult.Error("无法连接 GitHub Releases：${t.localizedMessage ?: "请检查网络"}")
        }
    }

    suspend fun downloadApk(
        release: ReleaseInfo,
        currentVersion: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean stale cached APKs before downloading
        updatesDir.listFiles()?.forEach { old ->
            if (old.name != release.apkFileName) {
                runCatching { old.delete() }
            }
        }

        val targetFile = File(updatesDir, release.apkFileName)
        val tmpFile = File(updatesDir, "${release.apkFileName}.tmp")
        runCatching { tmpFile.delete() }

        try {
            val conn = openConnectionFollowingRedirects(
                urlString = release.apkDownloadUrl,
                acceptHeader = "application/octet-stream",
                userAgent = "ChapterPulse-Android/$currentVersion",
            )
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("下载失败（HTTP $code）"))
                }

                val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
                var downloaded = 0L
                var lastReportTime = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportTime >= 120L) {
                                lastReportTime = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(downloaded, totalBytes.coerceAtLeast(downloaded))

                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                Result.success(targetFile)
            } finally {
                conn.disconnect()
            }
        } catch (ce: CancellationException) {
            runCatching { tmpFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            Result.failure(t)
        }
    }

    fun installApk(apkFile: File): InstallLaunchResult {
        if (!apkFile.exists()) return InstallLaunchResult.FAILED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(settingsIntent)
                InstallLaunchResult.NEEDS_PERMISSION
            }.getOrElse { InstallLaunchResult.FAILED }
        }

        return runCatching {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        }.getOrElse { InstallLaunchResult.FAILED }
    }

    fun openUrlInBrowser(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    private fun openConnectionFollowingRedirects(
        urlString: String,
        acceptHeader: String,
        userAgent: String,
    ): HttpURLConnection {
        var currentUrl = urlString
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", acceptHeader)
                setRequestProperty("User-Agent", userAgent)
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("重定向缺少目标地址")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("下载重定向次数过多")
    }
}
