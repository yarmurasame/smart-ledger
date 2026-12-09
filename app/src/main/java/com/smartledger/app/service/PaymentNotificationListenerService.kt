package com.smartledger.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.smartledger.app.SmartLedgerApp
import com.smartledger.app.domain.parser.NotificationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 监听微信支付与支付宝系统通知，自动解析支出/收入并写入本地账本。
 */
class PaymentNotificationListenerService : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg != NotificationParser.WECHAT_PACKAGE && pkg != NotificationParser.ALIPAY_PACKAGE) {
            return
        }

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

        val parsed = NotificationParser.parse(
            packageName = pkg,
            title = title,
            content = text,
            timestampMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        ) ?: return

        val repo = (application as? SmartLedgerApp)?.repository ?: return
        serviceScope.launch {
            repo.ingestParsed(parsed)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
