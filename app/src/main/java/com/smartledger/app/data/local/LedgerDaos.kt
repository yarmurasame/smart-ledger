package com.smartledger.app.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.smartledger.app.data.model.BudgetEntity
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.PendingDuplicateEntity
import com.smartledger.app.data.model.TransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY timestamp DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE timestamp >= :startMs AND timestamp < :endMs ORDER BY timestamp DESC, id DESC")
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions")
    suspend fun getAllOnce(): List<TransactionEntity>

    @Query(
        """
        SELECT COALESCE(SUM(amountCents), 0) FROM transactions
        WHERE type = 'EXPENSE'
          AND isExcluded = 0
          AND timestamp >= :startMs
          AND timestamp < :endMs
        """
    )
    suspend fun sumIncludedExpenseInRange(startMs: Long, endMs: Long): Long

    @Query(
        """
        SELECT COUNT(*) FROM transactions
        WHERE amountCents = :amountCents
          AND ABS(timestamp - :timestamp) <= :windowMs
          AND (counterparty = :counterparty OR source = :sourceName)
        """
    )
    suspend fun countNearDuplicates(
        amountCents: Long,
        timestamp: Long,
        windowMs: Long,
        counterparty: String,
        sourceName: String
    ): Int

    @Query(
        """
        SELECT * FROM transactions
        WHERE amountCents = :amountCents
          AND type = :typeName
          AND ABS(timestamp - :timestamp) <= :windowMs
          AND (counterparty = :counterparty OR source = :sourceName)
        ORDER BY ABS(timestamp - :timestamp) ASC
        LIMIT 1
        """
    )
    suspend fun findNearDuplicate(
        amountCents: Long,
        typeName: String,
        timestamp: Long,
        windowMs: Long,
        counterparty: String,
        sourceName: String
    ): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE amountCents = :amountCents
          AND type = :typeName
          AND ABS(timestamp - :timestamp) <= :windowMs
          AND source != :sourceName
          AND source != 'MANUAL'
        ORDER BY ABS(timestamp - :timestamp) ASC
        LIMIT 1
        """
    )
    suspend fun findCrossChannelNearDuplicate(
        amountCents: Long,
        typeName: String,
        timestamp: Long,
        windowMs: Long,
        sourceName: String
    ): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE dedupKey = :dedupKey LIMIT 1")
    suspend fun findByDedupKey(dedupKey: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): TransactionEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity)

    @Update
    suspend fun updateAll(entities: List<TransactionEntity>)

    @Delete
    suspend fun delete(entity: TransactionEntity)

    @Query("UPDATE transactions SET isExcluded = :excluded, excludedReason = :reason WHERE id = :id")
    suspend fun setExcluded(id: Long, excluded: Boolean, reason: String?)

    @Query("UPDATE transactions SET category = :category WHERE TRIM(counterparty) = TRIM(:counterparty)")
    suspend fun updateCategoryByCounterparty(counterparty: String, category: ExpenseCategory): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE TRIM(counterparty) = TRIM(:counterparty)")
    suspend fun countByCounterparty(counterparty: String): Int

    @Query("DELETE FROM transactions WHERE source = :sourceName")
    suspend fun deleteBySource(sourceName: String): Int

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("DELETE FROM transactions")
    suspend fun deleteAll(): Int
}

@Dao
interface ExclusionRuleDao {
    @Query("SELECT * FROM exclusion_rules ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ExclusionRuleEntity>>

    @Query("SELECT * FROM exclusion_rules ORDER BY createdAt DESC")
    suspend fun getAllOnce(): List<ExclusionRuleEntity>

    @Query("SELECT * FROM exclusion_rules WHERE enabled = 1")
    suspend fun getEnabledRules(): List<ExclusionRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: ExclusionRuleEntity): Long

    @Update
    suspend fun update(rule: ExclusionRuleEntity)

    @Delete
    suspend fun delete(rule: ExclusionRuleEntity)

    @Query("DELETE FROM exclusion_rules")
    suspend fun deleteAll(): Int
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE yearMonth = :yearMonth LIMIT 1")
    fun observeBudget(yearMonth: String): Flow<BudgetEntity?>

    @Query("SELECT * FROM budgets WHERE yearMonth = :yearMonth LIMIT 1")
    suspend fun getBudget(yearMonth: String): BudgetEntity?

    @Query("SELECT * FROM budgets ORDER BY yearMonth DESC")
    suspend fun getAllOnce(): List<BudgetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll(): Int
}

@Dao
interface PendingDuplicateDao {
    @Query("SELECT * FROM pending_duplicates ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<PendingDuplicateEntity>>

    @Query("SELECT * FROM pending_duplicates ORDER BY createdAt DESC, id DESC")
    suspend fun getAllOnce(): List<PendingDuplicateEntity>

    @Query(
        """
        SELECT COUNT(*) FROM pending_duplicates
        WHERE amountCents = :amountCents
          AND timestamp = :timestamp
          AND counterparty = :counterparty
          AND source = :sourceName
          AND rawText = :rawText
        """
    )
    suspend fun countMatchingPending(
        amountCents: Long,
        timestamp: Long,
        counterparty: String,
        sourceName: String,
        rawText: String
    ): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PendingDuplicateEntity): Long

    @Delete
    suspend fun delete(entity: PendingDuplicateEntity)

    @Query("DELETE FROM pending_duplicates")
    suspend fun deleteAll(): Int
}

@Dao
interface CounterpartyCategoryRuleDao {
    @Query("SELECT * FROM counterparty_category_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<CounterpartyCategoryRuleEntity>>

    @Query("SELECT * FROM counterparty_category_rules")
    suspend fun getAllOnce(): List<CounterpartyCategoryRuleEntity>

    @Query("SELECT * FROM counterparty_category_rules WHERE TRIM(counterparty) = TRIM(:counterparty) LIMIT 1")
    suspend fun findByCounterparty(counterparty: String): CounterpartyCategoryRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: CounterpartyCategoryRuleEntity): Long

    @Query("DELETE FROM counterparty_category_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM counterparty_category_rules")
    suspend fun deleteAll(): Int
}
