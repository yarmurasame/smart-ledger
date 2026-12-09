package com.smartledger.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.smartledger.app.data.model.BudgetEntity
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.PendingDuplicateEntity
import com.smartledger.app.data.model.TransactionEntity

@Database(
    entities = [
        TransactionEntity::class,
        ExclusionRuleEntity::class,
        BudgetEntity::class,
        PendingDuplicateEntity::class,
        CounterpartyCategoryRuleEntity::class
    ],
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun exclusionRuleDao(): ExclusionRuleDao
    abstract fun budgetDao(): BudgetDao
    abstract fun pendingDuplicateDao(): PendingDuplicateDao
    abstract fun counterpartyCategoryRuleDao(): CounterpartyCategoryRuleDao

    companion object {
        @Volatile
        private var INSTANCE: LedgerDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_duplicates` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `amountCents` INTEGER NOT NULL,
                        `type` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `counterparty` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `cardLast4` TEXT,
                        `bankName` TEXT,
                        `note` TEXT NOT NULL,
                        `rawText` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `dedupKey` TEXT NOT NULL,
                        `existingTransactionId` INTEGER,
                        `existingSummary` TEXT NOT NULL,
                        `duplicateReason` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `counterparty_category_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `counterparty` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS `index_counterparty_category_rules_counterparty`
                    ON `counterparty_category_rules` (`counterparty`)
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): LedgerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LedgerDatabase::class.java,
                    "smart_ledger.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
