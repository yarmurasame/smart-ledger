package com.smartledger.app.security

import java.net.URI
import java.util.Locale

/**
 * 隐私脱敏、URL 防 SSRF 校验与正则 ReDoS 安全检查工具（纯 JVM，无 Android 强依赖）。
 */
object PrivacySanitizer {
    private val balanceRegex = Regex(
        "(可用余额|当前余额|账户余额|余额|可用额度|剩余额度|信用额度|活期余额)\\s*[:：]?\\s*(?:人民币|RMB|CNY|USD|美元|马币|MYR|RM|日元|JPY|[¥￥$])?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?",
        RegexOption.IGNORE_CASE
    )
    private val otpCodeRegex = Regex(
        "(验证码|校验码|动态码|动态密码|确认码|安全码|OTP|verification\\s+code)\\s*[:：为是]?\\s*(\\d{4,8})",
        RegexOption.IGNORE_CASE
    )
    private val spacedCardRegex = Regex("(?<!\\d)(\\d{4})[\\s-]\\d{4}[\\s-]\\d{4}[\\s-](\\d{3,4})(?!\\d)")
    private val idCardRegex = Regex("(?<!\\d)([1-9]\\d{5})(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?!\\d)")
    private val longCardOrAccountRegex = Regex("(?<!\\d)(\\d{4})\\d{4,11}(\\d{4})(?!\\d)")
    private val cnPhoneRegex = Regex("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)")
    private val emailRegex = Regex("([A-Za-z0-9._%+-]{1,2})[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})")

    // 拦截典型嵌套量词 ReDoS 炸弹，如 (a+)+、(.*)*、([a-z]+){2,}、(.+?)+
    private val nestedQuantifierRegex = Regex("\\([^()]*[+*][^()]*\\)\\s*(?:[+*]|\\{\\d*,)")
    private val repeatedGroupWildcardRegex = Regex("\\([^()]*\\{[\\d,]+\\}[^()]*\\)\\s*(?:[+*]|\\{\\d*,)")

    const val MAX_REGEX_PATTERN_LENGTH = 128
    const val MAX_STORED_RAW_TEXT_LENGTH = 320

    /**
     * 对诊断日志与落盘原文进行敏感信息脱敏：
     * - 掩码余额/可用额度数字（保留标签词，便于核对解析行为）
     * - 掩码短信验证码/动态码、带空格/连字符的银行卡号
     * - 掩码 18 位身份证号、12~19 位银行卡号/长流水账号、11 位手机号、邮箱用户名
     * - 保留支付金额、商户名和交易关键词，不影响排障
     */
    fun sanitizeLogText(raw: String): String {
        if (raw.isBlank()) return raw
        var out = raw
        out = balanceRegex.replace(out) { m -> "${m.groupValues[1]} ***" }
        out = otpCodeRegex.replace(out) { m -> "${m.groupValues[1]} ******" }
        out = spacedCardRegex.replace(out) { m -> "${m.groupValues[1]} **** **** ${m.groupValues[2]}" }
        out = idCardRegex.replace(out) { m -> "${m.groupValues[1]}**********" }
        out = longCardOrAccountRegex.replace(out) { m -> "${m.groupValues[1]}****${m.groupValues[2]}" }
        out = cnPhoneRegex.replace(out) { m -> "${m.groupValues[1]}****${m.groupValues[2]}" }
        out = emailRegex.replace(out) { m -> "${m.groupValues[1]}***${m.groupValues[2]}" }
        return out
    }

    /**
     * 对落盘到数据库的原始短信/通知文本执行脱敏与长度截断（数据最小化）。
     */
    fun sanitizeForStorage(raw: String, minimalMode: Boolean = false): String {
        if (minimalMode || raw.isBlank()) return ""
        val sanitized = sanitizeLogText(raw.trim())
        return if (sanitized.length > MAX_STORED_RAW_TEXT_LENGTH) {
            sanitized.take(MAX_STORED_RAW_TEXT_LENGTH - 1) + "…"
        } else {
            sanitized
        }
    }

    /**
     * 校验用户自定义正则表达式是否安全（防语法崩溃与灾难性回溯 ReDoS）。
     * 返回 null 表示安全；返回非空字符串表示拒绝原因。
     */
    fun validateSafeRegex(pattern: String): String? {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) return "正则表达式不能为空"
        if (trimmed.length > MAX_REGEX_PATTERN_LENGTH) {
            return "正则表达式过长（上限 $MAX_REGEX_PATTERN_LENGTH 字符）"
        }
        if (nestedQuantifierRegex.containsMatchIn(trimmed) ||
            repeatedGroupWildcardRegex.containsMatchIn(trimmed)
        ) {
            return "检测到高危嵌套重复量词（可能引发卡顿），请简化正则表达式"
        }
        return runCatching {
            Regex(trimmed, RegexOption.IGNORE_CASE)
            null
        }.getOrElse {
            "正则表达式语法无效：${it.message?.take(60) ?: "请检查括号与转义"}"
        }
    }

    /**
     * 校验公开网络 HTTPS 地址，拦截明文 HTTP、userinfo 伪装以及本机/局域网私网 SSRF 目标。
     */
    fun isSafePublicHttpsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        return runCatching {
            val uri = URI(trimmed)
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            if (!uri.rawUserInfo.isNullOrEmpty()) return false
            val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
            if (host.isBlank() || isPrivateOrLocalHost(host)) return false
            val port = uri.port
            if (port != -1 && port !in 1..65535) return false
            true
        }.getOrDefault(false)
    }

    internal fun isPrivateOrLocalHost(host: String): Boolean {
        val clean = host.lowercase(Locale.ROOT).trim().removePrefix("[").removeSuffix("]")
        if (clean.isEmpty()) return true
        // 拦截纯十进制/十六进制整数 IP 绕过（如 2130706433 / 0x7f000001）
        if (Regex("^\\d+$").matches(clean) || Regex("^0x[0-9a-f]+$").matches(clean)) {
            return true
        }
        // 拦截 IPv4-mapped IPv6（如 ::ffff:127.0.0.1 或 ::ffff:7f00:1）
        if (clean.startsWith("::ffff:")) {
            val mapped = clean.removePrefix("::ffff:")
            if (isPrivateOrLocalHost(mapped) || !mapped.contains(".")) return true
        }
        if (clean == "localhost" ||
            clean.endsWith(".localhost") ||
            clean.endsWith(".local") ||
            clean.endsWith(".internal") ||
            clean == "::1" ||
            clean == "0:0:0:0:0:0:0:1" ||
            clean == "::" ||
            clean.startsWith("fe80:") ||
            clean.startsWith("fc") ||
            clean.startsWith("fd")
        ) {
            return true
        }
        // 拦截所有点分纯数字 / 八进制 / 十六进制 IP 变形（如 0177.0.0.1、0x7f.0.0.1、127.1）
        val dotParts = clean.split('.')
        if (dotParts.size in 2..4 && dotParts.all { Regex("^(?:\\d+|0x[0-9a-f]+)$").matches(it) }) {
            if (dotParts.size != 4) return true
            if (dotParts.any { it.startsWith("0x") || (it.length > 1 && it.startsWith("0")) }) return true
            val a = dotParts[0].toIntOrNull() ?: return true
            val b = dotParts[1].toIntOrNull() ?: return true
            val c = dotParts[2].toIntOrNull() ?: return true
            val d = dotParts[3].toIntOrNull() ?: return true
            if (a > 255 || b > 255 || c > 255 || d > 255) return true
            if (a == 0 || a == 10 || a == 127) return true
            if (a == 169 && b == 254) return true
            if (a == 172 && b in 16..31) return true
            if (a == 192 && b == 168) return true
            if (a == 100 && b in 64..127) return true
        }
        return false
    }
}
