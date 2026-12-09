package com.smartledger.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.smartledger.app.data.model.BudgetEntity
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.TransactionEntity

@Database(
    entities = [
        TransactionEntity::class,
        ExclusionRuleEntity::class,
        BudgetEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun exclusionRuleDao(): ExclusionRuleDao
    abstract fun budgetDao(): BudgetDao

    companion object {
        @Volatile
        private var INSTANCE: LedgerDatabase? = null

        fun getInstance(context: Context): LedgerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LedgerDatabase::class.java,
                    "smart_ledger.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
