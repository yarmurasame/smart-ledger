package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import java.util.Locale

/**
 * 信用卡短信解析器 —— 仅采集中国农业银行（95599）消费短信，自动忽略其他银行短信。
 * 1. 自动剥离「可用余额 / 当前余额 / 可用额度」尾部，避免把余额当成消费；
 * 2. 自动忽略返现、刷卡金、还款、验证码、营销等非消费短信；
 * 3. 支持人民币（CNY）及美元（USD）、日元（JPY）、马币（MYR / 马来西亚林吉特）外币消费并按当前汇率折算入账。
 */
object CreditCardSmsParser {
    private val rejectKeywords = listOf(
        "验证码", "校验码", "动态码", "返现", "刷卡金", "立减金",
        "退还", "退款", "退回", "退货", "退票", "退费", "返还", "退税", "冲正", "冲账", "冲销", "撤销", "入账退回",
        "还款成功", "已还款", "自动还款", "本期应还", "账单金额", "最低还款", "账单已生成",
        "分期邀请", "额度提升", "临额", "积分兑换", "退订", "回T退订", "拒收请回复",
        "密码", "挂失", "余额不足", "交易失败"
    )

    private val spendKeywords = listOf(
        "消费", "支出", "付款", "快捷支付", "网上支付", "网上消费", "POS", "刷卡", "扣款", "预授权"
    )

    // 兼容「尾号7898」「末四位7898」「卡号*7898」以及农行真实格式「您7898的信用卡(附属卡)」
    private val cardLast4Regex = Regex(
        "(?:尾号|末四位|卡号[*\\s]*|\\*{2,})(\\d{4})|您\\s*(\\d{4})\\s*(?:的)?(?:信用卡|贷记卡|借记卡|卡)"
    )

    // 剥离「可用余额 / 当前余额 / 可用额度 / 如有外币欠款」等非交易金额尾部片段
    private val balanceClauseRegex = Regex(
        "[，,。；;\\s]*(?:可用余额|当前余额|账户余额|卡内余额|余额|可用额度|剩余额度|信用额度|授信额度|如有外币欠款|戳\\s*\\S+查询)[\\s\\S]*"
    )

    private const val AMOUNT_NUM = "(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)"
    private const val CURRENCY_TOKEN =
        "(美元|美金|USD|US\\$|\\$|日元|日圆|JPY|円|马币|马来西亚林吉特|林吉特|令吉|MYR|RM|人民币|RMB|CNY|[¥￥]|元)"
    private const val SPEND_VERB =
        "(?:网上消费|网上支付|快捷支付|消费|支出|付款|刷卡|扣款|交易|预授权)"

    // 优先紧跟交易动词后的金额与币种（最精准，避免抓到日期或卡号）
    private val verbCurrencyFirstRegex = Regex(
        "$SPEND_VERB[^\\d]{0,12}?$CURRENCY_TOKEN\\s*$AMOUNT_NUM",
        RegexOption.IGNORE_CASE
    )
    private val verbAmountFirstRegex = Regex(
        "$SPEND_VERB[^\\d美元美金日元日圆马币林吉特令吉人民币¥￥$]{0,10}?$AMOUNT_NUM\\s*$CURRENCY_TOKEN",
        RegexOption.IGNORE_CASE
    )
    private val verbPlainAmountRegex = Regex(
        "$SPEND_VERB[^\\d]{0,12}?$AMOUNT_NUM\\s*元?",
        RegexOption.IGNORE_CASE
    )

    // 兜底：在剥离余额段后的交易文本中按最早出现位置提取
    private val anyCurrencyFirstRegex = Regex(
        "(美元|美金|USD|US\\$|\\$|日元|日圆|JPY|马币|马来西亚林吉特|林吉特|令吉|MYR|RM|人民币|RMB|CNY|[¥￥])\\s*$AMOUNT_NUM",
        RegexOption.IGNORE_CASE
    )
    private val anyAmountFirstRegex = Regex(
        "$AMOUNT_NUM\\s*(美元|美金|USD|日元|日圆|JPY|円|马币|马来西亚林吉特|林吉特|令吉|MYR|RM|人民币|RMB|CNY|元)",
        RegexOption.IGNORE_CASE
    )

    private val merchantPatterns = listOf(
        Regex("(?:商户|收款方|交易商户)[：:]\\s*([^，,。；;\\n]{1,36})"),
        Regex("在\\s*([^，,。；;消费支出付款刷卡快捷网上完成\\n]{2,36}?)\\s*(?:完成)?(?:网上消费|网上支付|快捷支付|消费|支出|付款|刷卡)"),
        Regex("于(?:\\d{1,4}年)?(?:\\d{1,2}月\\d{1,2}日)?(?:\\s*\\d{1,2}:\\d{2}(?::\\d{2})?)?\\s*(?:在)?\\s*([^，,。；;消费支出付款刷卡快捷网上完成\\n]{2,36}?)\\s*(?:完成)?(?:网上消费|网上支付|快捷支付|消费|支出|付款|刷卡)"),
        Regex("\\(([^()（）]{2,30})\\)\\s*(?:完成)?(?:消费|支出|付款|扣款)"),
        Regex("消费(?:交易)?(?:人民币|RMB|CNY|美元|USD|日元|JPY|马币|马来西亚林吉特|林吉特|令吉|MYR|RM|[¥￥$])?\\s*[\\d,.]+\\s*(?:元|美元|美金|USD|日元|日圆|JPY|马币|马来西亚林吉特|林吉特|令吉|MYR|RM)?[，,]\\s*(?:商户[：:]?)?([^，,。；;可用当前余额如有\\n]{2,32})")
    )

    fun isAgriculturalBankSms(sender: String, body: String): Boolean {
        val cleanSender = sender.trim()
        val cleanBody = body.trim()
        if (cleanSender.contains("95599")) return true
        if (cleanBody.contains("中国农业银行") || cleanBody.contains("农业银行") || cleanBody.contains("农行")) {
            return true
        }
        return false
    }

    fun parse(
        sender: String,
        body: String,
        timestampMs: Long = System.currentTimeMillis(),
        ratesSnapshot: ExchangeRatesSnapshot = ExchangeRateManager.currentSnapshot()
    ): ParsedTransaction? {
        val text = body.trim()
        if (text.isBlank()) return null

        // 1. 仅采集中国农业银行短信，其他银行一律跳过
        if (!isAgriculturalBankSms(sender, text)) {
            return null
        }

        // 2. 排除验证码、返现、还款、营销、账单汇总类短信
        if (rejectKeywords.any { text.contains(it, ignoreCase = true) }) {
            return null
        }

        // 3. 剥离「可用余额 / 当前余额 / 可用额度」尾部，只在真实交易主体子句中提取
        val coreText = stripBalanceTail(text)

        // 4. 交易主体子句必须命中消费/支出类动词
        if (spendKeywords.none { coreText.contains(it, ignoreCase = true) }) {
            return null
        }

        // 5. 提取币种与金额（外币自动按汇率折算为人民币分）
        val (currency, originalAmount) = extractCurrencyAndAmount(coreText) ?: return null
        val amountCents = if (currency == CurrencyCode.CNY) {
            AmountParser.parseToCents(String.format(Locale.US, "%.2f", originalAmount)) ?: return null
        } else {
            ExchangeRateManager.convertToCnyCents(originalAmount, currency, ratesSnapshot)
        }
        if (amountCents <= 0L) return null

        // 6. 提取卡号尾号和收款商户
        val cardMatch = cardLast4Regex.find(coreText) ?: cardLast4Regex.find(text)
        val cardLast4 = cardMatch?.let { m ->
            m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
        }
        val merchant = extractMerchant(coreText)
            ?: buildString {
                append("农业银行")
                if (cardLast4 != null) append("($cardLast4)")
                append("消费")
            }

        val note = buildString {
            append(cardLast4?.let { "尾号$it 农行信用卡" } ?: "农行信用卡短信")
            if (currency != CurrencyCode.CNY) {
                val origFmt = if (currency == CurrencyCode.JPY) {
                    String.format(Locale.US, "%.0f", originalAmount)
                } else {
                    String.format(Locale.US, "%.2f", originalAmount)
                }
                val rateFmt = if (currency == CurrencyCode.JPY) {
                    String.format(Locale.US, "%.4f", ratesSnapshot.rateToCny(currency))
                } else {
                    String.format(Locale.US, "%.3f", ratesSnapshot.rateToCny(currency))
                }
                append(" · 原币 ${currency.code} $origFmt (汇率 $rateFmt)")
            }
        }

        return ParsedTransaction(
            amountCents = amountCents,
            type = TransactionType.EXPENSE,
            source = TransactionSource.CREDIT_CARD_SMS,
            counterparty = merchant,
            category = CategoryClassifier.classify(merchant, coreText),
            cardLast4 = cardLast4,
            bankName = "中国农业银行",
            note = note,
            rawText = text,
            timestamp = timestampMs
        )
    }

    private fun stripBalanceTail(text: String): String {
        val stripped = balanceClauseRegex.replace(text, "").trim()
        return stripped.ifBlank { text }
    }

    private fun extractCurrencyAndAmount(coreText: String): Pair<CurrencyCode, Double>? {
        // 先找紧跟消费动词的「金额+币种」或「币种+金额」，谁起始位置更靠前就取谁
        val verbCandidates = mutableListOf<Triple<Int, CurrencyCode, Double>>()

        verbCurrencyFirstRegex.find(coreText)?.let { m ->
            val cur = mapTokenToCurrency(m.groupValues[1])
            val amt = m.groupValues[2].replace(",", "").toDoubleOrNull()
            if (cur != null && amt != null && amt > 0.0) {
                verbCandidates += Triple(m.range.first, cur, amt)
            }
        }
        verbAmountFirstRegex.find(coreText)?.let { m ->
            val amt = m.groupValues[1].replace(",", "").toDoubleOrNull()
            val cur = mapTokenToCurrency(m.groupValues[2])
            if (cur != null && amt != null && amt > 0.0) {
                verbCandidates += Triple(m.range.first, cur, amt)
            }
        }
        verbCandidates
            .minWithOrNull(compareBy<Triple<Int, CurrencyCode, Double>> { it.first }.thenBy { if (it.second == CurrencyCode.CNY) 1 else 0 })
            ?.let { return it.second to it.third }

        // 动词后没写币种名称但有纯数字（默认人民币）
        verbPlainAmountRegex.find(coreText)?.let { m ->
            val amt = m.groupValues[1].replace(",", "").toDoubleOrNull()
            if (amt != null && amt > 0.0) {
                return CurrencyCode.CNY to amt
            }
        }

        // 兜底：在整个核心交易段里按出现位置最早的带币种金额提取
        val fallbackCandidates = mutableListOf<Triple<Int, CurrencyCode, Double>>()
        anyCurrencyFirstRegex.find(coreText)?.let { m ->
            val cur = mapTokenToCurrency(m.groupValues[1])
            val amt = m.groupValues[2].replace(",", "").toDoubleOrNull()
            if (cur != null && amt != null && amt > 0.0) {
                fallbackCandidates += Triple(m.range.first, cur, amt)
            }
        }
        anyAmountFirstRegex.find(coreText)?.let { m ->
            val amt = m.groupValues[1].replace(",", "").toDoubleOrNull()
            val cur = mapTokenToCurrency(m.groupValues[2])
            if (cur != null && amt != null && amt > 0.0) {
                fallbackCandidates += Triple(m.range.first, cur, amt)
            }
        }
        return fallbackCandidates.minByOrNull { it.first }?.let { it.second to it.third }
    }

    private fun mapTokenToCurrency(rawToken: String): CurrencyCode? {
        val token = rawToken.trim().uppercase(Locale.ROOT)
        return when {
            token in setOf("USD", "US$", "$", "美元", "美金") -> CurrencyCode.USD
            token in setOf("JPY", "日元", "日圆", "円") -> CurrencyCode.JPY
            token in setOf("MYR", "RM", "马币", "马来西亚林吉特", "林吉特", "令吉") -> CurrencyCode.MYR
            token in setOf("CNY", "RMB", "人民币", "¥", "￥", "元") -> CurrencyCode.CNY
            else -> null
        }
    }

    private fun extractMerchant(coreText: String): String? {
        for (regex in merchantPatterns) {
            val match = regex.find(coreText)
            val candidate = match?.groupValues?.getOrNull(1)?.trim()
                ?.trim('"', '\'', '“', '”', '(', ')', '（', '）', '【', '】', ' ')
            if (!candidate.isNullOrBlank() &&
                candidate.length >= 2 &&
                !candidate.contains("余额") &&
                !candidate.contains("可用") &&
                !candidate.contains("附属卡") &&
                !candidate.contains("主卡") &&
                !candidate.all { it.isDigit() }
            ) {
                return candidate
            }
        }
        return null
    }
}
