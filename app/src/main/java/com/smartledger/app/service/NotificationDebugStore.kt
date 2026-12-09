package com.smartledger.app.service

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
 * 内存级通知监听诊断记录（仅保留最近 40 条，不落盘，便于用户实测排查微信 / TNG / 中行通知为何未触发）。
 */
object NotificationDebugStore {
    private const val MAX_ENTRIES = 40
    private val lock = Any()

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected

    /** 开启后将临时记录手机上所有 App 弹出的通知（用于定位未知银行/电子钱包包名），默认关闭 */
    private val _captureAllApps = MutableStateFlow(false)
    val captureAllApps: StateFlow<Boolean> = _captureAllApps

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
    }

    fun record(
        packageName: String,
        title: String,
        content: String,
        outcome: String,
        matched: Boolean,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val entry = NotificationDebugEntry(
                timestampMs = timestampMs,
                packageName = packageName,
                title = title.take(120),
                content = content.take(300),
                outcome = outcome,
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
        return _entries.value.joinToString("\n---\n") { e ->
            "[${fmt.format(Date(e.timestampMs))}] ${e.packageName}\n标题: ${e.title}\n内容: ${e.content}\n结果: ${e.outcome}"
        }
    }
}
