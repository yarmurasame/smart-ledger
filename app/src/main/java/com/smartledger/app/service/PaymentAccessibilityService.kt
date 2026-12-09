package com.smartledger.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.smartledger.app.SmartLedgerApp
import com.smartledger.app.data.repository.IngestStatus
import com.smartledger.app.domain.parser.NotificationParser
import com.smartledger.app.domain.parser.PaymentAccessibilityParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 无障碍读屏自动记账服务：
 * 仅在监控的支付 App（微信/小程序、支付宝、TNG、中国银行）处于前台时扫描窗口文字，
 * 识别到「支付成功」页面后自动入账，专门补齐微信小程序付款不弹通知栏的缺口。
 */
class PaymentAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var debounceJob: Job? = null

    /** 90 秒内防重缓存：避免支付成功页动画刷新或切回前台时重复写入 */
    private val recentCaptured = LinkedHashMap<String, Long>()
    private val recentLock = Any()

    override fun onServiceConnected() {
        super.onServiceConnected()
        NotificationDebugStore.setAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return

        // 严格隔离隐私：只处理监控的 4 类支付 App，其他应用直接返回
        if (!NotificationParser.isWatchedPackage(pkg)) return

        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(320L)
            inspectActiveWindow(pkg)
        }
    }

    private suspend fun inspectActiveWindow(eventPkg: String) {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return

        val actualPkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: eventPkg
        if (!NotificationParser.isWatchedPackage(actualPkg)) {
            return
        }

        val texts = mutableListOf<String>()
        collectVisibleTexts(root, texts, depth = 0)
        if (texts.isEmpty()) return

        val result = PaymentAccessibilityParser.parseWithReason(
            packageName = actualPkg,
            screenTexts = texts,
            timestamp = System.currentTimeMillis()
        )
        val parsed = result.transaction ?: return

        // 服务层短时间窗口防重（防止同一个支付成功页内容微变反复触发）
        val cooldownKey = "${parsed.source.name}|${parsed.amountCents}|${parsed.counterparty.trim()}"
        val now = System.currentTimeMillis()
        synchronized(recentLock) {
            val iter = recentCaptured.entries.iterator()
            while (iter.hasNext()) {
                if (now - iter.next().value > COOLDOWN_MS) iter.remove()
            }
            val lastTs = recentCaptured[cooldownKey]
            if (lastTs != null && now - lastTs <= COOLDOWN_MS) {
                return
            }
            recentCaptured[cooldownKey] = now
        }

        val app = application as? SmartLedgerApp ?: return
        val status = app.repository.ingestParsed(parsed, checkBudget = true)
        val outcomeText = when (status) {
            IngestStatus.INSERTED -> "已入账（无障碍读屏）：${parsed.counterparty} ¥${parsed.amountCents / 100.0}"
            IngestStatus.INSERTED_EXCLUDED -> "已入账（无障碍读屏·规则排除）：${parsed.counterparty}"
            IngestStatus.PENDING_DUPLICATE -> "疑似重复待确认（无障碍读屏）：${parsed.counterparty}"
            IngestStatus.SKIPPED_DUPLICATE -> "重复跳过（无障碍读屏）"
            IngestStatus.DROPPED_BY_RULE -> "规则直接忽略（无障碍读屏）"
        }
        NotificationDebugStore.record(
            packageName = "$actualPkg [无障碍读屏]",
            title = "支付成功页自动识别",
            content = texts.take(10).joinToString(" | "),
            outcome = outcomeText,
            matched = true
        )
    }

    private fun collectVisibleTexts(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int
    ) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_TEXT_NODES) return
        if (!node.isVisibleToUser) return

        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            out.add(text)
        } else if (!desc.isNullOrEmpty() && desc.length <= 40) {
            out.add(desc)
        }

        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_TEXT_NODES) break
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            }
            if (child != null) {
                collectVisibleTexts(child, out, depth + 1)
            }
        }
    }

    override fun onInterrupt() {
        debounceJob?.cancel()
    }

    override fun onDestroy() {
        NotificationDebugStore.setAccessibilityConnected(false)
        debounceJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val MAX_TREE_DEPTH = 18
        private const val MAX_TEXT_NODES = 90
        private const val COOLDOWN_MS = 90_000L

        fun isEnabledInSettings(context: Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = ComponentName(context, PaymentAccessibilityService::class.java).flattenToString()
            val expectedShort = ComponentName(context, PaymentAccessibilityService::class.java).flattenToShortString()
            return enabledServices.split(':').any {
                it.equals(expected, ignoreCase = true) || it.equals(expectedShort, ignoreCase = true)
            }
        }
    }
}
