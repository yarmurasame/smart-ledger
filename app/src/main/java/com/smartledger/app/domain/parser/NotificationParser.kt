package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import java.util.Locale

data class NotificationParseResult(
    val transaction: ParsedTransaction?,
    val reason: String
)

/**
 * 统一解析系统应用通知：
 * 1. 微信支付通知（com.tencent.mm，含折叠多条前缀清理与宽口径支付凭证适配）
 * 2. 支付宝通知（com.eg.android.AlipayGphone）
 * 3. Touch 'n Go eWallet / TNG 通知（my.com.tngdigital.ewallet，自动马币折算人民币）
 * 4. MAE by Maybank2u / Maybank 通知（com.maybank2u.life 等，纯通知监听、马币自动折算，过滤 Secure2u 审批）
 * 5. 中国银行 / 缤纷生活 / 中行海外 App 通知（支持多币种折算与余额尾部剥离）
 */
object NotificationParser {
    const val WECHAT_PACKAGE = "com.tencent.mm"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val TNG_PACKAGE = "my.com.tngdigital.ewallet"
    const val MAE_PACKAGE = "com.maybank2u.life"
    const val M2U_PACKAGE = "com.maybank2u.m2umobile"
    const val M2U_BIZ_PACKAGE = "com.maybank2u.business"
    const val BOC_PACKAGE = "com.chinamworld.bocmbci"
    const val BOC_CREDIT_PACKAGE = "com.boc.bocop.container"
    const val BOC_CREDIT_ALT_PACKAGE = "com.boc.creditcard"
    const val BOC_MY_PACKAGE = "com.boc.mobilebanking.my"
    const val BOC_OVERSEAS_PACKAGE = "com.boc.mobilebanking"

    private val bocExactPackages = setOf(
        BOC_PACKAGE,
        BOC_CREDIT_PACKAGE,
        BOC_CREDIT_ALT_PACKAGE,
        BOC_MY_PACKAGE,
        BOC_OVERSEAS_PACKAGE
    )

    private val numExpr = """(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)"""

    // 剥离尾部余额描述，彻底避免把账户余额 / 可用额度误抓成消费金额
    private val balanceTailRegex = Regex(
        "(?:[，,。；;\\s]*(?:当前余额|可用余额|账户余额|交易后余额|零钱余额|可用额度|剩余余额|卡内余额|余额|Available\\s+Balance|Remaining\\s+Balance|Current\\s+Balance|Balance\\s+is|Balance)[：:为]?\\s*.*$)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val collapsePrefixRegex = Regex("^\\[\\d+条\\]\\s*")

    private val refundKeywords = listOf(
        "退还", "退款", "退回", "原路退回", "退货", "退费", "退票", "返还", "返现",
        "冲正", "冲账", "冲销", "撤销", "refund", "reversal", "reversed", "cashback"
    )

    private val commonIgnoreKeywords = listOf(
        "验证码", "动态口令", "登录提醒", "异地登录", "好友请求", "撤回了一条消息",
        "语音通话", "视频通话", "账单已出", "还款提醒", "还款成功", "自动还款",
        "otp", "tac ", "verification code", "login alert", "sign-in", "one-time password"
    )

    // 微信 & 支付宝关键词
    private val cnExpenseKeywords = listOf(
        "已支付", "支付成功", "付款", "扣款", "扣费", "支出", "消费", "已扣",
        "交易成功", "转出", "花呗", "支付金额", "消费金额", "付款金额", "扣款金额", "订单金额", "记账金额"
    )
    private val cnIncomeKeywords = listOf(
        "收款到账", "已收款", "收到转账", "收钱码收款", "向你转账", "已存入",
        "收到红包", "到账", "收款成功", "收入"
    )

    // TNG 关键词（英/中双语）
    private val tngExpenseKeywords = listOf(
        "paid", "payment", "deducted", "deduction", "spent", "purchase",
        "transferred", "transfer to", "sent rm", "sent myr", "auto-debit",
        "paydirect", "rfid", "toll", "duitnow qr", "bill payment",
        "付款", "支付", "扣款", "扣费", "消费", "转出", "支出"
    )
    private val tngIncomeKeywords = listOf(
        "received", "credited", "money received", "incoming",
        "收到", "收款", "转入", "到账"
    )
    private val tngIgnoreKeywords = listOf(
        "reload", "top up", "top-up", "topup", "cash in", "auto-reload",
        "充值", "go+ earnings", "daily earnings", "voucher", "promo", "rewards"
    )

    // MAE (Maybank) 关键词（英/马来/中）
    private val maeExpenseKeywords = listOf(
        "paid", "payment", "spent", "purchase", "deducted", "deduction", "debit",
        "debited", "charged", "transferred", "transfer to", "sent rm", "sent myr",
        "duitnow qr", "qrpay", "qr pay", "card spend", "was used", "auto-debit",
        "bill payment", "jompay", "fpx", "pembayaran", "bayaran", "dibelanjakan",
        "付款", "支付", "消费", "扣款", "转出", "支出"
    )
    private val maeIncomeKeywords = listOf(
        "received", "credited", "money received", "incoming", "transfer received",
        "diterima", "dikreditkan", "收到", "收款", "转入", "到账", "入账"
    )
    private val maeIgnoreKeywords = listOf(
        "secure2u", "approve", "authorise", "authorize", "pending approval",
        "tap to approve", "confirm your transaction", "reject",
        "failed", "unsuccessful", "declined", "rejected", "expired",
        "tabung", "top up your mae", "reload your mae", "promo", "campaign",
        "rewards", "voucher", "e-statement", "statement is ready", "bill reminder"
    )

    // 中国银行关键词（中/英双语）
    private val bocExpenseKeywords = listOf(
        "消费", "支出", "扣款", "扣费", "付款", "支付", "支取", "转出",
        "快捷支付", "银联", "pos", "网银", "缴费", "刷卡", "网上支付",
        "spent", "paid", "payment", "purchase", "debit", "charged", "withdrawal", "transferred"
    )
    private val bocIncomeKeywords = listOf(
        "收入", "转入", "入账", "收款", "到账", "存入", "工资", "代发",
        "credited", "received", "deposit", "incoming"
    )

    private val currencyPatterns: List<Pair<CurrencyCode, Regex>> = listOf(
        CurrencyCode.MYR to Regex("(?:MYR|RM)\\s*$numExpr", RegexOption.IGNORE_CASE),
        CurrencyCode.MYR to Regex("$numExpr\\s*(?:马来西亚林吉特|林吉特|马币|(?:MYR|RM)\\b)", RegexOption.IGNORE_CASE),
        CurrencyCode.USD to Regex("(?:USD|US\\$|美元)\\s*$numExpr", RegexOption.IGNORE_CASE),
        CurrencyCode.USD to Regex("$numExpr\\s*(?:美元|美金|USD)", RegexOption.IGNORE_CASE),
        CurrencyCode.JPY to Regex("(?:JPY|日元)\\s*$numExpr", RegexOption.IGNORE_CASE),
        CurrencyCode.JPY to Regex("$numExpr\\s*(?:日元|日币|JPY)", RegexOption.IGNORE_CASE),
        CurrencyCode.CNY to Regex("(?:[¥￥]|RMB|CNY|人民币)\\s*$numExpr", RegexOption.IGNORE_CASE),
        CurrencyCode.CNY to Regex("$numExpr\\s*(?:人民币|元|CNY|RMB)", RegexOption.IGNORE_CASE)
    )

    private val verbAmountRegex = Regex(
        "(?:支付|付款|扣款|扣费|支出|消费|转出|金额|收款|到账|入账|paid|payment\\s+of|deducted|received|spent)[：:为]?\\s*(?:[¥￥]|RMB|CNY|人民币|RM|MYR|USD|JPY)?\\s*$numExpr\\s*元?",
        RegexOption.IGNORE_CASE
    )

    private val cnCounterpartyPatterns = listOf(
        Regex("(?:收款方|商户名称|商户|商家|交易对方|对方户名|对方)[：:]\\s*([^，,。；;\\n]{1,40})"),
        Regex("向\\s*([^，,。；;付款支付转账\\n]{1,30}?)\\s*(?:付款|支付|转账)"),
        Regex("在\\s*([^，,。；;消费支付付款\\n]{1,30}?)\\s*(?:消费|支付|付款)"),
        Regex("给\\s*([^，,。；;转账付款\\n]{1,30}?)\\s*(?:转账|付款)"),
        Regex("付款给\\s*([^，,。；;\\n]{1,30})")
    )

    private val enCounterpartyPatterns = listOf(
        Regex("(?:merchant|recipient|payee)[：:]\\s*([^.,;\\n]{1,40})", RegexOption.IGNORE_CASE),
        Regex("(?:paid|payment|transferred|sent|transfer|spent|debited|charged|used)\\s+(?:of\\s+|for\\s+)?(?:rm|myr|usd|jpy|cny)?\\s*[\\d,.]+\\s+(?:to|at|for)\\s+([^.,;\\n]{1,45})", RegexOption.IGNORE_CASE),
        Regex("\\b(?:to|at|from|kepada)\\s+([A-Za-z0-9\\u4e00-\\u9fa5][A-Za-z0-9\\u4e00-\\u9fa5\\s&'\\-/().]{1,40})", RegexOption.IGNORE_CASE)
    )

    private val cardTailRegex = Regex("(?:尾号|账户|卡号|信用卡|借记卡|ending\\s*(?:in)?|card\\s*\\*+)\\s*[（(]?(\\d{4})[）)]?", RegexOption.IGNORE_CASE)

    fun isWatchedPackage(packageName: String): Boolean {
        return resolveSource(packageName, "", "") != null
    }

    /**
     * 无障碍读屏白名单：显式排除 MAE (Maybank) 等强风控银行 App，仅通过系统通知监听记账。
     */
    fun isAccessibilityWatchedPackage(packageName: String): Boolean {
        val src = resolveSource(packageName, "", "") ?: return false
        return src != TransactionSource.MAE_NOTIFICATION
    }

    fun resolveSource(packageName: String, title: String, content: String): TransactionSource? {
        val pkg = packageName.trim().lowercase(Locale.US)
        if (pkg.isBlank()) return null
        return when {
            pkg == WECHAT_PACKAGE || pkg.startsWith("$WECHAT_PACKAGE.") -> TransactionSource.WECHAT_NOTIFICATION
            pkg == ALIPAY_PACKAGE.lowercase(Locale.US) || pkg.startsWith("com.eg.android.alipaygphone") ->
                TransactionSource.ALIPAY_NOTIFICATION
            pkg == TNG_PACKAGE || pkg.contains("tngdigital") -> TransactionSource.TNG_NOTIFICATION
            pkg == MAE_PACKAGE || pkg == M2U_PACKAGE || pkg == M2U_BIZ_PACKAGE ||
                pkg.startsWith("com.maybank2u.") || pkg.contains("maybank") ->
                TransactionSource.MAE_NOTIFICATION
            pkg in bocExactPackages || pkg.contains("chinamworld.boc") || pkg.startsWith("com.boc.") ->
                TransactionSource.BOC_NOTIFICATION
            pkg.contains("boc") && (
                title.contains("中国银行") || content.contains("中国银行") ||
                    title.contains("缤纷生活") || content.contains("缤纷生活") ||
                    title.contains("Bank of China", ignoreCase = true) ||
                    content.contains("Bank of China", ignoreCase = true)
                ) -> TransactionSource.BOC_NOTIFICATION
            else -> null
        }
    }

    fun parse(
        packageName: String,
        title: String,
        content: String,
        timestampMs: Long = System.currentTimeMillis(),
        ratesSnapshot: ExchangeRatesSnapshot = ExchangeRateManager.currentSnapshot()
    ): ParsedTransaction? {
        return parseWithReason(packageName, title, content, timestampMs, ratesSnapshot).transaction
    }

    fun parseWithReason(
        packageName: String,
        title: String,
        content: String,
        timestampMs: Long = System.currentTimeMillis(),
        ratesSnapshot: ExchangeRatesSnapshot = ExchangeRateManager.currentSnapshot()
    ): NotificationParseResult {
        val cleanTitle = title.trim()
        val cleanContent = content.trim().replace(collapsePrefixRegex, "")
        val source = resolveSource(packageName, cleanTitle, cleanContent)
            ?: return NotificationParseResult(null, "非监听目标应用($packageName)")

        val fullText = buildString {
            if (cleanTitle.isNotBlank()) append(cleanTitle)
            if (cleanContent.isNotBlank()) {
                if (isNotEmpty()) append(' ')
                append(cleanContent)
            }
        }.trim()
        if (fullText.isBlank()) return NotificationParseResult(null, "通知标题和正文为空")

        if (commonIgnoreKeywords.any { fullText.contains(it, ignoreCase = true) }) {
            return NotificationParseResult(null, "命中忽略关键词（验证码/登录/还款/通话等）")
        }
        if (refundKeywords.any { fullText.contains(it, ignoreCase = true) }) {
            return NotificationParseResult(null, "命中退还/退款/返现关键词，不计入支出")
        }

        // 先剥离尾部余额文本，避免余额干扰金额提取
        val bodyWithoutBalance = stripBalanceTail(fullText)

        return when (source) {
            TransactionSource.WECHAT_NOTIFICATION -> parseWeChat(cleanTitle, cleanContent, fullText, bodyWithoutBalance, timestampMs, ratesSnapshot)
            TransactionSource.ALIPAY_NOTIFICATION -> parseAlipay(cleanTitle, cleanContent, fullText, bodyWithoutBalance, timestampMs, ratesSnapshot)
            TransactionSource.TNG_NOTIFICATION -> parseTng(cleanTitle, cleanContent, fullText, bodyWithoutBalance, timestampMs, ratesSnapshot)
            TransactionSource.MAE_NOTIFICATION -> parseMae(cleanTitle, cleanContent, fullText, bodyWithoutBalance, timestampMs, ratesSnapshot)
            TransactionSource.BOC_NOTIFICATION -> parseBoc(cleanTitle, cleanContent, fullText, bodyWithoutBalance, timestampMs, ratesSnapshot)
            else -> NotificationParseResult(null, "不支持的通知来源")
        }
    }

    private fun parseWeChat(
        cleanTitle: String,
        cleanContent: String,
        fullText: String,
        bodyWithoutBalance: String,
        timestampMs: Long,
        ratesSnapshot: ExchangeRatesSnapshot
    ): NotificationParseResult {
        val isExplicitWeChatPaySender = cleanTitle.contains("微信支付") ||
            cleanTitle.contains("微信收款") ||
            cleanTitle.contains("记账本") ||
            cleanContent.startsWith("微信支付")

        val hasPayHint = isExplicitWeChatPaySender ||
            fullText.contains("支付凭证") ||
            fullText.contains("零钱") ||
            fullText.contains("付款") ||
            fullText.contains("收款") ||
            fullText.contains("扣费") ||
            fullText.contains("扣款") ||
            fullText.contains("支付成功")

        if (!hasPayHint) {
            return NotificationParseResult(null, "微信普通聊天或非支付通知")
        }

        val isIncome = cnIncomeKeywords.any { bodyWithoutBalance.contains(it) }
        val isExpense = cnExpenseKeywords.any { bodyWithoutBalance.contains(it) }

        val extracted = extractAmountAndCurrency(bodyWithoutBalance, defaultCurrency = CurrencyCode.CNY)
            ?: return NotificationParseResult(
                null,
                if (fullText.contains("支付凭证") || fullText.contains("收到了一条消息")) {
                    "微信通知未包含金额（可能是隐私折叠或仅推「微信支付凭证」）"
                } else {
                    "未识别到有效金额"
                }
            )

        // 若标题已明确是“微信支付”且有金额，即使正文省略了“支付成功”也按支出记录
        if (!isIncome && !isExpense && !isExplicitWeChatPaySender) {
            return NotificationParseResult(null, "缺少明确的收支关键词")
        }

        val type = if (isIncome && !isExpense) TransactionType.INCOME else TransactionType.EXPENSE
        val (amountCents, fxNote) = toCnyCentsAndNote(extracted.first, extracted.second, ratesSnapshot)
        val counterparty = extractCounterparty(bodyWithoutBalance, preferEnglish = false) ?: "微信商户"
        val bankName = when {
            fullText.contains("零钱通") -> "微信零钱通"
            fullText.contains("零钱") -> "微信零钱"
            else -> "微信支付"
        }
        val finalNote = mergeNote(cleanTitle, fxNote)

        return NotificationParseResult(
            transaction = ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = counterparty,
                category = CategoryClassifier.classify(counterparty, cleanContent),
                bankName = bankName,
                note = finalNote,
                rawText = fullText,
                timestamp = timestampMs
            ),
            reason = "已识别微信${type.displayName} ¥${AmountParser.formatCents(amountCents)}"
        )
    }

    private fun parseAlipay(
        cleanTitle: String,
        cleanContent: String,
        fullText: String,
        bodyWithoutBalance: String,
        timestampMs: Long,
        ratesSnapshot: ExchangeRatesSnapshot
    ): NotificationParseResult {
        val isIncome = cnIncomeKeywords.any { bodyWithoutBalance.contains(it) }
        val isExpense = cnExpenseKeywords.any { bodyWithoutBalance.contains(it) }
        if (!isIncome && !isExpense) {
            return NotificationParseResult(null, "支付宝非动账通知")
        }

        val extracted = extractAmountAndCurrency(bodyWithoutBalance, defaultCurrency = CurrencyCode.CNY)
            ?: return NotificationParseResult(null, "未识别到有效金额")

        val type = if (isIncome && !isExpense) TransactionType.INCOME else TransactionType.EXPENSE
        val (amountCents, fxNote) = toCnyCentsAndNote(extracted.first, extracted.second, ratesSnapshot)
        val counterparty = extractCounterparty(bodyWithoutBalance, preferEnglish = false) ?: "支付宝商户"
        val bankName = when {
            fullText.contains("花呗") -> "支付宝花呗"
            fullText.contains("余额宝") -> "支付宝余额宝"
            else -> "支付宝"
        }

        return NotificationParseResult(
            transaction = ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = TransactionSource.ALIPAY_NOTIFICATION,
                counterparty = counterparty,
                category = CategoryClassifier.classify(counterparty, cleanContent),
                bankName = bankName,
                note = mergeNote(cleanTitle, fxNote),
                rawText = fullText,
                timestamp = timestampMs
            ),
            reason = "已识别支付宝${type.displayName} ¥${AmountParser.formatCents(amountCents)}"
        )
    }

    private fun parseTng(
        cleanTitle: String,
        cleanContent: String,
        fullText: String,
        bodyWithoutBalance: String,
        timestampMs: Long,
        ratesSnapshot: ExchangeRatesSnapshot
    ): NotificationParseResult {
        if (tngIgnoreKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }) {
            return NotificationParseResult(null, "TNG 充值/营销通知，已忽略防重复")
        }

        val isIncome = tngIncomeKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }
        val isExpense = tngExpenseKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }
        if (!isIncome && !isExpense) {
            return NotificationParseResult(null, "TNG 非交易通知")
        }

        val extracted = extractAmountAndCurrency(bodyWithoutBalance, defaultCurrency = CurrencyCode.MYR)
            ?: return NotificationParseResult(null, "TNG 通知未识别到有效金额")

        val type = if (isIncome && !isExpense) TransactionType.INCOME else TransactionType.EXPENSE
        val (amountCents, fxNote) = toCnyCentsAndNote(extracted.first, extracted.second, ratesSnapshot)
        val counterparty = extractCounterparty(bodyWithoutBalance, preferEnglish = true) ?: "TNG 商户"
        val finalNote = mergeNote(cleanTitle.ifBlank { "TNG eWallet" }, fxNote)

        return NotificationParseResult(
            transaction = ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = TransactionSource.TNG_NOTIFICATION,
                counterparty = counterparty,
                category = CategoryClassifier.classify(counterparty, cleanContent),
                bankName = "TNG eWallet",
                note = finalNote,
                rawText = fullText,
                timestamp = timestampMs
            ),
            reason = "已识别 TNG ${type.displayName} ¥${AmountParser.formatCents(amountCents)}"
        )
    }

    private fun parseMae(
        cleanTitle: String,
        cleanContent: String,
        fullText: String,
        bodyWithoutBalance: String,
        timestampMs: Long,
        ratesSnapshot: ExchangeRatesSnapshot
    ): NotificationParseResult {
        if (maeIgnoreKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }) {
            return NotificationParseResult(null, "MAE 审批/营销/失败通知，已忽略")
        }

        val isIncome = maeIncomeKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }
        val isExpense = maeExpenseKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }
        if (!isIncome && !isExpense) {
            return NotificationParseResult(null, "MAE 非交易通知")
        }

        val extracted = extractAmountAndCurrency(bodyWithoutBalance, defaultCurrency = CurrencyCode.MYR)
            ?: return NotificationParseResult(null, "MAE 通知未识别到有效金额")

        val type = if (isIncome && !isExpense) TransactionType.INCOME else TransactionType.EXPENSE
        val (amountCents, fxNote) = toCnyCentsAndNote(extracted.first, extracted.second, ratesSnapshot)
        val cardTail = cardTailRegex.find(fullText)?.groupValues?.getOrNull(1)
        val counterparty = extractCounterparty(bodyWithoutBalance, preferEnglish = true)
            ?: if (cardTail != null) "MAE 卡(尾号$cardTail)" else "MAE 商户"
        val bankLabel = if (cardTail != null) "MAE Maybank(尾号$cardTail)" else "MAE (Maybank)"
        val finalNote = mergeNote(cleanTitle.ifBlank { "MAE by Maybank2u" }, fxNote)

        return NotificationParseResult(
            transaction = ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = TransactionSource.MAE_NOTIFICATION,
                counterparty = counterparty,
                category = CategoryClassifier.classify(counterparty, cleanContent),
                cardLast4 = cardTail,
                bankName = bankLabel,
                note = finalNote,
                rawText = fullText,
                timestamp = timestampMs
            ),
            reason = "已识别 MAE ${type.displayName} ¥${AmountParser.formatCents(amountCents)}"
        )
    }

    private fun parseBoc(
        cleanTitle: String,
        cleanContent: String,
        fullText: String,
        bodyWithoutBalance: String,
        timestampMs: Long,
        ratesSnapshot: ExchangeRatesSnapshot
    ): NotificationParseResult {
        val isIncome = bocIncomeKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }
        val isExpense = bocExpenseKeywords.any { bodyWithoutBalance.contains(it, ignoreCase = true) }
        val isPrivacyFoldedAlert = !isIncome && !isExpense && (
            fullText.contains("动账提醒") || fullText.contains("动账通知") || fullText.contains("交易提醒")
            )
        if (isPrivacyFoldedAlert) {
            return NotificationParseResult(
                null,
                "中国银行通知已隐私折叠（原文不含金额，请检查中行消息设置或手机通知详情设置）"
            )
        }
        if (!isIncome && !isExpense) {
            return NotificationParseResult(null, "中国银行非动账通知")
        }

        val defaultCurrency = if (
            bodyWithoutBalance.contains("MYR", ignoreCase = true) ||
            bodyWithoutBalance.contains("RM", ignoreCase = true) ||
            bodyWithoutBalance.contains("林吉特")
        ) CurrencyCode.MYR else CurrencyCode.CNY

        val extracted = extractAmountAndCurrency(bodyWithoutBalance, defaultCurrency = defaultCurrency)
            ?: return NotificationParseResult(null, "中国银行通知未识别到有效金额")

        val type = if (isIncome && !isExpense) TransactionType.INCOME else TransactionType.EXPENSE
        val (amountCents, fxNote) = toCnyCentsAndNote(extracted.first, extracted.second, ratesSnapshot)
        val cardTail = cardTailRegex.find(fullText)?.groupValues?.getOrNull(1)
        val counterparty = extractCounterparty(bodyWithoutBalance, preferEnglish = false)
            ?: if (cardTail != null) "中国银行(尾号$cardTail)" else "中国银行消费"
        val bankLabel = if (cardTail != null) "中国银行(尾号$cardTail)" else "中国银行"
        val finalNote = mergeNote(cleanTitle.ifBlank { "中国银行动账提醒" }, fxNote)

        return NotificationParseResult(
            transaction = ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = TransactionSource.BOC_NOTIFICATION,
                counterparty = counterparty,
                category = CategoryClassifier.classify(counterparty, cleanContent),
                bankName = bankLabel,
                note = finalNote,
                rawText = fullText,
                timestamp = timestampMs
            ),
            reason = "已识别中国银行${type.displayName} ¥${AmountParser.formatCents(amountCents)}"
        )
    }

    private fun stripBalanceTail(text: String): String {
        val stripped = text.replace(balanceTailRegex, "").trim()
        return stripped.ifBlank { text }
    }

    private fun extractAmountAndCurrency(text: String, defaultCurrency: CurrencyCode): Pair<Double, CurrencyCode>? {
        for ((currency, regex) in currencyPatterns) {
            val match = regex.find(text)
            if (match != null) {
                val value = match.groupValues[1].replace(",", "").toDoubleOrNull()
                if (value != null && value > 0.0) {
                    return value to currency
                }
            }
        }
        val verbMatch = verbAmountRegex.find(text)
        if (verbMatch != null) {
            val value = verbMatch.groupValues[1].replace(",", "").toDoubleOrNull()
            if (value != null && value > 0.0) {
                return value to defaultCurrency
            }
        }
        return null
    }

    private fun toCnyCentsAndNote(
        originalAmount: Double,
        currency: CurrencyCode,
        ratesSnapshot: ExchangeRatesSnapshot
    ): Pair<Long, String> {
        val cents = ExchangeRateManager.convertToCnyCents(originalAmount, currency, ratesSnapshot)
        if (currency == CurrencyCode.CNY) return cents to ""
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
        return cents to "原币 ${currency.code} $origFmt (汇率 $rateFmt)"
    }

    private fun mergeNote(base: String, fxNote: String): String {
        val a = base.trim()
        val b = fxNote.trim()
        return when {
            a.isBlank() -> b
            b.isBlank() -> a
            else -> "$a · $b"
        }
    }

    private fun extractCounterparty(text: String, preferEnglish: Boolean): String? {
        val patterns = if (preferEnglish) {
            enCounterpartyPatterns + cnCounterpartyPatterns
        } else {
            cnCounterpartyPatterns + enCounterpartyPatterns
        }
        for (regex in patterns) {
            val match = regex.find(text)
            if (match != null) {
                val party = match.groupValues[1]
                    .replace(Regex("\\s+(?:on|via|with|using|at\\s+\\d{1,2}:\\d{2})\\b.*$", RegexOption.IGNORE_CASE), "")
                    .trim()
                    .trimEnd('。', '，', ',', '；', ';', '!', '！', '.', ':')
                if (party.isNotBlank() && party.length in 2..40 && !party.matches(Regex("^[\\d,.\\s]+$"))) {
                    return party
                }
            }
        }
        return null
    }
}
