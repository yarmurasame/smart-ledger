package com.smartledger.app.service

import android.content.Context
import android.provider.Telephony
import com.smartledger.app.data.repository.ImportSummary
import com.smartledger.app.data.repository.IngestStatus
import com.smartledger.app.data.repository.LedgerRepository
import com.smartledger.app.domain.parser.CreditCardSmsParser

/**
 * 扫描手机短信收件箱中最近 N 天的银行信用卡消费短信，一键补录历史记录。
 */
object SmsHistoryScanner {
    suspend fun scanRecentDays(
        context: Context,
        repository: LedgerRepository,
        days: Int = 30
    ): ImportSummary {
        val sinceMs = System.currentTimeMillis() - days * 86_400_000L
        var totalParsed = 0
        var inserted = 0
        var markedExcluded = 0
        var skippedDuplicate = 0
        var droppedByRule = 0

        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )

        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            "${Telephony.Sms.DATE} >= ?",
            arrayOf(sinceMs.toString()),
            "${Telephony.Sms.DATE} DESC"
        )?.use { cursor ->
            val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)

            while (cursor.moveToNext()) {
                val sender = cursor.getString(addrIdx).orEmpty()
                val body = cursor.getString(bodyIdx).orEmpty()
                val dateMs = cursor.getLong(dateIdx)
                val parsed = CreditCardSmsParser.parse(sender, body, dateMs) ?: continue
                totalParsed++

                when (repository.ingestParsed(parsed, checkBudget = false)) {
                    IngestStatus.INSERTED -> inserted++
                    IngestStatus.INSERTED_EXCLUDED -> {
                        inserted++
                        markedExcluded++
                    }
                    IngestStatus.SKIPPED_DUPLICATE -> skippedDuplicate++
                    IngestStatus.DROPPED_BY_RULE -> droppedByRule++
                }
            }
        }

        if (inserted > 0) {
            repository.evaluateBudgetAlert(System.currentTimeMillis())
        }

        return ImportSummary(
            totalParsed = totalParsed,
            inserted = inserted,
            markedExcluded = markedExcluded,
            skippedDuplicate = skippedDuplicate,
            droppedByRule = droppedByRule
        )
    }
}
