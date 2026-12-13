package com.smartledger.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.smartledger.app.BuildConfig
import com.smartledger.app.security.PrivacySanitizer
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class RemoteUpdateInfo(
    val versionName: String,
    val versionCode: Int?,
    val apkUrl: String,
    val releaseNotes: String,
    val publishedAt: String = "",
    val sha256: String? = null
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

    private const val MAX_REDIRECTS = 5
    private const val MAX_METADATA_BYTES = 512 * 1024 // 512 KB 清单上限
    private const val MAX_APK_BYTES = 80L * 1024L * 1024L // 80 MB 安装包体积上限
    private val sha256ExactRegex = Regex("^[0-9a-fA-F]{64}$")
    private val sha256InBodyRegex = Regex("(?i)sha-?256\\s*[:：=]\\s*`?([0-9a-f]{64})`?")
    private val githubAllowedHosts = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    fun cleanupOldUpdateFiles(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, "updates")
            if (dir.exists()) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && (file.extension == "apk" || file.extension == "part")) {
                        file.delete()
                    }
                }
            }
        }
    }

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
        return PrivacySanitizer.isSafePublicHttpsUrl(rawUrl)
    }

    internal fun isGitHubRepoSource(rawSource: String): Boolean {
        val trimmed = rawSource.trim()
        if (Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$").matches(trimmed)) return true
        return runCatching {
            val host = URI(trimmed).host?.lowercase(Locale.ROOT).orEmpty()
            host == "api.github.com" || host == "github.com"
        }.getOrDefault(false)
    }

    internal fun isAllowedGitHubDownloadUrl(rawUrl: String): Boolean {
        if (!isSafeHttpsUrl(rawUrl)) return false
        return runCatching {
            val host = URI(rawUrl.trim()).host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
            host in githubAllowedHosts || host.endsWith(".githubusercontent.com")
        }.getOrDefault(false)
    }

    internal fun normalizeSha256(raw: String?): String? {
        val cleaned = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return cleaned.takeIf { sha256ExactRegex.matches(it) }
    }

    internal fun extractSha256FromNotes(notes: String): String? {
        val match = sha256InBodyRegex.find(notes) ?: return null
        return normalizeSha256(match.groupValues[1])
    }

    /**
     * 手动跟随 HTTPS 重定向（最多 5 跳），每一跳都强制校验公开 HTTPS 地址，
     * 若启用 GitHub 源锁定，还会要求每一跳目标均属于 GitHub 官方下载域。
     */
    private fun openValidatedHttpsConnection(
        initialUrl: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        enforceGitHubHosts: Boolean = false
    ): Pair<HttpURLConnection, Int> {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!isSafeHttpsUrl(currentUrl)) {
                throw SecurityException("安全拦截：请求地址非安全公开 HTTPS（拒绝明文或内网地址）")
            }
            if (enforceGitHubHosts && !isAllowedGitHubDownloadUrl(currentUrl)) {
                throw SecurityException("安全拦截：安装包下载被重定向到非 GitHub 官方域名，已中止")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (location.isBlank()) {
                    throw SecurityException("安全拦截：服务端返回空重定向目标")
                }
                val resolved = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                    ?: throw SecurityException("安全拦截：非法重定向地址")
                currentUrl = resolved
                continue
            }
            if (!conn.url.protocol.equals("https", ignoreCase = true) || !isSafeHttpsUrl(conn.url.toString())) {
                conn.disconnect()
                throw SecurityException("安全拦截：连接被重定向到不安全地址")
            }
            if (enforceGitHubHosts && !isAllowedGitHubDownloadUrl(conn.url.toString())) {
                conn.disconnect()
                throw SecurityException("安全拦截：最终下载地址不属于 GitHub 官方域名")
            }
            return conn to code
        }
        throw SecurityException("安全拦截：重定向次数超过上限（$MAX_REDIRECTS 次）")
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
            return UpdateCheckResult.Error("安全拦截：更新源仅支持公开 HTTPS 加密地址，已拒绝明文或局域网链接")
        }

        var conn: HttpURLConnection? = null
        return try {
            val pair = openValidatedHttpsConnection(
                initialUrl = urlStr,
                headers = mapOf(
                    "Accept" to "application/vnd.github+json, application/json",
                    "User-Agent" to "SmartLedger-Android/${currentVersionName}"
                ),
                connectTimeoutMs = 10_000,
                readTimeoutMs = 12_000
            )
            conn = pair.first
            val code = pair.second
            if (code !in 200..299) {
                return UpdateCheckResult.Error("检测失败（HTTP $code），请检查更新源地址或网络连接")
            }
            val body = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > MAX_METADATA_BYTES) {
                        throw SecurityException("安全拦截：更新清单响应体过大")
                    }
                    out.write(buf, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }

            val info = parseUpdateInfo(body)
                ?: return UpdateCheckResult.Error("更新清单格式无效或未找到可下载的 APK 链接")
            if (!isSafeHttpsUrl(info.apkUrl)) {
                return UpdateCheckResult.Error("安全拦截：安装包下载地址不是安全的公开 HTTPS 链接，已阻止下载")
            }
            if (isGitHubRepoSource(source) && !isAllowedGitHubDownloadUrl(info.apkUrl)) {
                return UpdateCheckResult.Error("安全拦截：GitHub 更新源返回了非官方域名下载链接，已阻止")
            }
            if (normalizeSha256(info.sha256) == null) {
                return UpdateCheckResult.Error("安全拦截：远端版本缺少 SHA-256 完整性摘要，已拒绝不安全更新")
            }

            if (isNewerVersion(info.versionName, info.versionCode, currentVersionName, currentVersionCode)) {
                UpdateCheckResult.UpdateAvailable(info)
            } else {
                UpdateCheckResult.UpToDate(currentVersionName)
            }
        } catch (e: SecurityException) {
            UpdateCheckResult.Error(e.message ?: "安全拦截：更新请求未通过校验")
        } catch (e: Exception) {
            UpdateCheckResult.Error("网络检测异常：${e.message ?: "请稍后重试"}")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * 同时兼容两种 JSON 格式：
     * 1) 自定义清单：`{"versionCode":3,"versionName":"1.2.0","apkUrl":"https://...","sha256":"...","releaseNotes":"..."}`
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
            val sha = normalizeSha256(obj.optString("sha256").ifBlank { obj.optString("apkSha256") })
                ?: extractSha256FromNotes(notes)
            return RemoteUpdateInfo(
                versionName = customVersionName.removePrefix("v").removePrefix("V").trim(),
                versionCode = vCode,
                apkUrl = customApkUrl.trim(),
                releaseNotes = notes.trim(),
                publishedAt = obj.optString("publishedAt").trim(),
                sha256 = sha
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
                    publishedAt = obj.optString("published_at").trim(),
                    sha256 = extractSha256FromNotes(notes)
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
        expectedSha256: String? = null,
        expectedSource: String = DEFAULT_UPDATE_SOURCE,
        requireSha256: Boolean = true,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): File {
        if (!isSafeHttpsUrl(apkUrl)) {
            throw SecurityException("安全拦截：仅允许通过公开 HTTPS 地址下载安装包")
        }
        val enforceGitHub = isGitHubRepoSource(expectedSource)
        if (enforceGitHub && !isAllowedGitHubDownloadUrl(apkUrl)) {
            throw SecurityException("安全拦截：GitHub 源仅允许从 GitHub 官方域名下载安装包")
        }
        val normalizedExpected = normalizeSha256(expectedSha256)
        if (requireSha256 && normalizedExpected == null) {
            throw SecurityException("安全拦截：缺少有效的 SHA-256 完整性摘要，已拒绝下载安装包")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // 清理旧版本缓存 APK 与残余分片
        dir.listFiles()?.forEach { old ->
            if (old.extension == "apk" || old.extension == "part") old.delete()
        }

        val safeVer = versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val targetFile = File(dir, "smart-ledger-$safeVer.apk")
        val tempFile = File(dir, "smart-ledger-$safeVer.apk.part")

        var conn: HttpURLConnection? = null
        try {
            val pair = openValidatedHttpsConnection(
                initialUrl = apkUrl,
                headers = mapOf("User-Agent" to "SmartLedger-Android/${BuildConfig.VERSION_NAME}"),
                connectTimeoutMs = 15_000,
                readTimeoutMs = 30_000,
                enforceGitHubHosts = enforceGitHub
            )
            conn = pair.first
            val code = pair.second
            if (code !in 200..299) {
                throw IllegalStateException("下载失败（HTTP $code）")
            }
            val totalBytes = conn.contentLengthLong
            if (totalBytes > MAX_APK_BYTES) {
                throw SecurityException("安全拦截：安装包体积超过 80MB 安全上限")
            }
            var downloaded = 0L
            val shaDigest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        downloaded += read
                        if (downloaded > MAX_APK_BYTES) {
                            throw SecurityException("安全拦截：安装包下载流超过 80MB 上限，已中止")
                        }
                        output.write(buffer, 0, read)
                        shaDigest.update(buffer, 0, read)
                        onProgress(downloaded, totalBytes)
                    }
                    output.flush()
                }
            }
            if (tempFile.length() < 100_000L) {
                tempFile.delete()
                throw IllegalStateException("下载的文件过小，可能不是有效的 APK 安装包")
            }

            // 1. 校验安装包 SHA-256 完整性摘要
            if (normalizedExpected != null) {
                val actualSha = shaDigest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(normalizedExpected, ignoreCase = true)) {
                    tempFile.delete()
                    throw SecurityException("安全校验失败：安装包 SHA-256 校验不一致，文件可能被篡改，已自动删除")
                }
            }

            // 2. 校验 APK 包名、防降级版本号以及与当前应用一致的签名证书指纹
            verifyDownloadedApk(context, tempFile)

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            return targetFile
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    private fun verifyDownloadedApk(context: Context, apkFile: File) {
        val pm = context.packageManager
        val archiveInfo = readPackageArchiveWithCerts(pm, apkFile.absolutePath)
            ?: throw SecurityException("安全校验失败：无法解析安装包信息，已自动删除")

        if (archiveInfo.packageName != context.packageName) {
            throw SecurityException("安全校验失败：安装包应用包名不匹配，已自动删除")
        }

        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }
        if (archiveVersionCode < BuildConfig.VERSION_CODE.toLong()) {
            throw SecurityException("安全校验失败：检测到旧版本降级包（vCode=$archiveVersionCode），已拦截安装")
        }

        val installedCerts = readInstalledCertFingerprints(pm, context.packageName)
        val archiveCerts = extractCertFingerprints(archiveInfo)
        if (installedCerts.isNotEmpty() && (archiveCerts.isEmpty() || archiveCerts != installedCerts)) {
            throw SecurityException("安全校验失败：安装包签名证书与当前应用不一致，已拦截并自动删除")
        }
    }

    private fun readPackageArchiveWithCerts(pm: PackageManager, apkPath: String): PackageInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val modern = pm.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
            if (modern != null && extractCertFingerprints(modern).isNotEmpty()) return modern
            @Suppress("DEPRECATION")
            return pm.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNATURES.toLong())
            ) ?: modern
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            val modern = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
            if (modern != null && extractCertFingerprints(modern).isNotEmpty()) return modern
        }
        @Suppress("DEPRECATION")
        return pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
    }

    private fun readInstalledCertFingerprints(pm: PackageManager, packageName: String): Set<String> {
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return emptySet()
        return extractCertFingerprints(info)
    }

    private fun extractCertFingerprints(info: PackageInfo): Set<String> {
        val rawSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            val modernSigs = when {
                signingInfo == null -> null
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                else -> signingInfo.signingCertificateHistory
            }
            @Suppress("DEPRECATION")
            modernSigs?.takeIf { it.isNotEmpty() } ?: info.signatures
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        if (rawSigs.isNullOrEmpty()) return emptySet()
        return rawSigs.map { sig ->
            val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        }.toSet()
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
