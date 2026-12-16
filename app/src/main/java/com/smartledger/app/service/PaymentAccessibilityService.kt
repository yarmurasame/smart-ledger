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
import android.view.accessibility.AccessibilityWindowInfo
import com.smartledger.app.SmartLedgerApp
import com.smartledger.app.data.repository.IngestStatus
import com.smartledger.app.domain.parser.NotificationParser
import com.smartledger.app.domain.parser.PaymentAccessibilityParser
import com.smartledger.app.security.SecurityPreferences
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

            // 严格隔离隐私：只处理允许无障碍的支付 App（显式排除 MAE 等强风控银行 App）
            if (!NotificationParser.isAccessibilityWatchedPackage(pkg)) return

            // 防微信风控避让：开启后完全跳过微信侧无障碍读屏，避免微信支付弹出风险交易提醒
            if (pkg == NotificationParser.WECHAT_PACKAGE && SecurityPreferences.isSkipWeChatAccessibility(this)) {
                return
            }

            val className = event.className?.toString().orEmpty()
            // 付款确认/密码输入/指纹校验等敏感输入界面绝对零读取，避免干扰支付安全组件
            if (isSensitivePaymentInputClass(className)) {
                pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingScanRunnable = null
                return
            }

            val now = System.currentTimeMillis()
            val eventTexts = event.text
                ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
            val isWindowSwitch = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED

            // 立即采样（Leading）：窗口切换或距上次采样 >= 350ms 时拍一次快照
            if (isWindowSwitch || now - lastImmediateScanMs >= LEADING_SCAN_INTERVAL_MS) {
                lastImmediateScanMs = now
                val sourceRoot = resolveRootFromSource(event)
                captureSnapshotAndProcess(pkg, className, sourceRoot, eventTexts)
            }

            // 尾随复查（Trailing）：补齐金额/商户晚渲染完成的场景
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            val task = Runnable {
                lastImmediateScanMs = System.currentTimeMillis()
                captureSnapshotAndProcess(pkg, className, null, emptyList())
            }
            pendingScanRunnable = task
            mainHandler.postDelayed(task, DEBOUNCE_MS)
        } catch (_: Throwable) {
            // 绝不向系统无障碍框架抛出未捕获异常
        }
    }

    private fun resolveRootFromSource(event: AccessibilityEvent): AccessibilityNodeInfo? {
        return try {
            var cur = event.source ?: return null
            var hops = 0
            while (hops < MAX_TREE_DEPTH) {
                val p = try {
                    cur.parent
                } catch (_: Throwable) {
                    null
                } ?: break
                cur = p
                hops++
            }
            cur
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 在主线程安全抓取当前支付窗口的全部文本快照（综合 event.source 根窗口、rootInActiveWindow 与多窗口列表），
     * 解决微信扫码/小程序支付结果页位于非默认窗口或父容器 isVisibleToUser=false 导致漏抓的问题。
     */
    private fun captureSnapshotAndProcess(
        eventPkg: String,
        className: String,
        sourceRoot: AccessibilityNodeInfo?,
        eventTexts: List<String>
    ) {
        val snapshot: Pair<String, List<String>> = try {
            val candidateRoots = ArrayList<AccessibilityNodeInfo>(4)
            if (sourceRoot != null) {
                candidateRoots.add(sourceRoot)
            }
            val activeRoot = try {
                rootInActiveWindow
            } catch (_: Throwable) {
                null
            }
            if (activeRoot != null && candidateRoots.none { it == activeRoot }) {
                candidateRoots.add(activeRoot)
            }
            val appWindows = try {
                windows.orEmpty()
                    .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .sortedByDescending { (if (it.isActive) 2 else 0) + (if (it.isFocused) 1 else 0) }
            } catch (_: Throwable) {
                emptyList()
            }
            for (win in appWindows) {
                if (candidateRoots.size >= 4) break
                val r = try {
                    win.root
                } catch (_: Throwable) {
                    null
                } ?: continue
                val rPkg = try {
                    r.packageName?.toString().orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                if (NotificationParser.isAccessibilityWatchedPackage(rPkg) && candidateRoots.none { it == r }) {
                    candidateRoots.add(r)
                }
            }

            var resolvedPkg = eventPkg
            val texts = ArrayList<String>(64)
            val seen = HashSet<String>(64)

            for (root in candidateRoots) {
                val rPkg = try {
                    root.packageName?.toString()?.takeIf { it.isNotBlank() }
                } catch (_: Throwable) {
                    null
                }
                if (rPkg != null && !NotificationParser.isAccessibilityWatchedPackage(rPkg)) {
                    continue
                }
                if (rPkg != null) {
                    resolvedPkg = rPkg
                }
                collectAllNodeTexts(root, texts, seen, depth = 0)
                if (texts.size >= MAX_TEXT_NODES) break
            }

            // 补充事件自带文本（防止自定义控件未挂载到窗口树）
            for (et in eventTexts) {
                if (texts.size >= MAX_TEXT_NODES) break
                if (et.isNotBlank() && seen.add(et)) {
                    texts.add(et)
                }
            }

            if (!NotificationParser.isAccessibilityWatchedPackage(resolvedPkg)) {
                return
            }
            if (texts.isEmpty()) {
                maybeRecordPayClassEmptyLog(resolvedPkg, className)
                return
            }
            resolvedPkg to texts
        } catch (_: Throwable) {
            return
        }

        val (actualPkg, texts) = snapshot
        scope.launch {
            processCapturedTexts(actualPkg, className, texts)
        }
    }

    private fun isLikelyPaymentActivity(className: String): Boolean {
        if (className.isBlank()) return false
        val lower = className.lowercase()
        return lower.contains("wallet") ||
            lower.contains("pay") ||
            lower.contains("remittance") ||
            lower.contains("tenpay") ||
            lower.contains("paidorder") ||
            lower.contains("cashier")
    }

    private fun maybeRecordPayClassEmptyLog(pkg: String, className: String) {
        val traceEnabled = NotificationDebugStore.traceAccessibilityNodes.value
        if (!traceEnabled && !isLikelyPaymentActivity(className)) return
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastSkipLogMs < SKIP_LOG_COOLDOWN_MS) return
        lastSkipLogMs = nowMs
        NotificationDebugStore.record(
            packageName = "$pkg [无障碍读屏]",
            title = "支付窗口未读到文字节点",
            content = "页面类: ${className.ifBlank { "(未知)" }} · 节点数为 0",
            outcome = "提示：系统未返回该页文字（可确认无障碍是否运行正常）",
            matched = false
        )
    }

    private suspend fun processCapturedTexts(actualPkg: String, className: String, texts: List<String>) {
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
            val joined = texts.joinToString(" | ")
            val looksLikePayPage = joined.contains("支付成功") ||
                joined.contains("付款成功") ||
                joined.contains("已支付") ||
                joined.contains("交易成功") ||
                joined.contains("Payment Successful", ignoreCase = true) ||
                isLikelyPaymentActivity(className) ||
                NotificationDebugStore.traceAccessibilityNodes.value
            val nowMs = System.currentTimeMillis()
            if (looksLikePayPage && nowMs - lastSkipLogMs >= SKIP_LOG_COOLDOWN_MS) {
                lastSkipLogMs = nowMs
                val clsShort = className.substringAfterLast('.').ifBlank { "未知窗口" }
                NotificationDebugStore.record(
                    packageName = "$actualPkg [无障碍读屏]",
                    title = "读屏快照[$clsShort](${texts.size}条)",
                    content = texts.take(15).joinToString(" | "),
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

    /**
     * 深度采集节点文本与 contentDescription：
     * 不因父容器 isVisibleToUser=false 提前剪枝（微信自定义支付结果容器常返回 false 但子节点可见），
     * 同时采集 text 和 contentDescription（微信 TenpayTextView 常把完整金额放在 contentDescription）。
     */
    private fun collectAllNodeTexts(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        seen: MutableSet<String>,
        depth: Int
    ) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_TEXT_NODES) return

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
        if (!text.isNullOrEmpty() && seen.add(text)) {
            out.add(text)
        }
        if (!desc.isNullOrEmpty() && desc.length <= 120 && desc != text && out.size < MAX_TEXT_NODES && seen.add(desc)) {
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
                collectAllNodeTexts(child, out, seen, depth + 1)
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
        private const val LEADING_SCAN_INTERVAL_MS = 350L
        private const val DEBOUNCE_MS = 350L
        private const val SKIP_LOG_COOLDOWN_MS = 4_000L
        private const val MAX_TREE_DEPTH = 36
        private const val MAX_TEXT_NODES = 180
        private const val COOLDOWN_MS = 90_000L

        /**
         * 判断窗口类名是否为密码输入、生物识别或收银台确认等敏感支付界面：
         * 在这些页面期间绝不调用 rootInActiveWindow / windows 读屏，降低触发微信/支付宝风控的风险。
         */
        internal fun isSensitivePaymentInputClass(className: String): Boolean {
            if (className.isBlank()) return false
            val lower = className.lowercase()
            // 明确的支付成功结果页放行
            if (
                lower.contains("paidorder") ||
                lower.contains("payresult") ||
                lower.contains("paysucc") ||
                lower.contains("success") ||
                lower.contains("complete")
            ) {
                return false
            }
            return lower.contains("pwd") ||
                lower.contains("password") ||
                lower.contains("fingerprint") ||
                lower.contains("biometric") ||
                lower.contains("fpfullview") ||
                lower.contains("keyboard") ||
                lower.contains("inputmethod") ||
                lower.contains("keyguard") ||
                lower.contains("walletpayui") ||
                lower.contains("walletfetchbalance") ||
                lower.contains("remittanceui") ||
                lower.contains("remittanceadapterui") ||
                lower.contains("riskwarning") ||
                lower.contains("securitycheck")
        }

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
