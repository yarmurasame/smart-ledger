package com.smartledger.app.data.local

import androidx.room.TypeConverter
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType

class Converters {
    @TypeConverter
    fun fromSource(value: TransactionSource): String = value.name

    @TypeConverter
    fun toSource(value: String): TransactionSource =
        runCatching { TransactionSource.valueOf(value) }.getOrDefault(TransactionSource.MANUAL)

    @TypeConverter
    fun fromType(value: TransactionType): String = value.name

    @TypeConverter
    fun toType(value: String): TransactionType =
        runCatching { TransactionType.valueOf(value) }.getOrDefault(TransactionType.EXPENSE)

    @TypeConverter
    fun fromCategory(value: ExpenseCategory): String = value.name

    @TypeConverter
    fun toCategory(value: String): ExpenseCategory =
        runCatching { ExpenseCategory.valueOf(value) }.getOrDefault(ExpenseCategory.OTHER)

    @TypeConverter
    fun fromMatchType(value: ExclusionMatchType): String = value.name

    @TypeConverter
    fun toMatchType(value: String): ExclusionMatchType =
        runCatching { ExclusionMatchType.valueOf(value) }.getOrDefault(ExclusionMatchType.CONTAINS)

    @TypeConverter
    fun fromAction(value: ExclusionAction): String = value.name

    @TypeConverter
    fun toAction(value: String): ExclusionAction =
        runCatching { ExclusionAction.valueOf(value) }.getOrDefault(ExclusionAction.MARK_EXCLUDED)
}
