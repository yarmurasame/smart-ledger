package com.smartledger.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.PendingDuplicateEntity
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.domain.parser.ExclusionMatcher
import com.smartledger.app.ui.DateScopeMode
import com.smartledger.app.ui.LedgerUiState
import com.smartledger.app.ui.MonthlySummary
import com.smartledger.app.ui.SourceFilter
import com.smartledger.app.ui.TypeFilter
import com.smartledger.app.ui.buildCounterpartySuggestions
import com.smartledger.app.ui.buildDateTimeTimestampMs
import com.smartledger.app.ui.canShiftScopeForward
import com.smartledger.app.ui.clampYearMonthToCurrent
import com.smartledger.app.ui.components.LedgerDateRangeDialog
import com.smartledger.app.ui.components.LedgerSingleDatePickerDialog
import com.smartledger.app.ui.currentDateString
import com.smartledger.app.ui.currentYearMonth
import com.smartledger.app.ui.dateDaysAgoString
import com.smartledger.app.ui.defaultManualDateForScope
import com.smartledger.app.ui.manualDateToTimestampMs
import com.smartledger.app.ui.manualYearMonthToTimestampMs
import com.smartledger.app.ui.shiftYearMonth
import com.smartledger.app.ui.timestampToDateString
import com.smartledger.app.ui.timestampToYearMonth
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun TransactionsScreen(
    state: LedgerUiState,
    exchangeRates: ExchangeRatesSnapshot,
    onSetDateScopeMode: (DateScopeMode) -> Unit,
    onShiftPeriod: (Int) -> Unit,
    onSelectMonth: (String) -> Unit,
    onSelectSingleDate: (String) -> Unit,
    onSelectDateRange: (String, String) -> Unit,
    onSearchChange: (String) -> Unit,
    onTypeFilterChange: (TypeFilter) -> Unit,
    onToggleSourceFilter: (SourceFilter) -> Unit,
    onClearSourceFilters: () -> Unit,
    onToggleSourceFilterMode: () -> Unit,
    onToggleCategoryFilter: (ExpenseCategory) -> Unit,
    onClearCategoryFilters: () -> Unit,
    onToggleCategoryFilterMode: () -> Unit,
    onToggleHideExcluded: () -> Unit,
    onAddManual: (Double, CurrencyCode, String, ExpenseCategory, TransactionType, String, Long) -> Unit,
    onToggleExcluded: (TransactionEntity) -> Unit,
    onExcludeCounterpartyRule: (String) -> Unit,
    onUnblockCounterpartyRule: (TransactionEntity) -> Unit,
    onUpdateCategory: (TransactionEntity, ExpenseCategory) -> Unit,
    onUpdateTimestamp: (TransactionEntity, Long) -> Unit,
    onUpdateCounterparty: (TransactionEntity, String) -> Unit,
    onApplyCategoryToCounterparty: (String, ExpenseCategory, Boolean) -> Unit,
    onDelete: (TransactionEntity) -> Unit,
    onDeleteBatch: (Set<Long>) -> Unit,
    onDeleteAll: () -> Unit,
    onApprovePendingDuplicate: (PendingDuplicateEntity) -> Unit,
    onDismissPendingDuplicate: (PendingDuplicateEntity) -> Unit,
    onApproveAllPendingDuplicates: () -> Unit,
    onDismissAllPendingDuplicates: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showYearCalendarDialog by remember { mutableStateOf(false) }
    var showSingleDatePicker by remember { mutableStateOf(false) }
    var showDateRangeDialog by remember { mutableStateOf(false) }
    var showPendingDuplicatesDialog by remember { mutableStateOf(false) }
    var selectedTxId by remember { mutableStateOf<Long?>(null) }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<Long>()) }
    var txPendingSingleDelete by remember { mutableStateOf<TransactionEntity?>(null) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }

    val selectedTx = remember(selectedTxId, state.allTransactions) {
        selectedTxId?.let { id -> state.allTransactions.firstOrNull { it.id == id } }
    }
    val visibleIds = remember(state.filteredTransactions) {
        state.filteredTransactions.map { it.id }.toSet()
    }
    val effectiveSelectedIds = remember(selectedIds, visibleIds) {
        selectedIds.intersect(visibleIds)
    }
    val hasAnyRecord = state.allTransactions.isNotEmpty() || state.pendingDuplicates.isNotEmpty()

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
                PeriodSummaryCard(
                    state = state,
                    onSetDateScopeMode = { mode ->
                        onSetDateScopeMode(mode)
                        when (mode) {
                            DateScopeMode.MONTH -> Unit
                            DateScopeMode.SINGLE_DAY -> showSingleDatePicker = true
                            DateScopeMode.DATE_RANGE -> showDateRangeDialog = true
                        }
                    },
                    onShiftPeriod = onShiftPeriod,
                    onOpenPeriodPicker = {
                        when (state.dateScope.mode) {
                            DateScopeMode.MONTH -> showYearCalendarDialog = true
                            DateScopeMode.SINGLE_DAY -> showSingleDatePicker = true
                            DateScopeMode.DATE_RANGE -> showDateRangeDialog = true
                        }
                    },
                    onQuickViewIncome = {
                        val next = if (state.filter.typeFilter == TypeFilter.INCOME) TypeFilter.ALL else TypeFilter.INCOME
                        onTypeFilterChange(next)
                    }
                )
            }

            if (state.pendingDuplicates.isNotEmpty()) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPendingDuplicatesDialog = true },
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFFFA000).copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, Color(0xFFFFA000))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = Color(0xFFFFB300)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "发现 ${state.pendingDuplicates.size} 笔疑似重复账单，待你判断",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "未自动删除，点此对比原记录并决定保留或忽略",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null)
                        }
                    }
                }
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

            // 渠道多选行（支持包含 / 排除模式一键切换）
            item {
                val isExclude = state.filter.excludeSources
                val excludeChipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.error
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = isExclude,
                        onClick = onToggleSourceFilterMode,
                        colors = excludeChipColors,
                        leadingIcon = if (isExclude) {
                            { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        label = { Text(if (isExclude) "排除模式" else "包含模式") }
                    )
                    FilterChip(
                        selected = state.filter.selectedSources.isEmpty(),
                        onClick = onClearSourceFilters,
                        label = {
                            val cnt = state.filter.selectedSources.size
                            Text(
                                when {
                                    cnt == 0 -> "全部渠道"
                                    isExclude -> "全部渠道 (已排除$cnt)"
                                    else -> "全部渠道 (已选$cnt)"
                                }
                            )
                        }
                    )
                    SourceFilter.entries.forEach { src ->
                        val isSelected = src in state.filter.selectedSources
                        FilterChip(
                            selected = isSelected,
                            onClick = { onToggleSourceFilter(src) },
                            colors = if (isExclude) excludeChipColors else FilterChipDefaults.filterChipColors(),
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = if (isExclude) Icons.Default.Close else Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            label = {
                                Text(
                                    text = src.label,
                                    textDecoration = if (isExclude && isSelected) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
                        )
                    }
                }
            }

            // 分类多选行（支持包含 / 排除模式一键切换）
            item {
                val isExclude = state.filter.excludeCategories
                val excludeChipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.error
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = isExclude,
                        onClick = onToggleCategoryFilterMode,
                        colors = excludeChipColors,
                        leadingIcon = if (isExclude) {
                            { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        label = { Text(if (isExclude) "排除模式" else "包含模式") }
                    )
                    FilterChip(
                        selected = state.filter.selectedCategories.isEmpty(),
                        onClick = onClearCategoryFilters,
                        label = {
                            val cnt = state.filter.selectedCategories.size
                            Text(
                                when {
                                    cnt == 0 -> "全部分类"
                                    isExclude -> "全部分类 (已排除$cnt)"
                                    else -> "全部分类 (已选$cnt)"
                                }
                            )
                        }
                    )
                    ExpenseCategory.entries.forEach { cat ->
                        val isSelected = cat in state.filter.selectedCategories
                        FilterChip(
                            selected = isSelected,
                            onClick = { onToggleCategoryFilter(cat) },
                            colors = if (isExclude) excludeChipColors else FilterChipDefaults.filterChipColors(),
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = if (isExclude) Icons.Default.Close else Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            label = {
                                Text(
                                    text = cat.displayName,
                                    textDecoration = if (isExclude && isSelected) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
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

            // 记录管理与批量删除工具栏
            if (hasAnyRecord) {
                item {
                    if (!selectionMode) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "当前 ${state.filteredTransactions.size} 笔 · 共 ${state.allTransactions.size} 笔",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (state.filteredTransactions.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        selectionMode = true
                                        selectedIds = emptySet()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Checklist,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("批量删除", maxLines = 1, softWrap = false)
                                }
                            }
                            TextButton(
                                onClick = { showDeleteAllConfirm = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    "清空全部",
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    } else {
                        val allVisibleSelected = visibleIds.isNotEmpty() && effectiveSelectedIds.size == visibleIds.size
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "已选择 ${effectiveSelectedIds.size} / ${visibleIds.size} 笔记录",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    TextButton(
                                        onClick = {
                                            selectionMode = false
                                            selectedIds = emptySet()
                                        }
                                    ) {
                                        Text("退出管理")
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            selectedIds = if (allVisibleSelected) emptySet() else visibleIds
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(if (allVisibleSelected) "取消全选" else "全选当前列表")
                                    }
                                    Button(
                                        onClick = { showBatchDeleteConfirm = true },
                                        enabled = effectiveSelectedIds.isNotEmpty(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("删除所选 (${effectiveSelectedIds.size})")
                                    }
                                }
                            }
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
                    val checked = tx.id in effectiveSelectedIds
                    TransactionRowCard(
                        tx = tx,
                        selectionMode = selectionMode,
                        selected = checked,
                        onClick = {
                            if (selectionMode) {
                                selectedIds = if (checked) selectedIds - tx.id else selectedIds + tx.id
                            } else {
                                selectedTxId = tx.id
                            }
                        },
                        onQuickDelete = { txPendingSingleDelete = tx }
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

    if (showSingleDatePicker) {
        LedgerSingleDatePickerDialog(
            initialDate = state.dateScope.singleDate,
            title = "选择查看日期",
            onDismiss = { showSingleDatePicker = false },
            onConfirm = { picked ->
                onSelectSingleDate(picked)
                showSingleDatePicker = false
            }
        )
    }

    if (showDateRangeDialog) {
        LedgerDateRangeDialog(
            initialStartDate = state.dateScope.startDate,
            initialEndDate = state.dateScope.endDate,
            title = "选择流水日期范围",
            onDismiss = { showDateRangeDialog = false },
            onConfirm = { start, end ->
                onSelectDateRange(start, end)
                showDateRangeDialog = false
            }
        )
    }

    if (showPendingDuplicatesDialog) {
        PendingDuplicatesReviewDialog(
            items = state.pendingDuplicates,
            onDismiss = { showPendingDuplicatesDialog = false },
            onApprove = onApprovePendingDuplicate,
            onDismissItem = onDismissPendingDuplicate,
            onApproveAll = {
                onApproveAllPendingDuplicates()
                showPendingDuplicatesDialog = false
            },
            onDismissAll = {
                onDismissAllPendingDuplicates()
                showPendingDuplicatesDialog = false
            }
        )
    }

    if (showAddDialog) {
        val initialDate = defaultManualDateForScope(state.dateScope)
        val initialYearMonth = initialDate.take(7).ifBlank {
            state.dateScope.effectiveYearMonth().ifBlank { currentYearMonth() }
        }
        AddManualTransactionDialog(
            exchangeRates = exchangeRates,
            initialDate = initialDate,
            initialYearMonth = initialYearMonth,
            historyTransactions = state.allTransactions,
            categoryRules = state.categoryRules,
            onDismiss = { showAddDialog = false },
            onConfirm = { amount, currency, party, cat, type, note, timestamp ->
                onAddManual(amount, currency, party, cat, type, note, timestamp)
                showAddDialog = false
            }
        )
    }

    selectedTx?.let { tx ->
        val samePartyCount = remember(tx.counterparty, state.allTransactions) {
            state.allTransactions.count { it.counterparty == tx.counterparty }
        }
        val existingCategoryRule = remember(tx.counterparty, state.categoryRules) {
            state.categoryRules.firstOrNull { it.counterparty.equals(tx.counterparty, ignoreCase = true) }
        }
        TransactionDetailDialog(
            tx = tx,
            sameCounterpartyCount = samePartyCount,
            savedCategoryRule = existingCategoryRule?.category,
            exclusionRules = state.exclusionRules,
            historyTransactions = state.allTransactions,
            categoryRules = state.categoryRules,
            onDismiss = { selectedTxId = null },
            onToggleExcluded = {
                onToggleExcluded(tx)
            },
            onExcludeCounterpartyRule = {
                onExcludeCounterpartyRule(tx.counterparty)
            },
            onUnblockCounterpartyRule = {
                onUnblockCounterpartyRule(tx)
            },
            onUpdateCategory = { newCat ->
                onUpdateCategory(tx, newCat)
            },
            onUpdateTimestamp = { newTs ->
                onUpdateTimestamp(tx, newTs)
            },
            onUpdateCounterparty = { newParty ->
                onUpdateCounterparty(tx, newParty)
            },
            onApplyCategoryToAll = { cat, rememberRule ->
                onApplyCategoryToCounterparty(tx.counterparty, cat, rememberRule)
            },
            onDelete = {
                selectedTxId = null
                txPendingSingleDelete = tx
            }
        )
    }

    // 单条删除二次确认
    txPendingSingleDelete?.let { tx ->
        val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA) }
        AlertDialog(
            onDismissRequest = { txPendingSingleDelete = null },
            title = { Text("确认删除这条记录？") },
            text = {
                Text(
                    "将永久删除「${tx.counterparty}」¥${AmountParser.formatCents(tx.amountCents)}（${timeFmt.format(Date(tx.timestamp))}），删除后无法恢复。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(tx)
                        txPendingSingleDelete = null
                    }
                ) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { txPendingSingleDelete = null }) { Text("取消") }
            }
        )
    }

    // 批量删除二次确认
    if (showBatchDeleteConfirm && effectiveSelectedIds.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("确认批量删除？") },
            text = {
                Text("确定要永久删除已选中的 ${effectiveSelectedIds.size} 条记账记录吗？此操作不可撤销。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteBatch(effectiveSelectedIds)
                        selectedIds = emptySet()
                        selectionMode = false
                        showBatchDeleteConfirm = false
                    }
                ) {
                    Text("删除 ${effectiveSelectedIds.size} 条", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    // 一键删除全部二次确认
    if (showDeleteAllConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = { Text("一键清空全部记账记录？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "此操作将永久删除本地全部 ${state.allTransactions.size} 条记账流水" +
                            if (state.pendingDuplicates.isNotEmpty()) "以及 ${state.pendingDuplicates.size} 条待确认重复记录。" else "。"
                    )
                    Text(
                        text = "提示：你的屏蔽规则、月度预算、汇率与更新源设置会被保留，不会被删除。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteAll()
                        selectedIds = emptySet()
                        selectionMode = false
                        showDeleteAllConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("确认清空全部")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PeriodSummaryCard(
    state: LedgerUiState,
    onSetDateScopeMode: (DateScopeMode) -> Unit,
    onShiftPeriod: (Int) -> Unit,
    onOpenPeriodPicker: () -> Unit,
    onQuickViewIncome: () -> Unit
) {
    val scope = state.dateScope
    val periodDisplay = when (scope.mode) {
        DateScopeMode.MONTH -> "${scope.yearMonth} · 年历"
        DateScopeMode.SINGLE_DAY -> "${scope.singleDate} · 选日"
        DateScopeMode.DATE_RANGE -> {
            val s = if (scope.startDate.length == 10) scope.startDate.substring(5) else scope.startDate
            val e = if (scope.endDate.length == 10) scope.endDate.substring(5) else scope.endDate
            "$s ~ $e (${state.periodDayCount}天)"
        }
    }
    val expenseHeading = when (scope.mode) {
        DateScopeMode.MONTH -> "本月有效支出"
        DateScopeMode.SINGLE_DAY -> "当日有效支出"
        DateScopeMode.DATE_RANGE -> {
            val dailyAvg = if (state.periodDayCount > 0) state.monthValidExpenseCents / state.periodDayCount else 0L
            "所选范围有效支出（日均 ¥${AmountParser.formatCents(dailyAvg)}）"
        }
    }
    val incomeTitle = when (scope.mode) {
        DateScopeMode.MONTH -> if (state.filter.typeFilter == TypeFilter.INCOME) "本月收入 (查看中)" else "本月收入 · 点击查看"
        DateScopeMode.SINGLE_DAY -> if (state.filter.typeFilter == TypeFilter.INCOME) "当日收入 (查看中)" else "当日收入 · 点击查看"
        DateScopeMode.DATE_RANGE -> if (state.filter.typeFilter == TypeFilter.INCOME) "范围收入 (查看中)" else "范围收入 · 点击查看"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // 顶部粒度切换：按月 / 按单日 / 日期范围
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DateScopeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = scope.mode == mode,
                        onClick = { onSetDateScopeMode(mode) },
                        modifier = Modifier.weight(1f),
                        label = {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(mode.label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { onShiftPeriod(-1) }) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "上一周期")
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
                    modifier = Modifier.clickable(onClick = onOpenPeriodPicker)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = "选择日期或范围",
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = periodDisplay,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val canShiftForward = canShiftScopeForward(scope)
                IconButton(
                    onClick = { onShiftPeriod(1) },
                    enabled = canShiftForward
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "下一周期")
                }
            }

            Text(expenseHeading, style = MaterialTheme.typography.labelMedium)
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
                            text = incomeTitle,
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

            if (scope.mode == DateScopeMode.MONTH) {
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
}

@Composable
private fun YearCalendarOverviewDialog(
    currentYearMonth: String,
    monthlySummaries: Map<String, MonthlySummary>,
    onDismiss: () -> Unit,
    onSelectMonth: (String) -> Unit
) {
    val maxYearMonth = remember { currentYearMonth() }
    val maxYear = remember(maxYearMonth) { maxYearMonth.substringBefore("-").toIntOrNull() ?: 2026 }
    val initialYear = (currentYearMonth.substringBefore("-").toIntOrNull() ?: maxYear).coerceAtMost(maxYear)
    var displayYear by remember(currentYearMonth, maxYear) { mutableIntStateOf(initialYear) }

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
                IconButton(
                    onClick = { if (displayYear < maxYear) displayYear++ },
                    enabled = displayYear < maxYear
                ) {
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
                            val isFuture = ym > maxYearMonth

                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .alpha(if (isFuture) 0.42f else 1f)
                                    .clickable(enabled = !isFuture) { onSelectMonth(ym) },
                                shape = RoundedCornerShape(12.dp),
                                color = when {
                                    isFuture -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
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
                                        text = if (!isFuture && hasData) "¥${formatCompactCents(summary!!.expenseCents)}" else "—",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (!isFuture && hasData) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!isFuture && summary != null && summary.incomeCents > 0L) {
                                        Text(
                                            text = "+${formatCompactCents(summary.incomeCents)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF4CAF50),
                                            maxLines = 1
                                        )
                                    } else {
                                        Text(
                                            text = when {
                                                isFuture -> "未到来"
                                                hasData -> "${summary!!.txCount}笔"
                                                else -> "无记录"
                                            },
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
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
    onQuickDelete: () -> Unit = {}
) {
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (tx.isExcluded) 0.58f else 1f)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        border = if (selectionMode && selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
        } else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() }
                )
                Spacer(modifier = Modifier.width(4.dp))
            }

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

            Spacer(modifier = Modifier.width(6.dp))

            val sign = if (tx.type == TransactionType.INCOME) "+" else "-"
            Text(
                text = "${sign}¥${AmountParser.formatCents(tx.amountCents)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (tx.type == TransactionType.INCOME) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (tx.isExcluded) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = 1,
                softWrap = false
            )

            if (!selectionMode) {
                IconButton(
                    onClick = onQuickDelete,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "删除记录",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingDuplicatesReviewDialog(
    items: List<PendingDuplicateEntity>,
    onDismiss: () -> Unit,
    onApprove: (PendingDuplicateEntity) -> Unit,
    onDismissItem: (PendingDuplicateEntity) -> Unit,
    onApproveAll: () -> Unit,
    onDismissAll: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("疑似重复账单确认 (${items.size}笔)") },
        text = {
            if (items.isEmpty()) {
                Text("当前没有待确认的疑似重复账单。")
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "你可以逐条对照「库里已有」与「新捕获」记录，决定保留为新账单还是忽略：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onApproveAll,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("全部保留")
                        }
                        OutlinedButton(
                            onClick = onDismissAll,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("全部忽略", color = MaterialTheme.colorScheme.error)
                        }
                    }

                    items.forEach { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = item.duplicateReason.ifBlank { "疑似重复记录" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color(0xFFFFB300),
                                    fontWeight = FontWeight.SemiBold
                                )

                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "【库里已有】",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = item.existingSummary.ifBlank { "库内已有相近记录" },
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }

                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "【新捕获记录】",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "${timeFmt.format(Date(item.timestamp))} · ${item.counterparty} · ¥${AmountParser.formatCents(item.amountCents)} · ${item.source.displayName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (item.note.isNotBlank()) {
                                            Text(
                                                text = "备注：${item.note}",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                        if (item.rawText.isNotBlank()) {
                                            Text(
                                                text = item.rawText.take(120),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider()

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onDismissItem(item) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("确认重复，忽略")
                                    }
                                    Button(
                                        onClick = { onApprove(item) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("保留为新账单")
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

@Composable
private fun TransactionDetailDialog(
    tx: TransactionEntity,
    sameCounterpartyCount: Int,
    savedCategoryRule: ExpenseCategory?,
    exclusionRules: List<ExclusionRuleEntity>,
    historyTransactions: List<TransactionEntity>,
    categoryRules: List<CounterpartyCategoryRuleEntity>,
    onDismiss: () -> Unit,
    onToggleExcluded: () -> Unit,
    onExcludeCounterpartyRule: () -> Unit,
    onUnblockCounterpartyRule: () -> Unit,
    onUpdateCategory: (ExpenseCategory) -> Unit,
    onUpdateTimestamp: (Long) -> Unit,
    onUpdateCounterparty: (String) -> Unit,
    onApplyCategoryToAll: (ExpenseCategory, Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA) }
    var rememberCategoryRule by remember(tx.counterparty) { mutableStateOf(true) }
    var showEditTimeDialog by remember(tx.id) { mutableStateOf(false) }
    var showEditCounterpartyDialog by remember(tx.id) { mutableStateOf(false) }
    val matchedRule = remember(tx, exclusionRules) {
        ExclusionMatcher.findMatchingRule(
            counterparty = tx.counterparty,
            rules = exclusionRules.filter { it.enabled },
            note = tx.note
        )
    }
    val isBlocked = matchedRule != null || (tx.isExcluded && tx.excludedReason?.startsWith("规则排除") == true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tx.counterparty,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { showEditCounterpartyDialog = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("改商户")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("金额：¥${AmountParser.formatCents(tx.amountCents)}（${tx.type.displayName}）")
                Text("来源：${tx.source.displayName}${tx.bankName?.let { " · $it" }.orEmpty()}")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "时间：${timeFmt.format(Date(tx.timestamp))}",
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { showEditTimeDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("修改时间")
                    }
                }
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
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (savedCategoryRule != null) {
                            Text(
                                text = "已绑定固定分类：${savedCategoryRule.displayName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { rememberCategoryRule = !rememberCategoryRule }
                        ) {
                            Checkbox(
                                checked = rememberCategoryRule,
                                onCheckedChange = { rememberCategoryRule = it }
                            )
                            Text(
                                text = "记住规则：以后此收款方自动归类为「${tx.category.displayName}」",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        OutlinedButton(
                            onClick = { onApplyCategoryToAll(tx.category, rememberCategoryRule) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("应用「${tx.category.displayName}」到该收款方全部 $sameCounterpartyCount 笔记录")
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onToggleExcluded) {
                        Text(if (tx.isExcluded) "恢复计入" else "此笔不计入")
                    }
                    if (isBlocked) {
                        AssistChip(
                            onClick = onUnblockCounterpartyRule,
                            leadingIcon = {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF4CAF50),
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("取消屏蔽") }
                        )
                    } else {
                        AssistChip(
                            onClick = onExcludeCounterpartyRule,
                            leadingIcon = {
                                Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("屏蔽该收款对象") }
                        )
                    }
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

    if (showEditTimeDialog) {
        EditTransactionTimeDialog(
            initialTimestampMs = tx.timestamp,
            onDismiss = { showEditTimeDialog = false },
            onConfirm = { newTs ->
                onUpdateTimestamp(newTs)
                showEditTimeDialog = false
            }
        )
    }

    if (showEditCounterpartyDialog) {
        EditTransactionCounterpartyDialog(
            initialCounterparty = tx.counterparty,
            historyTransactions = historyTransactions,
            categoryRules = categoryRules,
            onDismiss = { showEditCounterpartyDialog = false },
            onConfirm = { newParty ->
                onUpdateCounterparty(newParty)
                showEditCounterpartyDialog = false
            }
        )
    }
}

@Composable
private fun EditTransactionCounterpartyDialog(
    initialCounterparty: String,
    historyTransactions: List<TransactionEntity>,
    categoryRules: List<CounterpartyCategoryRuleEntity>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var input by remember(initialCounterparty) { mutableStateOf(initialCounterparty) }
    val suggestions = remember(input, historyTransactions, categoryRules) {
        buildCounterpartySuggestions(
            transactions = historyTransactions,
            categoryRules = categoryRules,
            query = if (input.trim() == initialCounterparty.trim()) "" else input,
            limit = 6
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改收款对象") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("收款对象 / 商户名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (suggestions.isNotEmpty()) {
                    Text(
                        text = "历史商户快捷选择（若绑定固定分类将自动同步）：",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        suggestions.forEach { item ->
                            val countSuffix = if (item.txCount > 0) " (${item.txCount}笔)" else ""
                            AssistChip(
                                onClick = { input = item.name },
                                label = {
                                    Text(
                                        text = "${item.name} · ${item.suggestedCategory.displayName}$countSuffix",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleaned = input.trim()
                    if (cleaned.isNotEmpty()) {
                        onConfirm(cleaned)
                    }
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

@Composable
private fun EditTransactionTimeDialog(
    initialTimestampMs: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    val initCal = remember(initialTimestampMs) {
        Calendar.getInstance().apply { timeInMillis = initialTimestampMs }
    }
    var precision by remember(initialTimestampMs) { mutableStateOf(ManualTimePrecision.DAY) }
    var selectedDate by remember(initialTimestampMs) { mutableStateOf(timestampToDateString(initialTimestampMs)) }
    var selectedYearMonth by remember(initialTimestampMs) { mutableStateOf(timestampToYearMonth(initialTimestampMs)) }
    var hourText by remember(initialTimestampMs) { mutableStateOf("%02d".format(initCal.get(Calendar.HOUR_OF_DAY))) }
    var minuteText by remember(initialTimestampMs) { mutableStateOf("%02d".format(initCal.get(Calendar.MINUTE))) }
    var showDatePicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改记账时间") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ManualTimePrecision.entries.forEach { p ->
                        FilterChip(
                            selected = precision == p,
                            onClick = { precision = p },
                            label = { Text(p.label) }
                        )
                    }
                }

                if (precision == ManualTimePrecision.DAY) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showDatePicker = true },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarMonth,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = selectedDate,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "点击选日期",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = hourText,
                            onValueChange = { s -> hourText = s.filter { it.isDigit() }.take(2) },
                            label = { Text("小时 (0-23)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = minuteText,
                            onValueChange = { s -> minuteText = s.filter { it.isDigit() }.take(2) },
                            label = { Text("分钟 (0-59)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(
                            onClick = {
                                val today = currentDateString()
                                selectedDate = today
                                selectedYearMonth = today.take(7)
                            },
                            label = { Text("今天") }
                        )
                        AssistChip(
                            onClick = {
                                val yesterday = dateDaysAgoString(1)
                                selectedDate = yesterday
                                selectedYearMonth = yesterday.take(7)
                            },
                            label = { Text("昨天") }
                        )
                    }
                } else {
                    val maxYm = remember { currentYearMonth() }
                    val ymParts = selectedYearMonth.split("-")
                    val ymYear = ymParts.getOrNull(0)?.toIntOrNull() ?: maxYm.substring(0, 4).toInt()
                    val ymMonth = ymParts.getOrNull(1)?.toIntOrNull() ?: 1
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { selectedYearMonth = shiftYearMonth(selectedYearMonth, -1) }) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "上个月")
                            }
                            Text(
                                text = "${ymYear}年${"%02d".format(ymMonth)}月",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(
                                onClick = {
                                    selectedYearMonth = clampYearMonthToCurrent(
                                        shiftYearMonth(selectedYearMonth, 1),
                                        maxYm
                                    )
                                },
                                enabled = selectedYearMonth < maxYm
                            ) {
                                Icon(Icons.Default.ChevronRight, contentDescription = "下个月")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (1..12).forEach { m ->
                            val candidate = "%04d-%02d".format(ymYear, m)
                            val allowed = candidate <= maxYm
                            FilterChip(
                                selected = candidate == selectedYearMonth,
                                enabled = allowed,
                                onClick = { if (allowed) selectedYearMonth = candidate },
                                label = { Text("${m}月") }
                            )
                        }
                    }
                    Text(
                        text = "保存后将归入 $selectedYearMonth 月度账单（默认 1 日 12:00）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val newTs = when (precision) {
                        ManualTimePrecision.DAY -> {
                            val h = (hourText.toIntOrNull() ?: initCal.get(Calendar.HOUR_OF_DAY)).coerceIn(0, 23)
                            val m = (minuteText.toIntOrNull() ?: initCal.get(Calendar.MINUTE)).coerceIn(0, 59)
                            val s = initCal.get(Calendar.SECOND)
                            buildDateTimeTimestampMs(selectedDate, h, m, s, fallbackMs = initialTimestampMs)
                        }
                        ManualTimePrecision.MONTH -> manualYearMonthToTimestampMs(selectedYearMonth, initialTimestampMs)
                    }
                    onConfirm(newTs)
                }
            ) {
                Text("保存时间")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    if (showDatePicker) {
        LedgerSingleDatePickerDialog(
            title = "选择记账日期",
            initialDate = selectedDate,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                selectedDate = picked
                selectedYearMonth = picked.take(7)
                showDatePicker = false
            }
        )
    }
}

private enum class ManualTimePrecision(val label: String) {
    DAY("精确到日"),
    MONTH("精确到月")
}

@Composable
private fun AddManualTransactionDialog(
    exchangeRates: ExchangeRatesSnapshot,
    initialDate: String,
    initialYearMonth: String,
    historyTransactions: List<TransactionEntity>,
    categoryRules: List<CounterpartyCategoryRuleEntity>,
    onDismiss: () -> Unit,
    onConfirm: (Double, CurrencyCode, String, ExpenseCategory, TransactionType, String, Long) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(CurrencyCode.CNY) }
    var counterparty by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(ExpenseCategory.DINING) }
    var categoryManuallyPicked by remember { mutableStateOf(false) }
    var autoMatchedHint by remember { mutableStateOf<String?>(null) }
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    var timePrecision by remember { mutableStateOf(ManualTimePrecision.DAY) }
    var selectedDate by remember { mutableStateOf(initialDate) }
    var selectedYearMonth by remember { mutableStateOf(initialYearMonth) }
    var showDatePicker by remember { mutableStateOf(false) }

    val counterpartySuggestions = remember(counterparty, historyTransactions, categoryRules) {
        buildCounterpartySuggestions(
            transactions = historyTransactions,
            categoryRules = categoryRules,
            query = counterparty,
            limit = 6
        )
    }

    val parsedAmount = amountText.trim().replace(",", "").toDoubleOrNull()
    val previewCnyCents = parsedAmount?.takeIf { it > 0.0 }?.let {
        ExchangeRateManager.convertToCnyCents(it, currency, exchangeRates)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动记一笔") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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

                // 记账时间（支持精确到日 / 精确到月）
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "记账时间",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ManualTimePrecision.entries.forEach { precision ->
                                    FilterChip(
                                        selected = timePrecision == precision,
                                        onClick = { timePrecision = precision },
                                        label = { Text(precision.label) }
                                    )
                                }
                            }
                        }

                        if (timePrecision == ManualTimePrecision.DAY) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showDatePicker = true },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CalendarMonth,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = selectedDate,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = "点击选日期",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val today = currentDateString()
                                val yesterday = dateDaysAgoString(1)
                                AssistChip(
                                    onClick = { selectedDate = today },
                                    label = { Text("今天") }
                                )
                                AssistChip(
                                    onClick = { selectedDate = yesterday },
                                    label = { Text("昨天") }
                                )
                            }
                        } else {
                            val maxYm = remember { currentYearMonth() }
                            val ymParts = selectedYearMonth.split("-")
                            val ymYear = ymParts.getOrNull(0)?.toIntOrNull() ?: maxYm.substring(0, 4).toInt()
                            val ymMonth = ymParts.getOrNull(1)?.toIntOrNull() ?: 1

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = { selectedYearMonth = shiftYearMonth(selectedYearMonth, -1) }) {
                                        Icon(Icons.Default.ChevronLeft, contentDescription = "上个月")
                                    }
                                    Text(
                                        text = "${ymYear}年${"%02d".format(ymMonth)}月",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    IconButton(
                                        onClick = {
                                            selectedYearMonth = clampYearMonthToCurrent(
                                                shiftYearMonth(selectedYearMonth, 1),
                                                maxYm
                                            )
                                        },
                                        enabled = selectedYearMonth < maxYm
                                    ) {
                                        Icon(Icons.Default.ChevronRight, contentDescription = "下个月")
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AssistChip(
                                    onClick = { selectedYearMonth = maxYm },
                                    label = { Text("本月") }
                                )
                                (1..12).forEach { m ->
                                    val candidate = "%04d-%02d".format(ymYear, m)
                                    val allowed = candidate <= maxYm
                                    FilterChip(
                                        selected = candidate == selectedYearMonth,
                                        enabled = allowed,
                                        onClick = { if (allowed) selectedYearMonth = candidate },
                                        label = { Text("${m}月") }
                                    )
                                }
                            }
                            Text(
                                text = "将归入 $selectedYearMonth 月度账单统计（默认记在当月 1 日）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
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
                    onValueChange = { input ->
                        counterparty = input
                        val exact = buildCounterpartySuggestions(
                            transactions = historyTransactions,
                            categoryRules = categoryRules,
                            query = input,
                            limit = 1
                        ).firstOrNull { it.name.equals(input.trim(), ignoreCase = true) }
                        if (exact != null && !categoryManuallyPicked) {
                            category = exact.suggestedCategory
                            autoMatchedHint = "已匹配历史商户「${exact.name}」，自动选定分类：${exact.suggestedCategory.displayName}"
                        } else if (exact == null) {
                            autoMatchedHint = null
                        }
                    },
                    label = { Text("收款对象 / 商户") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (autoMatchedHint != null) {
                    Text(
                        text = autoMatchedHint!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (counterpartySuggestions.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (counterparty.isBlank()) "历史常用商户（点击自动填入并匹配分类）" else "匹配的历史商户",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            counterpartySuggestions.forEach { item ->
                                val countSuffix = if (item.txCount > 0) " (${item.txCount}笔)" else ""
                                AssistChip(
                                    onClick = {
                                        counterparty = item.name
                                        category = item.suggestedCategory
                                        categoryManuallyPicked = false
                                        autoMatchedHint = "已选择历史商户「${item.name}」· 自动分类：${item.suggestedCategory.displayName}"
                                    },
                                    label = {
                                        Text(
                                            text = "${item.name} · ${item.suggestedCategory.displayName}$countSuffix",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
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
                            onClick = {
                                category = cat
                                categoryManuallyPicked = true
                            },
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
                    val ts = when (timePrecision) {
                        ManualTimePrecision.DAY -> manualDateToTimestampMs(selectedDate)
                        ManualTimePrecision.MONTH -> manualYearMonthToTimestampMs(selectedYearMonth)
                    }
                    onConfirm(amt, currency, counterparty, category, type, note, ts)
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    if (showDatePicker) {
        LedgerSingleDatePickerDialog(
            title = "选择记账日期",
            initialDate = selectedDate,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                selectedDate = picked
                selectedYearMonth = picked.take(7)
                showDatePicker = false
            }
        )
    }
}
