package com.smartledger.app.service

import android.os.Handler
import android.os.Looper
import com.smartledger.app.security.PrivacySanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotificationDebugEntry(
    val timestampMs: Long,
    val packageName: String,
    val title: String,
    val content: String,
    val outcome: String,
    val matched: Boolean
)

/**
 * 内存级通知监听诊断记录（仅保留最近 40 条，不落盘，默认开启敏感字段脱敏保护；
 * 临时排障开关 10 分钟后自动关闭并清理，防止忘记关闭导致长期过度监听）。
 */
object NotificationDebugStore {
    private const val MAX_ENTRIES = 40
    private const val TEMP_DEBUG_AUTO_OFF_MS = 10 * 60 * 1000L
    private val lock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var captureAllAutoOffTask: Runnable? = null
    private var traceNodesAutoOffTask: Runnable? = null

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected

    /** 开启后将临时记录手机上所有 App 弹出的通知（用于定位未知银行/电子钱包包名），默认关闭 */
    private val _captureAllApps = MutableStateFlow(false)
    val captureAllApps: StateFlow<Boolean> = _captureAllApps

    /** 开启后将临时记录监控支付 App 的无障碍页面节点快照（仅内存，用于排查微信/支付宝新版页面结构），默认关闭 */
    private val _traceAccessibilityNodes = MutableStateFlow(false)
    val traceAccessibilityNodes: StateFlow<Boolean> = _traceAccessibilityNodes

    /** 默认开启：对诊断日志中的银行卡号、手机号、余额、邮箱做自动掩码脱敏 */
    private val _sanitizationEnabled = MutableStateFlow(true)
    val sanitizationEnabled: StateFlow<Boolean> = _sanitizationEnabled

    private val _entries = MutableStateFlow<List<NotificationDebugEntry>>(emptyList())
    val entries: StateFlow<List<NotificationDebugEntry>> = _entries

    fun setServiceConnected(connected: Boolean) {
        _serviceConnected.value = connected
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun setCaptureAllApps(enabled: Boolean) {
        _captureAllApps.value = enabled
        runCatching {
            captureAllAutoOffTask?.let { mainHandler.removeCallbacks(it) }
            captureAllAutoOffTask = null
            if (enabled) {
                val task = Runnable {
                    _captureAllApps.value = false
                    clear()
                }
                captureAllAutoOffTask = task
                mainHandler.postDelayed(task, TEMP_DEBUG_AUTO_OFF_MS)
            }
        }
    }

    fun setTraceAccessibilityNodes(enabled: Boolean) {
        _traceAccessibilityNodes.value = enabled
        runCatching {
            traceNodesAutoOffTask?.let { mainHandler.removeCallbacks(it) }
            traceNodesAutoOffTask = null
            if (enabled) {
                val task = Runnable {
                    _traceAccessibilityNodes.value = false
                }
                traceNodesAutoOffTask = task
                mainHandler.postDelayed(task, TEMP_DEBUG_AUTO_OFF_MS)
            }
        }
    }

    fun setSanitizationEnabled(enabled: Boolean) {
        _sanitizationEnabled.value = enabled
    }

    fun record(
        packageName: String,
        title: String,
        content: String,
        outcome: String,
        matched: Boolean,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val shouldMask = _sanitizationEnabled.value
        val safeTitle = if (shouldMask) PrivacySanitizer.sanitizeLogText(title) else title
        val safeContent = if (shouldMask) PrivacySanitizer.sanitizeLogText(content) else content
        val safeOutcome = if (shouldMask) PrivacySanitizer.sanitizeLogText(outcome) else outcome
        synchronized(lock) {
            val entry = NotificationDebugEntry(
                timestampMs = timestampMs,
                packageName = packageName,
                title = safeTitle.take(120),
                content = safeContent.take(300),
                outcome = safeOutcome,
                matched = matched
            )
            val updated = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
            _entries.value = updated
        }
    }

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
        }
    }

    fun exportAsText(): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
        val shouldMask = _sanitizationEnabled.value
        return _entries.value.joinToString("\n---\n") { e ->
            val t = if (shouldMask) PrivacySanitizer.sanitizeLogText(e.title) else e.title
            val c = if (shouldMask) PrivacySanitizer.sanitizeLogText(e.content) else e.content
            val o = if (shouldMask) PrivacySanitizer.sanitizeLogText(e.outcome) else e.outcome
            "[${fmt.format(Date(e.timestampMs))}] ${e.packageName}\n标题: $t\n内容: $c\n结果: $o"
        }
    }
}
