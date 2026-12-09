package com.smartledger.app.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["dedupKey"], unique = true),
        Index(value = ["timestamp"]),
        Index(value = ["source"]),
        Index(value = ["isExcluded"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** 金额（单位：分），避免浮点精度误差 */
    val amountCents: Long,
    val type: TransactionType = TransactionType.EXPENSE,
    val source: TransactionSource,
    /** 收款对象 / 商户名称 */
    val counterparty: String,
    val category: ExpenseCategory = ExpenseCategory.OTHER,
    /** 信用卡尾号（短信解析时可用） */
    val cardLast4: String? = null,
    /** 银行或渠道说明 */
    val bankName: String? = null,
    val note: String = "",
    /** 原始通知/短信/账单文本，便于回溯核对 */
    val rawText: String = "",
    /** 交易时间戳（毫秒） */
    val timestamp: Long,
    /** 跨渠道防重键 */
    val dedupKey: String,
    /** 是否被排除（不计入月度支出统计与预算） */
    val isExcluded: Boolean = false,
    /** 排除原因（命中了哪条忽略规则或手动排除） */
    val excludedReason: String? = null
)

@Entity(
    tableName = "exclusion_rules",
    indices = [Index(value = ["pattern", "matchType"], unique = true)]
)
data class ExclusionRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** 收款对象匹配模式 */
    val pattern: String,
    val matchType: ExclusionMatchType = ExclusionMatchType.CONTAINS,
    val action: ExclusionAction = ExclusionAction.MARK_EXCLUDED,
    val enabled: Boolean = true,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "budgets")
data class BudgetEntity(
    /** 格式：yyyy-MM，例如 2026-12 */
    @PrimaryKey
    val yearMonth: String,
    /** 月度预算上限（单位：分） */
    val limitCents: Long,
    /** 预警阈值百分比，默认 80% */
    val alertThresholdPercent: Int = 80
)

/**
 * 收款方固定分类规则：把某个收款方的所有历史与未来交易统一贴上同一分类标签。
 */
@Entity(
    tableName = "counterparty_category_rules",
    indices = [Index(value = ["counterparty"], unique = true)]
)
data class CounterpartyCategoryRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val counterparty: String,
    val category: ExpenseCategory,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * 疑似重复待用户人工确认队列：避免把短时间内同金额的真实多笔消费误删。
 */
@Entity(tableName = "pending_duplicates")
data class PendingDuplicateEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val amountCents: Long,
    val type: TransactionType = TransactionType.EXPENSE,
    val source: TransactionSource,
    val counterparty: String,
    val category: ExpenseCategory = ExpenseCategory.OTHER,
    val cardLast4: String? = null,
    val bankName: String? = null,
    val note: String = "",
    val rawText: String = "",
    val timestamp: Long,
    val dedupKey: String,
    /** 命中的库内已有账单 ID（便于回溯对照） */
    val existingTransactionId: Long? = null,
    /** 库内已有账单摘要（时间 / 商户 / 金额 / 来源 / 备注） */
    val existingSummary: String = "",
    /** 触发疑似重复的原因说明 */
    val duplicateReason: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
