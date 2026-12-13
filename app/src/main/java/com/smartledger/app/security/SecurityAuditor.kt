package com.smartledger.app.security

import android.content.Context
import android.os.Build
import com.smartledger.app.service.NotificationDebugStore
import com.smartledger.app.update.AppUpdateManager
import java.io.File

enum class SecurityCheckLevel {
    PASS,
    WARN,
    RISK
}

data class SecurityCheckItem(
    val title: String,
    val detail: String,
    val level: SecurityCheckLevel
)

data class SecurityAuditReport(
    val score: Int,
    val items: List<SecurityCheckItem>
) {
    val riskCount: Int get() = items.count { it.level == SecurityCheckLevel.RISK }
    val warnCount: Int get() = items.count { it.level == SecurityCheckLevel.WARN }
}

/**
 * 纯本地运行环境与配置安全体检引擎（零联网，不外传任何设备信息）。
 */
object SecurityAuditor {
    private val knownRootPaths = listOf(
        "/system/app/Superuser.apk",
        "/sbin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/system/sd/xbin/su",
        "/su/bin/su",
        "/magisk/.core"
    )

    fun runAudit(
        context: Context,
        securityState: SecuritySettingsSnapshot,
        updateSource: String
    ): SecurityAuditReport {
        val deviceSecure = AppLockAuthenticator.isDeviceSecure(context)
        val keystoreReady = SensitiveFieldCipher.isHardwareKeystoreReady()
        val rootDetected = detectRootIndicators()
        val proxyConfigured = detectActiveHttpProxy()
        val captureAllOn = NotificationDebugStore.captureAllApps.value
        val traceNodesOn = NotificationDebugStore.traceAccessibilityNodes.value
        val isOfficialSource = updateSource.trim().equals(AppUpdateManager.DEFAULT_UPDATE_SOURCE, ignoreCase = true)

        return evaluateAuditItems(
            deviceSecure = deviceSecure,
            appLockEnabled = securityState.appLockEnabled,
            screenPrivacyEnabled = securityState.screenPrivacyEnabled,
            minimalRawStorageEnabled = securityState.minimalRawStorageEnabled,
            debugSanitizationEnabled = securityState.debugSanitizationEnabled,
            keystoreReady = keystoreReady,
            rootDetected = rootDetected,
            proxyConfigured = proxyConfigured,
            isOfficialUpdateSource = isOfficialSource,
            captureAllAppsOn = captureAllOn,
            traceAccessibilityNodesOn = traceNodesOn
        )
    }

    internal fun evaluateAuditItems(
        deviceSecure: Boolean,
        appLockEnabled: Boolean,
        screenPrivacyEnabled: Boolean,
        minimalRawStorageEnabled: Boolean,
        debugSanitizationEnabled: Boolean,
        keystoreReady: Boolean,
        rootDetected: Boolean,
        proxyConfigured: Boolean,
        isOfficialUpdateSource: Boolean,
        captureAllAppsOn: Boolean,
        traceAccessibilityNodesOn: Boolean
    ): SecurityAuditReport {
        val items = mutableListOf<SecurityCheckItem>()

        // 1. 应用隐私锁
        items += when {
            appLockEnabled && deviceSecure -> SecurityCheckItem(
                title = "应用隐私锁",
                detail = "已开启指纹/锁屏保护（后台超 30 秒自动锁定）",
                level = SecurityCheckLevel.PASS
            )
            deviceSecure -> SecurityCheckItem(
                title = "应用隐私锁",
                detail = "未开启 · 建议开启以防他人直接翻看账本",
                level = SecurityCheckLevel.WARN
            )
            else -> SecurityCheckItem(
                title = "应用隐私锁",
                detail = "手机未设置系统锁屏密码/指纹，账本缺乏访问隔离",
                level = SecurityCheckLevel.RISK
            )
        }

        // 2. 硬件密钥加密与原文留存
        items += when {
            minimalRawStorageEnabled && keystoreReady -> SecurityCheckItem(
                title = "本地硬件加密与原文最小化",
                detail = "已启用极简存储（不留短信/通知原文）+ Keystore AES-256-GCM 就绪",
                level = SecurityCheckLevel.PASS
            )
            keystoreReady -> SecurityCheckItem(
                title = "本地硬件加密",
                detail = "Android Keystore AES-256-GCM 硬件密钥就绪，新入账原文自动脱敏并加密存储",
                level = SecurityCheckLevel.PASS
            )
            else -> SecurityCheckItem(
                title = "本地硬件加密",
                detail = "系统 Keystore 暂不可用，已降级为脱敏截断存储",
                level = SecurityCheckLevel.WARN
            )
        }

        // 3. 防截屏与防点击劫持
        items += if (screenPrivacyEnabled) {
            SecurityCheckItem(
                title = "防截屏与防悬浮窗劫持",
                detail = "FLAG_SECURE 防截屏与防点击劫持（filterTouchesWhenObscured）均已生效",
                level = SecurityCheckLevel.PASS
            )
        } else {
            SecurityCheckItem(
                title = "防截屏与防悬浮窗劫持",
                detail = "防点击劫持已生效；防截屏当前关闭（如需防录屏可开启）",
                level = SecurityCheckLevel.WARN
            )
        }

        // 4. 运行环境完整性（Root / 测试系统）
        items += if (!rootDetected) {
            SecurityCheckItem(
                title = "系统运行环境",
                detail = "未检测到 Root / su 提权痕迹，系统沙盒隔离正常",
                level = SecurityCheckLevel.PASS
            )
        } else {
            SecurityCheckItem(
                title = "系统运行环境",
                detail = "检测到设备存在 Root 或测试构建特征，请勿授予不可信应用 Root 权限",
                level = SecurityCheckLevel.RISK
            )
        }

        // 5. 网络代理 / 抓包环境检测
        items += if (!proxyConfigured) {
            SecurityCheckItem(
                title = "网络传输与代理检测",
                detail = "未检测到系统 HTTP 代理，且已强制公开 HTTPS 与拒绝用户自签证书",
                level = SecurityCheckLevel.PASS
            )
        } else {
            SecurityCheckItem(
                title = "网络传输与代理检测",
                detail = "检测到当前系统启用了代理（若为自用梯子属正常，否则请警惕抓包）",
                level = SecurityCheckLevel.WARN
            )
        }

        // 6. 自动更新源与强校验
        items += if (isOfficialUpdateSource) {
            SecurityCheckItem(
                title = "更新源与安装包验签",
                detail = "使用官方 GitHub 源，强制 SHA-256 + 域名白名单 + 签名指纹一致 + 防降级",
                level = SecurityCheckLevel.PASS
            )
        } else {
            SecurityCheckItem(
                title = "更新源与安装包验签",
                detail = "当前为自定义更新源，请确保来源完全可信（已强制 SHA-256 与同签名校验）",
                level = SecurityCheckLevel.WARN
            )
        }

        // 7. 诊断脱敏与排障开关
        items += when {
            !debugSanitizationEnabled -> SecurityCheckItem(
                title = "日志脱敏与排障状态",
                detail = "诊断日志脱敏已关闭，排障结束后请及时重新打开",
                level = SecurityCheckLevel.RISK
            )
            captureAllAppsOn || traceAccessibilityNodesOn -> SecurityCheckItem(
                title = "日志脱敏与排障状态",
                detail = "临时排障采集正在运行（将在 10 分钟后自动关闭并清理）",
                level = SecurityCheckLevel.WARN
            )
            else -> SecurityCheckItem(
                title = "日志脱敏与排障状态",
                detail = "诊断日志默认全脱敏，排障开关均处于关闭状态",
                level = SecurityCheckLevel.PASS
            )
        }

        var penalty = 0
        for (item in items) {
            penalty += when (item.level) {
                SecurityCheckLevel.PASS -> 0
                SecurityCheckLevel.WARN -> 8
                SecurityCheckLevel.RISK -> 18
            }
        }
        val score = (100 - penalty).coerceIn(0, 100)

        return SecurityAuditReport(score = score, items = items)
    }

    private fun detectRootIndicators(): Boolean {
        val testKeys = Build.TAGS?.contains("test-keys", ignoreCase = true) == true
        if (testKeys) return true
        return knownRootPaths.any { path ->
            runCatching { File(path).exists() }.getOrDefault(false)
        }
    }

    private fun detectActiveHttpProxy(): Boolean {
        val host = System.getProperty("http.proxyHost")?.trim().orEmpty()
        val httpsHost = System.getProperty("https.proxyHost")?.trim().orEmpty()
        return host.isNotEmpty() || httpsHost.isNotEmpty()
    }
}
