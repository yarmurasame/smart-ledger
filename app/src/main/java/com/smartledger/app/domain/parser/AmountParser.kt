package com.smartledger.app.domain.parser

import java.math.BigDecimal
import java.math.RoundingMode

object AmountParser {
    private val cleanRegex = Regex("[^0-9.]")

    /**
     * 将金额字符串（如 "¥1,234.56"、"38.5元"）转换为整数分（123456L）。
     * 解析失败或 <= 0 返回 null。
     */
    fun parseToCents(raw: String): Long? {
        val cleaned = raw.replace(",", "").replace(cleanRegex, "")
        if (cleaned.isBlank() || cleaned.count { it == '.' } > 1) return null
        return runCatching {
            val cents = BigDecimal(cleaned)
                .multiply(BigDecimal(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
            if (cents > 0L) cents else null
        }.getOrNull()
    }

    fun formatCents(cents: Long): String {
        val negative = cents < 0
        val abs = kotlin.math.abs(cents)
        val yuan = abs / 100
        val fen = abs % 100
        return "${if (negative) "-" else ""}$yuan.${"%02d".format(fen)}"
    }
}
