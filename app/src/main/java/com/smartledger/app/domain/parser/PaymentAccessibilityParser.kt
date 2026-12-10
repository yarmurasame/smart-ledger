package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import kotlin.math.roundToLong

data class ScreenParseResult(
    val transaction: ParsedTransaction?,
    val skipReason: String? = null
)

/**
 * 无障碍读屏解析器（纯 Kotlin，便于单元测试）：
 * 专门捕获微信小程序付款等「不弹系统通知」但会展示「支付成功 / 付款成功 / Payment Successful」结果页的交易。
 */
object PaymentAccessibilityParser {

    /** App 首页 / 消息盒子 / 底部导航页特征词：防止首页消息预览卡片触发重复记账 */
    private val homeOrFeedPageMarkers = listOf(
        "松开刷新", "扫一扫", "搜索框", "惠出境", "境外出行",
        "新支付消息", "条新支付消息", "服务消息", "消息盒子",
        "通讯录", "朋友圈", "我关注的"
    )

    /** 历史账单列表 / 历史账单详情页特征词：避免用户自己翻账单时误触发重复记账 */
    private val historyListPageMarkers = listOf(
        "全部账单", "月账单", "收支统计", "零钱明细", "账单明细",
        "查看全部账单", "交易记录", "消费明细", "历史账单", "Transaction History",
        "交易单号", "商户单号", "支付时间", "当前状态", "收单机构", "订单号"
    )

    /** 支付成功页底部确认按钮特征（用于区分真正刚付款的页面与仅显示「账单详情」的历史详情页） */
    private val resultActionButtons = listOf("完成", "返回商家", "回首页", "继续逛逛", "Done")

    /** 退还 / 退款 / 充值 / 提现 / 还款成功页：不计入消费支出 */
    private val rejectPageMarkers = listOf(
        "退款成功", "已退款", "已退还", "退还成功", "已退回", "原路退回",
        "充值成功", "零钱充值", "提现成功", "转入成功", "转出到银行卡",
        "还款成功", "已还款", "返现成功", "刷卡金", "立减金",
        "reload successful", "top up successful", "top-up successful",
        "refund successful", "refunded", "cashback"
    )

    private val wechatSuccessMarkers = listOf("支付成功", "付款成功", "已支付")
    private val alipaySuccessMarkers = listOf("付款成功", "支付成功", "交易成功")
    private val bocSuccessMarkers = listOf("交易成功", "支付成功", "付款成功", "消费成功")
    private val tngSuccessMarkers = listOf("payment successful", "paydirect successful", "duitnow qr successful", "paid successfully")

    private val merchantLabelPrefixes = listOf(
        "收款方", "收款商户", "商户全称", "商户名称", "付款给", "支付给", "收款人", "商家",
        "paid to", "merchant", "recipient", "pay to", "to"
    )

    private val noiseTokens = setOf(
        "支付成功", "付款成功", "已支付", "交易成功", "消费成功", "完成", "返回商家", "回首页", "去看看",
        "返回", "关闭", "微信支付", "支付宝", "支付宝支付", "零钱", "零钱通", "使用零钱支付", "使用零钱通支付",
        "付款方式", "支付方式", "银行卡", "信用卡", "储蓄卡", "支付优惠", "优惠", "汇率", "标价",
        "满减", "立减", "随机立减", "订单详情", "查看账单", "查看详情", "账单详情", "电子凭证",
        "微信支付安全保障", "摇优惠", "支付有优惠", "领取优惠", "更多服务", "客服",
        "商家处理中", "商家处理中，请稍候", "商家收款成功", "商家已收款", "商户已收款",
        "请稍候", "订单金额", "支付消息", "服务消息", "处理中", "已收款",
        "付款凭证", "可向商家出示此页面作为付款凭证",
        "done", "close", "share", "receipt", "payment successful", "successful",
        "amount", "total", "payment method", "ewallet balance", "touch 'n go ewallet"
    )

    private val relativeTimeOrNoticeRegex = Regex(
        """^(?:\d+\s*(?:秒|分钟|小时|天)前|刚刚|昨天.*|前天.*|\d+\s*条.*消息.*)$"""
    )

    private val currencySymbolOnlyRegex = Regex("""^(?:¥|￥|RM|MYR|USD|US\$|\$|JPY|JP¥|CNY|RMB)$""", RegexOption.IGNORE_CASE)
    private val pureNumberRegex = Regex("""^-?(\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?$""")
    private val amountWithSymbolRegex = Regex(
        """(RM|MYR|USD|US\$|\$|JPY|JP¥|CNY|RMB|¥|￥)\s*-?((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val amountWithSuffixRegex = Regex(
        """-?((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)\s*(元|人民币|美元|日元|林吉特|马币|RM|MYR|USD|JPY)""",
        RegexOption.IGNORE_CASE
    )
    private val discountOrBalanceContextRegex = Regex(
        """(优惠|立减|折扣|省|减|余额|可用|额度|原价|满\d+|积分|手续费|返现|汇率|标价|港币|HKD|\bcashback\b|\bbalance\b|\bdiscount\b|\bsaved\b|\bfee\b|\brate\b)""",
        RegexOption.IGNORE_CASE
    )

    fun parse(
        packageName: String,
        screenTexts: List<String>,
        timestamp: Long = System.currentTimeMillis(),
        ratesSnapshot: ExchangeRatesSnapshot = ExchangeRateManager.currentSnapshot()
    ): ParsedTransaction? = parseWithReason(packageName, screenTexts, timestamp, ratesSnapshot).transaction

    fun parseWithReason(
        packageName: String,
        screenTexts: List<String>,
        timestamp: Long = System.currentTimeMillis(),
        ratesSnapshot: ExchangeRatesSnapshot = ExchangeRateManager.currentSnapshot()
    ): ScreenParseResult {
        val source = NotificationParser.resolveSource(packageName, "", "")
            ?: return ScreenParseResult(null, "非监控支付 App：$packageName")

        val rawSplit = screenTexts
            .flatMap { it.split('\n', '\r') }
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .take(160)

        // 若单条无障碍 contentDescription 用逗号合并了「支付成功，商户，金额」，拆开以便统一解析
        val cleanedLines = if (rawSplit.size == 1 && rawSplit[0].contains('，')) {
            rawSplit[0].split('，', ',').map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            rawSplit
        }

        if (cleanedLines.size < 2) {
            return ScreenParseResult(null, "屏幕文本节点过少")
        }

        val joined = cleanedLines.joinToString(" | ")
        val joinedLower = joined.lowercase()

        if (homeOrFeedPageMarkers.any { joinedLower.contains(it.lowercase()) }) {
            return ScreenParseResult(null, "App首页或消息盒子页面，跳过防误采")
        }

        if (historyListPageMarkers.any { joinedLower.contains(it.lowercase()) }) {
            return ScreenParseResult(null, "账单历史/详情浏览页，跳过防误采")
        }
        // 仅当页面出现「账单详情」且没有「完成/返回商家/回首页」等刚付款结果页按钮时，才判定为历史账单详情页
        val hasResultActionBtn = cleanedLines.any { line ->
            resultActionButtons.any { btn -> line.equals(btn, ignoreCase = true) }
        }
        if (joinedLower.contains("账单详情") && !hasResultActionBtn) {
            return ScreenParseResult(null, "账单详情浏览页（无支付完成按钮），跳过防误采")
        }

        if (rejectPageMarkers.any { joinedLower.contains(it.lowercase()) }) {
            return ScreenParseResult(null, "退款/充值/提现/还款成功页，不计入支出")
        }

        val successIdx = findSuccessAnchorIndex(source, cleanedLines)
        if (successIdx < 0) {
            return ScreenParseResult(null, "未出现支付成功确认标识")
        }

        val amountCandidates = extractAmountCandidates(cleanedLines, source)
        if (amountCandidates.isEmpty()) {
            return ScreenParseResult(null, "支付成功页未识别到金额")
        }
        // 页面同时出现过多独立金额往往是列表页/商城页，防误采
        if (amountCandidates.size > 4) {
            return ScreenParseResult(null, "页面包含过多金额节点(${amountCandidates.size}个)，疑似列表页跳过")
        }

        // 优先取在「支付成功」之后且非优惠/余额上下文的第一个主金额；若都在前面则取第一个非噪声金额
        val primaryAmount = amountCandidates.firstOrNull { it.lineIndex >= successIdx && !it.isDiscountOrBalance }
            ?: amountCandidates.firstOrNull { !it.isDiscountOrBalance }
            ?: return ScreenParseResult(null, "仅检测到余额或优惠金额，跳过")

        val currency = primaryAmount.currency
        val convertedCents = if (currency == CurrencyCode.CNY) {
            primaryAmount.rawCents
        } else {
            val originalMajor = primaryAmount.rawCents / 100.0
            ExchangeRateManager.convertToCnyCents(originalMajor, currency, ratesSnapshot)
        }
        if (convertedCents <= 0L) {
            return ScreenParseResult(null, "折算后金额无效")
        }

        val counterparty = extractCounterparty(
            lines = cleanedLines,
            successIdx = successIdx,
            amountIdx = primaryAmount.lineIndex,
            source = source
        )

        val defaultBank = when (source) {
            TransactionSource.WECHAT_NOTIFICATION -> "微信支付"
            TransactionSource.ALIPAY_NOTIFICATION -> "支付宝"
            TransactionSource.TNG_NOTIFICATION -> "Touch 'n Go eWallet"
            TransactionSource.BOC_NOTIFICATION -> "中国银行"
            else -> source.displayName
        }

        val note = buildString {
            append("屏幕自动采集")
            if (currency != CurrencyCode.CNY) {
                val orig = AmountParser.formatCents(primaryAmount.rawCents)
                val rateStr = "%.4f".format(ratesSnapshot.rateToCny(currency)).trimEnd('0').trimEnd('.')
                append(" · 原币 ${currency.symbol}$orig ${currency.code}（汇率 $rateStr）")
            }
        }

        val tx = ParsedTransaction(
            amountCents = convertedCents,
            type = TransactionType.EXPENSE,
            source = source,
            counterparty = counterparty,
            category = CategoryClassifier.classify(counterparty, note),
            bankName = defaultBank,
            note = note,
            rawText = "[屏幕采集] ${joined.take(400)}",
            timestamp = timestamp
        )
        return ScreenParseResult(tx, null)
    }

    private fun findSuccessAnchorIndex(source: TransactionSource, lines: List<String>): Int {
        val markers = when (source) {
            TransactionSource.WECHAT_NOTIFICATION -> wechatSuccessMarkers
            TransactionSource.ALIPAY_NOTIFICATION -> alipaySuccessMarkers
            TransactionSource.BOC_NOTIFICATION -> bocSuccessMarkers
            TransactionSource.TNG_NOTIFICATION -> tngSuccessMarkers
            else -> emptyList()
        }
        // 精确或短句命中，避免文章正文里带「支付成功」字样误触发
        for (i in lines.indices) {
            val line = lines[i]
            val lower = line.lowercase()
            if (line.length <= 28 && markers.any { lower.contains(it) }) {
                return i
            }
        }
        // TNG 有时分成两行："Successful" + 另一行 "Paid to ..." / "DuitNow QR"
        if (source == TransactionSource.TNG_NOTIFICATION) {
            val succ = lines.indexOfFirst { it.equals("Successful", ignoreCase = true) || it.equals("Payment Successful", ignoreCase = true) }
            val hasPayCue = lines.any { l ->
                val lower = l.lowercase()
                lower.contains("paid to") || lower.contains("merchant") || lower.contains("duitnow") || lower.contains("paydirect")
            }
            if (succ >= 0 && hasPayCue) return succ
        }
        return -1
    }

    private data class AmountCandidate(
        val lineIndex: Int,
        val rawCents: Long,
        val currency: CurrencyCode,
        val isDiscountOrBalance: Boolean
    )

    private fun extractAmountCandidates(
        lines: List<String>,
        source: TransactionSource
    ): List<AmountCandidate> {
        val result = mutableListOf<AmountCandidate>()
        val defaultCurrency = if (source == TransactionSource.TNG_NOTIFICATION) CurrencyCode.MYR else CurrencyCode.CNY

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val prevLine = lines.getOrNull(i - 1).orEmpty()
            val contextBad = discountOrBalanceContextRegex.containsMatchIn(line) ||
                (prevLine.length <= 16 && discountOrBalanceContextRegex.containsMatchIn(prevLine))

            // 1. 货币符号单独一个节点 + 下一节点纯数字（微信新版结果页常见：["￥", "28.50"]）
            if (currencySymbolOnlyRegex.matches(line) && i + 1 < lines.size && pureNumberRegex.matches(lines[i + 1])) {
                val curr = mapTokenToCurrency(line, defaultCurrency)
                val cents = parseCentsStrict(lines[i + 1])
                if (cents != null && cents > 0L) {
                    result += AmountCandidate(i, cents, curr, contextBad)
                    i += 2
                    continue
                }
            }

            // 2. 货币前缀 + 数字
            val prefixMatch = amountWithSymbolRegex.find(line)
            if (prefixMatch != null) {
                val curr = mapTokenToCurrency(prefixMatch.groupValues[1], defaultCurrency)
                val cents = parseCentsStrict(prefixMatch.groupValues[2])
                if (cents != null && cents > 0L) {
                    result += AmountCandidate(i, cents, curr, contextBad)
                    i++
                    continue
                }
            }

            // 3. 数字 + 货币后缀
            val suffixMatch = amountWithSuffixRegex.find(line)
            if (suffixMatch != null) {
                val curr = mapTokenToCurrency(suffixMatch.groupValues[2], defaultCurrency)
                val cents = parseCentsStrict(suffixMatch.groupValues[1])
                if (cents != null && cents > 0L) {
                    result += AmountCandidate(i, cents, curr, contextBad)
                    i++
                    continue
                }
            }

            // 4. 独立带两位小数的纯数字（如 "-18.50" 或 "28.00"，防止匹配到年份/订单号）
            if (pureNumberRegex.matches(line) && line.contains('.')) {
                val cents = parseCentsStrict(line.removePrefix("-"))
                if (cents != null && cents in 1L..50_000_000L) {
                    result += AmountCandidate(i, cents, defaultCurrency, contextBad)
                }
            }
            i++
        }
        return result
    }

    private fun extractCounterparty(
        lines: List<String>,
        successIdx: Int,
        amountIdx: Int,
        source: TransactionSource
    ): String {
        // 策略 1：明确标签（如 "收款方" 下一个节点，或 "收款方：星巴克"）
        for (i in lines.indices) {
            val line = lines[i]
            val lower = line.lowercase()
            for (prefix in merchantLabelPrefixes) {
                if (lower == prefix || lower == "$prefix:" || lower == "$prefix：") {
                    val next = lines.getOrNull(i + 1)
                    if (next != null && isValidCounterpartyCandidate(next)) {
                        return next.take(40)
                    }
                } else if (lower.startsWith("$prefix:") || lower.startsWith("$prefix：") || lower.startsWith("$prefix ")) {
                    val rest = line.substring(prefix.length).trimStart(':', '：', ' ')
                    if (isValidCounterpartyCandidate(rest)) {
                        return rest.take(40)
                    }
                }
            }
        }

        // 策略 2：支付成功锚点附近（优先在 successIdx 与 amountIdx 之间，其次紧跟 amountIdx 之后 1-2 行）
        val searchRange = buildList {
            if (amountIdx > successIdx + 1) {
                for (k in (successIdx + 1) until amountIdx) add(k)
            }
            for (k in (successIdx - 2).coerceAtLeast(0) until successIdx) add(k)
            for (k in (amountIdx + 1)..(amountIdx + 3).coerceAtMost(lines.lastIndex)) add(k)
        }
        for (idx in searchRange) {
            val candidate = lines[idx]
            if (isValidCounterpartyCandidate(candidate)) {
                return candidate.take(40)
            }
        }

        return when (source) {
            TransactionSource.WECHAT_NOTIFICATION -> "微信支付"
            TransactionSource.ALIPAY_NOTIFICATION -> "支付宝消费"
            TransactionSource.TNG_NOTIFICATION -> "TNG消费"
            TransactionSource.BOC_NOTIFICATION -> "中国银行消费"
            else -> "支付消费"
        }
    }

    private fun isValidCounterpartyCandidate(text: String): Boolean {
        val cleaned = text.trim()
        if (cleaned.length < 2 || cleaned.length > 36) return false
        val lower = cleaned.lowercase()
        if (noiseTokens.contains(lower)) return false
        if (currencySymbolOnlyRegex.matches(cleaned)) return false
        if (pureNumberRegex.matches(cleaned)) return false
        if (amountWithSymbolRegex.containsMatchIn(cleaned)) return false
        if (amountWithSuffixRegex.containsMatchIn(cleaned)) return false
        if (discountOrBalanceContextRegex.containsMatchIn(cleaned)) return false
        // 排除时间格式（2026-12-09 / 14:30 / 1小时前）、消息提示与状态文案
        if (Regex("""^\d{2,4}[-/:年]\d{1,2}.*""").matches(cleaned)) return false
        if (relativeTimeOrNoticeRegex.matches(cleaned)) return false
        if (cleaned.contains("处理中") || cleaned.contains("请稍候") || cleaned.contains("收款成功") ||
            cleaned.contains("支付消息") || cleaned.contains("服务消息")
        ) return false
        if (cleaned.startsWith("付款给") || cleaned.startsWith("支付给")) return false
        return true
    }

    private fun mapTokenToCurrency(token: String, fallback: CurrencyCode): CurrencyCode {
        return when (token.uppercase()) {
            "RM", "MYR", "林吉特", "马币" -> CurrencyCode.MYR
            "USD", "US$", "$", "美元" -> CurrencyCode.USD
            "JPY", "JP¥", "日元" -> CurrencyCode.JPY
            "CNY", "RMB", "¥", "￥", "元", "人民币" -> CurrencyCode.CNY
            else -> fallback
        }
    }

    private fun parseCentsStrict(numberText: String): Long? {
        val normalized = numberText.replace(",", "").removePrefix("-").trim()
        val value = normalized.toDoubleOrNull() ?: return null
        if (value <= 0.0 || value > 1_000_000.0) return null
        return (value * 100.0).roundToLong()
    }
}
