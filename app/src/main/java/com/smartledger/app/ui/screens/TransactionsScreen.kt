package com.smartledger.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.ui.LedgerUiState
import com.smartledger.app.ui.MonthlySummary
import com.smartledger.app.ui.SourceFilter
import com.smartledger.app.ui.TypeFilter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun TransactionsScreen(
    state: LedgerUiState,
    exchangeRates: ExchangeRatesSnapshot,
    onShiftMonth: (Int) -> Unit,
    onSelectMonth: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onTypeFilterChange: (TypeFilter) -> Unit,
    onToggleSourceFilter: (SourceFilter) -> Unit,
    onClearSourceFilters: () -> Unit,
    onToggleCategoryFilter: (ExpenseCategory) -> Unit,
    onClearCategoryFilters: () -> Unit,
    onToggleHideExcluded: () -> Unit,
    onAddManual: (Double, CurrencyCode, String, ExpenseCategory, TransactionType, String) -> Unit,
    onToggleExcluded: (TransactionEntity) -> Unit,
    onExcludeCounterpartyRule: (String) -> Unit,
    onUpdateCategory: (TransactionEntity, ExpenseCategory) -> Unit,
    onDelete: (TransactionEntity) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showYearCalendarDialog by remember { mutableStateOf(false) }
    var selectedTx by remember { mutableStateOf<TransactionEntity?>(null) }

    val hasActiveFilters = state.filter.searchQuery.isNotBlank() ||
        state.filter.typeFilter != TypeFilter.ALL ||
        state.filter.selectedSources.isNotEmpty() ||
        state.filter.selectedCategories.isNotEmpty() ||
        state.filter.hideExcluded

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                MonthSummaryCard(
                    state = state,
                    onShiftMonth = onShiftMonth,
                    onOpenYearCalendar = { showYearCalendarDialog = true },
                    onQuickViewIncome = {
                        val next = if (state.filter.typeFilter == TypeFilter.INCOME) TypeFilter.ALL else TypeFilter.INCOME
                        onTypeFilterChange(next)
                    }
                )
            }

            item {
                OutlinedTextField(
                    value = state.filter.searchQuery,
                    onValueChange = onSearchChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索收款对象、商户或备注...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    shape = RoundedCornerShape(14.dp)
                )
            }

            // 收支类型筛选行（支持一键只看收入 / 仅支出）
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TypeFilter.entries.forEach { tf ->
                        FilterChip(
                            selected = state.filter.typeFilter == tf,
                            onClick = { onTypeFilterChange(tf) },
                            label = { Text(tf.label) }
                        )
                    }
                    FilterChip(
                        selected = state.filter.hideExcluded,
                        onClick = onToggleHideExcluded,
                        label = { Text("隐藏不计入") }
                    )
                }
            }

            // 渠道多选行
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.filter.selectedSources.isEmpty(),
                        onClick = onClearSourceFilters,
                        label = {
                            val cnt = state.filter.selectedSources.size
                            Text(if (cnt > 0) "全部渠道 (已选$cnt)" else "全部渠道")
                        }
                    )
                    SourceFilter.entries.forEach { src ->
                        val isSelected = src in state.filter.selectedSources
                        FilterChip(
                            selected = isSelected,
                            onClick = { onToggleSourceFilter(src) },
                            leadingIcon = if (isSelected) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = { Text(src.label) }
                        )
                    }
                }
            }

            // 分类多选行
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.filter.selectedCategories.isEmpty(),
                        onClick = onClearCategoryFilters,
                        label = {
                            val cnt = state.filter.selectedCategories.size
                            Text(if (cnt > 0) "全部分类 (已选$cnt)" else "全部分类")
                        }
                    )
                    ExpenseCategory.entries.forEach { cat ->
                        val isSelected = cat in state.filter.selectedCategories
                        FilterChip(
                            selected = isSelected,
                            onClick = { onToggleCategoryFilter(cat) },
                            leadingIcon = if (isSelected) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = { Text(cat.displayName) }
                        )
                    }
                }
            }

            // 当前筛选条件小计条
            if (hasActiveFilters) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "筛选结果 ${state.filteredTransactions.size} 笔",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "支出 ¥${AmountParser.formatCents(state.filteredExpenseCents)} · 收入 ¥${AmountParser.formatCents(state.filteredIncomeCents)}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }

            if (state.filteredTransactions.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("当前筛选条件下暂无流水", style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "可点击顶部年月直接跳转历史月份，或前往「采集与排除」导入微信/支付宝账单、开启农行短信采集。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(state.filteredTransactions, key = { it.id }) { tx ->
                    TransactionRowCard(
                        tx = tx,
                        onClick = { selectedTx = tx }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(84.dp)) }
        }

        FloatingActionButton(
            onClick = { showAddDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "手动记一笔")
        }
    }

    if (showYearCalendarDialog) {
        YearCalendarOverviewDialog(
            currentYearMonth = state.yearMonth,
            monthlySummaries = state.monthlySummaries,
            onDismiss = { showYearCalendarDialog = false },
            onSelectMonth = { ym ->
                onSelectMonth(ym)
                showYearCalendarDialog = false
            }
        )
    }

    if (showAddDialog) {
        AddManualTransactionDialog(
            exchangeRates = exchangeRates,
            onDismiss = { showAddDialog = false },
            onConfirm = { amount, currency, party, cat, type, note ->
                onAddManual(amount, currency, party, cat, type, note)
                showAddDialog = false
            }
        )
    }

    selectedTx?.let { tx ->
        TransactionDetailDialog(
            tx = tx,
            onDismiss = { selectedTx = null },
            onToggleExcluded = {
                onToggleExcluded(tx)
                selectedTx = null
            },
            onExcludeCounterpartyRule = {
                onExcludeCounterpartyRule(tx.counterparty)
                selectedTx = null
            },
            onUpdateCategory = { newCat ->
                onUpdateCategory(tx, newCat)
                selectedTx = tx.copy(category = newCat)
            },
            onDelete = {
                onDelete(tx)
                selectedTx = null
            }
        )
    }
}

@Composable
private fun MonthSummaryCard(
    state: LedgerUiState,
    onShiftMonth: (Int) -> Unit,
    onOpenYearCalendar: () -> Unit,
    onQuickViewIncome: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { onShiftMonth(-1) }) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "上月")
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
                    modifier = Modifier.clickable(onClick = onOpenYearCalendar)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = "打开年历总览",
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${state.yearMonth} · 年历",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                IconButton(onClick = { onShiftMonth(1) }) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "下月")
                }
            }

            Text("本月有效支出", style = MaterialTheme.typography.labelMedium)
            Text(
                text = "¥${AmountParser.formatCents(state.monthValidExpenseCents)}",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 收入查看入口 & 减去收入后的实际支出
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onQuickViewIncome),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.22f),
                    border = if (state.filter.typeFilter == TypeFilter.INCOME) {
                        BorderStroke(1.5.dp, Color(0xFF4CAF50))
                    } else null
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            text = if (state.filter.typeFilter == TypeFilter.INCOME) "本月收入 (查看中)" else "本月收入 · 点击查看",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            text = "+¥${AmountParser.formatCents(state.monthValidIncomeCents)}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF66BB6A)
                        )
                    }
                }

                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.22f)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        val isSurplus = state.monthNetExpenseCents < 0L
                        Text(
                            text = if (isSurplus) "扣除支出后净结余" else "实际支出 (减收入)",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            text = if (isSurplus) {
                                "+¥${AmountParser.formatCents(abs(state.monthNetExpenseCents))}"
                            } else {
                                "¥${AmountParser.formatCents(state.monthNetExpenseCents)}"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isSurplus) Color(0xFF66BB6A) else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "已排除 ${state.monthExcludedCount} 笔 (¥${AmountParser.formatCents(state.monthExcludedExpenseCents)})",
                style = MaterialTheme.typography.bodySmall
            )

            state.budget?.takeIf { it.limitCents > 0L }?.let { budget ->
                val ratio = (state.monthValidExpenseCents.toFloat() / budget.limitCents.toFloat()).coerceIn(0f, 1f)
                val percent = ((state.monthValidExpenseCents * 100L) / budget.limitCents).toInt()
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = when {
                        percent >= 100 -> MaterialTheme.colorScheme.error
                        percent >= budget.alertThresholdPercent -> Color(0xFFFFA000)
                        else -> MaterialTheme.colorScheme.primary
                    }
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "月度预算 ¥${AmountParser.formatCents(budget.limitCents)} · 已用 $percent%",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun YearCalendarOverviewDialog(
    currentYearMonth: String,
    monthlySummaries: Map<String, MonthlySummary>,
    onDismiss: () -> Unit,
    onSelectMonth: (String) -> Unit
) {
    val initialYear = currentYearMonth.substringBefore("-").toIntOrNull() ?: 2026
    var displayYear by remember(currentYearMonth) { mutableIntStateOf(initialYear) }

    val yearSummaries = (1..12).map { m ->
        val ym = "%04d-%02d".format(displayYear, m)
        m to monthlySummaries[ym]
    }
    val yearTotalExpense = yearSummaries.sumOf { it.second?.expenseCents ?: 0L }
    val yearTotalIncome = yearSummaries.sumOf { it.second?.incomeCents ?: 0L }
    val yearNetExpense = yearTotalExpense - yearTotalIncome

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { displayYear-- }) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "上一年")
                }
                Text(
                    text = "${displayYear}年 年历总览",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = { displayYear++ }) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "下一年")
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "年度总支出 ¥${AmountParser.formatCents(yearTotalExpense)} · 总收入 ¥${AmountParser.formatCents(yearTotalIncome)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        val netLabel = if (yearNetExpense >= 0L) {
                            "年度实际支出 ¥${AmountParser.formatCents(yearNetExpense)}"
                        } else {
                            "年度净结余 +¥${AmountParser.formatCents(abs(yearNetExpense))}"
                        }
                        Text(
                            text = "$netLabel（点击任意月份直达）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }

                // 3 列 x 4 行 十二个月份网格
                for (rowIdx in 0 until 4) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (colIdx in 0 until 3) {
                            val monthNum = rowIdx * 3 + colIdx + 1
                            val ym = "%04d-%02d".format(displayYear, monthNum)
                            val summary = monthlySummaries[ym]
                            val isSelected = ym == currentYearMonth
                            val hasData = (summary?.txCount ?: 0) > 0

                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onSelectMonth(ym) },
                                shape = RoundedCornerShape(12.dp),
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.primaryContainer
                                    hasData -> MaterialTheme.colorScheme.surfaceVariant
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                border = if (isSelected) {
                                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                } else null
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "${monthNum}月",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isSelected || hasData) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (hasData) "¥${formatCompactCents(summary!!.expenseCents)}" else "—",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (hasData) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (summary != null && summary.incomeCents > 0L) {
                                        Text(
                                            text = "+${formatCompactCents(summary.incomeCents)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF4CAF50),
                                            maxLines = 1
                                        )
                                    } else {
                                        Text(
                                            text = if (hasData) "${summary!!.txCount}笔" else "无记录",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

private fun formatCompactCents(cents: Long): String {
    val yuan = cents / 100.0
    return if (yuan >= 10000.0) {
        String.format(Locale.US, "%.1fw", yuan / 10000.0)
    } else if (cents % 100L == 0L) {
        (cents / 100L).toString()
    } else {
        String.format(Locale.US, "%.1f", yuan)
    }
}

@Composable
private fun TransactionRowCard(
    tx: TransactionEntity,
    onClick: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (tx.isExcluded) 0.58f else 1f)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(tx.category.colorHex).copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tx.category.displayName.take(1),
                    color = Color(tx.category.colorHex),
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = tx.counterparty,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (tx.isExcluded) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "不计入",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .background(
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${tx.category.displayName} · ${tx.source.displayName} · ${timeFmt.format(Date(tx.timestamp))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (tx.note.isNotBlank()) {
                    Text(
                        text = tx.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            val sign = if (tx.type == TransactionType.INCOME) "+" else "-"
            Text(
                text = "${sign}¥${AmountParser.formatCents(tx.amountCents)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (tx.type == TransactionType.INCOME) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (tx.isExcluded) TextDecoration.LineThrough else TextDecoration.None
            )
        }
    }
}

@Composable
private fun TransactionDetailDialog(
    tx: TransactionEntity,
    onDismiss: () -> Unit,
    onToggleExcluded: () -> Unit,
    onExcludeCounterpartyRule: () -> Unit,
    onUpdateCategory: (ExpenseCategory) -> Unit,
    onDelete: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tx.counterparty) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("金额：¥${AmountParser.formatCents(tx.amountCents)}（${tx.type.displayName}）")
                Text("来源：${tx.source.displayName}${tx.bankName?.let { " · $it" }.orEmpty()}")
                Text("时间：${timeFmt.format(Date(tx.timestamp))}")
                if (tx.note.isNotBlank()) {
                    Text("备注：${tx.note}", style = MaterialTheme.typography.bodySmall)
                }
                if (tx.excludedReason != null) {
                    Text(
                        text = "排除说明：${tx.excludedReason}",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (tx.rawText.isNotBlank()) {
                    Text(
                        text = "原始记录：${tx.rawText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("调整分类：", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExpenseCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = tx.category == cat,
                            onClick = { onUpdateCategory(cat) },
                            label = { Text(cat.displayName) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onToggleExcluded) {
                        Text(if (tx.isExcluded) "恢复计入" else "此笔不计入")
                    }
                    AssistChip(
                        onClick = onExcludeCounterpartyRule,
                        leadingIcon = { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("屏蔽该收款对象") }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        dismissButton = {
            TextButton(onClick = onDelete) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        }
    )
}

@Composable
private fun AddManualTransactionDialog(
    exchangeRates: ExchangeRatesSnapshot,
    onDismiss: () -> Unit,
    onConfirm: (Double, CurrencyCode, String, ExpenseCategory, TransactionType, String) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(CurrencyCode.CNY) }
    var counterparty by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(ExpenseCategory.DINING) }
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }

    val parsedAmount = amountText.trim().replace(",", "").toDoubleOrNull()
    val previewCnyCents = parsedAmount?.takeIf { it > 0.0 }?.let {
        ExchangeRateManager.convertToCnyCents(it, currency, exchangeRates)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动记一笔") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = type == TransactionType.EXPENSE,
                        onClick = { type = TransactionType.EXPENSE },
                        label = { Text("支出") }
                    )
                    FilterChip(
                        selected = type == TransactionType.INCOME,
                        onClick = { type = TransactionType.INCOME },
                        label = { Text("收入") }
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CurrencyCode.entries.forEach { cur ->
                        FilterChip(
                            selected = currency == cur,
                            onClick = { currency = cur },
                            label = { Text("${cur.displayName} ${cur.code}") }
                        )
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("金额（${currency.displayName} ${currency.symbol}）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (currency != CurrencyCode.CNY && previewCnyCents != null) {
                    val rateStr = if (currency == CurrencyCode.JPY) {
                        String.format(Locale.US, "%.4f", exchangeRates.rateToCny(currency))
                    } else {
                        String.format(Locale.US, "%.3f", exchangeRates.rateToCny(currency))
                    }
                    Text(
                        text = "按汇率 1 ${currency.code} = ¥$rateStr 折合人民币：¥${AmountParser.formatCents(previewCnyCents)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                OutlinedTextField(
                    value = counterparty,
                    onValueChange = { counterparty = it },
                    label = { Text("收款对象 / 商户") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExpenseCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.displayName) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = parsedAmount ?: return@TextButton
                    if (amt <= 0.0) return@TextButton
                    onConfirm(amt, currency, counterparty, category, type, note)
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
