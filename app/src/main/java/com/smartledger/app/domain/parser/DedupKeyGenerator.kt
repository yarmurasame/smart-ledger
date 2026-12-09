package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.TransactionSource
import java.security.MessageDigest

object DedupKeyGenerator {
    /**
     * 生成幂等防重键：
     * - 同一来源、同一分钟桶（1 分钟）、同一金额、同一归一化收款对象，视为同一笔交易。
     * - 避免通知栏多次刷新（如进度更新/重复推送）或重复导入同一份账单导致双记。
     */
    fun generate(
        source: TransactionSource,
        amountCents: Long,
        counterparty: String,
        timestampMs: Long,
        extraHint: String = ""
    ): String {
        val minuteBucket = timestampMs / 60_000L
        val normalizedParty = counterparty
            .lowercase()
            .replace(Regex("[\\s\\p{Punct}（）()【】《》]"), "")
            .take(24)
        val raw = "${source.name}|$amountCents|$normalizedParty|$minuteBucket|$extraHint"
        return sha256Hex(raw).take(32)
    }

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
