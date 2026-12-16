package com.smartledger.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.smartledger.app.MainActivity
import com.smartledger.app.R
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.data.repository.BudgetAlertInfo
import com.smartledger.app.data.repository.RecordedTransactionNotice
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.security.SecurityPreferences

class BudgetNotifier(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingAutoCancelRunnable: Runnable? = null

    fun ensureChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val budgetChannel = NotificationChannel(
            CHANNEL_ID,
            "月度预算提醒",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "当月有效支出达到预算预警阈值或超支时发出提醒"
        }
        manager.createNotificationChannel(budgetChannel)

        val recordChannel = NotificationChannel(
            RECORD_POPUP_CHANNEL_ID,
            "记账成功简短提示",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "每记录一笔消费/收入时弹出简短静默横幅，数秒后自动消失"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(recordChannel)
    }

    private fun hasPostNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun notifyBudgetAlert(info: BudgetAlertInfo) {
        if (!hasPostNotificationPermission()) return

        ensureChannel()
        val title = if (info.isOverLimit) {
            "本月预算已超支 (${info.percent}%)"
        } else {
            "本月预算接近上限 (${info.percent}%)"
        }
        val content = "${info.yearMonth} 已有效支出 ¥${AmountParser.formatCents(info.spentCents)} / 预算 ¥${AmountParser.formatCents(info.limitCents)}"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    /**
     * 每成功记录一笔账单时弹出极简静默横幅，并在 4.5 秒后自动从通知栏消失（系统 timeout + Handler 双保险）。
     */
    fun notifyTransactionRecorded(notice: RecordedTransactionNotice) {
        if (!SecurityPreferences.isRecordPopupEnabled(context)) return
        if (!hasPostNotificationPermission()) return

        ensureChannel()
        val (title, content) = formatRecordNoticeText(notice)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            RECORD_NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, RECORD_POPUP_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setTimeoutAfter(RECORD_AUTO_DISMISS_MS)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            val nm = NotificationManagerCompat.from(context)
            nm.notify(RECORD_NOTIFICATION_ID, notification)

            // 双保险：部分定制 ROM 可能不严格执行 setTimeoutAfter，超时后主动取消
            pendingAutoCancelRunnable?.let { mainHandler.removeCallbacks(it) }
            val cancelTask = Runnable {
                runCatching { nm.cancel(RECORD_NOTIFICATION_ID) }
            }
            pendingAutoCancelRunnable = cancelTask
            mainHandler.postDelayed(cancelTask, RECORD_AUTO_DISMISS_MS + 500L)
        }
    }

    companion object {
        const val CHANNEL_ID = "smart_ledger_budget_alerts"
        const val RECORD_POPUP_CHANNEL_ID = "smart_ledger_record_popups_v1"
        private const val NOTIFICATION_ID = 2001
        private const val RECORD_NOTIFICATION_ID = 2002
        const val RECORD_AUTO_DISMISS_MS = 4_500L

        internal fun formatRecordNoticeText(notice: RecordedTransactionNotice): Pair<String, String> {
            val sign = if (notice.type == TransactionType.INCOME) "+" else "-"
            val amountStr = AmountParser.formatCents(notice.amountCents)
            val title = if (notice.isExcluded) {
                "已记账(不计入) ${sign}¥$amountStr"
            } else {
                "已记账 ${sign}¥$amountStr"
            }
            val rawParty = notice.counterparty.trim().ifBlank { "消费记录" }
            val shortParty = if (rawParty.length > 14) rawParty.take(13) + "…" else rawParty
            val shortSource = when (notice.source) {
                TransactionSource.WECHAT_NOTIFICATION, TransactionSource.WECHAT_BILL_IMPORT -> "微信"
                TransactionSource.ALIPAY_NOTIFICATION, TransactionSource.ALIPAY_BILL_IMPORT -> "支付宝"
                TransactionSource.TNG_NOTIFICATION -> "TNG"
                TransactionSource.MAE_NOTIFICATION -> "MAE"
                TransactionSource.BOC_NOTIFICATION -> "中行"
                TransactionSource.CREDIT_CARD_SMS -> "农行短信"
                TransactionSource.MANUAL -> "手动"
            }
            val content = "$shortParty · ${notice.category.displayName} · $shortSource"
            return title to content
        }
    }
}
