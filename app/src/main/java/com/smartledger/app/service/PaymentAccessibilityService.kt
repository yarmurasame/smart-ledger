package com.smartledger.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.smartledger.app.SmartLedgerApp
import com.smartledger.app.data.repository.IngestStatus
import com.smartledger.app.domain.parser.NotificationParser
import com.smartledger.app.domain.parser.PaymentAccessibilityParser
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 无障碍读屏自动记账服务：
 * 仅在监控的支付 App（微信/小程序、支付宝、TNG、中国银行）处于前台时扫描窗口文字，
 * 识别到「支付成功」页面后自动入账，专门补齐微信小程序付款不弹通知栏的缺口。
 *
 * 稳定性防护：
 * 1. accessibility_service_config.xml 显式限定 packageNames，减少无关应用唤醒与省电查杀；
 * 2. 所有 AccessibilityNodeInfo 遍历都在主线程配合全节点 try/catch 拍快照后立即释放，再切 IO 协程解析入库；
 * 3. 安装 CoroutineExceptionHandler 与生命周期全链路 Throwable 兜底，防止异常导致系统标为「此服务出现故障」。
 */
class PaymentAccessibilityService : AccessibilityService() {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        NotificationDebugStore.record(
            packageName = "[无障碍读屏]",
            title = "服务异常已隔离（未崩溃）",
            content = "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
            outcome = "已自动忽略本次窗口读取",
            matched = false
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingScanRunnable: Runnable? = null
    private var lastImmediateScanMs: Long = 0L
    private var lastSkipLogMs: Long = 0L

    /** 90 秒内防重缓存：避免支付成功页动画刷新或切回前台时重复写入 */
    private val recentCaptured = LinkedHashMap<String, Long>()
    private val recentLock = Any()

    override fun onServiceConnected() {
        try {
            super.onServiceConnected()
            NotificationDebugStore.setAccessibilityConnected(true)
            NotificationDebugStore.record(
                packageName = "[无障碍读屏]",
                title = "无障碍服务已连接",
                content = "仅监听微信/支付宝/TNG/中国银行支付成功页",
                outcome = "运行正常",
                matched = false
            )
        } catch (t: Throwable) {
            NotificationDebugStore.record(
                packageName = "[无障碍读屏]",
                title = "连接初始化异常已捕获",
                content = "${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                outcome = "已隔离保护",
                matched = false
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event == null) return
            val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return

            // 严格隔离隐私：只处理监控的 4 类支付 App，其他应用直接返回
            if (!NotificationParser.isWatchedPackage(pkg)) return

            val now = System.currentTimeMillis()
            val isWindowSwitch = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            // 立即采样（Leading）：窗口切换或距上次采样 >= 180ms 时立刻拍一次，抓住微信游戏/小程序一闪而过的支付成功页
            if (isWindowSwitch || now - lastImmediateScanMs >= LEADING_SCAN_INTERVAL_MS) {
                lastImmediateScanMs = now
                captureSnapshotAndProcess(pkg)
            }

            // 尾随复查（Trailing）：补齐金额/商户晚 150-220ms 才渲染完的场景
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            val task = Runnable {
                lastImmediateScanMs = System.currentTimeMillis()
                captureSnapshotAndProcess(pkg)
            }
            pendingScanRunnable = task
            mainHandler.postDelayed(task, DEBOUNCE_MS)
        } catch (_: Throwable) {
            // 绝不向系统无障碍框架抛出未捕获异常
        }
    }

    /**
     * 在主线程安全抓取当前窗口可见文本快照，完成后交给 IO 协程解析与入库，
     * 避免跨线程读取 AccessibilityNodeInfo 在定制 ROM 上触发状态异常。
     */
    private fun captureSnapshotAndProcess(eventPkg: String) {
        val snapshot: Pair<String, List<String>> = try {
            val root = try {
                rootInActiveWindow
            } catch (_: Throwable) {
                null
            } ?: return

            val actualPkg = try {
                root.packageName?.toString()?.takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                null
            } ?: eventPkg

            if (!NotificationParser.isWatchedPackage(actualPkg)) {
                return
            }

            val texts = ArrayList<String>(48)
            collectVisibleTexts(root, texts, depth = 0)
            if (texts.isEmpty()) return
            actualPkg to texts
        } catch (_: Throwable) {
            return
        }

        val (actualPkg, texts) = snapshot
        scope.launch {
            processCapturedTexts(actualPkg, texts)
        }
    }

    private suspend fun processCapturedTexts(actualPkg: String, texts: List<String>) {
        val result = try {
            PaymentAccessibilityParser.parseWithReason(
                packageName = actualPkg,
                screenTexts = texts,
                timestamp = System.currentTimeMillis()
            )
        } catch (_: Throwable) {
            return
        }
        val parsed = result.transaction
        if (parsed == null) {
            // 若页面含明显支付成功/付款提示但被过滤跳过，节流记录一条诊断日志便于真机排查
            val joined = texts.joinToString(" | ")
            val looksLikePayPage = joined.contains("支付成功") ||
                joined.contains("付款成功") ||
                joined.contains("已支付") ||
                joined.contains("交易成功") ||
                joined.contains("Payment Successful", ignoreCase = true)
            val nowMs = System.currentTimeMillis()
            if (looksLikePayPage && nowMs - lastSkipLogMs >= SKIP_LOG_COOLDOWN_MS) {
                lastSkipLogMs = nowMs
                NotificationDebugStore.record(
                    packageName = "$actualPkg [无障碍读屏]",
                    title = "疑似支付页未入账（诊断）",
                    content = texts.take(12).joinToString(" | "),
                    outcome = "跳过：${result.skipReason ?: "未满足入账条件"}",
                    matched = false
                )
            }
            return
        }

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
            IngestStatus.SKIPPED_DUPLICATE -> "已与同渠道通知自动合并去重（无障碍读屏）：${parsed.counterparty}"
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

        val visible = try {
            node.isVisibleToUser
        } catch (_: Throwable) {
            false
        }
        if (!visible) return

        val text = try {
            node.text?.toString()?.trim()
        } catch (_: Throwable) {
            null
        }
        val desc = try {
            node.contentDescription?.toString()?.trim()
        } catch (_: Throwable) {
            null
        }
        if (!text.isNullOrEmpty()) {
            out.add(text)
        } else if (!desc.isNullOrEmpty() && desc.length <= 40) {
            out.add(desc)
        }

        val count = try {
            node.childCount
        } catch (_: Throwable) {
            0
        }
        for (i in 0 until count) {
            if (out.size >= MAX_TEXT_NODES) break
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            }
            if (child != null) {
                collectVisibleTexts(child, out, depth + 1)
            }
        }
    }

    override fun onInterrupt() {
        try {
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingScanRunnable = null
        } catch (_: Throwable) {
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        try {
            NotificationDebugStore.setAccessibilityConnected(false)
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingScanRunnable = null
        } catch (_: Throwable) {
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        try {
            NotificationDebugStore.setAccessibilityConnected(false)
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingScanRunnable = null
            scope.cancel()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    companion object {
        private const val LEADING_SCAN_INTERVAL_MS = 180L
        private const val DEBOUNCE_MS = 220L
        private const val SKIP_LOG_COOLDOWN_MS = 5_000L
        private const val MAX_TREE_DEPTH = 18
        private const val MAX_TEXT_NODES = 90
        private const val COOLDOWN_MS = 90_000L

        fun isEnabledInSettings(context: Context): Boolean {
            return try {
                val enabledServices = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val expected = ComponentName(context, PaymentAccessibilityService::class.java).flattenToString()
                val expectedShort = ComponentName(context, PaymentAccessibilityService::class.java).flattenToShortString()
                enabledServices.split(':').any {
                    it.equals(expected, ignoreCase = true) || it.equals(expectedShort, ignoreCase = true)
                }
            } catch (_: Throwable) {
                false
            }
        }
    }
}
