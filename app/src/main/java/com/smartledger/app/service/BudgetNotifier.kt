package com.smartledger.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.smartledger.app.data.repository.BudgetAlertInfo
import com.smartledger.app.domain.parser.AmountParser

class BudgetNotifier(private val context: Context) {
    fun ensureChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "月度预算提醒",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "当月有效支出达到预算预警阈值或超支时发出提醒"
        }
        manager.createNotificationChannel(channel)
    }

    fun notifyBudgetAlert(info: BudgetAlertInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel()
        val title = if (info.isOverLimit) {
            "本月预算已超支 (${info.percent}%)"
        } else {
            "本月预算接近上限 (${info.percent}%)"
        }
        val content = "${info.yearMonth} 已有效支出 ¥${AmountParser.formatCents(info.spentCents)} / 预算 ¥${AmountParser.formatCents(info.limitCents)}"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "smart_ledger_budget_alerts"
        private const val NOTIFICATION_ID = 2001
    }
}
