package com.smartledger.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartledger.app.BuildConfig
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.security.SecuritySettingsSnapshot
import com.smartledger.app.service.NotificationDebugStore
import com.smartledger.app.ui.ExchangeRateUiState
import com.smartledger.app.ui.LedgerUiState
import com.smartledger.app.ui.UpdateUiState
import com.smartledger.app.ui.components.LedgerSingleDatePickerDialog
import com.smartledger.app.ui.currentDateString
import com.smartledger.app.ui.dateDaysAgoString
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SmsScanPreset(val label: String, val days: Int?) {
    DAYS_30("近30天", 30),
    DAYS_90("近90天", 90),
    DAYS_180("近180天", 180),
    DAYS_365("近1年", 365),
    ALL("全部历史", null),
    CUSTOM("自定义日期", -1)
}

@Composable
fun RulesAndSettingsScreen(
    state: LedgerUiState,
    exchangeRateState: ExchangeRateUiState,
    updateState: UpdateUiState,
    securityState: SecuritySettingsSnapshot,
    deviceSecureAvailable: Boolean,
    notificationAccessEnabled: Boolean,
    accessibilityServiceEnabled: Boolean,
    batteryOptimizationIgnored: Boolean,
    smsPermissionGranted: Boolean,
    onToggleAppLock: (Boolean) -> Unit,
    onLockAppNow: () -> Unit,
    onToggleScreenPrivacy: (Boolean) -> Unit,
    onToggleDebugSanitization: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestIgnoreBatteryOptimization: () -> Unit,
    onOpenAppDetailsSettings: () -> Unit,
    onRequestSmsPermission: () -> Unit,
    onScanSmsRange: (String?, String?, String) -> Unit,
    onResetAndRescanSmsRange: (String?, String?, String) -> Unit,
    onPickBillFile: () -> Unit,
    onRefreshExchangeRates: () -> Unit,
    onSaveCustomExchangeRates: (Double, Double, Double) -> Unit,
    onAddExclusionRule: (String, ExclusionMatchType, ExclusionAction, String) -> Unit,
    onToggleExclusionRule: (ExclusionRuleEntity) -> Unit,
    onDeleteExclusionRule: (ExclusionRuleEntity) -> Unit,
    onDeleteCategoryRule: (CounterpartyCategoryRuleEntity) -> Unit,
    onSimulateCapture: (String) -> Unit,
    onDeleteAllTransactions: () -> Unit,
    onSaveUpdateSettings: (String, Boolean) -> Unit,
    onCheckUpdateNow: () -> Unit
) {
    var patternInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var matchType by remember { mutableStateOf(ExclusionMatchType.CONTAINS) }
    var action by remember { mutableStateOf(ExclusionAction.MARK_EXCLUDED) }
    var updateSourceInput by remember(updateState.updateSource) { mutableStateOf(updateState.updateSource) }
    var autoCheckInput by remember(updateState.autoCheckEnabled) { mutableStateOf(updateState.autoCheckEnabled) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var showDebugLogPanel by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val listenerConnected by NotificationDebugStore.serviceConnected.collectAsState()
    val accessibilityConnected by NotificationDebugStore.accessibilityConnected.collectAsState()
    val captureAllApps by NotificationDebugStore.captureAllApps.collectAsState()
    val traceAccessibilityNodes by NotificationDebugStore.traceAccessibilityNodes.collectAsState()
    val debugEntries by NotificationDebugStore.entries.collectAsState()
    val debugTimeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    // 短信扫描历史范围状态
    var smsPreset by remember { mutableStateOf(SmsScanPreset.DAYS_90) }
    var smsCustomStart by remember { mutableStateOf(dateDaysAgoString(90)) }
    var smsCustomEnd by remember { mutableStateOf(currentDateString()) }
    var pickingSmsStart by remember { mutableStateOf(false) }
    var pickingSmsEnd by remember { mutableStateOf(false) }

    val resolvedSmsRange: Triple<String?, String?, String> = remember(smsPreset, smsCustomStart, smsCustomEnd) {
        when (smsPreset) {
            SmsScanPreset.ALL -> Triple(null, null, "全部历史")
            SmsScanPreset.CUSTOM -> {
                val s = if (smsCustomStart <= smsCustomEnd) smsCustomStart else smsCustomEnd
                val e = if (smsCustomStart <= smsCustomEnd) smsCustomEnd else smsCustomStart
                Triple(s, e, "$s~$e")
            }
            else -> {
                val d = smsPreset.days ?: 30
                Triple(dateDaysAgoString(d), null, smsPreset.label)
            }
        }
    }

    val snap = exchangeRateState.snapshot
    var usdRateInput by remember(snap.usdToCny) {
        mutableStateOf(String.format(Locale.US, "%.4f", snap.usdToCny))
    }
    var jpy100RateInput by remember(snap.jpyToCny) {
        mutableStateOf(String.format(Locale.US, "%.3f", snap.jpyToCny * 100.0))
    }
    var myrRateInput by remember(snap.myrToCny) {
        mutableStateOf(String.format(Locale.US, "%.4f", snap.myrToCny))
    }

    // 快捷汇率换算器状态
    var calcCurrency by remember { mutableStateOf(CurrencyCode.MYR) }
    var calcInput by remember { mutableStateOf("100") }
    val calcAmount = calcInput.trim().replace(",", "").toDoubleOrNull() ?: 0.0
    val calcToCnyCents = ExchangeRateManager.convertToCnyCents(calcAmount, calcCurrency, snap)
    val cnyToForeign = ExchangeRateManager.convertCnyTo(calcAmount, calcCurrency, snap)

    val quickTemplates = listOf("零钱通", "余额宝", "信用卡还款", "理财通", "蚂蚁财富", "自转")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(8.dp)) }

        // 1. 汇率转化卡片（美元 / 日元 / 马币）
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "汇率转化（美元 / 日元 / 马币）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "当前来源：${snap.updatedAtText} · 自动作用于手动外币记账与农行外币消费短信折算。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 即时换算器
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "快捷汇率换算器",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(CurrencyCode.USD, CurrencyCode.JPY, CurrencyCode.MYR).forEach { cur ->
                                    FilterChip(
                                        selected = calcCurrency == cur,
                                        onClick = { calcCurrency = cur },
                                        label = { Text("${cur.displayName} ${cur.code}") }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = calcInput,
                                onValueChange = { calcInput = it },
                                label = { Text("输入金额进行双向换算") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (calcAmount > 0.0) {
                                Text(
                                    text = "${calcInput.trim()} ${calcCurrency.code} ≈ ¥${AmountParser.formatCents(calcToCnyCents)} 人民币",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "¥${calcInput.trim()} 人民币 ≈ ${String.format(Locale.US, "%.2f", cnyToForeign)} ${calcCurrency.code}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // 自定义汇率参数
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = usdRateInput,
                            onValueChange = { usdRateInput = it },
                            label = { Text("1 USD→CNY") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = myrRateInput,
                            onValueChange = { myrRateInput = it },
                            label = { Text("1 MYR→CNY") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = jpy100RateInput,
                        onValueChange = { jpy100RateInput = it },
                        label = { Text("100 JPY（日元）→ 人民币 CNY") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val u = usdRateInput.trim().toDoubleOrNull() ?: 0.0
                                val j100 = jpy100RateInput.trim().toDoubleOrNull() ?: 0.0
                                val m = myrRateInput.trim().toDoubleOrNull() ?: 0.0
                                onSaveCustomExchangeRates(u, j100 / 100.0, m)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("保存手动汇率")
                        }
                        Button(
                            onClick = onRefreshExchangeRates,
                            enabled = !exchangeRateState.isRefreshing,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (exchangeRateState.isRefreshing) "刷新中..." else "联网刷新汇率")
                        }
                    }
                }
            }
        }

        // 2. 自动采集权限与账单导入
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "自动采集权限与账单导入",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("微信 / 支付宝 / TNG / 中国银行通知监听", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when {
                                    notificationAccessEnabled && listenerConnected ->
                                        "已开启且服务运行中 · 自动监听微信、支付宝、TNG(马币自动折算)、中国银行/缤纷生活通知"
                                    notificationAccessEnabled ->
                                        "已授权但系统未连接监听服务（可关闭再重开通知权限，并将星记账设为无后台限制）"
                                    else ->
                                        "未开启，需授予系统通知使用权"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (notificationAccessEnabled && !listenerConnected) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        OutlinedButton(onClick = onOpenNotificationSettings) {
                            Text(if (notificationAccessEnabled) "去检查" else "去开启")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("无障碍支付结果页自动记账（微信小程序必开）", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when {
                                    accessibilityServiceEnabled && accessibilityConnected ->
                                        "已开启且运行中 · 支付成功页自动抓金额（解决微信小程序与前台支付不弹通知）"
                                    accessibilityServiceEnabled ->
                                        "系统已勾选但未活跃（可在无障碍设置里关闭再重开）"
                                    else ->
                                        "未开启 · 仅读取微信/支付宝/TNG/中行支付成功页，不读聊天内容"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (accessibilityServiceEnabled && !accessibilityConnected) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        OutlinedButton(onClick = onOpenAccessibilitySettings) {
                            Text(if (accessibilityServiceEnabled) "去检查" else "去开启")
                        }
                    }

                    // 后台保活 / 无后台限制（防 OriginOS/国产 ROM 强杀通知监听与无障碍服务）
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "后台保活 / 无后台限制（防监听与无障碍掉线）",
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = if (batteryOptimizationIgnored) {
                                    "已允许忽略电池优化 · 建议再点右侧「应用信息」检查：耗电管理/电池 → 允许后台高耗电(无限制)、权限 → 自启动，并在多任务卡片下拉加锁。"
                                } else {
                                    "未开启电池无限制 · 国产系统（如 vivo OriginOS）在锁屏或低电量时会强杀后台，导致无障碍提示「此服务出现故障」。请依次点下方两项设置："
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (batteryOptimizationIgnored) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onRequestIgnoreBatteryOptimization,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (batteryOptimizationIgnored) "电池无限制(已开)" else "一键电池无限制")
                                }
                                OutlinedButton(
                                    onClick = onOpenAppDetailsSettings,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("应用信息(高耗电)")
                                }
                            }
                        }
                    }

                    // 通知监听诊断日志与微信防漏抓说明
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "通知监听实时诊断（已捕获 ${debugEntries.size} 条）",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(onClick = { showDebugLogPanel = !showDebugLogPanel }) {
                                    Text(if (showDebugLogPanel) "收起" else "展开排查")
                                }
                            }
                            Text(
                                text = "微信漏抓排查：请在微信「我→设置→消息通知」开启「通知显示消息详情」；若支付时微信在前台仅推送「微信支付凭证」(不含金额)，可随时展开下方日志核对真实文案。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (showDebugLogPanel) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "临时记录全部 App 通知（查包名模式）",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "若中行/TNG 使用了特殊版本包名，打开后触发一次通知即可看到真实包名与原文（仅存内存）",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = captureAllApps,
                                        onCheckedChange = { NotificationDebugStore.setCaptureAllApps(it) }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "记录支付 App 无障碍页面节点（排障模式）",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "仅监控微信/支付宝/TNG/中行，遇到未入账的支付结果页时记录页面类名与节点文字方便定位",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = traceAccessibilityNodes,
                                        onCheckedChange = { NotificationDebugStore.setTraceAccessibilityNodes(it) }
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            val logText = NotificationDebugStore.exportAsText()
                                            if (logText.isBlank()) {
                                                Toast.makeText(context, "暂无捕获日志", Toast.LENGTH_SHORT).show()
                                            } else {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("smart_ledger_notify_log", logText))
                                                Toast.makeText(context, "已复制最近通知诊断日志", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        enabled = debugEntries.isNotEmpty()
                                    ) {
                                        Text("复制日志")
                                    }
                                    TextButton(
                                        onClick = { NotificationDebugStore.clear() },
                                        enabled = debugEntries.isNotEmpty()
                                    ) {
                                        Text("清空日志")
                                    }
                                }

                                if (debugEntries.isEmpty()) {
                                    Text(
                                        text = "暂未收到微信/支付宝/TNG/中国银行的系统通知。触发一次支付通知后，这里会立即显示原文和解析结果。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    debugEntries.take(12).forEach { entry ->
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
                                                    text = "[${debugTimeFmt.format(Date(entry.timestampMs))}] ${entry.packageName}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                if (entry.title.isNotBlank()) {
                                                    Text(
                                                        text = "标题：${entry.title}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                                Text(
                                                    text = "正文：${entry.content}",
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                Text(
                                                    text = entry.outcome,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (entry.matched) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.error
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("农业银行信用卡短信采集（仅 95599）", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (smsPermissionGranted) {
                                    "已授权，仅采集农行消费短信（自动忽略退还/返现与其他银行），支持美元/日元/马币自动换算"
                                } else {
                                    "未授权，需授予短信读取权限（仅采农行短信）"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!smsPermissionGranted) {
                            OutlinedButton(onClick = onRequestSmsPermission) {
                                Text("去授权")
                            }
                        }
                    }

                    if (smsPermissionGranted) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "选择短信历史扫描范围（当前：${resolvedSmsRange.third}）",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SmsScanPreset.entries.forEach { preset ->
                                        FilterChip(
                                            selected = smsPreset == preset,
                                            onClick = { smsPreset = preset },
                                            label = { Text(preset.label) }
                                        )
                                    }
                                }
                                if (smsPreset == SmsScanPreset.CUSTOM) {
                                    val s = if (smsCustomStart <= smsCustomEnd) smsCustomStart else smsCustomEnd
                                    val e = if (smsCustomStart <= smsCustomEnd) smsCustomEnd else smsCustomStart
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { pickingSmsStart = true },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Column {
                                                Text("开始日期", style = MaterialTheme.typography.labelSmall)
                                                Text(s, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { pickingSmsEnd = true },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Column {
                                                Text("结束日期", style = MaterialTheme.typography.labelSmall)
                                                Text(e, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            onScanSmsRange(
                                                resolvedSmsRange.first,
                                                resolvedSmsRange.second,
                                                resolvedSmsRange.third
                                            )
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("扫描所选范围")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onResetAndRescanSmsRange(
                                                resolvedSmsRange.first,
                                                resolvedSmsRange.second,
                                                resolvedSmsRange.third
                                            )
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("清理旧短信并重扫")
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onPickBillFile,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("导入微信 / 支付宝账单 (Excel / CSV / ZIP)")
                    }
                    Text(
                        text = "已适配微信「用于个人对账」导出的 Excel (.xlsx) 及加密压缩包 (.zip)，选中加密包会自动弹窗输入微信解压密码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 3. 收款对象排除规则
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "收款对象排除规则（不计入统计）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "添加不想计入消费统计的收款对象（如家人转账、理财转入、报销商户等），添加后会自动同步重算历史账单。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickTemplates.forEach { tpl ->
                            AssistChip(
                                onClick = {
                                    onAddExclusionRule(
                                        tpl,
                                        ExclusionMatchType.CONTAINS,
                                        ExclusionAction.MARK_EXCLUDED,
                                        "常用快捷排除"
                                    )
                                },
                                label = { Text("+ $tpl") }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = patternInput,
                        onValueChange = { patternInput = it },
                        label = { Text("收款对象关键词 / 精确名 / 正则") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("备注（如：公司报销、家人互转，可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExclusionMatchType.entries.forEach { mt ->
                            FilterChip(
                                selected = matchType == mt,
                                onClick = { matchType = mt },
                                label = { Text(mt.displayName) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExclusionAction.entries.forEach { act ->
                            FilterChip(
                                selected = action == act,
                                onClick = { action = act },
                                label = { Text(act.displayName) }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (patternInput.isNotBlank()) {
                                onAddExclusionRule(patternInput, matchType, action, noteInput)
                                patternInput = ""
                                noteInput = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("添加忽略规则并应用")
                    }
                }
            }
        }

        if (state.exclusionRules.isNotEmpty()) {
            item {
                Text(
                    text = "已配置的忽略规则 (${state.exclusionRules.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            items(state.exclusionRules, key = { it.id }) { rule ->
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rule.pattern, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${rule.matchType.displayName} · ${rule.action.displayName}" +
                                    if (rule.note.isNotBlank()) " · ${rule.note}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { onToggleExclusionRule(rule) }
                        )
                        IconButton(onClick = { onDeleteExclusionRule(rule) }) {
                            Icon(Icons.Default.Delete, contentDescription = "删除规则")
                        }
                    }
                }
            }
        }

        // 4. 内置模拟采集测试
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "内置模拟采集测试",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "无需真实消费，点击即可模拟微信/支付宝/TNG/中国银行通知或农行 95599 人民币/马币短信，快速验证汇率折算与自动分类。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { onSimulateCapture("wechat") }) {
                            Text("模拟微信支付")
                        }
                        OutlinedButton(onClick = { onSimulateCapture("alipay") }) {
                            Text("模拟支付宝")
                        }
                        OutlinedButton(onClick = { onSimulateCapture("tng") }) {
                            Text("模拟 TNG 马币")
                        }
                        OutlinedButton(onClick = { onSimulateCapture("boc") }) {
                            Text("模拟中国银行")
                        }
                        OutlinedButton(onClick = { onSimulateCapture("abc_cny") }) {
                            Text("模拟农行人民币")
                        }
                        OutlinedButton(onClick = { onSimulateCapture("abc_myr") }) {
                            Text("模拟农行马币")
                        }
                    }
                }
            }
        }

        // 4.2 收款方固定分类规则
        if (state.categoryRules.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "收款方固定分类规则（${state.categoryRules.size}条）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "在流水详情或统计排行中批量贴标签并勾选「记住规则」后会自动保存，今后同收款方入账自动归类。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        state.categoryRules.forEach { rule ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rule.counterparty,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "固定分类：${rule.category.displayName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(onClick = { onDeleteCategoryRule(rule) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除固定分类规则")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4.5 账单数据管理与一键清空
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "账单数据管理",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "当前本地共有 ${state.allTransactions.size} 条记账流水" +
                            if (state.pendingDuplicates.isNotEmpty()) "，${state.pendingDuplicates.size} 条待确认重复项。" else "。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { showClearAllDialog = true },
                        enabled = state.allTransactions.isNotEmpty() || state.pendingDuplicates.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null)
                        Spacer(modifier = Modifier.height(0.dp))
                        Text("  一键删除全部记账记录")
                    }
                    Text(
                        text = "清空流水不会删除你的屏蔽规则、固定分类规则、汇率参数与月度预算设置。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 4.5 隐私与安全防护中心
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "隐私与安全防护",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("应用隐私锁（指纹 / 人脸 / 锁屏密码）", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when {
                                    securityState.appLockEnabled ->
                                        "已开启 · 启动及退到后台超 30 秒自动锁定账本，关闭前需二次验证"
                                    deviceSecureAvailable ->
                                        "未开启 · 开启后可防止他人翻看本地消费记录"
                                    else ->
                                        "当前手机未设置系统锁屏密码/指纹，请先在系统设置开启后再启用"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (securityState.appLockEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Switch(
                            checked = securityState.appLockEnabled,
                            onCheckedChange = { onToggleAppLock(it) }
                        )
                    }

                    if (securityState.appLockEnabled) {
                        OutlinedButton(
                            onClick = onLockAppNow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null)
                            Spacer(modifier = Modifier.height(0.dp))
                            Text("  立即锁定星记账")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("防截屏与多任务后台防偷窥", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (securityState.screenPrivacyEnabled) {
                                    "已开启 · 已禁止截屏录屏，切换后台卡片时自动遮挡账单画面"
                                } else {
                                    "关闭状态 · 开启后可防止恶意软件录屏或切后台暴露金额"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (securityState.screenPrivacyEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Switch(
                            checked = securityState.screenPrivacyEnabled,
                            onCheckedChange = { onToggleScreenPrivacy(it) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("诊断日志敏感信息自动脱敏", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (securityState.debugSanitizationEnabled) {
                                    "已开启（推荐）· 实时打码余额、银行卡号、手机号与邮箱，不留明文隐私"
                                } else {
                                    "已关闭 · 诊断日志将显示通知原文，仅建议临时排障使用"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (securityState.debugSanitizationEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        Switch(
                            checked = securityState.debugSanitizationEnabled,
                            onCheckedChange = { onToggleDebugSanitization(it) }
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "已默认生效的底层安全加固：",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "• 本地账本完全离线存储，禁止系统云备份与设备迁移带出数据",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "• 全链路强制公开 HTTPS + 拒绝用户抓包证书，拦截明文与内网重定向",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "• 自动更新三重校验：SHA-256 哈希 + 签名证书指纹一致 + 防旧版降级",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "• 账单导入防 XXE 外部实体注入 / Zip 压缩炸弹 / 路径穿越，正则防 ReDoS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 5. 应用版本与自动更新
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "应用版本与自动更新",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "当前版本：v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("启动时自动检测新版本", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "打开 App 时静默检查更新源，有新版再弹窗提醒",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoCheckInput,
                            onCheckedChange = {
                                autoCheckInput = it
                                onSaveUpdateSettings(updateSourceInput, it)
                            }
                        )
                    }

                    OutlinedTextField(
                        value = updateSourceInput,
                        onValueChange = { updateSourceInput = it },
                        label = { Text("更新源（GitHub 仓库 owner/repo 或 HTTPS version.json 地址）") },
                        placeholder = { Text("例：yarmurasame/smart-ledger 或 https://example.com/version.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (updateState.statusText.isNotBlank()) {
                        Text(
                            text = updateState.statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSaveUpdateSettings(updateSourceInput, autoCheckInput) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("保存更新源")
                        }
                        Button(
                            onClick = {
                                onSaveUpdateSettings(updateSourceInput, autoCheckInput)
                                onCheckUpdateNow()
                            },
                            enabled = !updateState.isChecking && !updateState.isDownloading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (updateState.isChecking) "检测中..." else "立即检查更新")
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    if (pickingSmsStart) {
        LedgerSingleDatePickerDialog(
            initialDate = smsCustomStart,
            title = "选择短信扫描开始日期",
            onDismiss = { pickingSmsStart = false },
            onConfirm = { picked ->
                smsCustomStart = picked
                pickingSmsStart = false
            }
        )
    }

    if (pickingSmsEnd) {
        LedgerSingleDatePickerDialog(
            initialDate = smsCustomEnd,
            title = "选择短信扫描结束日期",
            onDismiss = { pickingSmsEnd = false },
            onConfirm = { picked ->
                smsCustomEnd = picked
                pickingSmsEnd = false
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("一键清空全部记账记录？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "将永久删除全部 ${state.allTransactions.size} 条记账流水" +
                            if (state.pendingDuplicates.isNotEmpty()) "及 ${state.pendingDuplicates.size} 条待确认重复记录，删除后无法恢复。" else "，删除后无法恢复。"
                    )
                    Text(
                        text = "你的屏蔽规则、月度预算、汇率与更新源设置将被保留。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteAllTransactions()
                        showClearAllDialog = false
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
                TextButton(onClick = { showClearAllDialog = false }) { Text("取消") }
            }
        )
    }
}
