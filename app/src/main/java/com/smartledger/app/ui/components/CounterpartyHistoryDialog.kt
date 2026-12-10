package com.smartledger.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.window.DialogProperties
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.ui.buildCounterpartyHistorySummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class CounterpartyRecordSort(val label: String) {
    TIME_DESC("按时间最新"),
    AMOUNT_DESC("按金额最高")
}

@Composable
fun CounterpartyHistoryDialog(
    counterparty: String,
    allTransactions: List<TransactionEntity>,
    onDismiss: () -> Unit,
    onSelectTransaction: ((TransactionEntity) -> Unit)? = null,
    onBatchTag: (() -> Unit)? = null
) {
    var sortMode by remember(counterparty) { mutableStateOf(CounterpartyRecordSort.TIME_DESC) }
    val summary = remember(counterparty, allTransactions) {
        buildCounterpartyHistorySummary(counterparty, allTransactions)
    }
    val sortedRecords = remember(summary.records, sortMode) {
        when (sortMode) {
            CounterpartyRecordSort.TIME_DESC -> summary.records.sortedByDescending { it.timestamp }
            CounterpartyRecordSort.AMOUNT_DESC -> summary.records.sortedWith(
                compareByDescending<TransactionEntity> { it.amountCents }
                    .thenByDescending { it.timestamp }
            )
        }
    }
    val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA) }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = counterparty,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "该收款对象全部历史记录（共 ${summary.totalCount} 笔）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 聚合统计摘要卡片
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("累计有效支出", style = MaterialTheme.typography.labelSmall)
                                Text(
                                    text = "¥${AmountParser.formatCents(summary.validExpenseCents)}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("单笔均支出", style = MaterialTheme.typography.labelSmall)
                                Text(
                                    text = "¥${AmountParser.formatCents(summary.avgExpenseCents)}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (summary.validIncomeCents > 0L) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("累计收入", style = MaterialTheme.typography.labelSmall)
                                    Text(
                                        text = "+¥${AmountParser.formatCents(summary.validIncomeCents)}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF4CAF50)
                                    )
                                }
                            }
                        }
                        val spanText = if (summary.firstTimestampMs != null && summary.lastTimestampMs != null) {
                            "${dateFmt.format(Date(summary.firstTimestampMs))} ~ ${dateFmt.format(Date(summary.lastTimestampMs))}"
                        } else {
                            "暂无记录"
                        }
                        val excludedSuffix = if (summary.excludedCount > 0) " · 含 ${summary.excludedCount} 笔不计入" else ""
                        Text(
                            text = "时间跨度：$spanText$excludedSuffix",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 排序切换 + 批量贴标签快捷入口
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CounterpartyRecordSort.entries.forEach { mode ->
                        FilterChip(
                            selected = sortMode == mode,
                            onClick = { sortMode = mode },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                if (onBatchTag != null && summary.totalCount > 0) {
                    OutlinedButton(
                        onClick = onBatchTag,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("统一修改该收款方全部 ${summary.totalCount} 笔分类")
                    }
                }

                if (sortedRecords.isEmpty()) {
                    Text(
                        text = "暂无该收款对象的记录。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    if (onSelectTransaction != null) {
                        Text(
                            text = "点击任意一条记录可直接查看或修改详情：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(sortedRecords, key = { it.id }) { tx ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (tx.isExcluded) 0.6f else 1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = onSelectTransaction != null) {
                                        onSelectTransaction?.invoke(tx)
                                    },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(Color(tx.category.colorHex).copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = tx.category.displayName.take(1),
                                            color = Color(tx.category.colorHex),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = timeFmt.format(Date(tx.timestamp)),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (tx.isExcluded) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "不计入",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${tx.category.displayName} · ${tx.source.displayName}",
                                            style = MaterialTheme.typography.labelSmall,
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
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (tx.type == TransactionType.INCOME) {
                                            Color(0xFF4CAF50)
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        textDecoration = if (tx.isExcluded) TextDecoration.LineThrough else TextDecoration.None,
                                        maxLines = 1,
                                        softWrap = false
                                    )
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
