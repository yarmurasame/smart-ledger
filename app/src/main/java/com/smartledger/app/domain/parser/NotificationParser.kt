package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType

object NotificationParser {
    const val WECHAT_PACKAGE = "com.tencent.mm"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

    private val expenseKeywords = listOf(
        "已支付", "支付成功", "付款", "扣款", "支出", "消费", "已扣", "交易成功", "花呗"
    )
    private val incomeKeywords = listOf(
        "收款到账", "已收款", "收到转账", "收钱码收款", "向你转账", "已存入", "收到红包"
    )
    private val refundKeywords = listOf(
        "退还", "退款", "退回", "原路退回", "退货", "退费", "返还", "冲正", "撤销"
    )
    private val ignoreKeywords = listOf(
        "验证码", "登录", "好友请求", "撤回了一条消息", "语音通话", "视频通话", "账单已出",
        "还款提醒", "积分", "抽奖", "优惠券", "签到"
    )

    private val amountPatterns = listOf(
        Regex("(?:[¥￥]|RMB\\s*|人民币\\s*)(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)"),
        Regex("(?:支付|付款|扣款|支出|消费|金额|收款)[：:为]?\\s*(?:[¥￥]|RMB\\s*|人民币\\s*)?(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)\\s*元?"),
        Regex("(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)\\s*元")
    )

    private val counterpartyPatterns = listOf(
        Regex("(?:收款方|商户|商家|交易对方)[：:]\\s*([^，,。；;\\n]+)"),
        Regex("向\\s*([^，,。；;付款支付转账\\n]{1,30}?)\\s*(?:付款|支付|转账)"),
        Regex("在\\s*([^，,。；;消费支付付款\\n]{1,30}?)\\s*(?:消费|支付|付款)"),
        Regex("给\\s*([^，,。；;转账付款\\n]{1,30}?)\\s*(?:转账|付款)")
    )

    fun parse(
        packageName: String,
        title: String,
        content: String,
        timestampMs: Long = System.currentTimeMillis()
    ): ParsedTransaction? {
        val source = when (packageName) {
            WECHAT_PACKAGE -> TransactionSource.WECHAT_NOTIFICATION
            ALIPAY_PACKAGE -> TransactionSource.ALIPAY_NOTIFICATION
            else -> return null
        }

        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        val fullText = "$cleanTitle $cleanContent".trim()
        if (fullText.isBlank()) return null

        // 过滤明显非交易通知及退还/退款通知（退还不计入支出）
        if (ignoreKeywords.any { fullText.contains(it, ignoreCase = true) }) {
            return null
        }
        if (refundKeywords.any { fullText.contains(it, ignoreCase = true) }) {
            return null
        }

        // 微信需要避免把好友普通聊天（包含“50元”等字样）误判为支付通知
        if (source == TransactionSource.WECHAT_NOTIFICATION) {
            val isWeChatPay = cleanTitle.contains("微信支付") ||
                cleanContent.contains("微信支付") ||
                cleanContent.contains("零钱") ||
                cleanContent.contains("付款") ||
                cleanContent.contains("收款")
            if (!isWeChatPay) return null
        }

        val isIncome = incomeKeywords.any { fullText.contains(it) }
        val isExpense = expenseKeywords.any { fullText.contains(it) }
        if (!isIncome && !isExpense) return null

        val amountCents = extractAmountCents(fullText) ?: return null
        val type = if (isIncome && !isExpense) TransactionType.INCOME else TransactionType.EXPENSE

        val counterparty = extractCounterparty(fullText)
            ?: if (source == TransactionSource.WECHAT_NOTIFICATION) "微信商户" else "支付宝商户"

        val bankName = when {
            fullText.contains("花呗") -> "支付宝花呗"
            fullText.contains("余额宝") -> "支付宝余额宝"
            fullText.contains("零钱通") -> "微信零钱通"
            fullText.contains("零钱") -> "微信零钱"
            source == TransactionSource.WECHAT_NOTIFICATION -> "微信支付"
            else -> "支付宝"
        }

        return ParsedTransaction(
            amountCents = amountCents,
            type = type,
            source = source,
            counterparty = counterparty,
            category = CategoryClassifier.classify(counterparty, cleanContent),
            bankName = bankName,
            note = cleanTitle,
            rawText = fullText,
            timestamp = timestampMs
        )
    }

    private fun extractAmountCents(text: String): Long? {
        for (regex in amountPatterns) {
            val match = regex.find(text)
            if (match != null) {
                val cents = AmountParser.parseToCents(match.groupValues[1])
                if (cents != null) return cents
            }
        }
        return null
    }

    private fun extractCounterparty(text: String): String? {
        for (regex in counterpartyPatterns) {
            val match = regex.find(text)
            if (match != null) {
                val party = match.groupValues[1]
                    .trim()
                    .trimEnd('。', '，', ',', '；', ';', '!', '！')
                if (party.isNotBlank() && party.length <= 40) {
                    return party
                }
            }
        }
        return null
    }
}
