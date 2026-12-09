package com.smartledger.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.smartledger.app.SmartLedgerApp
import com.smartledger.app.domain.parser.CreditCardSmsParser
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 实时接收银行信用卡消费短信，自动合并长短信分段并解析入账。
 * 广播接收器受系统级 BROADCAST_SMS 权限保护，并在处理前做动作与发件人合法性校验。
 */
class SmsTransactionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (_: Throwable) {
            null
        }
        if (messages.isNullOrEmpty()) return

        // 按发件人分组拼接长短信
        val grouped = linkedMapOf<String, MutableList<Pair<String, Long>>>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress.orEmpty().trim()
            val body = sms.displayMessageBody.orEmpty()
            if (sender.isBlank() || body.isBlank()) continue
            val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            grouped.getOrPut(sender) { mutableListOf() }.add(body to ts)
        }
        if (grouped.isEmpty()) return

        val repo = (context.applicationContext as? SmartLedgerApp)?.repository ?: return
        val pendingResult = goAsync()
        val errorHandler = CoroutineExceptionHandler { _, _ -> }
        CoroutineScope(Dispatchers.IO + errorHandler).launch {
            try {
                for ((sender, parts) in grouped) {
                    val fullBody = parts.joinToString("") { it.first }
                    val ts = parts.first().second
                    val parsed = CreditCardSmsParser.parse(sender, fullBody, ts)
                    if (parsed != null) {
                        repo.ingestParsed(parsed)
                    }
                }
            } catch (_: Throwable) {
                // 隔离异常，不暴露敏感短信原文到系统日志
            } finally {
                pendingResult.finish()
            }
        }
    }
}
