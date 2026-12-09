package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType

data class ParsedTransaction(
    val amountCents: Long,
    val type: TransactionType = TransactionType.EXPENSE,
    val source: TransactionSource,
    val counterparty: String,
    val category: ExpenseCategory? = null,
    val cardLast4: String? = null,
    val bankName: String? = null,
    val note: String = "",
    val rawText: String = "",
    val timestamp: Long
)
