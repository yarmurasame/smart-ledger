package com.smartledger.app.data.repository

import com.smartledger.app.data.local.BudgetDao
import com.smartledger.app.data.local.CounterpartyCategoryRuleDao
import com.smartledger.app.data.local.ExclusionRuleDao
import com.smartledger.app.data.local.PendingDuplicateDao
import com.smartledger.app.data.local.TransactionDao
import com.smartledger.app.data.model.BudgetEntity
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.PendingDuplicateEntity
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.domain.parser.BillImportParser
import com.smartledger.app.domain.parser.CategoryClassifier
import com.smartledger.app.domain.parser.DedupKeyGenerator
import com.smartledger.app.domain.parser.ExclusionMatcher
import com.smartledger.app.domain.parser.ParsedTransaction
import com.smartledger.app.security.BackupRestoreSummary
import com.smartledger.app.security.EncryptedBackupManager
import com.smartledger.app.security.LedgerBackupPayload
import com.smartledger.app.security.PrivacySanitizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class IngestStatus {
    INSERTED,
    INSERTED_EXCLUDED,
    PENDING_DUPLICATE,
    SKIPPED_DUPLICATE,
    DROPPED_BY_RULE
}

data class ImportSummary(
    val totalParsed: Int = 0,
    val inserted: Int = 0,
    val markedExcluded: Int = 0,
    val pendingDuplicate: Int = 0,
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

data class RecordedTransactionNotice(
    val amountCents: Long,
    val type: TransactionType,
    val counterparty: String,
    val category: ExpenseCategory,
    val source: TransactionSource,
    val isExcluded: Boolean
)

class LedgerRepository(
    private val transactionDao: TransactionDao,
    private val exclusionRuleDao: ExclusionRuleDao,
    private val budgetDao: BudgetDao,
    private val pendingDuplicateDao: PendingDuplicateDao,
    private val categoryRuleDao: CounterpartyCategoryRuleDao,
    private val onBudgetAlert: (BudgetAlertInfo) -> Unit = {},
    private val onTransactionRecorded: (RecordedTransactionNotice) -> Unit = {},
    private val isMinimalRawStorage: () -> Boolean = { false },
    private val protectRawText: (String) -> String = { it },
    private val revealRawText: (String) -> String = { it }
) {
    fun observeAllTransactions(): Flow<List<TransactionEntity>> =
        transactionDao.observeAll().map { list ->
            list.map { tx ->
                val revealed = revealRawText(tx.rawText)
                if (revealed == tx.rawText) tx else tx.copy(rawText = revealed)
            }
        }

    fun observeExclusionRules(): Flow<List<ExclusionRuleEntity>> = exclusionRuleDao.observeAll()

    fun observeBudget(yearMonth: String): Flow<BudgetEntity?> = budgetDao.observeBudget(yearMonth)

    fun observePendingDuplicates(): Flow<List<PendingDuplicateEntity>> =
        pendingDuplicateDao.observeAll().map { list ->
            list.map { item ->
                val revealed = revealRawText(item.rawText)
                if (revealed == item.rawText) item else item.copy(rawText = revealed)
            }
        }

    fun observeCategoryRules(): Flow<List<CounterpartyCategoryRuleEntity>> = categoryRuleDao.observeAll()

    suspend fun ingestParsed(
        parsed: ParsedTransaction,
        checkBudget: Boolean = true,
        notifyRecord: Boolean = true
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

        val customCategory = categoryRuleDao.findByCounterparty(parsed.counterparty.trim())?.category
        val resolvedCategory = customCategory
            ?: parsed.category
            ?: CategoryClassifier.classify(parsed.counterparty, parsed.note)
        val normalizedParsed = parsed.copy(category = resolvedCategory)

        val dedupKey = DedupKeyGenerator.generate(
            source = normalizedParsed.source,
            amountCents = normalizedParsed.amountCents,
            counterparty = normalizedParsed.counterparty,
            timestampMs = normalizedParsed.timestamp
        )

        val existingExact = transactionDao.findByDedupKey(dedupKey)
        val existingNear = existingExact ?: transactionDao.findNearDuplicate(
            amountCents = normalizedParsed.amountCents,
            typeName = normalizedParsed.type.name,
            timestamp = normalizedParsed.timestamp,
            windowMs = 180_000L,
            counterparty = normalizedParsed.counterparty,
            sourceName = normalizedParsed.source.name
        )
        val existingCrossChannel = if (existingNear == null && normalizedParsed.source != TransactionSource.MANUAL) {
            transactionDao.findCrossChannelNearDuplicate(
                amountCents = normalizedParsed.amountCents,
                typeName = normalizedParsed.type.name,
                timestamp = normalizedParsed.timestamp,
                windowMs = 300_000L,
                sourceName = normalizedParsed.source.name
            )
        } else {
            null
        }
        val duplicateTarget = existingNear ?: existingCrossChannel

        if (duplicateTarget != null) {
            // 同渠道 25 秒内「通知监听 + 无障碍读屏」互补捕获：直接静默合并，绝不弹重复确认，并自动升级为更具体的商户名
            if (shouldAutoMergeDualCapture(duplicateTarget, normalizedParsed)) {
                mergeDualCaptureIntoExisting(duplicateTarget, normalizedParsed)
                return IngestStatus.SKIPPED_DUPLICATE
            }
            val reason = when {
                existingExact != null ->
                    "与已有记录完全相同（同分钟同商户同金额）"
                existingNear != null ->
                    "3分钟内同金额相近记录（可能是同一渠道重复推送或连续多笔相同消费）"
                else ->
                    "跨渠道疑似重复：5分钟内同金额（库内已有「${duplicateTarget.source.displayName}」，本次为「${normalizedParsed.source.displayName}」，常见于支付宝/微信扣银行卡）"
            }
            return enqueuePendingDuplicate(normalizedParsed, dedupKey, duplicateTarget, reason)
        }

        val isExcluded = matchedRule != null
        val excludedReason = matchedRule?.let { "规则排除：${it.pattern}" }
        val storedRawText = prepareRawTextForStorage(normalizedParsed.rawText)

        val entity = TransactionEntity(
            amountCents = normalizedParsed.amountCents,
            type = normalizedParsed.type,
            source = normalizedParsed.source,
            counterparty = normalizedParsed.counterparty,
            category = resolvedCategory,
            cardLast4 = normalizedParsed.cardLast4,
            bankName = normalizedParsed.bankName,
            note = normalizedParsed.note,
            rawText = storedRawText,
            timestamp = normalizedParsed.timestamp,
            dedupKey = dedupKey,
            isExcluded = isExcluded,
            excludedReason = excludedReason
        )

        val insertedId = transactionDao.insertIgnore(entity)
        if (insertedId == -1L) {
            val fallbackExisting = transactionDao.findByDedupKey(dedupKey)
            return enqueuePendingDuplicate(
                parsed = normalizedParsed,
                dedupKey = dedupKey,
                existing = fallbackExisting,
                reason = "与已有记录防重键冲突"
            )
        }

        if (notifyRecord) {
            onTransactionRecorded(
                RecordedTransactionNotice(
                    amountCents = normalizedParsed.amountCents,
                    type = normalizedParsed.type,
                    counterparty = normalizedParsed.counterparty,
                    category = resolvedCategory,
                    source = normalizedParsed.source,
                    isExcluded = isExcluded
                )
            )
        }

        if (checkBudget && !isExcluded && parsed.type == TransactionType.EXPENSE) {
            evaluateBudgetAlert(parsed.timestamp)
        }

        return if (isExcluded) IngestStatus.INSERTED_EXCLUDED else IngestStatus.INSERTED
    }

    /**
     * 将同渠道「通知监听 + 无障碍屏幕采集」的更优信息合并回库内已有记录：
     * 例如通知先记下泛化名称「支付宝商户」，1 秒后读屏拿到真实商户「BILIBILI GAME」，自动升级商户名与分类。
     */
    private suspend fun mergeDualCaptureIntoExisting(
        existing: TransactionEntity,
        incoming: ParsedTransaction
    ) {
        val preferIncomingParty = isGenericCounterparty(existing.counterparty) &&
            !isGenericCounterparty(incoming.counterparty)
        val mergedParty = if (preferIncomingParty) incoming.counterparty.trim() else existing.counterparty

        val mergedCategory = if (preferIncomingParty) {
            val customRuleCat = categoryRuleDao.findByCounterparty(mergedParty)?.category
            customRuleCat ?: incoming.category ?: CategoryClassifier.classify(mergedParty, incoming.note)
        } else {
            existing.category
        }

        val mergedNote = when {
            existing.note.isBlank() -> incoming.note
            incoming.note.isBlank() || existing.note.contains(incoming.note) -> existing.note
            else -> "${existing.note} · ${incoming.note}"
        }
        val existingPlainRaw = revealRawText(existing.rawText)
        val incomingSanitizedRaw = PrivacySanitizer.sanitizeForStorage(
            incoming.rawText,
            minimalMode = isMinimalRawStorage()
        )
        val mergedRaw = if (incomingSanitizedRaw.length > existingPlainRaw.length) {
            protectRawText(incomingSanitizedRaw)
        } else {
            existing.rawText
        }

        val enabledRules = exclusionRuleDao.getEnabledRules()
        val matchedRule = ExclusionMatcher.findMatchingRule(
            counterparty = mergedParty,
            rules = enabledRules,
            note = mergedNote
        )
        val mergedExcluded = existing.isExcluded || matchedRule != null
        val mergedExcludedReason = existing.excludedReason ?: matchedRule?.let { "规则排除：${it.pattern}" }

        if (
            mergedParty != existing.counterparty ||
            mergedCategory != existing.category ||
            mergedNote != existing.note ||
            mergedRaw != existing.rawText ||
            mergedExcluded != existing.isExcluded
        ) {
            transactionDao.update(
                existing.copy(
                    counterparty = mergedParty,
                    category = mergedCategory,
                    note = mergedNote,
                    rawText = mergedRaw,
                    isExcluded = mergedExcluded,
                    excludedReason = mergedExcludedReason
                )
            )
        }
    }

    private suspend fun enqueuePendingDuplicate(
        parsed: ParsedTransaction,
        dedupKey: String,
        existing: TransactionEntity?,
        reason: String
    ): IngestStatus {
        val storedRawText = prepareRawTextForStorage(parsed.rawText)
        val alreadyQueued = pendingDuplicateDao.countMatchingPending(
            amountCents = parsed.amountCents,
            timestamp = parsed.timestamp,
            counterparty = parsed.counterparty,
            sourceName = parsed.source.name,
            rawText = storedRawText
        )
        if (alreadyQueued > 0) {
            return IngestStatus.SKIPPED_DUPLICATE
        }

        val summary = if (existing != null) {
            val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            buildString {
                append(timeFmt.format(Date(existing.timestamp)))
                append(" · ")
                append(existing.counterparty)
                append(" · ¥")
                append(AmountParser.formatCents(existing.amountCents))
                append(" · ")
                append(existing.source.displayName)
                if (existing.note.isNotBlank()) {
                    append("\n备注：")
                    append(existing.note)
                }
            }
        } else {
            "库中存在相近交易记录"
        }

        pendingDuplicateDao.insert(
            PendingDuplicateEntity(
                amountCents = parsed.amountCents,
                type = parsed.type,
                source = parsed.source,
                counterparty = parsed.counterparty,
                category = parsed.category ?: CategoryClassifier.classify(parsed.counterparty, parsed.note),
                cardLast4 = parsed.cardLast4,
                bankName = parsed.bankName,
                note = parsed.note,
                rawText = storedRawText,
                timestamp = parsed.timestamp,
                dedupKey = dedupKey,
                existingTransactionId = existing?.id,
                existingSummary = summary,
                duplicateReason = reason
            )
        )
        return IngestStatus.PENDING_DUPLICATE
    }

    private fun prepareRawTextForStorage(raw: String): String {
        val sanitized = PrivacySanitizer.sanitizeForStorage(raw, minimalMode = isMinimalRawStorage())
        return if (sanitized.isEmpty()) "" else protectRawText(sanitized)
    }

    /**
     * 对历史数据库中的原始短信/通知原文进行批量脱敏并用硬件密钥重新加密，消除历史明文残留。
     */
    suspend fun hardenHistoricalRawTexts(): Int {
        val all = transactionDao.getAllOnce()
        val updated = mutableListOf<TransactionEntity>()
        for (tx in all) {
            if (tx.rawText.isBlank()) continue
            val plain = revealRawText(tx.rawText)
            val hardened = prepareRawTextForStorage(plain)
            if (hardened != tx.rawText) {
                updated += tx.copy(rawText = hardened)
            }
        }
        if (updated.isNotEmpty()) {
            transactionDao.updateAll(updated)
        }
        return updated.size
    }

    /**
     * 一键彻底清空历史账单中的原始短信/通知原文（不影响金额、商户、分类、备注与任何统计数据）。
     */
    suspend fun purgeAllHistoricalRawTexts(): Int {
        val all = transactionDao.getAllOnce()
        val updated = all.filter { it.rawText.isNotEmpty() }.map { it.copy(rawText = "") }
        if (updated.isNotEmpty()) {
            transactionDao.updateAll(updated)
        }
        return updated.size
    }

    /**
     * 导出完整账本的跨设备加密备份（包含全部流水、排除规则、固定分类规则与月度预算）。
     * 导出前先把本地 Keystore 加密的 rawText 透明解密为脱敏文本，再统一用用户口令 AES-256-GCM 加密。
     */
    suspend fun exportEncryptedBackup(
        outputStream: OutputStream,
        password: String,
        appVersion: String
    ): LedgerBackupPayload {
        val transactions = transactionDao.getAllOnce().map { tx ->
            val plainRaw = revealRawText(tx.rawText)
            tx.copy(rawText = PrivacySanitizer.sanitizeForStorage(plainRaw, minimalMode = false))
        }
        val exclusionRules = exclusionRuleDao.getAllOnce()
        val categoryRules = categoryRuleDao.getAllOnce()
        val budgets = budgetDao.getAllOnce()

        val payload = LedgerBackupPayload(
            exportedAtMs = System.currentTimeMillis(),
            appVersion = appVersion,
            transactions = transactions,
            exclusionRules = exclusionRules,
            categoryRules = categoryRules,
            budgets = budgets
        )
        val encryptedBytes = EncryptedBackupManager.encryptBackup(payload, password)
        outputStream.write(encryptedBytes)
        outputStream.flush()
        return payload
    }

    /**
     * 从加密备份文件一键恢复全部流水、排除规则、固定分类规则与月度预算。
     * @param replaceExisting true 为清空现有数据后原样还原；false 为合并恢复（按 dedupKey 与规则内容自动去重）
     */
    suspend fun restoreEncryptedBackup(
        inputStream: InputStream,
        password: String,
        replaceExisting: Boolean
    ): BackupRestoreSummary {
        val payload = EncryptedBackupManager.decryptBackup(inputStream, password)

        if (replaceExisting) {
            transactionDao.deleteAll()
            pendingDuplicateDao.deleteAll()
            exclusionRuleDao.deleteAll()
            categoryRuleDao.deleteAll()
            budgetDao.deleteAll()
        }

        var restoredTx = 0
        var skippedTx = 0
        for (tx in payload.transactions) {
            val prepared = tx.copy(
                id = 0L,
                rawText = prepareRawTextForStorage(tx.rawText)
            )
            val id = transactionDao.insertIgnore(prepared)
            if (id != -1L) restoredTx++ else skippedTx++
        }

        val existingExclusions = exclusionRuleDao.getAllOnce()
            .map { "${it.pattern.lowercase(Locale.ROOT)}|${it.matchType.name}" }
            .toMutableSet()
        var restoredExclusions = 0
        for (rule in payload.exclusionRules) {
            val sig = "${rule.pattern.lowercase(Locale.ROOT)}|${rule.matchType.name}"
            if (replaceExisting || existingExclusions.add(sig)) {
                exclusionRuleDao.upsert(rule.copy(id = 0L))
                restoredExclusions++
            }
        }

        var restoredCategoryRules = 0
        for (rule in payload.categoryRules) {
            val existing = categoryRuleDao.findByCounterparty(rule.counterparty)
            categoryRuleDao.upsert(
                rule.copy(id = existing?.id ?: 0L)
            )
            restoredCategoryRules++
        }

        var restoredBudgets = 0
        for (budget in payload.budgets) {
            budgetDao.upsert(budget)
            restoredBudgets++
        }

        return BackupRestoreSummary(
            restoredTransactions = restoredTx,
            skippedDuplicateTransactions = skippedTx,
            restoredExclusionRules = restoredExclusions,
            restoredCategoryRules = restoredCategoryRules,
            restoredBudgets = restoredBudgets,
            replaceMode = replaceExisting
        )
    }

    suspend fun approvePendingDuplicate(item: PendingDuplicateEntity): Boolean {
        val enabledRules = exclusionRuleDao.getEnabledRules()
        val matchedRule = ExclusionMatcher.findMatchingRule(
            counterparty = item.counterparty,
            rules = enabledRules,
            note = item.note
        )
        val isExcluded = matchedRule != null
        val excludedReason = matchedRule?.let { "规则排除：${it.pattern}" }
        val uniqueKey = "${item.dedupKey}#keep_${item.id}_${System.nanoTime()}"

        val insertedId = transactionDao.insertIgnore(
            TransactionEntity(
                amountCents = item.amountCents,
                type = item.type,
                source = item.source,
                counterparty = item.counterparty,
                category = item.category,
                cardLast4 = item.cardLast4,
                bankName = item.bankName,
                note = item.note,
                rawText = prepareRawTextForStorage(revealRawText(item.rawText)),
                timestamp = item.timestamp,
                dedupKey = uniqueKey,
                isExcluded = isExcluded,
                excludedReason = excludedReason
            )
        )
        pendingDuplicateDao.delete(item)
        if (insertedId != -1L && !isExcluded && item.type == TransactionType.EXPENSE) {
            evaluateBudgetAlert(item.timestamp)
        }
        return insertedId != -1L
    }

    suspend fun dismissPendingDuplicate(item: PendingDuplicateEntity) {
        pendingDuplicateDao.delete(item)
    }

    suspend fun approveAllPendingDuplicates(): Int {
        val list = pendingDuplicateDao.getAllOnce()
        var kept = 0
        for (item in list) {
            if (approvePendingDuplicate(item)) kept++
        }
        return kept
    }

    suspend fun dismissAllPendingDuplicates(): Int {
        return pendingDuplicateDao.deleteAll()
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
        var pendingDuplicate = 0
        var skippedDuplicate = 0
        var droppedByRule = 0

        for (item in parsedList) {
            when (ingestParsed(item, checkBudget = false, notifyRecord = false)) {
                IngestStatus.INSERTED -> inserted++
                IngestStatus.INSERTED_EXCLUDED -> {
                    inserted++
                    markedExcluded++
                }
                IngestStatus.PENDING_DUPLICATE -> pendingDuplicate++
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
            pendingDuplicate = pendingDuplicate,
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
        transactionDao.update(entity.copy(category = category, rawText = prepareRawTextForStorage(entity.rawText)))
    }

    suspend fun updateTransactionTimestamp(entity: TransactionEntity, newTimestamp: Long) {
        transactionDao.update(entity.copy(timestamp = newTimestamp, rawText = prepareRawTextForStorage(entity.rawText)))
    }

    suspend fun updateTransactionCounterparty(entity: TransactionEntity, newCounterparty: String) {
        val cleaned = newCounterparty.trim()
        if (cleaned.isEmpty()) return
        val ruleCat = categoryRuleDao.findByCounterparty(cleaned)?.category
        val nextCategory = ruleCat ?: entity.category
        transactionDao.update(
            entity.copy(
                counterparty = cleaned,
                category = nextCategory,
                rawText = prepareRawTextForStorage(entity.rawText)
            )
        )
    }

    /**
     * 将指定收款方的全部历史流水批量贴上某一分类标签，并可选保存为后续自动分类规则。
     */
    suspend fun applyCategoryToCounterparty(
        counterparty: String,
        category: ExpenseCategory,
        rememberForFuture: Boolean = true
    ): Int {
        val cleaned = counterparty.trim()
        if (cleaned.isEmpty()) return 0
        val updatedCount = transactionDao.updateCategoryByCounterparty(cleaned, category)
        if (rememberForFuture) {
            val existing = categoryRuleDao.findByCounterparty(cleaned)
            categoryRuleDao.upsert(
                CounterpartyCategoryRuleEntity(
                    id = existing?.id ?: 0L,
                    counterparty = cleaned,
                    category = category,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        return updatedCount
    }

    suspend fun deleteCategoryRule(ruleId: Long) {
        categoryRuleDao.deleteById(ruleId)
    }

    suspend fun deleteTransaction(entity: TransactionEntity) {
        transactionDao.delete(entity)
    }

    suspend fun deleteTransactionsByIds(ids: Collection<Long>): Int {
        if (ids.isEmpty()) return 0
        var totalDeleted = 0
        // SQLite 单次 IN 参数上限为 999，按 500 条分批删除更安全
        ids.chunked(500).forEach { batch ->
            totalDeleted += transactionDao.deleteByIds(batch)
        }
        return totalDeleted
    }

    suspend fun deleteAllTransactions(clearPendingDuplicates: Boolean = true): Pair<Int, Int> {
        val deletedTx = transactionDao.deleteAll()
        val deletedPending = if (clearPendingDuplicates) pendingDuplicateDao.deleteAll() else 0
        return deletedTx to deletedPending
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
     * 取消屏蔽某个收款对象：删除所有命中该交易的启用排除规则，并重算历史流水恢复计入统计。
     */
    suspend fun unblockCounterparty(counterparty: String, note: String = ""): Int {
        val enabledRules = exclusionRuleDao.getEnabledRules()
        val matchedRules = enabledRules.filter { rule ->
            ExclusionMatcher.findMatchingRule(counterparty, listOf(rule), note) != null
        }
        if (matchedRules.isEmpty()) return 0
        for (rule in matchedRules) {
            exclusionRuleDao.delete(rule)
        }
        reapplyExclusionRulesToHistory()
        return matchedRules.size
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
        private const val DUAL_CAPTURE_MERGE_WINDOW_MS = 25_000L

        private val genericCounterparties = setOf(
            "支付宝商户", "支付宝消费", "微信商户", "微信支付",
            "tng 商户", "tng消费", "中国银行消费", "支付消费", "手动记账"
        )

        internal fun isScreenCaptureRecord(note: String, rawText: String): Boolean {
            return rawText.startsWith("[屏幕采集]") || note.contains("屏幕自动采集")
        }

        internal fun isGenericCounterparty(name: String): Boolean {
            val trimmed = name.trim().lowercase(Locale.US)
            return trimmed.isEmpty() || trimmed in genericCounterparties
        }

        /**
         * 判定两条记录是否为「同渠道 25 秒内通知监听 + 无障碍屏幕采集」捕获的同一笔支付。
         */
        internal fun shouldAutoMergeDualCapture(
            existing: TransactionEntity,
            incoming: ParsedTransaction
        ): Boolean {
            if (existing.source != incoming.source) return false
            if (existing.amountCents != incoming.amountCents) return false
            if (existing.type != incoming.type) return false
            if (kotlin.math.abs(existing.timestamp - incoming.timestamp) > DUAL_CAPTURE_MERGE_WINDOW_MS) return false

            val existingIsScreen = isScreenCaptureRecord(existing.note, existing.rawText)
            val incomingIsScreen = isScreenCaptureRecord(incoming.note, incoming.rawText)
            return existingIsScreen != incomingIsScreen
        }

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
