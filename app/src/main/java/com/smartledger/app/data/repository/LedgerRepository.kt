package com.smartledger.app.data.repository

import com.smartledger.app.data.local.BudgetDao
import com.smartledger.app.data.local.ExclusionRuleDao
import com.smartledger.app.data.local.TransactionDao
import com.smartledger.app.data.model.BudgetEntity
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.parser.BillImportParser
import com.smartledger.app.domain.parser.CategoryClassifier
import com.smartledger.app.domain.parser.DedupKeyGenerator
import com.smartledger.app.domain.parser.ExclusionMatcher
import com.smartledger.app.domain.parser.ParsedTransaction
import kotlinx.coroutines.flow.Flow
import java.io.InputStream
import java.util.Calendar

enum class IngestStatus {
    INSERTED,
    INSERTED_EXCLUDED,
    SKIPPED_DUPLICATE,
    DROPPED_BY_RULE
}

data class ImportSummary(
    val totalParsed: Int = 0,
    val inserted: Int = 0,
    val markedExcluded: Int = 0,
    val skippedDuplicate: Int = 0,
    val droppedByRule: Int = 0
)

data class BudgetAlertInfo(
    val yearMonth: String,
    val spentCents: Long,
    val limitCents: Long,
    val percent: Int,
    val isOverLimit: Boolean
)

class LedgerRepository(
    private val transactionDao: TransactionDao,
    private val exclusionRuleDao: ExclusionRuleDao,
    private val budgetDao: BudgetDao,
    private val onBudgetAlert: (BudgetAlertInfo) -> Unit = {}
) {
    fun observeAllTransactions(): Flow<List<TransactionEntity>> = transactionDao.observeAll()

    fun observeExclusionRules(): Flow<List<ExclusionRuleEntity>> = exclusionRuleDao.observeAll()

    fun observeBudget(yearMonth: String): Flow<BudgetEntity?> = budgetDao.observeBudget(yearMonth)

    suspend fun ingestParsed(
        parsed: ParsedTransaction,
        checkBudget: Boolean = true
    ): IngestStatus {
        val enabledRules = exclusionRuleDao.getEnabledRules()
        val matchedRule = ExclusionMatcher.findMatchingRule(
            counterparty = parsed.counterparty,
            rules = enabledRules,
            note = parsed.note
        )

        if (matchedRule?.action == ExclusionAction.DROP_ON_CAPTURE) {
            return IngestStatus.DROPPED_BY_RULE
        }

        // 跨渠道近似防重：同金额在 3 分钟内若已有记录（如通知栏已抓到，后续又导入账单），避免重复入账
        val nearDupCount = transactionDao.countNearDuplicates(
            amountCents = parsed.amountCents,
            timestamp = parsed.timestamp,
            windowMs = 180_000L,
            counterparty = parsed.counterparty,
            sourceName = parsed.source.name
        )
        if (nearDupCount > 0) {
            return IngestStatus.SKIPPED_DUPLICATE
        }

        val dedupKey = DedupKeyGenerator.generate(
            source = parsed.source,
            amountCents = parsed.amountCents,
            counterparty = parsed.counterparty,
            timestampMs = parsed.timestamp
        )

        val isExcluded = matchedRule != null
        val excludedReason = matchedRule?.let { "规则排除：${it.pattern}" }

        val entity = TransactionEntity(
            amountCents = parsed.amountCents,
            type = parsed.type,
            source = parsed.source,
            counterparty = parsed.counterparty,
            category = parsed.category ?: CategoryClassifier.classify(parsed.counterparty, parsed.note),
            cardLast4 = parsed.cardLast4,
            bankName = parsed.bankName,
            note = parsed.note,
            rawText = parsed.rawText,
            timestamp = parsed.timestamp,
            dedupKey = dedupKey,
            isExcluded = isExcluded,
            excludedReason = excludedReason
        )

        val insertedId = transactionDao.insertIgnore(entity)
        if (insertedId == -1L) {
            return IngestStatus.SKIPPED_DUPLICATE
        }

        if (checkBudget && !isExcluded && parsed.type == TransactionType.EXPENSE) {
            evaluateBudgetAlert(parsed.timestamp)
        }

        return if (isExcluded) IngestStatus.INSERTED_EXCLUDED else IngestStatus.INSERTED
    }

    suspend fun addManualTransaction(
        amountCents: Long,
        counterparty: String,
        category: ExpenseCategory,
        type: TransactionType = TransactionType.EXPENSE,
        note: String = "",
        timestamp: Long = System.currentTimeMillis()
    ): IngestStatus {
        return ingestParsed(
            ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = TransactionSource.MANUAL,
                counterparty = counterparty.ifBlank { "手动记账" },
                category = category,
                bankName = "手动记账",
                note = note,
                rawText = note,
                timestamp = timestamp
            )
        )
    }

    suspend fun importBill(
        fileName: String,
        inputStream: InputStream,
        password: String? = null
    ): ImportSummary {
        val parsedList = BillImportParser.parseStream(fileName, inputStream, password)
        var inserted = 0
        var markedExcluded = 0
        var skippedDuplicate = 0
        var droppedByRule = 0

        for (item in parsedList) {
            when (ingestParsed(item, checkBudget = false)) {
                IngestStatus.INSERTED -> inserted++
                IngestStatus.INSERTED_EXCLUDED -> {
                    inserted++
                    markedExcluded++
                }
                IngestStatus.SKIPPED_DUPLICATE -> skippedDuplicate++
                IngestStatus.DROPPED_BY_RULE -> droppedByRule++
            }
        }

        if (inserted > 0) {
            evaluateBudgetAlert(System.currentTimeMillis())
        }

        return ImportSummary(
            totalParsed = parsedList.size,
            inserted = inserted,
            markedExcluded = markedExcluded,
            skippedDuplicate = skippedDuplicate,
            droppedByRule = droppedByRule
        )
    }

    suspend fun toggleTransactionExcluded(entity: TransactionEntity) {
        val next = !entity.isExcluded
        val reason = if (next) "手动标记不计入统计" else null
        transactionDao.setExcluded(entity.id, next, reason)
    }

    suspend fun updateTransactionCategory(entity: TransactionEntity, category: ExpenseCategory) {
        transactionDao.update(entity.copy(category = category))
    }

    suspend fun deleteTransaction(entity: TransactionEntity) {
        transactionDao.delete(entity)
    }

    suspend fun clearCreditCardSmsTransactions(): Int {
        return transactionDao.deleteBySource(TransactionSource.CREDIT_CARD_SMS.name)
    }

    suspend fun addExclusionRule(
        pattern: String,
        matchType: ExclusionMatchType = ExclusionMatchType.CONTAINS,
        action: ExclusionAction = ExclusionAction.MARK_EXCLUDED,
        note: String = "",
        applyToHistory: Boolean = true
    ) {
        val cleaned = pattern.trim()
        if (cleaned.isEmpty()) return
        exclusionRuleDao.upsert(
            ExclusionRuleEntity(
                pattern = cleaned,
                matchType = matchType,
                action = action,
                enabled = true,
                note = note.trim()
            )
        )
        if (applyToHistory) {
            reapplyExclusionRulesToHistory()
        }
    }

    suspend fun toggleExclusionRule(rule: ExclusionRuleEntity, reapplyHistory: Boolean = true) {
        exclusionRuleDao.update(rule.copy(enabled = !rule.enabled))
        if (reapplyHistory) {
            reapplyExclusionRulesToHistory()
        }
    }

    suspend fun deleteExclusionRule(rule: ExclusionRuleEntity, reapplyHistory: Boolean = true) {
        exclusionRuleDao.delete(rule)
        if (reapplyHistory) {
            reapplyExclusionRulesToHistory()
        }
    }

    /**
     * 按当前启用中的排除规则重新评估历史流水：
     * - 命中规则 -> 标记为不计入统计
     * - 未命中规则且原本是因为规则排除的 -> 恢复计入统计（不覆盖用户手动排除）
     */
    suspend fun reapplyExclusionRulesToHistory(): Int {
        val rules = exclusionRuleDao.getEnabledRules()
        val all = transactionDao.getAllOnce()
        val updated = mutableListOf<TransactionEntity>()

        for (tx in all) {
            val matched = ExclusionMatcher.findMatchingRule(tx.counterparty, rules, tx.note)
            if (matched != null) {
                val reason = "规则排除：${matched.pattern}"
                if (!tx.isExcluded || tx.excludedReason != reason) {
                    updated += tx.copy(isExcluded = true, excludedReason = reason)
                }
            } else if (tx.isExcluded && tx.excludedReason?.startsWith("规则排除：") == true) {
                updated += tx.copy(isExcluded = false, excludedReason = null)
            }
        }
        if (updated.isNotEmpty()) {
            transactionDao.updateAll(updated)
        }
        return updated.size
    }

    suspend fun saveBudget(yearMonth: String, limitCents: Long, alertThresholdPercent: Int) {
        budgetDao.upsert(
            BudgetEntity(
                yearMonth = yearMonth,
                limitCents = limitCents.coerceAtLeast(0L),
                alertThresholdPercent = alertThresholdPercent.coerceIn(10, 100)
            )
        )
    }

    suspend fun evaluateBudgetAlert(timestampMs: Long) {
        val (yearMonth, startMs, endMs) = monthBounds(timestampMs)
        val budget = budgetDao.getBudget(yearMonth) ?: return
        if (budget.limitCents <= 0L) return

        val spent = transactionDao.sumIncludedExpenseInRange(startMs, endMs)
        val percent = ((spent * 100L) / budget.limitCents).toInt()
        if (percent >= budget.alertThresholdPercent) {
            onBudgetAlert(
                BudgetAlertInfo(
                    yearMonth = yearMonth,
                    spentCents = spent,
                    limitCents = budget.limitCents,
                    percent = percent,
                    isOverLimit = spent >= budget.limitCents
                )
            )
        }
    }

    companion object {
        fun monthBounds(timestampMs: Long): Triple<String, Long, Long> {
            val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH)
            val ym = "%04d-%02d".format(year, month + 1)

            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val start = cal.timeInMillis

            cal.add(Calendar.MONTH, 1)
            val end = cal.timeInMillis
            return Triple(ym, start, end)
        }
    }
}
