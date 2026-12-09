package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity

object ExclusionMatcher {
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

                ExclusionMatchType.REGEX ->
                    runCatching {
                        Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(target) ||
                            Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(combined)
                    }.getOrDefault(false)
            }
        }
    }
}
