package com.smartledger.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.ui.AppSection
import com.smartledger.app.ui.CategoryStat
import com.smartledger.app.ui.DailySummary
import com.smartledger.app.ui.DateScopeMode
import com.smartledger.app.ui.LedgerUiState
import com.smartledger.app.ui.MonthlySummary
import com.smartledger.app.ui.MultiMonthFilterState
import com.smartledger.app.ui.SectionGroup
import com.smartledger.app.ui.SectionVisibilityState
import com.smartledger.app.ui.SourceFilter
import com.smartledger.app.ui.canShiftScopeForward
import com.smartledger.app.ui.clampYearMonthToCurrent
import com.smartledger.app.ui.components.CounterpartyHistoryDialog
import com.smartledger.app.ui.components.LedgerDateRangeDialog
import com.smartledger.app.ui.components.LedgerSingleDatePickerDialog
import com.smartledger.app.ui.components.YearCalendarOverviewDialog
import com.smartledger.app.ui.currentDateString
import com.smartledger.app.ui.currentYearMonth
import com.smartledger.app.ui.matchesMultiMonthFilter
import com.smartledger.app.ui.summarizeMonthsWithFilter
import com.smartledger.app.ui.timestampToYearMonth
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private enum class StatsMode(val label: String) {
    SINGLE_MONTH("当前范围统计"),
    MULTI_MONTH("多月汇总 & 月均")
}

@Composable
fun StatsScreen(
    state: LedgerUiState,
    sectionState: SectionVisibilityState,
    onOpenSectionPrefs: () -> Unit,
    onSetDateScopeMode: (DateScopeMode) -> Unit,
    onShiftPeriod: (Int) -> Unit,
    onSelectMonth: (String) -> Unit,
    onSelectSingleDate: (String) -> Unit,
    onSelectDateRange: (String, String) -> Unit,
    onSaveBudget: (Long, Int) -> Unit,
    onJumpToMonth: (String) -> Unit,
    onJumpToDate: (String) -> Unit,
    onApplyCategoryToCounterparty: (String, ExpenseCategory, Boolean) -> Unit
) {
    var statsMode by remember { mutableStateOf(StatsMode.SINGLE_MONTH) }
    var showYearCalendarDialog by remember { mutableStateOf(false) }
    var showSingleDatePicker by remember { mutableStateOf(false) }
    var showDateRangeDialog by remember { mutableStateOf(false) }
    var counterpartyForHistoryDialog by remember { mutableStateOf<String?>(null) }
    var counterpartyForTagDialog by remember { mutableStateOf<String?>(null) }
    var multiMonthFilter by remember { mutableStateOf(MultiMonthFilterState()) }
    var showMultiMonthFilterDialog by remember { mutableStateOf(false) }
    var showMoreStatsSections by remember { mutableStateOf(false) }
    var collapsedSections by remember { mutableStateOf(emptySet<AppSection>()) }

    val visibleStatsSections = remember(sectionState) {
        sectionState.visibleInGroup(SectionGroup.STATS)
    }
    val hiddenStatsSections = remember(sectionState) {
        sectionState.hiddenInGroup(SectionGroup.STATS)
    }

    val maxYearMonth = remember { currentYearMonth() }
    val safeAnchorMonth = clampYearMonthToCurrent(state.yearMonth, maxYearMonth)

    // 候选月份列表：最近 12 个月 ∪ 数据库已有记录的全部非未来月份，按时间倒序去重
    val candidateMonths = remember(state.monthlySummaries, safeAnchorMonth, maxYearMonth) {
        val recent12 = buildRecentMonths(safeAnchorMonth, 12)
        (recent12 + state.monthlySummaries.keys.filter { it <= maxYearMonth }).distinct().sortedDescending()
    }

    // 多月汇总选中的月份集合（默认选中最近 3 个月）
    var selectedMonths by remember {
        mutableStateOf(buildRecentMonths(safeAnchorMonth, 3).toSet())
    }

    val filteredMultiMonthSummaries by produceState(
        initialValue = state.monthlySummaries,
        key1 = state.allTransactions,
        key2 = state.monthlySummaries,
        key3 = multiMonthFilter
    ) {
        value = if (!multiMonthFilter.isActive) {
            state.monthlySummaries
        } else {
            withContext(Dispatchers.Default) {
                summarizeMonthsWithFilter(state.allTransactions, multiMonthFilter)
            }
        }
    }

    var budgetInput by remember(state.yearMonth) {
        mutableStateOf(
            state.budget?.limitCents?.takeIf { it > 0L }?.let { (it / 100L).toString() }.orEmpty()
        )
    }
    var thresholdSlider by remember(state.yearMonth) {
        mutableFloatStateOf((state.budget?.alertThresholdPercent ?: 80).toFloat())
    }

    LaunchedEffect(state.budget) {
        state.budget?.let {
            budgetInput = if (it.limitCents > 0L) AmountParser.formatCents(it.limitCents) else ""
            thresholdSlider = it.alertThresholdPercent.toFloat()
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(8.dp)) }

        // 顶部模式切换：单月统计 vs 多月汇总与月均
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatsMode.entries.forEach { mode ->
                    FilterChip(
                        selected = statsMode == mode,
                        onClick = { statsMode = mode },
                        modifier = Modifier.weight(1f),
                        label = {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(mode.label, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    )
                }
            }
        }

        if (statsMode == StatsMode.MULTI_MONTH) {
            item {
                MonthlyBarChartCard(
                    currentYearMonth = safeAnchorMonth,
                    monthlySummaries = filteredMultiMonthSummaries,
                    onJumpToMonth = onJumpToMonth
                )
            }
            item {
                MultiMonthSummarySection(
                    state = state,
                    anchorMonth = safeAnchorMonth,
                    candidateMonths = candidateMonths,
                    selectedMonths = selectedMonths,
                    multiMonthFilter = multiMonthFilter,
                    filteredMonthlySummaries = filteredMultiMonthSummaries,
                    onOpenFilter = { showMultiMonthFilterDialog = true },
                    onUpdateSelectedMonths = { selectedMonths = it },
                    onJumpToMonth = onJumpToMonth
                )
            }
        } else {
            // 当前范围收支总览（内置按月/按单日/日期范围 + 左右翻页箭头 + 年历/日历直达）
            item {
                SingleMonthNetOverviewCard(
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
                    }
                )
            }

            // 按用户偏好动态渲染已显示的统计板块（每张支持折叠）
            visibleStatsSections.forEach { section ->
                item(key = section.key) {
                    StatsSectionHost(
                        section = section,
                        state = state,
                        collapsed = section in collapsedSections,
                        onToggleCollapse = {
                            collapsedSections = if (section in collapsedSections) {
                                collapsedSections - section
                            } else {
                                collapsedSections + section
                            }
                        },
                        budgetInput = budgetInput,
                        onBudgetInputChange = { budgetInput = it },
                        thresholdSlider = thresholdSlider,
                        onThresholdSliderChange = { thresholdSlider = it },
                        onSaveBudget = onSaveBudget,
                        onJumpToMonth = onJumpToMonth,
                        onJumpToDate = onJumpToDate,
                        onOpenCounterpartyHistory = { counterpartyForHistoryDialog = it }
                    )
                }
            }

            // 归类到「更多」的统计板块折叠抽屉 + 自定义板块快捷入口
            item(key = "stats_more_drawer") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (hiddenStatsSections.isNotEmpty()) {
                                        showMoreStatsSections = !showMoreStatsSections
                                    } else {
                                        onOpenSectionPrefs()
                                    }
                                },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (hiddenStatsSections.isNotEmpty()) {
                                        "更多统计板块（${hiddenStatsSections.size} 项已收纳）"
                                    } else {
                                        "全部统计板块均已在主界面显示"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (hiddenStatsSections.isNotEmpty()) {
                                        hiddenStatsSections.joinToString(" · ") { it.title }
                                    } else {
                                        "可点击右侧自定义隐藏不常用板块，让统计页更清爽"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = onOpenSectionPrefs) {
                                    Icon(
                                        imageVector = Icons.Default.DashboardCustomize,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("管理")
                                }
                                if (hiddenStatsSections.isNotEmpty()) {
                                    Icon(
                                        imageVector = if (showMoreStatsSections) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (showMoreStatsSections) "收起更多" else "展开更多"
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(visible = showMoreStatsSections && hiddenStatsSections.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                hiddenStatsSections.forEach { section ->
                                    StatsSectionHost(
                                        section = section,
                                        state = state,
                                        collapsed = section in collapsedSections,
                                        onToggleCollapse = {
                                            collapsedSections = if (section in collapsedSections) {
                                                collapsedSections - section
                                            } else {
                                                collapsedSections + section
                                            }
                                        },
                                        budgetInput = budgetInput,
                                        onBudgetInputChange = { budgetInput = it },
                                        thresholdSlider = thresholdSlider,
                                        onThresholdSliderChange = { thresholdSlider = it },
                                        onSaveBudget = onSaveBudget,
                                        onJumpToMonth = onJumpToMonth,
                                        onJumpToDate = onJumpToDate,
                                        onOpenCounterpartyHistory = { counterpartyForHistoryDialog = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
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
            title = "选择统计日期",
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
            title = "选择统计日期范围",
            onDismiss = { showDateRangeDialog = false },
            onConfirm = { start, end ->
                onSelectDateRange(start, end)
                showDateRangeDialog = false
            }
        )
    }

    if (showMultiMonthFilterDialog) {
        MultiMonthFilterDialog(
            initialFilter = multiMonthFilter,
            onDismiss = { showMultiMonthFilterDialog = false },
            onApply = { nextFilter ->
                multiMonthFilter = nextFilter
                showMultiMonthFilterDialog = false
            }
        )
    }

    counterpartyForHistoryDialog?.let { party ->
        CounterpartyHistoryDialog(
            counterparty = party,
            allTransactions = state.allTransactions,
            onDismiss = { counterpartyForHistoryDialog = null },
            onBatchTag = {
                counterpartyForHistoryDialog = null
                counterpartyForTagDialog = party
            }
        )
    }

    counterpartyForTagDialog?.let { party ->
        val totalCount = remember(party, state.allTransactions) {
            state.allTransactions.count { it.counterparty == party }
        }
        val currentRuleCat = remember(party, state.categoryRules, state.allTransactions) {
            state.categoryRules.firstOrNull { it.counterparty.equals(party, ignoreCase = true) }?.category
                ?: state.allTransactions.firstOrNull { it.counterparty == party }?.category
                ?: ExpenseCategory.OTHER
        }
        BatchTagCounterpartyDialog(
            counterparty = party,
            recordCount = totalCount,
            initialCategory = currentRuleCat,
            onDismiss = { counterpartyForTagDialog = null },
            onConfirm = { cat, rememberRule ->
                onApplyCategoryToCounterparty(party, cat, rememberRule)
                counterpartyForTagDialog = null
            }
        )
    }
}

@Composable
private fun StatsSectionHost(
    section: AppSection,
    state: LedgerUiState,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    budgetInput: String,
    onBudgetInputChange: (String) -> Unit,
    thresholdSlider: Float,
    onThresholdSliderChange: (Float) -> Unit,
    onSaveBudget: (Long, Int) -> Unit,
    onJumpToMonth: (String) -> Unit,
    onJumpToDate: (String) -> Unit,
    onOpenCounterpartyHistory: (String) -> Unit
) {
    when (section) {
        AppSection.STATS_MONTHLY_CHART -> {
            CollapsibleStatsWrapper(
                title = "每月收支柱状图",
                subtitle = if (collapsed) "已折叠 · 点击展开全年趋势" else null,
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                MonthlyBarChartCard(
                    currentYearMonth = state.yearMonth,
                    monthlySummaries = state.monthlySummaries,
                    onJumpToMonth = onJumpToMonth,
                    embedded = true
                )
            }
        }
        AppSection.STATS_DAILY_CHART -> {
            CollapsibleStatsWrapper(
                title = "${state.yearMonth} 每天收支柱状图",
                subtitle = if (collapsed) "已折叠 · 点击展开每日消费" else null,
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                DailyBarChartCard(
                    yearMonth = state.yearMonth,
                    selectedSingleDate = if (state.dateScope.mode == DateScopeMode.SINGLE_DAY) state.dateScope.singleDate else null,
                    dailySummaries = state.selectedMonthDailySummaries,
                    onJumpToDate = onJumpToDate,
                    embedded = true
                )
            }
        }
        AppSection.STATS_CATEGORY_PIE -> {
            CollapsibleStatsWrapper(
                title = "${state.periodLabel} 消费分类占比",
                subtitle = "已剔除 ${state.monthExcludedCount} 笔不计入（¥${AmountParser.formatCents(state.monthExcludedExpenseCents)}）",
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                if (state.categoryStats.isEmpty()) {
                    Text(
                        text = "当前所选时间范围内暂无有效支出数据",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        DonutChart(
                            stats = state.categoryStats,
                            modifier = Modifier.size(164.dp)
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("有效支出", style = MaterialTheme.typography.labelSmall)
                            Text(
                                text = "¥${AmountParser.formatCents(state.monthValidExpenseCents)}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    state.categoryStats.forEach { stat ->
                        CategoryBarRow(stat)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }
        AppSection.STATS_TOP_COUNTERPARTIES -> {
            CollapsibleStatsWrapper(
                title = "收款对象消费 Top 排行",
                subtitle = "点击任意收款方，查看全部历史记录或批量贴分类",
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                if (state.topCounterparties.isEmpty()) {
                    Text(
                        text = "当前所选时间范围内暂无支出记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.topCounterparties.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onOpenCounterpartyHistory(item.counterparty) }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${idx + 1}. ${item.counterparty}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "(${item.count}笔)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    text = "¥${AmountParser.formatCents(item.amountCents)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
        AppSection.STATS_INCOME_LIST -> {
            CollapsibleStatsWrapper(
                title = "${state.periodLabel} 收入明细 (${state.monthIncomeTransactions.size}笔)",
                subtitle = "+¥${AmountParser.formatCents(state.monthValidIncomeCents)}",
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                MonthIncomeBreakdownCard(state = state, embedded = true)
            }
        }
        AppSection.STATS_BUDGET -> {
            val budgetHint = state.budget?.takeIf { it.limitCents > 0L }
                ?.let { "当前预算 ¥${AmountParser.formatCents(it.limitCents)}" }
                ?: "尚未设置 ${state.yearMonth} 预算"
            CollapsibleStatsWrapper(
                title = "月度预算与超支提醒",
                subtitle = budgetHint,
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = budgetInput,
                        onValueChange = onBudgetInputChange,
                        label = { Text("${state.yearMonth} 预算金额（元）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "预警阈值：达到 ${thresholdSlider.toInt()}% 时发送通知提醒",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = thresholdSlider,
                        onValueChange = onThresholdSliderChange,
                        valueRange = 50f..100f,
                        steps = 9
                    )
                    Button(
                        onClick = {
                            val cents = AmountParser.parseToCents(budgetInput) ?: 0L
                            onSaveBudget(cents, thresholdSlider.toInt())
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("保存本月预算")
                    }
                }
            }
        }
        AppSection.STATS_SOURCE_DIST -> {
            CollapsibleStatsWrapper(
                title = "支出渠道分布",
                subtitle = if (state.sourceStats.isEmpty()) "暂无支出渠道数据" else "共 ${state.sourceStats.size} 个支付渠道",
                collapsed = collapsed,
                onToggleCollapse = onToggleCollapse
            ) {
                if (state.sourceStats.isEmpty()) {
                    Text(
                        text = "当前时间范围内暂无有效支出渠道数据",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.sourceStats.forEach { (sourceName, cents) ->
                            val ratio = if (state.monthValidExpenseCents > 0L) {
                                cents.toFloat() / state.monthValidExpenseCents.toFloat()
                            } else 0f
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = sourceName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "¥${AmountParser.formatCents(cents)} (${(ratio * 100).toInt()}%)",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            LinearProgressIndicator(
                                progress = { ratio.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun CollapsibleStatsWrapper(
    title: String,
    subtitle: String?,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleCollapse),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (collapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                    contentDescription = if (collapsed) "展开" else "折叠",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(visible = !collapsed) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun SingleMonthNetOverviewCard(
    state: LedgerUiState,
    onSetDateScopeMode: (DateScopeMode) -> Unit,
    onShiftPeriod: (Int) -> Unit,
    onOpenPeriodPicker: () -> Unit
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
    val canShiftForward = canShiftScopeForward(scope)
    val dailyAvgCents = if (state.periodDayCount > 0) state.monthValidExpenseCents / state.periodDayCount else 0L
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                IconButton(
                    onClick = { onShiftPeriod(1) },
                    enabled = canShiftForward
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "下一周期")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    title = "有效支出",
                    value = "¥${AmountParser.formatCents(state.monthValidExpenseCents)}",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "有效收入",
                    value = "+¥${AmountParser.formatCents(state.monthValidIncomeCents)}",
                    valueColor = Color(0xFF66BB6A),
                    modifier = Modifier.weight(1f)
                )
                val isSurplus = state.monthNetExpenseCents < 0L
                MetricTile(
                    title = if (isSurplus) "净结余" else "实际支出",
                    value = if (isSurplus) {
                        "+¥${AmountParser.formatCents(abs(state.monthNetExpenseCents))}"
                    } else {
                        "¥${AmountParser.formatCents(state.monthNetExpenseCents)}"
                    },
                    valueColor = if (isSurplus) Color(0xFF66BB6A) else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = if (state.periodDayCount > 1) {
                    "共 ${state.periodDayCount} 天 · 日均支出 ¥${AmountParser.formatCents(dailyAvgCents)} · 实际支出 = 有效支出 − 有效收入"
                } else {
                    "实际支出 = 有效支出 − 有效收入（可用于冲抵报销、退款、AA 收款等收入）"
                },
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun MonthIncomeBreakdownCard(
    state: LedgerUiState,
    embedded: Boolean = false
) {
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    val innerContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!embedded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${state.periodLabel} 收入明细 (${state.monthIncomeTransactions.size}笔)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "+¥${AmountParser.formatCents(state.monthValidIncomeCents)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF4CAF50),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (state.monthIncomeTransactions.isEmpty()) {
                Text(
                    text = "本期暂无收入记录（可在流水页点击右下角「+」切换「收入」记录，或导入微信/支付宝账单自动识别收入）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                state.monthIncomeTransactions.take(12).forEach { tx ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tx.counterparty,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${tx.source.displayName} · ${timeFmt.format(Date(tx.timestamp))}${if (tx.note.isNotBlank()) " · ${tx.note}" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "+¥${AmountParser.formatCents(tx.amountCents)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4CAF50),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
    if (embedded) {
        innerContent()
    } else {
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Box(modifier = Modifier.padding(16.dp)) { innerContent() }
        }
    }
}

@Composable
private fun MultiMonthSummarySection(
    state: LedgerUiState,
    anchorMonth: String,
    candidateMonths: List<String>,
    selectedMonths: Set<String>,
    multiMonthFilter: MultiMonthFilterState,
    filteredMonthlySummaries: Map<String, MonthlySummary>,
    onOpenFilter: () -> Unit,
    onUpdateSelectedMonths: (Set<String>) -> Unit,
    onJumpToMonth: (String) -> Unit
) {
    val maxYearMonth = remember { currentYearMonth() }
    val orderedSelected = remember(selectedMonths, maxYearMonth) {
        selectedMonths.filter { it <= maxYearMonth }.sortedDescending()
    }
    val monthCount = orderedSelected.size

    val totals = remember(orderedSelected, filteredMonthlySummaries) {
        var exp = 0L
        var inc = 0L
        var maxExp = 0L
        for (ym in orderedSelected) {
            val s = filteredMonthlySummaries[ym] ?: continue
            exp += s.expenseCents
            inc += s.incomeCents
            if (s.expenseCents > maxExp) maxExp = s.expenseCents
        }
        Triple(exp, inc, maxExp)
    }
    val totalExpenseCents = totals.first
    val totalIncomeCents = totals.second
    val totalNetExpenseCents = totalExpenseCents - totalIncomeCents
    val avgExpenseCents = if (monthCount > 0) totalExpenseCents / monthCount else 0L
    val avgNetExpenseCents = if (monthCount > 0) totalNetExpenseCents / monthCount else 0L
    val maxMonthExpense = totals.third

    val filterBrief = remember(multiMonthFilter) { buildMultiMonthFilterBrief(multiMonthFilter) }

    val multiMonthCategoryStats = remember(state.allTransactions, orderedSelected, multiMonthFilter) {
        if (orderedSelected.isEmpty()) {
            emptyList()
        } else {
            val selectedSet = orderedSelected.toSet()
            val matched = state.allTransactions.filter { tx ->
                tx.type == TransactionType.EXPENSE &&
                    !tx.isExcluded &&
                    timestampToYearMonth(tx.timestamp) in selectedSet &&
                    matchesMultiMonthFilter(tx, multiMonthFilter)
            }
            val total = matched.sumOf { it.amountCents }
            matched.groupBy { it.category }
                .map { (cat, list) ->
                    val sum = list.sumOf { it.amountCents }
                    CategoryStat(
                        category = cat,
                        amountCents = sum,
                        count = list.size,
                        ratio = if (total > 0L) sum.toFloat() / total.toFloat() else 0f
                    )
                }
                .sortedByDescending { it.amountCents }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. 多月选择面板
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "选择要汇总的月份（已选 $monthCount 个月）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = { onUpdateSelectedMonths(buildRecentMonths(anchorMonth, 3).toSet()) },
                        label = { Text("近3个月") }
                    )
                    AssistChip(
                        onClick = { onUpdateSelectedMonths(buildRecentMonths(anchorMonth, 6).toSet()) },
                        label = { Text("近6个月") }
                    )
                    AssistChip(
                        onClick = {
                            val yearPrefix = anchorMonth.substringBefore("-") + "-"
                            val thisYearMonths = candidateMonths.filter { it.startsWith(yearPrefix) }.toSet()
                            onUpdateSelectedMonths(thisYearMonths)
                        },
                        label = { Text("今年已过月份") }
                    )
                    AssistChip(
                        onClick = {
                            val withData = filteredMonthlySummaries
                                .filter { (ym, summary) -> ym <= maxYearMonth && summary.txCount > 0 }
                                .keys
                            if (withData.isNotEmpty()) onUpdateSelectedMonths(withData)
                        },
                        label = { Text("全部有账月份") }
                    )
                    AssistChip(
                        onClick = { onUpdateSelectedMonths(emptySet()) },
                        label = { Text("清空") }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    candidateMonths.forEach { ym ->
                        val isPicked = ym in selectedMonths
                        val hasData = (filteredMonthlySummaries[ym]?.txCount ?: 0) > 0
                        FilterChip(
                            selected = isPicked,
                            onClick = {
                                val next = if (isPicked) selectedMonths - ym else selectedMonths + ym
                                onUpdateSelectedMonths(next)
                            },
                            leadingIcon = if (isPicked) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            label = { Text(if (hasData) "$ym *" else ym) }
                        )
                    }
                }
            }
        }

        // 2. 多月总支出、月平均与实际支出卡片（仅保留一个简洁筛选按钮，点开弹窗筛选）
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (monthCount > 0) "所选 $monthCount 个月汇总统计" else "请至少勾选 1 个月份",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = multiMonthFilter.isActive,
                        onClick = onOpenFilter,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = "筛选",
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = if (multiMonthFilter.isActive) "筛选 (${multiMonthFilter.activeConditionCount})" else "筛选",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
                if (filterBrief.isNotBlank()) {
                    Text(
                        text = "当前筛选：$filterBrief",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onOpenFilter)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricTile(
                        title = "多月总支出",
                        value = "¥${AmountParser.formatCents(totalExpenseCents)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "月平均支出",
                        value = "¥${AmountParser.formatCents(avgExpenseCents)}",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricTile(
                        title = "多月总收入",
                        value = "+¥${AmountParser.formatCents(totalIncomeCents)}",
                        valueColor = Color(0xFF66BB6A),
                        modifier = Modifier.weight(1f)
                    )
                    val isNetSurplus = totalNetExpenseCents < 0L
                    MetricTile(
                        title = if (isNetSurplus) "总净结余" else "实际总支出(减收入)",
                        value = if (isNetSurplus) {
                            "+¥${AmountParser.formatCents(abs(totalNetExpenseCents))}"
                        } else {
                            "¥${AmountParser.formatCents(totalNetExpenseCents)}"
                        },
                        valueColor = if (isNetSurplus) Color(0xFF66BB6A) else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
                val isAvgSurplus = avgNetExpenseCents < 0L
                Text(
                    text = if (isAvgSurplus) {
                        "月平均净结余：+¥${AmountParser.formatCents(abs(avgNetExpenseCents))} / 月"
                    } else {
                        "月平均实际支出（减去收入后）：¥${AmountParser.formatCents(avgNetExpenseCents)} / 月"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 3. 逐月支出对比明细（点击任意月直达流水）
        if (orderedSelected.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "逐月支出对比（点击月份跳转流水）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    orderedSelected.forEach { ym ->
                        val summary = filteredMonthlySummaries[ym]
                        val exp = summary?.expenseCents ?: 0L
                        val inc = summary?.incomeCents ?: 0L
                        val net = exp - inc
                        val ratio = if (maxMonthExpense > 0L) exp.toFloat() / maxMonthExpense.toFloat() else 0f

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onJumpToMonth(ym) }
                                .padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$ym (${summary?.txCount ?: 0}笔)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "支 ¥${AmountParser.formatCents(exp)} · 收 ¥${AmountParser.formatCents(inc)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { ratio.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (net >= 0L) {
                                    "实际支出：¥${AmountParser.formatCents(net)}"
                                } else {
                                    "净结余：+¥${AmountParser.formatCents(abs(net))}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 4. 所选多月消费分类汇总
        if (multiMonthCategoryStats.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "所选 $monthCount 个月分类支出汇总",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    multiMonthCategoryStats.forEach { stat ->
                        CategoryBarRow(stat)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.24f)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun buildRecentMonths(anchorYearMonth: String, count: Int): List<String> {
    val parts = anchorYearMonth.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val month = (parts.getOrNull(1)?.toIntOrNull() ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)) - 1
    val result = mutableListOf<String>()
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, 1)
    }
    repeat(count) {
        result.add("%04d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1))
        cal.add(Calendar.MONTH, -1)
    }
    return result
}

@Composable
private fun DonutChart(stats: List<CategoryStat>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = 28.dp.toPx()
        val diameter = size.minDimension - strokeWidth
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        val arcSize = Size(diameter, diameter)
        var startAngle = -90f

        stats.forEach { stat ->
            val sweep = (stat.ratio * 360f).coerceAtLeast(2f)
            drawArc(
                color = Color(stat.category.colorHex),
                startAngle = startAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
            )
            startAngle += sweep
        }
    }
}

@Composable
private fun CategoryBarRow(stat: CategoryStat) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(stat.category.colorHex))
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${stat.category.displayName} (${stat.count}笔)",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "¥${AmountParser.formatCents(stat.amountCents)} · ${(stat.ratio * 100).toInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { stat.ratio.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = Color(stat.category.colorHex)
        )
    }
}

@Composable
private fun MonthlyBarChartCard(
    currentYearMonth: String,
    monthlySummaries: Map<String, MonthlySummary>,
    onJumpToMonth: (String) -> Unit,
    embedded: Boolean = false
) {
    val maxYearMonth = remember { currentYearMonth() }
    val maxYear = remember(maxYearMonth) {
        maxYearMonth.substringBefore("-").toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    }
    val initialYear = (currentYearMonth.substringBefore("-").toIntOrNull() ?: maxYear).coerceAtMost(maxYear)
    var displayYear by remember(currentYearMonth, maxYear) { mutableIntStateOf(initialYear) }
    var showIncomeBars by remember { mutableStateOf(true) }

    val months = remember(displayYear, monthlySummaries) {
        (1..12).map { m ->
            val ym = "%04d-%02d".format(displayYear, m)
            val s = monthlySummaries[ym]
            Triple(
                ym,
                "${m}月",
                Pair(s?.expenseCents ?: 0L, s?.incomeCents ?: 0L)
            )
        }
    }
    val maxCents = remember(months, showIncomeBars) {
        months.maxOfOrNull { (_, _, pair) ->
            if (showIncomeBars) maxOf(pair.first, pair.second) else pair.first
        }?.coerceAtLeast(1L) ?: 1L
    }
    val yearExpense = remember(months) { months.sumOf { it.third.first } }
    val yearIncome = remember(months) { months.sumOf { it.third.second } }

    val innerContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (embedded) "${displayYear}年 趋势" else "${displayYear}年 每月收支柱状图",
                    style = if (embedded) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { displayYear-- }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = "上一年")
                    }
                    IconButton(
                        onClick = { if (displayYear < maxYear) displayYear++ },
                        enabled = displayYear < maxYear,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.ChevronRight, contentDescription = "下一年")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChartLegendDot(color = Color(0xFFEF5350), label = "支出 ¥${formatShortYuan(yearExpense)}")
                    if (showIncomeBars) {
                        ChartLegendDot(color = Color(0xFF4CAF50), label = "收入 ¥${formatShortYuan(yearIncome)}")
                    }
                }
                FilterChip(
                    selected = showIncomeBars,
                    onClick = { showIncomeBars = !showIncomeBars },
                    label = { Text(if (showIncomeBars) "收支对比" else "仅看支出", style = MaterialTheme.typography.labelSmall) }
                )
            }

            Text(
                text = "点击任意月份柱子，直接跳转查看该月账单流水",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                months.forEach { (ym, label, pair) ->
                    val (expCents, incCents) = pair
                    val isCurrent = ym == currentYearMonth
                    val isFuture = ym > maxYearMonth
                    BarChartColumnItem(
                        label = label,
                        expenseCents = expCents,
                        incomeCents = incCents,
                        maxCents = maxCents,
                        showIncome = showIncomeBars,
                        highlighted = isCurrent,
                        enabled = !isFuture,
                        columnWidthDp = 46,
                        onClick = { onJumpToMonth(ym) }
                    )
                }
            }
        }
    }

    if (embedded) {
        innerContent()
    } else {
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Box(modifier = Modifier.padding(16.dp)) { innerContent() }
        }
    }
}

@Composable
private fun DailyBarChartCard(
    yearMonth: String,
    selectedSingleDate: String?,
    dailySummaries: List<DailySummary>,
    onJumpToDate: (String) -> Unit,
    embedded: Boolean = false
) {
    var showIncomeBars by remember { mutableStateOf(true) }
    val maxCents = remember(dailySummaries, showIncomeBars) {
        dailySummaries.maxOfOrNull { day ->
            if (showIncomeBars) maxOf(day.expenseCents, day.incomeCents) else day.expenseCents
        }?.coerceAtLeast(1L) ?: 1L
    }
    val activeDays = remember(dailySummaries) { dailySummaries.count { it.txCount > 0 } }
    val peakDay = remember(dailySummaries) { dailySummaries.maxByOrNull { it.expenseCents } }

    val innerContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (!embedded) {
                        Text(
                            text = "$yearMonth 每天收支柱状图",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    val peakDesc = if (peakDay != null && peakDay.expenseCents > 0L) {
                        "有消费 $activeDays 天 · 最高 ${peakDay.dayOfMonth}日 ¥${AmountParser.formatCents(peakDay.expenseCents)}"
                    } else {
                        "本月暂无有效收支记录"
                    }
                    Text(
                        text = peakDesc,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilterChip(
                    selected = showIncomeBars,
                    onClick = { showIncomeBars = !showIncomeBars },
                    label = { Text(if (showIncomeBars) "收支对比" else "仅看支出", style = MaterialTheme.typography.labelSmall) }
                )
            }

            Text(
                text = "左右滑动查看每天收支，点击任意日期柱子直跳当天记录",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                val todayDate = remember { currentDateString() }
                dailySummaries.forEach { day ->
                    val isCurrent = day.date == selectedSingleDate
                    val isFuture = day.date > todayDate
                    BarChartColumnItem(
                        label = "${day.dayOfMonth}日",
                        expenseCents = day.expenseCents,
                        incomeCents = day.incomeCents,
                        maxCents = maxCents,
                        showIncome = showIncomeBars,
                        highlighted = isCurrent,
                        enabled = !isFuture,
                        columnWidthDp = 40,
                        onClick = { onJumpToDate(day.date) }
                    )
                }
            }
        }
    }

    if (embedded) {
        innerContent()
    } else {
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Box(modifier = Modifier.padding(16.dp)) { innerContent() }
        }
    }
}

@Composable
private fun BarChartColumnItem(
    label: String,
    expenseCents: Long,
    incomeCents: Long,
    maxCents: Long,
    showIncome: Boolean,
    highlighted: Boolean,
    enabled: Boolean = true,
    columnWidthDp: Int,
    onClick: () -> Unit
) {
    val barAreaHeight = 112.dp
    val expRatio = (expenseCents.toFloat() / maxCents.toFloat()).coerceIn(0f, 1f)
    val incRatio = (incomeCents.toFloat() / maxCents.toFloat()).coerceIn(0f, 1f)
    val topAmount = when {
        expenseCents > 0L -> formatShortYuan(expenseCents)
        showIncome && incomeCents > 0L -> "+${formatShortYuan(incomeCents)}"
        else -> ""
    }

    Surface(
        modifier = Modifier
            .width(columnWidthDp.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            Color.Transparent
        },
        border = if (highlighted) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 3.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = topAmount,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                color = if (expenseCents > 0L) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    Color(0xFF4CAF50)
                },
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .height(barAreaHeight)
                    .fillMaxWidth(),
                contentAlignment = Alignment.BottomCenter
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    val expHeight = if (expenseCents > 0L) {
                        (barAreaHeight * expRatio).coerceAtLeast(4.dp)
                    } else {
                        2.dp
                    }
                    Box(
                        modifier = Modifier
                            .width(if (showIncome) 11.dp else 18.dp)
                            .height(expHeight)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(
                                if (expenseCents > 0L) Color(0xFFEF5350)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            )
                    )
                    if (showIncome) {
                        val incHeight = if (incomeCents > 0L) {
                            (barAreaHeight * incRatio).coerceAtLeast(4.dp)
                        } else {
                            2.dp
                        }
                        Box(
                            modifier = Modifier
                                .width(11.dp)
                                .height(incHeight)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(
                                    if (incomeCents > 0L) Color(0xFF4CAF50)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                )
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Normal,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun formatShortYuan(cents: Long): String {
    val yuan = cents / 100.0
    return when {
        yuan >= 10000.0 -> String.format(Locale.US, "%.1fw", yuan / 10000.0)
        yuan >= 1000.0 -> String.format(Locale.US, "%.1fk", yuan / 1000.0)
        cents % 100L == 0L -> (cents / 100L).toString()
        else -> String.format(Locale.US, "%.0f", yuan)
    }
}

@Composable
private fun BatchTagCounterpartyDialog(
    counterparty: String,
    recordCount: Int,
    initialCategory: ExpenseCategory,
    onDismiss: () -> Unit,
    onConfirm: (ExpenseCategory, Boolean) -> Unit
) {
    var selectedCategory by remember(counterparty) { mutableStateOf(initialCategory) }
    var rememberRule by remember(counterparty) { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量设置收款方分类") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "收款方：$counterparty（共 $recordCount 笔历史记录）",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "选择要统一贴上的分类标签：",
                    style = MaterialTheme.typography.labelMedium
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExpenseCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.displayName) }
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { rememberRule = !rememberRule }
                ) {
                    Checkbox(
                        checked = rememberRule,
                        onCheckedChange = { rememberRule = it }
                    )
                    Text(
                        text = "记住规则：以后新入账的「$counterparty」自动归类为「${selectedCategory.displayName}」",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selectedCategory, rememberRule) }) {
                Text("应用到全部 $recordCount 笔")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun buildMultiMonthFilterBrief(filter: MultiMonthFilterState): String {
    if (!filter.isActive) return ""
    val parts = mutableListOf<String>()
    if (filter.searchQuery.isNotBlank()) {
        parts += "关键词「${filter.searchQuery.trim()}」"
    }
    if (filter.selectedSources.isNotEmpty()) {
        val names = filter.selectedSources.joinToString("、") { it.label }
        parts += if (filter.excludeSources) "排除渠道($names)" else "渠道($names)"
    }
    if (filter.selectedCategories.isNotEmpty()) {
        val names = filter.selectedCategories.joinToString("、") { it.displayName }
        parts += if (filter.excludeCategories) "排除分类($names)" else "分类($names)"
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiMonthFilterDialog(
    initialFilter: MultiMonthFilterState,
    onDismiss: () -> Unit,
    onApply: (MultiMonthFilterState) -> Unit
) {
    var draft by remember(initialFilter) { mutableStateOf(initialFilter) }
    val excludeChipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
        selectedLeadingIconColor = MaterialTheme.colorScheme.error
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("筛选多月汇总与月均")
                if (draft.isActive) {
                    TextButton(onClick = { draft = MultiMonthFilterState() }) {
                        Text("重置")
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = draft.searchQuery,
                    onValueChange = { draft = draft.copy(searchQuery = it) },
                    label = { Text("搜索收款对象 / 备注（可选）") },
                    singleLine = true,
                    trailingIcon = if (draft.searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { draft = draft.copy(searchQuery = "") }) {
                                Icon(Icons.Default.Close, contentDescription = "清空搜索")
                            }
                        }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )

                // 渠道筛选（支持包含 / 排除多选）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "支付渠道",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    FilterChip(
                        selected = draft.excludeSources,
                        onClick = { draft = draft.copy(excludeSources = !draft.excludeSources) },
                        colors = excludeChipColors,
                        leadingIcon = if (draft.excludeSources) {
                            { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        label = { Text(if (draft.excludeSources) "排除模式" else "包含模式") }
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = draft.selectedSources.isEmpty(),
                        onClick = { draft = draft.copy(selectedSources = emptySet()) },
                        label = { Text("全部") }
                    )
                    SourceFilter.entries.forEach { src ->
                        val isSelected = src in draft.selectedSources
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                val next = if (isSelected) draft.selectedSources - src else draft.selectedSources + src
                                draft = draft.copy(selectedSources = next)
                            },
                            colors = if (draft.excludeSources) excludeChipColors else FilterChipDefaults.filterChipColors(),
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = if (draft.excludeSources) Icons.Default.Close else Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            label = {
                                Text(
                                    text = src.label,
                                    textDecoration = if (draft.excludeSources && isSelected) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
                        )
                    }
                }

                // 分类筛选（支持包含 / 排除多选）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "消费分类",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    FilterChip(
                        selected = draft.excludeCategories,
                        onClick = { draft = draft.copy(excludeCategories = !draft.excludeCategories) },
                        colors = excludeChipColors,
                        leadingIcon = if (draft.excludeCategories) {
                            { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        label = { Text(if (draft.excludeCategories) "排除模式" else "包含模式") }
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = draft.selectedCategories.isEmpty(),
                        onClick = { draft = draft.copy(selectedCategories = emptySet()) },
                        label = { Text("全部") }
                    )
                    ExpenseCategory.entries.forEach { cat ->
                        val isSelected = cat in draft.selectedCategories
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                val next = if (isSelected) draft.selectedCategories - cat else draft.selectedCategories + cat
                                draft = draft.copy(selectedCategories = next)
                            },
                            colors = if (draft.excludeCategories) excludeChipColors else FilterChipDefaults.filterChipColors(),
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = if (draft.excludeCategories) Icons.Default.Close else Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            label = {
                                Text(
                                    text = cat.displayName,
                                    textDecoration = if (draft.excludeCategories && isSelected) TextDecoration.LineThrough else TextDecoration.None
                                )
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(draft) }) {
                Text("应用筛选")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
