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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.smartledger.app.ui.AppSection
import com.smartledger.app.ui.SectionGroup
import com.smartledger.app.ui.SectionVisibilityState

@Composable
fun SectionPreferencesDialog(
    initialGroup: SectionGroup,
    currentState: SectionVisibilityState,
    onDismiss: () -> Unit,
    onSave: (SectionVisibilityState) -> Unit
) {
    var activeGroup by remember(initialGroup) { mutableStateOf(initialGroup) }
    var draft by remember(currentState) { mutableStateOf(currentState) }
    var searchQuery by remember { mutableStateOf("") }

    val allInGroup = remember(activeGroup) { AppSection.byGroup(activeGroup) }
    val normalizedQuery = searchQuery.trim()
    val visibleItems = remember(draft, activeGroup, normalizedQuery) {
        draft.visibleInGroup(activeGroup).filter { sec ->
            normalizedQuery.isEmpty() ||
                sec.title.contains(normalizedQuery, ignoreCase = true) ||
                sec.subtitle.contains(normalizedQuery, ignoreCase = true)
        }
    }
    val hiddenItems = remember(draft, activeGroup, normalizedQuery) {
        draft.hiddenInGroup(activeGroup).filter { sec ->
            normalizedQuery.isEmpty() ||
                sec.title.contains(normalizedQuery, ignoreCase = true) ||
                sec.subtitle.contains(normalizedQuery, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "板块偏好设置",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { draft = draft.resetGroup(activeGroup) }) {
                    Text("恢复默认")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 搜索框
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    placeholder = { Text("搜索板块名称或用途...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "清空")
                            }
                        }
                    } else null
                )

                // 分组切换：统计页 / 更多页
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SectionGroup.entries.forEach { group ->
                        val count = draft.visibleInGroup(group).size
                        val total = AppSection.byGroup(group).size
                        FilterChip(
                            selected = activeGroup == group,
                            onClick = { activeGroup = group },
                            modifier = Modifier.weight(1f),
                            label = {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("${group.label} ($count/$total)")
                                }
                            }
                        )
                    }
                }

                // 1. 已显示板块（右上角「-」移出到更多）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "已显示板块",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${draft.visibleInGroup(activeGroup).size}/${allInGroup.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "点击「-」移入更多",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (visibleItems.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = if (normalizedQuery.isNotEmpty()) {
                                "未找到匹配的已显示板块"
                            } else {
                                "当前主视图未置顶任何板块，点击下方「+」即可添加"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 18.dp, horizontal = 12.dp)
                        )
                    }
                } else {
                    SectionIconGrid(
                        sections = visibleItems,
                        isAddedSection = true,
                        onSectionClick = { sec -> draft = draft.setVisible(sec, false) }
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                // 2. 已归入「更多」的板块（右上角「+」添加到主页）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "已归入更多（可选添加）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "点击「+」加入显示",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (hiddenItems.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = if (normalizedQuery.isNotEmpty()) {
                                "未找到匹配的可选板块"
                            } else {
                                "该分组的全部板块都已在主页面显示啦"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 16.dp, horizontal = 12.dp)
                        )
                    }
                } else {
                    SectionIconGrid(
                        sections = hiddenItems,
                        isAddedSection = false,
                        onSectionClick = { sec -> draft = draft.setVisible(sec, true) }
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(draft) }) {
                Text("完成")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun SectionIconGrid(
    sections: List<AppSection>,
    isAddedSection: Boolean,
    onSectionClick: (AppSection) -> Unit
) {
    val rows = remember(sections) { sections.chunked(4) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { section ->
                    SectionIconTile(
                        section = section,
                        isAddedSection = isAddedSection,
                        onClick = { onSectionClick(section) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(4 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SectionIconTile(
    section: AppSection,
    isAddedSection: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(section.accentColorHex)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(62.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.20f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = sectionIcon(section),
                    contentDescription = section.title,
                    tint = accent,
                    modifier = Modifier.size(28.dp)
                )
            }
            // 右上角圆形「-」/「+」徽章
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (isAddedSection) Color(0xFFBDBDBD) else Color(0xFF212121)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isAddedSection) Icons.Default.Remove else Icons.Default.Add,
                    contentDescription = if (isAddedSection) "移除" else "添加",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = section.title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = section.subtitle,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun sectionIcon(section: AppSection): ImageVector = when (section) {
    AppSection.STATS_MONTHLY_CHART -> Icons.Default.BarChart
    AppSection.STATS_DAILY_CHART -> Icons.Default.ShowChart
    AppSection.STATS_CATEGORY_PIE -> Icons.Default.PieChart
    AppSection.STATS_TOP_COUNTERPARTIES -> Icons.Default.Storefront
    AppSection.STATS_INCOME_LIST -> Icons.AutoMirrored.Filled.ReceiptLong
    AppSection.STATS_BUDGET -> Icons.Default.AccountBalanceWallet
    AppSection.STATS_SOURCE_DIST -> Icons.Default.Leaderboard
    AppSection.MORE_CAPTURE_IMPORT -> Icons.Default.Download
    AppSection.MORE_EXCHANGE_RATE -> Icons.Default.CurrencyExchange
    AppSection.MORE_EXCLUSION_RULES -> Icons.Default.Block
    AppSection.MORE_PRIVACY_SECURITY -> Icons.Default.Security
    AppSection.MORE_APP_UPDATE -> Icons.Default.SystemUpdate
    AppSection.MORE_DATA_MANAGE -> Icons.Default.DeleteSweep
    AppSection.MORE_SIMULATOR -> Icons.Default.Science
}
