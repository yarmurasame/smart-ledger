package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.security.PrivacySanitizer

object ExclusionMatcher {
    private const val MAX_REGEX_INPUT_LENGTH = 500

    /**
     * 检查给定收款对象（及可选备注）是否命中启用中的忽略规则。
     * 返回命中的第一条规则，未命中则返回 null。
     */
    fun findMatchingRule(
        counterparty: String,
        rules: List<ExclusionRuleEntity>,
        note: String = ""
    ): ExclusionRuleEntity? {
        val target = counterparty.trim()
        val combined = if (note.isBlank()) target else "$target ${note.trim()}"

        return rules.firstOrNull { rule ->
            if (!rule.enabled) return@firstOrNull false
            val pattern = rule.pattern.trim()
            if (pattern.isEmpty()) return@firstOrNull false

            when (rule.matchType) {
                ExclusionMatchType.CONTAINS ->
                    target.contains(pattern, ignoreCase = true) ||
                        combined.contains(pattern, ignoreCase = true)

                ExclusionMatchType.EXACT ->
                    target.equals(pattern, ignoreCase = true)

                ExclusionMatchType.REGEX -> {
                    if (PrivacySanitizer.validateSafeRegex(pattern) != null) {
                        return@firstOrNull false
                    }
                    val safeTarget = target.take(MAX_REGEX_INPUT_LENGTH)
                    val safeCombined = combined.take(MAX_REGEX_INPUT_LENGTH)
                    runCatching {
                        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
                        regex.containsMatchIn(safeTarget) || regex.containsMatchIn(safeCombined)
                    }.getOrDefault(false)
                }
            }
        }
    }
}
