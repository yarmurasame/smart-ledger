package com.smartledger.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.smartledger.app.SmartLedgerApp
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.parser.NotificationParser
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 监听微信、支付宝、TNG eWallet 及中国银行 App 通知，自动解析支出/收入并写入本地账本。
 * 同时将最近捕获记录写入 NotificationDebugStore，便于实测排查通知文案与包名。
 */
class PaymentNotificationListenerService : NotificationListenerService() {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        NotificationDebugStore.record(
            packageName = "[通知监听]",
            title = "后台入库异常已隔离",
            content = "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
            outcome = "已隔离保护（进程未崩溃）",
            matched = false
        )
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationDebugStore.setServiceConnected(true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NotificationDebugStore.setServiceConnected(false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            handleNotificationPosted(sbn)
        } catch (t: Throwable) {
            NotificationDebugStore.record(
                packageName = sbn?.packageName ?: "[通知监听]",
                title = "解析通知异常已隔离",
                content = "${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                outcome = "已跳过该条通知",
                matched = false
            )
        }
    }

    private fun handleNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == applicationContext.packageName) return

        val extras = notification.extras ?: return
        val title = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        ).firstOrNull { it.isNotBlank() }.orEmpty().trim()

        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val ticker = notification.tickerText?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotBlank() } }
            .orEmpty()

        val mergedPreview = buildMergedContent(bigText, normalText, textLines, subText, ticker)
        val isWatched = NotificationParser.resolveSource(pkg, title, mergedPreview) != null
        val captureAll = NotificationDebugStore.captureAllApps.value
        if (!isWatched && !captureAll) {
            return
        }

        // 若是折叠分组汇总通知且没有拆出行，跳过避免重复噪音
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isGroupSummary && textLines.isEmpty() && bigText.isBlank()) {
            return
        }

        val postTime = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val rates = ExchangeRateManager.currentSnapshot()

        // 优先尝试拆行解析（解决微信多条通知折叠在 EXTRA_TEXT_LINES 中漏抓的问题）
        val candidates: List<String> = when {
            textLines.isNotEmpty() -> textLines
            mergedPreview.isNotBlank() -> listOf(mergedPreview)
            else -> emptyList()
        }

        if (candidates.isEmpty()) {
            NotificationDebugStore.record(
                packageName = pkg,
                title = title,
                content = "(空正文)",
                outcome = "跳过：通知正文为空",
                matched = false,
                timestampMs = postTime
            )
            return
        }

        val repo = (application as? SmartLedgerApp)?.repository
        var anyMatched = false
        var lastReason = "未命中交易规则"

        candidates.forEach { candidateText ->
            val result = NotificationParser.parseWithReason(
                packageName = pkg,
                title = title,
                content = candidateText,
                timestampMs = postTime,
                ratesSnapshot = rates
            )
            lastReason = result.reason
            val parsed = result.transaction
            if (parsed != null) {
                anyMatched = true
                NotificationDebugStore.record(
                    packageName = pkg,
                    title = title,
                    content = candidateText,
                    outcome = result.reason,
                    matched = true,
                    timestampMs = postTime
                )
                if (repo != null) {
                    serviceScope.launch {
                        repo.ingestParsed(parsed)
                    }
                }
            }
        }

        if (!anyMatched) {
            NotificationDebugStore.record(
                packageName = pkg,
                title = title,
                content = mergedPreview.ifBlank { candidates.joinToString(" | ") },
                outcome = "跳过：$lastReason",
                matched = false,
                timestampMs = postTime
            )
        }
    }

    private fun buildMergedContent(
        bigText: String,
        normalText: String,
        textLines: List<String>,
        subText: String,
        ticker: String
    ): String {
        val parts = LinkedHashSet<String>()
        if (bigText.isNotBlank()) parts.add(bigText)
        if (normalText.isNotBlank()) parts.add(normalText)
        textLines.forEach { if (it.isNotBlank()) parts.add(it) }
        if (subText.isNotBlank() && parts.none { it.contains(subText) }) parts.add(subText)
        if (ticker.isNotBlank() && parts.none { it.contains(ticker) }) parts.add(ticker)
        return parts.joinToString(" | ")
    }

    override fun onDestroy() {
        super.onDestroy()
        NotificationDebugStore.setServiceConnected(false)
        serviceScope.cancel()
    }
}
