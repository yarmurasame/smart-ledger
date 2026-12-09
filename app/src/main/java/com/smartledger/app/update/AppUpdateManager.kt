package com.smartledger.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.smartledger.app.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

data class RemoteUpdateInfo(
    val versionName: String,
    val versionCode: Int?,
    val apkUrl: String,
    val releaseNotes: String,
    val publishedAt: String = ""
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val info: RemoteUpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class NotConfigured(val hint: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

object AppUpdateManager {
    private const val PREF_NAME = "smart_ledger_update_prefs"
    private const val KEY_AUTO_CHECK = "auto_check_enabled"
    private const val KEY_UPDATE_SOURCE = "update_source_url"
    const val DEFAULT_UPDATE_SOURCE = "yarmurasame/smart-ledger"

    fun isAutoCheckEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_CHECK, true)
    }

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CHECK, enabled)
            .apply()
    }

    fun getUpdateSource(context: Context): String {
        val saved = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UPDATE_SOURCE, "")
            .orEmpty()
            .trim()
        return saved.ifEmpty { DEFAULT_UPDATE_SOURCE }
    }

    fun setUpdateSource(context: Context, source: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UPDATE_SOURCE, source.trim())
            .apply()
    }

    /**
     * 将用户输入归一化为实际请求 URL：
     * - 支持简写 GitHub 仓库：`owner/repo` -> `https://api.github.com/repos/owner/repo/releases/latest`
     * - 支持完整 URL（GitHub Releases API 或自定义 `version.json`）
     */
    internal fun normalizeSourceUrl(rawSource: String): String {
        val trimmed = rawSource.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        val repoMatch = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$").matchEntire(trimmed)
        if (repoMatch != null) {
            return "https://api.github.com/repos/${repoMatch.groupValues[1]}/${repoMatch.groupValues[2]}/releases/latest"
        }
        return "https://$trimmed"
    }

    internal fun isSafeHttpsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        return runCatching {
            val uri = URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun checkForUpdate(
        source: String,
        currentVersionName: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int = BuildConfig.VERSION_CODE
    ): UpdateCheckResult {
        val urlStr = normalizeSourceUrl(source)
        if (urlStr.isBlank()) {
            return UpdateCheckResult.NotConfigured("尚未配置更新源，请在设置中填写 GitHub 仓库（如 owner/repo）或 version.json 地址")
        }
        if (!isSafeHttpsUrl(urlStr)) {
            return UpdateCheckResult.Error("安全拦截：更新源仅支持 HTTPS 加密地址，已拒绝不安全的明文链接")
        }

        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json, application/json")
                setRequestProperty("User-Agent", "SmartLedger-Android/${currentVersionName}")
            }
            val code = conn.responseCode
            if (!conn.url.protocol.equals("https", ignoreCase = true)) {
                conn.disconnect()
                return UpdateCheckResult.Error("安全拦截：更新请求被重定向到非 HTTPS 地址")
            }
            if (code !in 200..299) {
                conn.disconnect()
                return UpdateCheckResult.Error("检测失败（HTTP $code），请检查更新源地址或网络连接")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()

            val info = parseUpdateInfo(body)
                ?: return UpdateCheckResult.Error("更新清单格式无效或未找到可下载的 APK 链接")
            if (!isSafeHttpsUrl(info.apkUrl)) {
                return UpdateCheckResult.Error("安全拦截：安装包下载地址不是 HTTPS 加密链接，已阻止下载")
            }

            if (isNewerVersion(info.versionName, info.versionCode, currentVersionName, currentVersionCode)) {
                UpdateCheckResult.UpdateAvailable(info)
            } else {
                UpdateCheckResult.UpToDate(currentVersionName)
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("网络检测异常：${e.message ?: "请稍后重试"}")
        }
    }

    /**
     * 同时兼容两种 JSON 格式：
     * 1) 自定义清单：`{"versionCode":3,"versionName":"1.2.0","apkUrl":"https://...","releaseNotes":"..."}`
     * 2) GitHub Releases API：`{"tag_name":"v1.2.0","body":"...","assets":[{"name":"*.apk","browser_download_url":"..."}]}`
     */
    internal fun parseUpdateInfo(rawJson: String): RemoteUpdateInfo? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null

        // 模式 1：自定义 version.json
        val customApkUrl = obj.optString("apkUrl").ifBlank { obj.optString("downloadUrl") }
        val customVersionName = obj.optString("versionName").ifBlank { obj.optString("version") }
        if (customApkUrl.isNotBlank() && customVersionName.isNotBlank()) {
            val vCode = if (obj.has("versionCode")) obj.optInt("versionCode", -1).takeIf { it > 0 } else null
            val notes = obj.optString("releaseNotes")
                .ifBlank { obj.optString("changelog") }
                .ifBlank { "发现新版本，建议更新体验最新功能。" }
            return RemoteUpdateInfo(
                versionName = customVersionName.removePrefix("v").removePrefix("V").trim(),
                versionCode = vCode,
                apkUrl = customApkUrl.trim(),
                releaseNotes = notes.trim(),
                publishedAt = obj.optString("publishedAt").trim()
            )
        }

        // 模式 2：GitHub Releases API
        val tagName = obj.optString("tag_name").trim()
        val assets = obj.optJSONArray("assets")
        if (tagName.isNotBlank() && assets != null) {
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    apkUrl = url
                    break
                }
            }
            if (apkUrl.isNotBlank()) {
                val cleanVersion = tagName.removePrefix("v").removePrefix("V").trim()
                val notes = obj.optString("body").ifBlank { "包含最新功能优化与问题修复。" }
                return RemoteUpdateInfo(
                    versionName = cleanVersion,
                    versionCode = null,
                    apkUrl = apkUrl,
                    releaseNotes = notes.trim(),
                    publishedAt = obj.optString("published_at").trim()
                )
            }
        }
        return null
    }

    internal fun isNewerVersion(
        remoteVersionName: String,
        remoteVersionCode: Int?,
        currentVersionName: String,
        currentVersionCode: Int
    ): Boolean {
        if (remoteVersionCode != null && remoteVersionCode > currentVersionCode) {
            return true
        }
        return compareSemVer(remoteVersionName, currentVersionName) > 0
    }

    internal fun compareSemVer(a: String, b: String): Int {
        val partsA = a.removePrefix("v").removePrefix("V").split(".", "-", "_")
            .mapNotNull { it.toIntOrNull() }
        val partsB = b.removePrefix("v").removePrefix("V").split(".", "-", "_")
            .mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun downloadApk(
        context: Context,
        apkUrl: String,
        versionName: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): File {
        if (!isSafeHttpsUrl(apkUrl)) {
            throw SecurityException("安全拦截：仅允许通过 HTTPS 下载安装包")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // 清理旧版本缓存 APK
        dir.listFiles()?.forEach { old -> if (old.extension == "apk") old.delete() }

        val safeVer = versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val targetFile = File(dir, "smart-ledger-$safeVer.apk")
        val tempFile = File(dir, "smart-ledger-$safeVer.apk.part")

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "SmartLedger-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (!conn.url.protocol.equals("https", ignoreCase = true)) {
                throw SecurityException("安全拦截：安装包下载被重定向到非 HTTPS 地址")
            }
            if (code !in 200..299) {
                throw IllegalStateException("下载失败（HTTP $code）")
            }
            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, totalBytes)
                    }
                    output.flush()
                }
            }
            if (tempFile.length() < 100_000L) {
                tempFile.delete()
                throw IllegalStateException("下载的文件过小，可能不是有效的 APK 安装包")
            }
            // 安全校验：确认下载的 APK 包名与当前应用完全一致，防止恶意包替换
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    tempFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(tempFile.absolutePath, 0)
            }
            if (archiveInfo == null || archiveInfo.packageName != context.packageName) {
                tempFile.delete()
                throw SecurityException("安全校验失败：下载的安装包包名不匹配，已自动删除")
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            return targetFile
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * 拉起系统安装界面。若 Android 8.0+ 尚未允许「安装未知应用」，自动跳转授权设置页并返回 false。
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        return true
    }
}
