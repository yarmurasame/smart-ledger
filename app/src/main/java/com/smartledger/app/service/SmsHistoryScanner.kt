package com.smartledger.app.service

import android.content.Context
import android.provider.Telephony
import com.smartledger.app.data.repository.ImportSummary
import com.smartledger.app.data.repository.IngestStatus
import com.smartledger.app.data.repository.LedgerRepository
import com.smartledger.app.domain.parser.CreditCardSmsParser

/**
 * 扫描手机短信收件箱中指定时间范围内的农业银行信用卡消费短信，一键补录历史记录。
 */
object SmsHistoryScanner {
    suspend fun scanRecentDays(
        context: Context,
        repository: LedgerRepository,
        days: Int = 30
    ): ImportSummary {
        val sinceMs = System.currentTimeMillis() - days * 86_400_000L
        return scanRange(context, repository, startTimeMs = sinceMs, endTimeMs = null)
    }

    /**
     * 按自定义时间范围扫描短信收件箱。
     * @param startTimeMs 起始时间戳（含），为 null 表示不限最早时间
     * @param endTimeMs 结束时间戳（不含），为 null 表示直到当前时间
     */
    suspend fun scanRange(
        context: Context,
        repository: LedgerRepository,
        startTimeMs: Long? = null,
        endTimeMs: Long? = null
    ): ImportSummary {
        var totalParsed = 0
        var inserted = 0
        var markedExcluded = 0
        var pendingDuplicate = 0
        var skippedDuplicate = 0
        var droppedByRule = 0

        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )

        val selectionParts = mutableListOf<String>()
        val selectionArgs = mutableListOf<String>()
        if (startTimeMs != null) {
            selectionParts += "${Telephony.Sms.DATE} >= ?"
            selectionArgs += startTimeMs.toString()
        }
        if (endTimeMs != null) {
            selectionParts += "${Telephony.Sms.DATE} < ?"
            selectionArgs += endTimeMs.toString()
        }
        val selection = selectionParts.takeIf { it.isNotEmpty() }?.joinToString(" AND ")
        val argsArray = selectionArgs.takeIf { it.isNotEmpty() }?.toTypedArray()

        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            selection,
            argsArray,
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

                when (repository.ingestParsed(parsed, checkBudget = false, notifyRecord = false)) {
                    IngestStatus.INSERTED -> inserted++
                    IngestStatus.INSERTED_EXCLUDED -> {
                        inserted++
                        markedExcluded++
                    }
                    IngestStatus.PENDING_DUPLICATE -> pendingDuplicate++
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
            pendingDuplicate = pendingDuplicate,
            skippedDuplicate = skippedDuplicate,
            droppedByRule = droppedByRule
        )
    }
}
