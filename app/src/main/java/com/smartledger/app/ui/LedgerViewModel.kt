package com.smartledger.app.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.smartledger.app.BuildConfig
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
import com.smartledger.app.data.repository.ImportSummary
import com.smartledger.app.data.repository.IngestStatus
import com.smartledger.app.data.repository.LedgerRepository
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import com.smartledger.app.domain.parser.BillPasswordRequiredException
import com.smartledger.app.domain.parser.CreditCardSmsParser
import com.smartledger.app.domain.parser.NotificationParser
import com.smartledger.app.domain.parser.UnsafeBillFileException
import com.smartledger.app.domain.parser.UnsupportedLegacyXlsException
import com.smartledger.app.security.BackupPasswordException
import com.smartledger.app.security.InvalidBackupFileException
import com.smartledger.app.security.PrivacySanitizer
import com.smartledger.app.service.SmsHistoryScanner
import com.smartledger.app.update.AppUpdateManager
import com.smartledger.app.update.RemoteUpdateInfo
import com.smartledger.app.update.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class SourceFilter(val label: String) {
    WECHAT("微信"),
    ALIPAY("支付宝"),
    TNG("TNG"),
    MAE("MAE"),
    BOC("中国银行"),
    CREDIT_CARD("农行信用卡"),
    MANUAL("手动")
}

enum class TypeFilter(val label: String) {
    ALL("全部"),
    EXPENSE("仅支出"),
    INCOME("仅收入")
}

enum class DateScopeMode(val label: String) {
    MONTH("按月"),
    SINGLE_DAY("按单日"),
    DATE_RANGE("日期范围")
}

data class DateScope(
    val mode: DateScopeMode = DateScopeMode.MONTH,
    val yearMonth: String = currentYearMonth(),
    val singleDate: String = currentDateString(),
    val startDate: String = firstDayOfMonthString(currentYearMonth()),
    val endDate: String = currentDateString()
) {
    fun effectiveYearMonth(): String = when (mode) {
        DateScopeMode.MONTH -> yearMonth
        DateScopeMode.SINGLE_DAY -> singleDate.take(7)
        DateScopeMode.DATE_RANGE -> endDate.take(7)
    }

    fun periodLabel(): String = when (mode) {
        DateScopeMode.MONTH -> yearMonth
        DateScopeMode.SINGLE_DAY -> singleDate
        DateScopeMode.DATE_RANGE -> "$startDate ~ $endDate"
    }
}

data class FilterState(
    val searchQuery: String = "",
    val typeFilter: TypeFilter = TypeFilter.ALL,
    val selectedSources: Set<SourceFilter> = emptySet(),
    val excludeSources: Boolean = false,
    val selectedCategories: Set<ExpenseCategory> = emptySet(),
    val excludeCategories: Boolean = false,
    val hideExcluded: Boolean = false
)

data class MultiMonthFilterState(
    val searchQuery: String = "",
    val selectedSources: Set<SourceFilter> = emptySet(),
    val excludeSources: Boolean = false,
    val selectedCategories: Set<ExpenseCategory> = emptySet(),
    val excludeCategories: Boolean = false
) {
    val isActive: Boolean
        get() = searchQuery.isNotBlank() ||
            selectedSources.isNotEmpty() ||
            selectedCategories.isNotEmpty()

    val activeConditionCount: Int
        get() = (if (searchQuery.isNotBlank()) 1 else 0) +
            (if (selectedSources.isNotEmpty()) 1 else 0) +
            (if (selectedCategories.isNotEmpty()) 1 else 0)
}

data class CategoryStat(
    val category: ExpenseCategory,
    val amountCents: Long,
    val count: Int,
    val ratio: Float
)

data class CounterpartyStat(
    val counterparty: String,
    val amountCents: Long,
    val count: Int
)

data class MonthlySummary(
    val yearMonth: String,
    val expenseCents: Long,
    val incomeCents: Long,
    val excludedExpenseCents: Long,
    val txCount: Int
) {
    val netExpenseCents: Long get() = expenseCents - incomeCents
}

data class DailySummary(
    val date: String,
    val dayOfMonth: Int,
    val expenseCents: Long,
    val incomeCents: Long,
    val txCount: Int
)

data class PendingBillPasswordRequest(
    val uri: Uri,
    val displayName: String,
    val wrongPassword: Boolean = false
)

data class UpdateUiState(
    val autoCheckEnabled: Boolean = true,
    val updateSource: String = "",
    val isChecking: Boolean = false,
    val availableUpdate: RemoteUpdateInfo? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedApk: File? = null,
    val statusText: String = ""
)

data class ExchangeRateUiState(
    val snapshot: ExchangeRatesSnapshot = ExchangeRateManager.currentSnapshot(),
    val isRefreshing: Boolean = false
)

data class LedgerUiState(
    val yearMonth: String = currentYearMonth(),
    val dateScope: DateScope = DateScope(),
    val periodLabel: String = currentYearMonth(),
    val periodDayCount: Int = 30,
    val filter: FilterState = FilterState(),
    val filteredTransactions: List<TransactionEntity> = emptyList(),
    val filteredExpenseCents: Long = 0L,
    val filteredIncomeCents: Long = 0L,
    val monthValidExpenseCents: Long = 0L,
    val monthValidIncomeCents: Long = 0L,
    val monthNetExpenseCents: Long = 0L,
    val monthExcludedExpenseCents: Long = 0L,
    val monthExcludedCount: Int = 0,
    val monthIncomeTransactions: List<TransactionEntity> = emptyList(),
    val budget: BudgetEntity? = null,
    val categoryStats: List<CategoryStat> = emptyList(),
    val sourceStats: List<Pair<String, Long>> = emptyList(),
    val topCounterparties: List<CounterpartyStat> = emptyList(),
    val monthlySummaries: Map<String, MonthlySummary> = emptyMap(),
    val selectedMonthDailySummaries: List<DailySummary> = emptyList(),
    val allTransactions: List<TransactionEntity> = emptyList(),
    val exclusionRules: List<ExclusionRuleEntity> = emptyList(),
    val categoryRules: List<CounterpartyCategoryRuleEntity> = emptyList(),
    val pendingDuplicates: List<PendingDuplicateEntity> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(
    private val repository: LedgerRepository
) : ViewModel() {

    private val dateScopeState = MutableStateFlow(DateScope())
    private val filterState = MutableStateFlow(FilterState())

    private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    private val _pendingPasswordRequest = MutableStateFlow<PendingBillPasswordRequest?>(null)
    val pendingPasswordRequest: StateFlow<PendingBillPasswordRequest?> = _pendingPasswordRequest

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState

    private val _exchangeRateState = MutableStateFlow(
        ExchangeRateUiState(snapshot = ExchangeRateManager.currentSnapshot())
    )
    val exchangeRateState: StateFlow<ExchangeRateUiState> = _exchangeRateState

    private var autoUpdateChecked = false

    private val currentBudgetFlow = dateScopeState
        .map { it.effectiveYearMonth() }
        .distinctUntilChanged()
        .flatMapLatest { ym -> repository.observeBudget(ym) }

    // Stage 1: 仅当数据库流水表变动时，在后台线程单遍聚合全库按月汇总（翻月/搜索/筛选不重算）
    private val txWithMonthlyFlow = repository.observeAllTransactions()
        .map { allTx ->
            TxMonthlySnapshot(
                allTransactions = allTx,
                monthlySummaries = summarizeMonthsFast(allTx)
            )
        }
        .flowOn(Dispatchers.Default)

    // Stage 2: 仅当周期范围或流水变动时，在后台线程算好当期流水与所有统计图表（搜索/筛选芯片不重算）
    private val periodComputedFlow = combine(
        dateScopeState,
        txWithMonthlyFlow
    ) { scope, txSnap ->
        val allTx = txSnap.allTransactions
        val (startMs, endMs, dayCount) = resolveDateScopeBounds(scope)
        val periodTx = ArrayList<TransactionEntity>(64)
        var totalValidExpense = 0L
        var totalValidIncome = 0L
        var totalExcludedExpense = 0L
        var excludedCount = 0
        val validIncome = ArrayList<TransactionEntity>(16)

        val categoryTotals = LinkedHashMap<ExpenseCategory, LongArray>(12)
        val sourceTotals = LinkedHashMap<String, Long>(8)
        val partyTotals = LinkedHashMap<String, LongArray>(32)

        for (tx in allTx) {
            if (tx.timestamp !in startMs until endMs) continue
            periodTx.add(tx)
            when (tx.type) {
                TransactionType.EXPENSE -> {
                    if (tx.isExcluded) {
                        totalExcludedExpense += tx.amountCents
                        excludedCount++
                    } else {
                        totalValidExpense += tx.amountCents
                        val catAcc = categoryTotals.getOrPut(tx.category) { LongArray(2) }
                        catAcc[0] += tx.amountCents
                        catAcc[1] += 1L

                        val srcLabel = sourceGroupLabel(tx.source)
                        sourceTotals[srcLabel] = (sourceTotals[srcLabel] ?: 0L) + tx.amountCents

                        val partyAcc = partyTotals.getOrPut(tx.counterparty) { LongArray(2) }
                        partyAcc[0] += tx.amountCents
                        partyAcc[1] += 1L
                    }
                }
                TransactionType.INCOME -> {
                    if (!tx.isExcluded) {
                        totalValidIncome += tx.amountCents
                        validIncome.add(tx)
                    }
                }
                TransactionType.TRANSFER -> Unit
            }
        }

        val categoryStats = categoryTotals.entries
            .map { (cat, acc) ->
                val sum = acc[0]
                CategoryStat(
                    category = cat,
                    amountCents = sum,
                    count = acc[1].toInt(),
                    ratio = if (totalValidExpense > 0L) sum.toFloat() / totalValidExpense.toFloat() else 0f
                )
            }
            .sortedByDescending { it.amountCents }

        val sourceStats = sourceTotals.entries
            .map { it.key to it.value }
            .sortedByDescending { it.second }

        val topCounterparties = partyTotals.entries
            .map { (party, acc) ->
                CounterpartyStat(
                    counterparty = party,
                    amountCents = acc[0],
                    count = acc[1].toInt()
                )
            }
            .sortedByDescending { it.amountCents }
            .take(10)

        val effectiveYm = scope.effectiveYearMonth()
        val dailySummaries = buildDailySummariesForMonth(effectiveYm, allTx)

        PeriodComputedSnapshot(
            scope = scope,
            effectiveYearMonth = effectiveYm,
            periodDayCount = dayCount,
            allTransactions = allTx,
            monthlySummaries = txSnap.monthlySummaries,
            periodTransactions = periodTx,
            totalValidExpense = totalValidExpense,
            totalValidIncome = totalValidIncome,
            netExpense = totalValidExpense - totalValidIncome,
            totalExcludedExpense = totalExcludedExpense,
            excludedCount = excludedCount,
            validIncomeTransactions = validIncome,
            categoryStats = categoryStats,
            sourceStats = sourceStats,
            topCounterparties = topCounterparties,
            dailySummaries = dailySummaries
        )
    }.flowOn(Dispatchers.Default)

    private val metaSnapshotFlow = combine(
        repository.observeExclusionRules(),
        currentBudgetFlow,
        repository.observePendingDuplicates(),
        repository.observeCategoryRules()
    ) { rules, budget, pendingDups, categoryRules ->
        MetaSnapshot(rules, budget, pendingDups, categoryRules)
    }

    // Stage 3: 轻量应用当前筛选条件，全程运行在 Dispatchers.Default，零阻塞 UI 主线程
    val uiState: StateFlow<LedgerUiState> = combine(
        periodComputedFlow,
        filterState,
        metaSnapshotFlow
    ) { period, filter, meta ->
        val hasAnyFilter = filter.hideExcluded ||
            filter.typeFilter != TypeFilter.ALL ||
            filter.selectedSources.isNotEmpty() ||
            filter.selectedCategories.isNotEmpty() ||
            filter.searchQuery.isNotBlank()

        val filtered = if (!hasAnyFilter) {
            period.periodTransactions
        } else {
            period.periodTransactions.filter { tx -> matchesLedgerFilter(tx, filter) }
        }

        var filteredExp = 0L
        var filteredInc = 0L
        if (!hasAnyFilter) {
            filteredExp = period.totalValidExpense
            filteredInc = period.totalValidIncome
        } else {
            for (tx in filtered) {
                if (tx.isExcluded) continue
                if (tx.type == TransactionType.EXPENSE) filteredExp += tx.amountCents
                else if (tx.type == TransactionType.INCOME) filteredInc += tx.amountCents
            }
        }

        LedgerUiState(
            yearMonth = period.effectiveYearMonth,
            dateScope = period.scope,
            periodLabel = period.scope.periodLabel(),
            periodDayCount = period.periodDayCount,
            filter = filter,
            filteredTransactions = filtered,
            filteredExpenseCents = filteredExp,
            filteredIncomeCents = filteredInc,
            monthValidExpenseCents = period.totalValidExpense,
            monthValidIncomeCents = period.totalValidIncome,
            monthNetExpenseCents = period.netExpense,
            monthExcludedExpenseCents = period.totalExcludedExpense,
            monthExcludedCount = period.excludedCount,
            monthIncomeTransactions = period.validIncomeTransactions,
            budget = meta.budget,
            categoryStats = period.categoryStats,
            sourceStats = period.sourceStats,
            topCounterparties = period.topCounterparties,
            monthlySummaries = period.monthlySummaries,
            selectedMonthDailySummaries = period.dailySummaries,
            allTransactions = period.allTransactions,
            exclusionRules = meta.exclusionRules,
            categoryRules = meta.categoryRules,
            pendingDuplicates = meta.pendingDuplicates
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LedgerUiState()
    )

    fun setDateScopeMode(mode: DateScopeMode) {
        val cur = dateScopeState.value
        val today = currentDateString()
        val maxYm = today.take(7)
        dateScopeState.value = when (mode) {
            DateScopeMode.MONTH -> {
                val safeYm = clampYearMonthToCurrent(cur.effectiveYearMonth(), maxYm)
                cur.copy(
                    mode = DateScopeMode.MONTH,
                    yearMonth = safeYm,
                    startDate = firstDayOfMonthString(safeYm),
                    endDate = clampDateToToday(lastDayOfMonthString(safeYm), today)
                )
            }
            DateScopeMode.SINGLE_DAY -> {
                val safeDay = clampDateToToday(cur.singleDate, today)
                cur.copy(
                    mode = DateScopeMode.SINGLE_DAY,
                    singleDate = safeDay,
                    yearMonth = safeDay.take(7)
                )
            }
            DateScopeMode.DATE_RANGE -> {
                val safeEnd = clampDateToToday(cur.endDate, today)
                val safeStart = clampDateToToday(cur.startDate, safeEnd)
                cur.copy(
                    mode = DateScopeMode.DATE_RANGE,
                    startDate = safeStart,
                    endDate = safeEnd,
                    yearMonth = safeEnd.take(7)
                )
            }
        }
    }

    fun shiftPeriod(delta: Int) {
        val cur = dateScopeState.value
        dateScopeState.value = shiftDateScope(cur, delta, currentDateString())
    }

    fun shiftMonth(delta: Int) {
        val cur = dateScopeState.value.copy(mode = DateScopeMode.MONTH)
        dateScopeState.value = shiftDateScope(cur, delta, currentDateString())
    }

    fun selectMonth(yearMonth: String) {
        if (Regex("^\\d{4}-\\d{2}$").matches(yearMonth)) {
            val today = currentDateString()
            val safeYm = clampYearMonthToCurrent(yearMonth, today.take(7))
            dateScopeState.value = dateScopeState.value.copy(
                mode = DateScopeMode.MONTH,
                yearMonth = safeYm,
                startDate = firstDayOfMonthString(safeYm),
                endDate = clampDateToToday(lastDayOfMonthString(safeYm), today)
            )
        }
    }

    fun selectSingleDate(dateStr: String) {
        if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(dateStr)) {
            val safeDate = clampDateToToday(dateStr, currentDateString())
            dateScopeState.value = dateScopeState.value.copy(
                mode = DateScopeMode.SINGLE_DAY,
                singleDate = safeDate,
                yearMonth = safeDate.take(7)
            )
        }
    }

    fun selectDateRange(startDateStr: String, endDateStr: String) {
        val dateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        if (!dateRegex.matches(startDateStr) || !dateRegex.matches(endDateStr)) return
        val today = currentDateString()
        val clampedStart = clampDateToToday(startDateStr, today)
        val clampedEnd = clampDateToToday(endDateStr, today)
        val (orderedStart, orderedEnd) = if (clampedStart <= clampedEnd) {
            clampedStart to clampedEnd
        } else {
            clampedEnd to clampedStart
        }
        dateScopeState.value = dateScopeState.value.copy(
            mode = DateScopeMode.DATE_RANGE,
            startDate = orderedStart,
            endDate = orderedEnd,
            yearMonth = orderedEnd.take(7)
        )
    }

    fun updateSearchQuery(query: String) {
        filterState.value = filterState.value.copy(searchQuery = query)
    }

    fun updateTypeFilter(typeFilter: TypeFilter) {
        filterState.value = filterState.value.copy(typeFilter = typeFilter)
    }

    fun toggleSourceFilter(source: SourceFilter) {
        val current = filterState.value.selectedSources
        val updated = if (source in current) current - source else current + source
        filterState.value = filterState.value.copy(selectedSources = updated)
    }

    fun clearSourceFilters() {
        filterState.value = filterState.value.copy(selectedSources = emptySet())
    }

    fun toggleSourceFilterMode() {
        filterState.value = filterState.value.copy(excludeSources = !filterState.value.excludeSources)
    }

    fun toggleCategoryFilter(category: ExpenseCategory) {
        val current = filterState.value.selectedCategories
        val updated = if (category in current) current - category else current + category
        filterState.value = filterState.value.copy(selectedCategories = updated)
    }

    fun clearCategoryFilters() {
        filterState.value = filterState.value.copy(selectedCategories = emptySet())
    }

    fun toggleCategoryFilterMode() {
        filterState.value = filterState.value.copy(excludeCategories = !filterState.value.excludeCategories)
    }

    fun toggleHideExcluded() {
        filterState.value = filterState.value.copy(hideExcluded = !filterState.value.hideExcluded)
    }

    fun addManualTransaction(
        originalAmount: Double,
        currency: CurrencyCode,
        counterparty: String,
        category: ExpenseCategory,
        type: TransactionType,
        note: String,
        timestamp: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = ExchangeRateManager.currentSnapshot()
            val amountCents = ExchangeRateManager.convertToCnyCents(originalAmount, currency, snap)
            val finalNote = if (currency == CurrencyCode.CNY) {
                note.trim()
            } else {
                val origFmt = if (currency == CurrencyCode.JPY) {
                    String.format(Locale.US, "%.0f", originalAmount)
                } else {
                    String.format(Locale.US, "%.2f", originalAmount)
                }
                val rateFmt = if (currency == CurrencyCode.JPY) {
                    String.format(Locale.US, "%.4f", snap.rateToCny(currency))
                } else {
                    String.format(Locale.US, "%.3f", snap.rateToCny(currency))
                }
                val fxTag = "原币 ${currency.code} $origFmt (汇率 $rateFmt)"
                if (note.isBlank()) fxTag else "${note.trim()} · $fxTag"
            }

            val status = repository.addManualTransaction(
                amountCents = amountCents,
                counterparty = counterparty,
                category = category,
                type = type,
                note = finalNote,
                timestamp = timestamp
            )
            emitIngestToast("手动记账", status)
        }
    }

    fun toggleTransactionExcluded(tx: TransactionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.toggleTransactionExcluded(tx)
            _toastMessages.tryEmit(
                if (tx.isExcluded) "已恢复计入统计：${tx.counterparty}"
                else "已设为不计入统计：${tx.counterparty}"
            )
        }
    }

    fun excludeCounterpartyByRule(counterparty: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.addExclusionRule(
                pattern = counterparty,
                matchType = ExclusionMatchType.CONTAINS,
                action = ExclusionAction.MARK_EXCLUDED,
                note = "从流水一键屏蔽",
                applyToHistory = true
            )
            _toastMessages.tryEmit("已将「$counterparty」加入忽略名单并重算历史流水")
        }
    }

    fun unblockCounterpartyByRule(tx: TransactionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val removedCount = repository.unblockCounterparty(tx.counterparty, tx.note)
            if (removedCount > 0) {
                _toastMessages.tryEmit("已取消屏蔽「${tx.counterparty}」，移除 $removedCount 条规则并恢复计入统计")
            } else {
                if (tx.isExcluded) {
                    repository.toggleTransactionExcluded(tx)
                }
                _toastMessages.tryEmit("已恢复「${tx.counterparty}」计入统计")
            }
        }
    }

    fun approvePendingDuplicate(item: PendingDuplicateEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = repository.approvePendingDuplicate(item)
            if (ok) {
                _toastMessages.tryEmit("已保留为新账单：${item.counterparty}")
            }
        }
    }

    fun dismissPendingDuplicate(item: PendingDuplicateEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.dismissPendingDuplicate(item)
            _toastMessages.tryEmit("已忽略重复记录：${item.counterparty}")
        }
    }

    fun approveAllPendingDuplicates() {
        viewModelScope.launch(Dispatchers.IO) {
            val kept = repository.approveAllPendingDuplicates()
            _toastMessages.tryEmit("已全部保留 $kept 笔疑似重复账单")
        }
    }

    fun dismissAllPendingDuplicates() {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = repository.dismissAllPendingDuplicates()
            _toastMessages.tryEmit("已全部忽略 $removed 笔重复账单")
        }
    }

    fun updateTransactionCategory(tx: TransactionEntity, category: ExpenseCategory) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateTransactionCategory(tx, category)
        }
    }

    fun updateTransactionTimestamp(tx: TransactionEntity, newTimestamp: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateTransactionTimestamp(tx, newTimestamp)
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            _toastMessages.tryEmit("已修改记账时间为 ${fmt.format(Date(newTimestamp))}")
        }
    }

    fun updateTransactionCounterparty(tx: TransactionEntity, newCounterparty: String) {
        val cleaned = newCounterparty.trim()
        if (cleaned.isEmpty()) {
            _toastMessages.tryEmit("收款对象不能为空")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateTransactionCounterparty(tx, cleaned)
            _toastMessages.tryEmit("已修改收款对象为「$cleaned」")
        }
    }

    fun applyCategoryToCounterparty(
        counterparty: String,
        category: ExpenseCategory,
        rememberForFuture: Boolean = true
    ) {
        val party = counterparty.trim()
        if (party.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val updated = repository.applyCategoryToCounterparty(
                counterparty = party,
                category = category,
                rememberForFuture = rememberForFuture
            )
            val suffix = if (rememberForFuture) "，并已记住今后自动归类" else ""
            _toastMessages.tryEmit("已将「$party」全部 $updated 笔记录贴上「${category.displayName}」$suffix")
        }
    }

    fun deleteCategoryRule(rule: CounterpartyCategoryRuleEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteCategoryRule(rule.id)
            _toastMessages.tryEmit("已移除固定分类规则：${rule.counterparty}")
        }
    }

    fun deleteTransaction(tx: TransactionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteTransaction(tx)
            _toastMessages.tryEmit("已删除记录：${tx.counterparty}")
        }
    }

    fun deleteTransactions(ids: Set<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val count = repository.deleteTransactionsByIds(ids)
            _toastMessages.tryEmit("已删除 $count 条记账记录")
        }
    }

    fun deleteAllTransactions() {
        viewModelScope.launch(Dispatchers.IO) {
            val (deletedTx, deletedPending) = repository.deleteAllTransactions(clearPendingDuplicates = true)
            val msg = buildString {
                append("已一键清空全部 $deletedTx 条记账记录")
                if (deletedPending > 0) append("（同时清理 $deletedPending 条待确认重复项）")
            }
            _toastMessages.tryEmit(msg)
        }
    }

    fun hardenHistoricalRawTexts() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = repository.hardenHistoricalRawTexts()
            _toastMessages.tryEmit(
                if (count > 0) "已将 $count 条历史记录的原始文本脱敏并硬件加密"
                else "历史记录原始文本均已处于脱敏加密或极简状态"
            )
        }
    }

    fun purgeHistoricalRawTexts() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = repository.purgeAllHistoricalRawTexts()
            _toastMessages.tryEmit(
                if (count > 0) "已清空 $count 条历史记录的原始短信/通知原文（账单金额与统计不受影响）"
                else "当前没有需要清理的原始文本记录"
            )
        }
    }

    fun exportEncryptedBackup(context: Context, uri: Uri, password: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        repository.exportEncryptedBackup(out, password, BuildConfig.VERSION_NAME)
                    } ?: error("无法写入所选备份路径")
                }
            }
            result.onSuccess { payload ->
                _toastMessages.tryEmit(
                    "加密备份成功：流水 ${payload.transactions.size} 笔、排除规则 ${payload.exclusionRules.size} 条、固定分类 ${payload.categoryRules.size} 条、预算 ${payload.budgets.size} 条"
                )
            }.onFailure { err ->
                _toastMessages.tryEmit("导出加密备份失败：${err.message ?: "请检查存储空间或密码"}")
            }
        }
    }

    fun restoreEncryptedBackup(
        context: Context,
        uri: Uri,
        password: String,
        replaceExisting: Boolean
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        repository.restoreEncryptedBackup(input, password, replaceExisting)
                    } ?: error("无法读取所选备份文件")
                }
            }
            result.onSuccess { s ->
                val modeTag = if (s.replaceMode) "覆盖还原" else "合并恢复"
                val skipPart = if (s.skippedDuplicateTransactions > 0) "（跳过重复 ${s.skippedDuplicateTransactions} 笔）" else ""
                _toastMessages.tryEmit(
                    "${modeTag}完成：恢复流水 ${s.restoredTransactions} 笔$skipPart、排除规则 ${s.restoredExclusionRules} 条、分类规则 ${s.restoredCategoryRules} 条、预算 ${s.restoredBudgets} 条"
                )
            }.onFailure { err ->
                val msg = when (err) {
                    is BackupPasswordException -> err.message ?: "备份密码错误"
                    is InvalidBackupFileException -> err.message ?: "备份文件格式无效"
                    else -> "恢复备份失败：${err.message ?: "请检查文件与密码"}"
                }
                _toastMessages.tryEmit(msg)
            }
        }
    }

    fun addExclusionRule(
        pattern: String,
        matchType: ExclusionMatchType,
        action: ExclusionAction,
        note: String
    ) {
        val cleaned = pattern.trim()
        if (cleaned.isEmpty()) {
            _toastMessages.tryEmit("请输入要屏蔽的关键词或表达式")
            return
        }
        if (matchType == ExclusionMatchType.REGEX) {
            val regexError = PrivacySanitizer.validateSafeRegex(cleaned)
            if (regexError != null) {
                _toastMessages.tryEmit("安全拦截：$regexError")
                return
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            repository.addExclusionRule(cleaned, matchType, action, note, applyToHistory = true)
            _toastMessages.tryEmit("已添加忽略规则：$cleaned")
        }
    }

    fun toggleExclusionRule(rule: ExclusionRuleEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.toggleExclusionRule(rule, reapplyHistory = true)
        }
    }

    fun deleteExclusionRule(rule: ExclusionRuleEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteExclusionRule(rule, reapplyHistory = true)
            _toastMessages.tryEmit("已删除忽略规则：${rule.pattern}")
        }
    }

    fun saveBudget(limitCents: Long, alertThresholdPercent: Int) {
        val ym = dateScopeState.value.effectiveYearMonth()
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveBudget(ym, limitCents, alertThresholdPercent)
            _toastMessages.tryEmit("已保存 $ym 月度预算")
        }
    }

    fun importBillUri(
        context: Context,
        uri: Uri,
        displayName: String,
        password: String? = null
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        repository.importBill(displayName, stream, password)
                    } ?: error("无法打开所选文件")
                }
            }
            result.onSuccess { summary ->
                _pendingPasswordRequest.value = null
                if (summary.totalParsed == 0) {
                    _toastMessages.tryEmit("未在文件中识别到有效账单，请确认是微信或支付宝导出的 Excel/CSV/ZIP 账单")
                } else {
                    _toastMessages.tryEmit(formatSummary("账单导入完成", summary))
                }
            }.onFailure { err ->
                when (err) {
                    is BillPasswordRequiredException -> {
                        _pendingPasswordRequest.value = PendingBillPasswordRequest(
                            uri = uri,
                            displayName = displayName,
                            wrongPassword = err.wrongPassword
                        )
                    }
                    is UnsupportedLegacyXlsException -> {
                        _pendingPasswordRequest.value = null
                        _toastMessages.tryEmit(err.message ?: "暂不支持旧版 .xls 文件，请另存为 .xlsx 后导入")
                    }
                    is UnsafeBillFileException -> {
                        _pendingPasswordRequest.value = null
                        _toastMessages.tryEmit(err.message ?: "安全拦截：该账单文件存在异常风险，已停止导入")
                    }
                    else -> {
                        _pendingPasswordRequest.value = null
                        _toastMessages.tryEmit("读取账单失败：${err.message ?: "请确认文件为 Excel(.xlsx) / CSV / ZIP"}")
                    }
                }
            }
        }
    }

    fun dismissPasswordRequest() {
        _pendingPasswordRequest.value = null
    }

    // ---- 汇率管理 ----
    fun refreshExchangeRates(context: Context) {
        if (_exchangeRateState.value.isRefreshing) return
        viewModelScope.launch {
            _exchangeRateState.value = _exchangeRateState.value.copy(isRefreshing = true)
            val result = withContext(Dispatchers.IO) {
                ExchangeRateManager.fetchLatestOnlineRates(context)
            }
            result.onSuccess { snap ->
                _exchangeRateState.value = ExchangeRateUiState(snapshot = snap, isRefreshing = false)
                _toastMessages.tryEmit(
                    "已刷新汇率：1 USD=¥${snap.usdToCny}，1 MYR=¥${snap.myrToCny}，100 JPY=¥${"%.2f".format(snap.jpyToCny * 100)}"
                )
            }.onFailure { err ->
                _exchangeRateState.value = _exchangeRateState.value.copy(isRefreshing = false)
                _toastMessages.tryEmit("在线汇率刷新失败（${err.message ?: "网络异常"}），当前使用本地汇率")
            }
        }
    }

    fun saveCustomExchangeRates(context: Context, usdToCny: Double, jpyToCny: Double, myrToCny: Double) {
        if (usdToCny <= 0.0 || jpyToCny <= 0.0 || myrToCny <= 0.0) {
            _toastMessages.tryEmit("请输入大于 0 的有效汇率数值")
            return
        }
        val snap = ExchangeRateManager.saveCustomRates(context, usdToCny, jpyToCny, myrToCny)
        _exchangeRateState.value = ExchangeRateUiState(snapshot = snap, isRefreshing = false)
        _toastMessages.tryEmit("已保存自定义汇率（USD / JPY / MYR）")
    }

    // ---- App 自动更新 ----
    fun initUpdateSettings(context: Context) {
        _exchangeRateState.value = ExchangeRateUiState(snapshot = ExchangeRateManager.init(context))
        val autoCheck = AppUpdateManager.isAutoCheckEnabled(context)
        val source = AppUpdateManager.getUpdateSource(context)
        _updateState.value = _updateState.value.copy(
            autoCheckEnabled = autoCheck,
            updateSource = source
        )
        if (autoCheck && source.isNotBlank() && !autoUpdateChecked) {
            autoUpdateChecked = true
            checkForUpdate(context, manual = false)
        }
    }

    fun saveUpdateSettings(context: Context, source: String, autoCheck: Boolean) {
        AppUpdateManager.setUpdateSource(context, source)
        AppUpdateManager.setAutoCheckEnabled(context, autoCheck)
        _updateState.value = _updateState.value.copy(
            updateSource = source.trim(),
            autoCheckEnabled = autoCheck
        )
        _toastMessages.tryEmit("已保存更新配置")
    }

    fun checkForUpdate(context: Context, manual: Boolean) {
        val source = AppUpdateManager.getUpdateSource(context)
        if (_updateState.value.isChecking || _updateState.value.isDownloading) return

        viewModelScope.launch {
            _updateState.value = _updateState.value.copy(
                isChecking = true,
                statusText = "正在检测新版本..."
            )
            val checkResult = withContext(Dispatchers.IO) {
                AppUpdateManager.checkForUpdate(source)
            }
            when (checkResult) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _updateState.value = _updateState.value.copy(
                        isChecking = false,
                        availableUpdate = checkResult.info,
                        downloadedApk = null,
                        downloadProgress = 0f,
                        statusText = "发现新版本 v${checkResult.info.versionName}"
                    )
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateState.value = _updateState.value.copy(
                        isChecking = false,
                        statusText = "当前已是最新版本 (v${checkResult.currentVersion})"
                    )
                    if (manual) {
                        _toastMessages.tryEmit("当前已是最新版本 v${checkResult.currentVersion}")
                    }
                }
                is UpdateCheckResult.NotConfigured -> {
                    _updateState.value = _updateState.value.copy(
                        isChecking = false,
                        statusText = "尚未配置更新源"
                    )
                    if (manual) {
                        _toastMessages.tryEmit(checkResult.hint)
                    }
                }
                is UpdateCheckResult.Error -> {
                    _updateState.value = _updateState.value.copy(
                        isChecking = false,
                        statusText = checkResult.message
                    )
                    if (manual) {
                        _toastMessages.tryEmit(checkResult.message)
                    }
                }
            }
        }
    }

    fun downloadAndInstallUpdate(context: Context) {
        val update = _updateState.value.availableUpdate ?: return
        if (_updateState.value.isDownloading) return

        viewModelScope.launch {
            _updateState.value = _updateState.value.copy(
                isDownloading = true,
                downloadProgress = 0f,
                statusText = "正在下载 v${update.versionName}..."
            )
            val downloadResult = withContext(Dispatchers.IO) {
                runCatching {
                    val source = AppUpdateManager.getUpdateSource(context)
                    AppUpdateManager.downloadApk(
                        context = context,
                        apkUrl = update.apkUrl,
                        versionName = update.versionName,
                        expectedSha256 = update.sha256,
                        expectedSource = source
                    ) { downloaded, total ->
                        val progress = if (total > 0L) {
                            (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else {
                            -1f
                        }
                        _updateState.value = _updateState.value.copy(
                            downloadProgress = progress
                        )
                    }
                }
            }
            downloadResult.onSuccess { apkFile ->
                _updateState.value = _updateState.value.copy(
                    isDownloading = false,
                    downloadProgress = 1f,
                    downloadedApk = apkFile,
                    statusText = "下载完成，准备安装"
                )
                val launched = AppUpdateManager.installApk(context, apkFile)
                if (!launched) {
                    _toastMessages.tryEmit("请先在系统设置中允许「星记账」安装未知应用，返回后点击「立即安装」")
                }
            }.onFailure { err ->
                _updateState.value = _updateState.value.copy(
                    isDownloading = false,
                    statusText = "下载失败：${err.message ?: "请检查网络"}"
                )
                _toastMessages.tryEmit("下载更新失败：${err.message ?: "请稍后重试"}")
            }
        }
    }

    fun installDownloadedApk(context: Context) {
        val apk = _updateState.value.downloadedApk ?: return
        val launched = AppUpdateManager.installApk(context, apk)
        if (!launched) {
            _toastMessages.tryEmit("请先允许「星记账」安装未知应用，再点击安装")
        }
    }

    fun dismissUpdateDialog() {
        if (!_updateState.value.isDownloading) {
            _updateState.value = _updateState.value.copy(availableUpdate = null)
        }
    }

    fun scanSmsRange(
        context: Context,
        startDateStr: String?,
        endDateStr: String?,
        rangeLabel: String
    ) {
        val startMs = startDateStr?.let { dateStringToStartMs(it) }
        val endMs = endDateStr?.let { dateStringToEndExclusiveMs(it) }
        viewModelScope.launch {
            val summary = withContext(Dispatchers.IO) {
                runCatching {
                    SmsHistoryScanner.scanRange(context, repository, startMs, endMs)
                }.getOrNull()
            }
            if (summary == null) {
                _toastMessages.tryEmit("读取短信失败，请先授予短信读取权限")
            } else {
                _toastMessages.tryEmit(formatSummary("${rangeLabel}农行短信扫描完成", summary))
            }
        }
    }

    fun resetAndRescanSmsRange(
        context: Context,
        startDateStr: String?,
        endDateStr: String?,
        rangeLabel: String
    ) {
        val startMs = startDateStr?.let { dateStringToStartMs(it) }
        val endMs = endDateStr?.let { dateStringToEndExclusiveMs(it) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val deleted = repository.clearCreditCardSmsTransactions()
                    val summary = SmsHistoryScanner.scanRange(context, repository, startMs, endMs)
                    deleted to summary
                }.getOrNull()
            }
            if (result == null) {
                _toastMessages.tryEmit("重扫短信失败，请先授予短信读取权限")
            } else {
                val (deleted, summary) = result
                _toastMessages.tryEmit("已清理旧短信 $deleted 笔，${formatSummary("重扫${rangeLabel}农行短信", summary)}")
            }
        }
    }

    fun scanRecentSms(context: Context, days: Int = 30) {
        scanSmsRange(
            context = context,
            startDateStr = dateDaysAgoString(days),
            endDateStr = null,
            rangeLabel = "近${days}天"
        )
    }

    fun resetAndRescanSms(context: Context, days: Int = 90) {
        resetAndRescanSmsRange(
            context = context,
            startDateStr = dateDaysAgoString(days),
            endDateStr = null,
            rangeLabel = "近${days}天"
        )
    }

    fun simulateSampleCapture(sampleType: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val parsed = when (sampleType) {
                "wechat" -> NotificationParser.parse(
                    packageName = NotificationParser.WECHAT_PACKAGE,
                    title = "微信支付",
                    content = "你已向瑞幸咖啡付款19.80元",
                    timestampMs = now
                )
                "alipay" -> NotificationParser.parse(
                    packageName = NotificationParser.ALIPAY_PACKAGE,
                    title = "支付宝通知",
                    content = "你通过支付宝向美团外卖付款36.50元",
                    timestampMs = now
                )
                "tng" -> NotificationParser.parse(
                    packageName = NotificationParser.TNG_PACKAGE,
                    title = "Payment Successful",
                    content = "You have paid RM 15.80 to Zus Coffee via DuitNow QR.",
                    timestampMs = now
                )
                "mae" -> NotificationParser.parse(
                    packageName = NotificationParser.MAE_PACKAGE,
                    title = "MAE DuitNow QR Payment",
                    content = "You have paid RM 18.50 to 99 SPEEDMART via DuitNow QR.",
                    timestampMs = now
                )
                "boc" -> NotificationParser.parse(
                    packageName = NotificationParser.BOC_PACKAGE,
                    title = "中国银行动账提醒",
                    content = "您尾号6688的借记卡于今日消费人民币42.50元，商户：全家便利店，当前余额3210.00元。",
                    timestampMs = now
                )
                "abc_myr" -> CreditCardSmsParser.parse(
                    sender = "1069095599",
                    body = "【中国农业银行】您7898的信用卡(附属卡)12月9日9:59消费14.20马来西亚林吉特，可用余额5368.10美元，如有外币欠款以入账为准。",
                    timestampMs = now
                )
                else -> CreditCardSmsParser.parse(
                    sender = "95599",
                    body = "【中国农业银行】您尾号8848的信用卡于今日在山姆会员商店完成网上消费交易人民币268.00元。",
                    timestampMs = now
                )
            }
            if (parsed == null) {
                _toastMessages.tryEmit("模拟解析失败")
            } else {
                val status = repository.ingestParsed(parsed)
                emitIngestToast("模拟采集(${parsed.counterparty})", status)
            }
        }
    }

    private fun emitIngestToast(prefix: String, status: IngestStatus) {
        val msg = when (status) {
            IngestStatus.INSERTED -> "$prefix：已入账"
            IngestStatus.INSERTED_EXCLUDED -> "$prefix：命中忽略规则，已标为不计入统计"
            IngestStatus.PENDING_DUPLICATE -> "$prefix：发现疑似重复，已放入顶部「待确认重复」列表等你判断"
            IngestStatus.SKIPPED_DUPLICATE -> "$prefix：已在待确认重复列表中，无需重复加入"
            IngestStatus.DROPPED_BY_RULE -> "$prefix：命中忽略规则，已直接拦截不入账"
        }
        _toastMessages.tryEmit(msg)
    }

    private fun formatSummary(title: String, s: ImportSummary): String {
        val dupPart = buildString {
            if (s.pendingDuplicate > 0) append("，疑似重复待你确认${s.pendingDuplicate}笔")
            if (s.skippedDuplicate > 0) append("，已在待确认队列${s.skippedDuplicate}笔")
        }
        return "$title：解析${s.totalParsed}笔，新增${s.inserted}笔（不计入${s.markedExcluded}笔）$dupPart，拦截${s.droppedByRule}笔"
    }

    private fun sourceGroupLabel(source: TransactionSource): String = when (source) {
        TransactionSource.WECHAT_NOTIFICATION, TransactionSource.WECHAT_BILL_IMPORT -> "微信"
        TransactionSource.ALIPAY_NOTIFICATION, TransactionSource.ALIPAY_BILL_IMPORT -> "支付宝"
        TransactionSource.TNG_NOTIFICATION -> "TNG eWallet"
        TransactionSource.MAE_NOTIFICATION -> "MAE (Maybank)"
        TransactionSource.BOC_NOTIFICATION -> "中国银行"
        TransactionSource.CREDIT_CARD_SMS -> "农行信用卡"
        TransactionSource.MANUAL -> "手动记账"
    }

    class Factory(private val repository: LedgerRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LedgerViewModel(repository) as T
        }
    }
}

private data class TxMonthlySnapshot(
    val allTransactions: List<TransactionEntity>,
    val monthlySummaries: Map<String, MonthlySummary>
)

private data class PeriodComputedSnapshot(
    val scope: DateScope,
    val effectiveYearMonth: String,
    val periodDayCount: Int,
    val allTransactions: List<TransactionEntity>,
    val monthlySummaries: Map<String, MonthlySummary>,
    val periodTransactions: List<TransactionEntity>,
    val totalValidExpense: Long,
    val totalValidIncome: Long,
    val netExpense: Long,
    val totalExcludedExpense: Long,
    val excludedCount: Int,
    val validIncomeTransactions: List<TransactionEntity>,
    val categoryStats: List<CategoryStat>,
    val sourceStats: List<Pair<String, Long>>,
    val topCounterparties: List<CounterpartyStat>,
    val dailySummaries: List<DailySummary>
)

private data class MetaSnapshot(
    val exclusionRules: List<ExclusionRuleEntity>,
    val budget: BudgetEntity?,
    val pendingDuplicates: List<PendingDuplicateEntity>,
    val categoryRules: List<CounterpartyCategoryRuleEntity>
)

private fun formatYearMonthFast(year: Int, month: Int): String {
    return buildString(7) {
        append(year)
        append('-')
        if (month < 10) append('0')
        append(month)
    }
}

private fun formatDateFast(year: Int, month: Int, day: Int): String {
    return buildString(10) {
        append(year)
        append('-')
        if (month < 10) append('0')
        append(month)
        append('-')
        if (day < 10) append('0')
        append(day)
    }
}

private fun summarizeMonthsFast(
    transactions: List<TransactionEntity>,
    predicate: ((TransactionEntity) -> Boolean)? = null
): Map<String, MonthlySummary> {
    if (transactions.isEmpty()) return emptyMap()
    val zone = ZoneId.systemDefault()
    // LongArray(4): [0]=expense, [1]=income, [2]=excludedExpense, [3]=txCount
    val accMap = HashMap<String, LongArray>(16)
    for (tx in transactions) {
        if (predicate != null && !predicate(tx)) continue
        val zdt = Instant.ofEpochMilli(tx.timestamp).atZone(zone)
        val key = formatYearMonthFast(zdt.year, zdt.monthValue)
        val acc = accMap.getOrPut(key) { LongArray(4) }
        acc[3] += 1L
        when (tx.type) {
            TransactionType.EXPENSE -> {
                if (tx.isExcluded) acc[2] += tx.amountCents else acc[0] += tx.amountCents
            }
            TransactionType.INCOME -> {
                if (!tx.isExcluded) acc[1] += tx.amountCents
            }
            TransactionType.TRANSFER -> Unit
        }
    }
    return accMap.mapValues { (monthKey, acc) ->
        MonthlySummary(
            yearMonth = monthKey,
            expenseCents = acc[0],
            incomeCents = acc[1],
            excludedExpenseCents = acc[2],
            txCount = acc[3].toInt()
        )
    }
}

fun buildDailySummariesForMonth(
    yearMonth: String,
    allTransactions: List<TransactionEntity>
): List<DailySummary> {
    val parts = yearMonth.split("-")
    val zone = ZoneId.systemDefault()
    val nowDate = Instant.now().atZone(zone)
    val year = parts.getOrNull(0)?.toIntOrNull() ?: nowDate.year
    val month = (parts.getOrNull(1)?.toIntOrNull() ?: nowDate.monthValue).coerceIn(1, 12)
    val maxDay = YearMonth.of(year, month).lengthOfMonth()
    val (startMs, endMs) = monthRangeMs(yearMonth)

    val dayExp = LongArray(maxDay + 1)
    val dayInc = LongArray(maxDay + 1)
    val dayCnt = IntArray(maxDay + 1)
    for (tx in allTransactions) {
        if (tx.timestamp !in startMs until endMs) continue
        val day = Instant.ofEpochMilli(tx.timestamp).atZone(zone).dayOfMonth
        if (day in 1..maxDay) {
            dayCnt[day] += 1
            if (!tx.isExcluded) {
                when (tx.type) {
                    TransactionType.EXPENSE -> dayExp[day] += tx.amountCents
                    TransactionType.INCOME -> dayInc[day] += tx.amountCents
                    TransactionType.TRANSFER -> Unit
                }
            }
        }
    }

    return (1..maxDay).map { day ->
        DailySummary(
            date = formatDateFast(year, month, day),
            dayOfMonth = day,
            expenseCents = dayExp[day],
            incomeCents = dayInc[day],
            txCount = dayCnt[day]
        )
    }
}

fun currentYearMonth(): String {
    val cal = Calendar.getInstance()
    return "%04d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
}

fun currentDateString(): String {
    val cal = Calendar.getInstance()
    return "%04d-%02d-%02d".format(
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH)
    )
}

fun dateDaysAgoString(daysAgo: Int): String {
    val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -daysAgo) }
    return "%04d-%02d-%02d".format(
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH)
    )
}

fun firstDayOfMonthString(yearMonth: String): String {
    return if (Regex("^\\d{4}-\\d{2}$").matches(yearMonth)) "$yearMonth-01" else "${currentYearMonth()}-01"
}

fun lastDayOfMonthString(yearMonth: String): String {
    val parts = yearMonth.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val month = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, 1)
    }
    val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    return "%04d-%02d-%02d".format(year, month + 1, maxDay)
}

fun shiftDateString(dateStr: String, deltaDays: Int): String {
    val startMs = dateStringToStartMs(dateStr) ?: System.currentTimeMillis()
    val cal = Calendar.getInstance().apply {
        timeInMillis = startMs
        add(Calendar.DAY_OF_MONTH, deltaDays)
    }
    return "%04d-%02d-%02d".format(
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH)
    )
}

fun dateStringToStartMs(dateStr: String): Long? {
    val parts = dateStr.trim().split("-")
    if (parts.size != 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].toIntOrNull() ?: return null
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

fun dateStringToEndExclusiveMs(dateStr: String): Long? {
    val start = dateStringToStartMs(dateStr) ?: return null
    val cal = Calendar.getInstance().apply {
        timeInMillis = start
        add(Calendar.DAY_OF_MONTH, 1)
    }
    return cal.timeInMillis
}

/** Material3 DatePicker 返回的是 UTC 午夜毫秒，必须用 UTC 时区解析以免东八区少一天 */
fun utcMillisToLocalDateString(utcMillis: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return fmt.format(Date(utcMillis))
}

fun localDateStringToUtcMillis(dateStr: String): Long? {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
        isLenient = false
    }
    return runCatching { fmt.parse(dateStr)?.time }.getOrNull()
}

fun timestampToYearMonth(timestampMs: Long): String {
    val zdt = Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
    return formatYearMonthFast(zdt.year, zdt.monthValue)
}

fun timestampToDateString(timestampMs: Long): String {
    val zdt = Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
    return formatDateFast(zdt.year, zdt.monthValue, zdt.dayOfMonth)
}

fun shiftYearMonth(yearMonth: String, deltaMonths: Int): String {
    val parts = yearMonth.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val month = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.MONTH, deltaMonths)
    }
    return "%04d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
}

/** 将手动记账选择的日期（yyyy-MM-dd）转为时间戳：选今天则保留当前时刻，其余落在该日 12:00 */
fun manualDateToTimestampMs(dateStr: String, nowMs: Long = System.currentTimeMillis()): Long {
    if (dateStr.trim() == timestampToDateString(nowMs)) return nowMs
    val parts = dateStr.trim().split("-")
    if (parts.size != 3) return nowMs
    val year = parts[0].toIntOrNull() ?: return nowMs
    val month = parts[1].toIntOrNull() ?: return nowMs
    val day = parts[2].toIntOrNull() ?: return nowMs
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

/** 将手动记账选择的月份（yyyy-MM）转为时间戳：落在该月 1 日 12:00，稳定归入对应月份账单 */
fun manualYearMonthToTimestampMs(yearMonth: String, nowMs: Long = System.currentTimeMillis()): Long {
    val parts = yearMonth.trim().split("-")
    if (parts.size != 2) return nowMs
    val year = parts[0].toIntOrNull() ?: return nowMs
    val month = parts[1].toIntOrNull() ?: return nowMs
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

/**
 * 根据当前流水页面所处周期，计算手动记账默认日期：
 * - 按单日：默认落在所选当天
 * - 按月：若正在看当月则用今天；若在第 N 月页面则默认落在第 N 月内（同日号，超该月天数自动夹紧到月末）
 * - 日期范围：今天在范围内则用今天，否则用范围结束日
 */
fun defaultManualDateForScope(
    scope: DateScope,
    todayDate: String = currentDateString()
): String {
    return when (scope.mode) {
        DateScopeMode.SINGLE_DAY -> scope.singleDate.ifBlank { todayDate }
        DateScopeMode.MONTH -> {
            val targetYm = scope.yearMonth.ifBlank { todayDate.take(7) }
            if (targetYm == todayDate.take(7)) {
                todayDate
            } else {
                val ymParts = targetYm.split("-")
                val year = ymParts.getOrNull(0)?.toIntOrNull()
                val month = ymParts.getOrNull(1)?.toIntOrNull()
                val todayDay = todayDate.split("-").getOrNull(2)?.toIntOrNull() ?: 1
                if (year != null && month != null && month in 1..12) {
                    val cal = Calendar.getInstance().apply {
                        set(Calendar.YEAR, year)
                        set(Calendar.MONTH, month - 1)
                        set(Calendar.DAY_OF_MONTH, 1)
                    }
                    val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                    val safeDay = todayDay.coerceIn(1, maxDay)
                    "%04d-%02d-%02d".format(year, month, safeDay)
                } else {
                    todayDate
                }
            }
        }
        DateScopeMode.DATE_RANGE -> {
            val start = scope.startDate
            val end = scope.endDate
            when {
                start.isNotBlank() && end.isNotBlank() && todayDate in start..end -> todayDate
                end.isNotBlank() -> end
                start.isNotBlank() -> start
                else -> todayDate
            }
        }
    }
}

/** 修改交易日期并保留原记录的时分秒 */
fun replaceDatePreserveClock(originalTimestampMs: Long, newDateStr: String): Long {
    val parts = newDateStr.trim().split("-")
    if (parts.size != 3) return originalTimestampMs
    val year = parts[0].toIntOrNull() ?: return originalTimestampMs
    val month = parts[1].toIntOrNull() ?: return originalTimestampMs
    val day = parts[2].toIntOrNull() ?: return originalTimestampMs
    val cal = Calendar.getInstance().apply {
        timeInMillis = originalTimestampMs
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        val maxDay = getActualMaximum(Calendar.DAY_OF_MONTH)
        set(Calendar.DAY_OF_MONTH, day.coerceIn(1, maxDay))
    }
    return cal.timeInMillis
}

/** 按指定的年月日与时分构建时间戳 */
fun buildDateTimeTimestampMs(
    dateStr: String,
    hour: Int,
    minute: Int,
    second: Int = 0,
    fallbackMs: Long = System.currentTimeMillis()
): Long {
    val parts = dateStr.trim().split("-")
    if (parts.size != 3) return fallbackMs
    val year = parts[0].toIntOrNull() ?: return fallbackMs
    val month = parts[1].toIntOrNull() ?: return fallbackMs
    val day = parts[2].toIntOrNull() ?: return fallbackMs
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, 1)
        val maxDay = getActualMaximum(Calendar.DAY_OF_MONTH)
        set(Calendar.DAY_OF_MONTH, day.coerceIn(1, maxDay))
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, second.coerceIn(0, 59))
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

fun clampYearMonthToCurrent(
    yearMonth: String,
    maxYearMonth: String = currentYearMonth()
): String {
    if (!Regex("^\\d{4}-\\d{2}$").matches(yearMonth)) return maxYearMonth
    return if (yearMonth > maxYearMonth) maxYearMonth else yearMonth
}

fun clampDateToToday(
    dateStr: String,
    today: String = currentDateString()
): String {
    if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(dateStr)) return today
    return if (dateStr > today) today else dateStr
}

fun canShiftScopeForward(
    scope: DateScope,
    today: String = currentDateString()
): Boolean {
    val todayYm = today.take(7)
    return when (scope.mode) {
        DateScopeMode.MONTH -> scope.yearMonth < todayYm
        DateScopeMode.SINGLE_DAY -> scope.singleDate < today
        DateScopeMode.DATE_RANGE -> scope.endDate < today
    }
}

fun shiftDateScope(
    scope: DateScope,
    delta: Int,
    today: String = currentDateString()
): DateScope {
    if (delta == 0) return scope
    val todayYm = today.take(7)
    return when (scope.mode) {
        DateScopeMode.MONTH -> {
            if (delta > 0 && scope.yearMonth >= todayYm) return scope
            val nextYm = clampYearMonthToCurrent(shiftYearMonth(scope.yearMonth, delta), todayYm)
            scope.copy(
                mode = DateScopeMode.MONTH,
                yearMonth = nextYm,
                startDate = firstDayOfMonthString(nextYm),
                endDate = clampDateToToday(lastDayOfMonthString(nextYm), today)
            )
        }
        DateScopeMode.SINGLE_DAY -> {
            if (delta > 0 && scope.singleDate >= today) return scope
            val nextDate = clampDateToToday(shiftDateString(scope.singleDate, delta), today)
            scope.copy(
                mode = DateScopeMode.SINGLE_DAY,
                singleDate = nextDate,
                yearMonth = nextDate.take(7)
            )
        }
        DateScopeMode.DATE_RANGE -> {
            if (delta > 0 && scope.endDate >= today) return scope
            val span = resolveDateScopeBounds(scope).third.coerceAtLeast(1)
            val step = span * delta
            val rawStart = shiftDateString(scope.startDate, step)
            val rawEnd = shiftDateString(scope.endDate, step)
            val (nextStart, nextEnd) = if (rawEnd > today) {
                shiftDateString(today, -(span - 1)) to today
            } else {
                rawStart to rawEnd
            }
            scope.copy(
                mode = DateScopeMode.DATE_RANGE,
                startDate = nextStart,
                endDate = nextEnd,
                yearMonth = nextEnd.take(7)
            )
        }
    }
}

fun matchesSourceFilter(source: TransactionSource, filter: SourceFilter): Boolean {
    return when (filter) {
        SourceFilter.WECHAT -> source == TransactionSource.WECHAT_NOTIFICATION || source == TransactionSource.WECHAT_BILL_IMPORT
        SourceFilter.ALIPAY -> source == TransactionSource.ALIPAY_NOTIFICATION || source == TransactionSource.ALIPAY_BILL_IMPORT
        SourceFilter.TNG -> source == TransactionSource.TNG_NOTIFICATION
        SourceFilter.MAE -> source == TransactionSource.MAE_NOTIFICATION
        SourceFilter.BOC -> source == TransactionSource.BOC_NOTIFICATION
        SourceFilter.CREDIT_CARD -> source == TransactionSource.CREDIT_CARD_SMS
        SourceFilter.MANUAL -> source == TransactionSource.MANUAL
    }
}

fun matchesLedgerFilter(tx: TransactionEntity, filter: FilterState): Boolean {
    if (filter.hideExcluded && tx.isExcluded) return false
    when (filter.typeFilter) {
        TypeFilter.ALL -> Unit
        TypeFilter.EXPENSE -> if (tx.type != TransactionType.EXPENSE) return false
        TypeFilter.INCOME -> if (tx.type != TransactionType.INCOME) return false
    }
    if (filter.selectedSources.isNotEmpty()) {
        val matchedAnySource = filter.selectedSources.any { matchesSourceFilter(tx.source, it) }
        if (filter.excludeSources) {
            if (matchedAnySource) return false
        } else {
            if (!matchedAnySource) return false
        }
    }
    if (filter.selectedCategories.isNotEmpty()) {
        val matchedCategory = tx.category in filter.selectedCategories
        if (filter.excludeCategories) {
            if (matchedCategory) return false
        } else {
            if (!matchedCategory) return false
        }
    }
    if (filter.searchQuery.isNotBlank()) {
        val q = filter.searchQuery.trim()
        val hit = tx.counterparty.contains(q, ignoreCase = true) ||
            tx.note.contains(q, ignoreCase = true) ||
            (tx.bankName?.contains(q, ignoreCase = true) == true)
        if (!hit) return false
    }
    return true
}

fun matchesMultiMonthFilter(tx: TransactionEntity, filter: MultiMonthFilterState): Boolean {
    if (filter.selectedSources.isNotEmpty()) {
        val matchedAnySource = filter.selectedSources.any { matchesSourceFilter(tx.source, it) }
        if (filter.excludeSources) {
            if (matchedAnySource) return false
        } else {
            if (!matchedAnySource) return false
        }
    }
    if (filter.selectedCategories.isNotEmpty()) {
        val matchedCategory = tx.category in filter.selectedCategories
        if (filter.excludeCategories) {
            if (matchedCategory) return false
        } else {
            if (!matchedCategory) return false
        }
    }
    if (filter.searchQuery.isNotBlank()) {
        val q = filter.searchQuery.trim()
        val hit = tx.counterparty.contains(q, ignoreCase = true) ||
            tx.note.contains(q, ignoreCase = true) ||
            (tx.bankName?.contains(q, ignoreCase = true) == true)
        if (!hit) return false
    }
    return true
}

fun summarizeMonthsWithFilter(
    transactions: List<TransactionEntity>,
    filter: MultiMonthFilterState
): Map<String, MonthlySummary> {
    return if (!filter.isActive) {
        summarizeMonthsFast(transactions)
    } else {
        summarizeMonthsFast(transactions) { matchesMultiMonthFilter(it, filter) }
    }
}

private fun resolveDateScopeBounds(scope: DateScope): Triple<Long, Long, Int> {
    return when (scope.mode) {
        DateScopeMode.MONTH -> {
            val (s, e) = monthRangeMs(scope.yearMonth)
            val days = (((e - s) + 43_200_000L) / 86_400_000L).toInt().coerceAtLeast(1)
            Triple(s, e, days)
        }
        DateScopeMode.SINGLE_DAY -> {
            val s = dateStringToStartMs(scope.singleDate) ?: monthRangeMs(scope.yearMonth).first
            val e = dateStringToEndExclusiveMs(scope.singleDate) ?: (s + 86_400_000L)
            Triple(s, e, 1)
        }
        DateScopeMode.DATE_RANGE -> {
            val rawS = dateStringToStartMs(scope.startDate)
            val rawE = dateStringToEndExclusiveMs(scope.endDate)
            if (rawS != null && rawE != null && rawE > rawS) {
                val days = (((rawE - rawS) + 43_200_000L) / 86_400_000L).toInt().coerceAtLeast(1)
                Triple(rawS, rawE, days)
            } else {
                val (s, e) = monthRangeMs(scope.yearMonth)
                val days = (((e - s) + 43_200_000L) / 86_400_000L).toInt().coerceAtLeast(1)
                Triple(s, e, days)
            }
        }
    }
}

private fun monthRangeMs(yearMonth: String): Pair<Long, Long> {
    val parts = yearMonth.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val month = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val start = cal.timeInMillis
    cal.add(Calendar.MONTH, 1)
    return start to cal.timeInMillis
}

data class CounterpartySuggestion(
    val name: String,
    val suggestedCategory: ExpenseCategory,
    val txCount: Int,
    val lastTimestamp: Long
)

data class CounterpartyHistorySummary(
    val counterparty: String,
    val records: List<TransactionEntity>,
    val totalCount: Int,
    val validExpenseCents: Long,
    val validExpenseCount: Int,
    val avgExpenseCents: Long,
    val validIncomeCents: Long,
    val excludedCount: Int,
    val firstTimestampMs: Long?,
    val lastTimestampMs: Long?
)

/**
 * 汇总同一收款对象的全部历史交易记录（大小写不敏感、自动去除首尾空格）。
 */
fun buildCounterpartyHistorySummary(
    counterparty: String,
    allTransactions: List<TransactionEntity>
): CounterpartyHistorySummary {
    val target = counterparty.trim()
    val matched = allTransactions
        .filter { it.counterparty.trim().equals(target, ignoreCase = true) }
        .sortedByDescending { it.timestamp }
    val validExpenses = matched.filter { it.type == TransactionType.EXPENSE && !it.isExcluded }
    val validIncome = matched.filter { it.type == TransactionType.INCOME && !it.isExcluded }
    val totalExp = validExpenses.sumOf { it.amountCents }
    val avgExp = if (validExpenses.isNotEmpty()) totalExp / validExpenses.size else 0L
    val totalInc = validIncome.sumOf { it.amountCents }
    val excludedCnt = matched.count { it.isExcluded }
    return CounterpartyHistorySummary(
        counterparty = target,
        records = matched,
        totalCount = matched.size,
        validExpenseCents = totalExp,
        validExpenseCount = validExpenses.size,
        avgExpenseCents = avgExp,
        validIncomeCents = totalInc,
        excludedCount = excludedCnt,
        firstTimestampMs = matched.minOfOrNull { it.timestamp },
        lastTimestampMs = matched.maxOfOrNull { it.timestamp }
    )
}

/**
 * 为手动记账的「收款对象」生成历史商户匹配建议：
 * - 汇总历史流水与收款方固定分类规则；
 * - 优先命中固定分类规则，其次选用该商户历史出现最多的分类（平票取最新）；
 * - 输入关键词时按「完全匹配 -> 前缀匹配 -> 包含匹配 -> 历史频次 -> 最近时间」排序。
 */
fun buildCounterpartySuggestions(
    transactions: List<TransactionEntity>,
    categoryRules: List<CounterpartyCategoryRuleEntity>,
    query: String,
    limit: Int = 6
): List<CounterpartySuggestion> {
    val ruleByKey = categoryRules
        .filter { it.counterparty.isNotBlank() }
        .associateBy { it.counterparty.trim().lowercase(Locale.getDefault()) }

    data class Acc(
        var displayName: String,
        var txCount: Int,
        var lastTimestamp: Long,
        val categoryCounts: MutableMap<ExpenseCategory, Int>,
        var latestCategory: ExpenseCategory
    )

    val accMap = LinkedHashMap<String, Acc>()
    for (tx in transactions) {
        val trimmed = tx.counterparty.trim()
        if (trimmed.isEmpty() || trimmed == "手动记账") continue
        val key = trimmed.lowercase(Locale.getDefault())
        val current = accMap[key]
        if (current == null) {
            accMap[key] = Acc(
                displayName = trimmed,
                txCount = 1,
                lastTimestamp = tx.timestamp,
                categoryCounts = mutableMapOf(tx.category to 1),
                latestCategory = tx.category
            )
        } else {
            current.txCount += 1
            current.categoryCounts[tx.category] = (current.categoryCounts[tx.category] ?: 0) + 1
            if (tx.timestamp >= current.lastTimestamp) {
                current.lastTimestamp = tx.timestamp
                current.latestCategory = tx.category
                current.displayName = trimmed
            }
        }
    }

    for ((key, rule) in ruleByKey) {
        if (key !in accMap) {
            accMap[key] = Acc(
                displayName = rule.counterparty.trim(),
                txCount = 0,
                lastTimestamp = rule.updatedAt,
                categoryCounts = mutableMapOf(rule.category to 1),
                latestCategory = rule.category
            )
        }
    }

    val q = query.trim().lowercase(Locale.getDefault())
    val allSuggestions = accMap.mapNotNull { (key, acc) ->
        if (q.isNotEmpty() && !key.contains(q)) return@mapNotNull null
        val ruleCat = ruleByKey[key]?.category
        val topHistCat = acc.categoryCounts.entries
            .sortedWith(
                compareByDescending<Map.Entry<ExpenseCategory, Int>> { it.value }
                    .thenByDescending { if (it.key == acc.latestCategory) 1 else 0 }
            )
            .firstOrNull()?.key ?: acc.latestCategory
        CounterpartySuggestion(
            name = acc.displayName,
            suggestedCategory = ruleCat ?: topHistCat,
            txCount = acc.txCount,
            lastTimestamp = acc.lastTimestamp
        )
    }

    return allSuggestions
        .sortedWith(
            compareBy<CounterpartySuggestion> { item ->
                val lower = item.name.lowercase(Locale.getDefault())
                when {
                    q.isEmpty() -> 0
                    lower == q -> 0
                    lower.startsWith(q) -> 1
                    else -> 2
                }
            }
                .thenByDescending { it.txCount }
                .thenByDescending { it.lastTimestamp }
        )
        .take(limit)
}
