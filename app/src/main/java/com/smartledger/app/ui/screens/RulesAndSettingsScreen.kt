package com.smartledger.app.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartledger.app.BuildConfig
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.security.SecurityAuditReport
import com.smartledger.app.security.SecurityAuditor
import com.smartledger.app.security.SecurityCheckLevel
import com.smartledger.app.security.SecuritySettingsSnapshot
import com.smartledger.app.service.NotificationDebugStore
import com.smartledger.app.ui.AppSection
import com.smartledger.app.ui.ExchangeRateUiState
import com.smartledger.app.ui.LedgerUiState
import com.smartledger.app.ui.SectionGroup
import com.smartledger.app.ui.SectionVisibilityState
import com.smartledger.app.ui.UpdateUiState
import com.smartledger.app.ui.components.LedgerSingleDatePickerDialog
import com.smartledger.app.ui.currentDateString
import com.smartledger.app.ui.dateDaysAgoString
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    sectionState: SectionVisibilityState,
    onOpenSectionPrefs: () -> Unit,
    exchangeRateState: ExchangeRateUiState,
    updateState: UpdateUiState,
    securityState: SecuritySettingsSnapshot,
    deviceSecureAvailable: Boolean,
    notificationAccessEnabled: Boolean,
    accessibilityServiceEnabled: Boolean,
    batteryOptimizationIgnored: Boolean,
    smsPermissionGranted: Boolean,
    postNotificationGranted: Boolean,
    onRequestPostNotificationPermission: () -> Unit,
    onToggleSkipWeChatAccessibility: (Boolean) -> Unit,
    onToggleRecordPopup: (Boolean) -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onLockAppNow: () -> Unit,
    onToggleScreenPrivacy: (Boolean) -> Unit,
    onToggleDebugSanitization: (Boolean) -> Unit,
    onToggleMinimalRawStorage: (Boolean) -> Unit,
    onHardenHistoricalRawTexts: () -> Unit,
    onPurgeHistoricalRawTexts: () -> Unit,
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
    onExportEncryptedBackup: () -> Unit,
    onImportEncryptedBackup: () -> Unit,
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
    var showPurgeRawConfirmDialog by remember { mutableStateOf(false) }
    var showAuditDetails by remember { mutableStateOf(false) }
    var auditRefreshNonce by remember { mutableStateOf(0) }

    // 板块折叠状态（默认仅展开「采集与导入」，其余紧凑折叠，点击即展开）
    var expandedSections by remember { mutableStateOf(setOf(AppSection.MORE_CAPTURE_IMPORT)) }
    var showMoreHiddenDrawer by remember { mutableStateOf(false) }

    // 「采集与导入」内层子面板折叠状态
    var showBatteryKeepAlivePanel by remember { mutableStateOf(!batteryOptimizationIgnored) }
    var showSmsScannerPanel by remember { mutableStateOf(false) }
    var showDebugLogPanel by remember { mutableStateOf(false) }
    var showCustomRatesPanel by remember { mutableStateOf(false) }

    val visibleMoreSections = remember(sectionState) {
        sectionState.visibleInGroup(SectionGroup.MORE)
    }
    val hiddenMoreSections = remember(sectionState) {
        sectionState.hiddenInGroup(SectionGroup.MORE)
    }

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

    fun toggleSectionExpanded(section: AppSection) {
        expandedSections = if (section in expandedSections) {
            expandedSections - section
        } else {
            expandedSections + section
        }
    }

    @Composable
    fun renderMoreSection(section: AppSection) {
        val expanded = section in expandedSections
        when (section) {
            AppSection.MORE_CAPTURE_IMPORT -> {
                val captureSummary = buildString {
                    append(if (notificationAccessEnabled && listenerConnected) "通知已连" else "通知待检查")
                    append(" · ")
                    append(if (accessibilityServiceEnabled && accessibilityConnected) "无障碍已连" else "无障碍未连")
                    append(" · ")
                    append(if (smsPermissionGranted) "农行短信已授" else "短信未授")
                }
                CollapsibleMoreCard(
                    title = "自动采集与账单导入",
                    subtitle = captureSummary,
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("微信 / 支付宝 / TNG / MAE / 中行通知监听", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = when {
                                        notificationAccessEnabled && listenerConnected ->
                                            "运行中 · 自动监听支付与外币折算（MAE 仅用通知监听，不触碰无障碍）"
                                        notificationAccessEnabled ->
                                            "已授权但未连接（可关闭再重开通知权限）"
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
                                Text("无障碍支付结果页记账（可选）", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = when {
                                        accessibilityServiceEnabled && accessibilityConnected ->
                                            "运行中 · 自动抓取支付成功页（密码/确认页已自动跳过）"
                                        accessibilityServiceEnabled ->
                                            "已勾选但未活跃（在无障碍里关开一次即可）"
                                        else ->
                                            "未开启 · 仅需通知监听与短信即可安全记账"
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

                        // 防微信风控开关：跳过微信侧无障碍读屏
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "跳过微信无障碍读屏（防微信风险交易提醒）",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (securityState.skipWeChatAccessibility) {
                                            "已开启避让 · 微信仅走通知监听，不再读微信窗口；如微信仍弹风险提醒，请在系统无障碍里彻底关闭星记账"
                                        } else {
                                            "未避让 · 微信支付风控可能会把第三方无障碍误判为远控风险并弹提示"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (securityState.skipWeChatAccessibility) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = securityState.skipWeChatAccessibility,
                                    onCheckedChange = onToggleSkipWeChatAccessibility
                                )
                            }
                        }

                        // 记账成功简短提示通知（4.5秒自动消失）
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "入账简短提示通知（自动消失）",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = when {
                                            !postNotificationGranted ->
                                                "未授予通知权限 · 授权后每记一笔自动弹出 4.5 秒静默横幅并自动消失"
                                            securityState.recordPopupEnabled ->
                                                "已开启 · 每记录一笔静默弹出简短通知，约 4.5 秒后自动消失（批量导入不刷屏）"
                                            else ->
                                                "已关闭 · 记账后不再弹出顶部通知"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (!postNotificationGranted) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (!postNotificationGranted) {
                                    OutlinedButton(onClick = onRequestPostNotificationPermission) {
                                        Text("去授权")
                                    }
                                } else {
                                    Switch(
                                        checked = securityState.recordPopupEnabled,
                                        onCheckedChange = onToggleRecordPopup
                                    )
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
                                        "已授权 · 支持外币折算，自动忽略退还与返现"
                                    } else {
                                        "未授权 · 仅采集农行消费短信"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!smsPermissionGranted) {
                                OutlinedButton(onClick = onRequestSmsPermission) {
                                    Text("去授权")
                                }
                            } else {
                                TextButton(onClick = { showSmsScannerPanel = !showSmsScannerPanel }) {
                                    Text(if (showSmsScannerPanel) "收起扫描" else "历史扫描")
                                }
                            }
                        }

                        // 子折叠 1：农行历史短信扫描
                        AnimatedVisibility(visible = smsPermissionGranted && showSmsScannerPanel) {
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

                        // 子折叠 2：后台保活设置
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showBatteryKeepAlivePanel = !showBatteryKeepAlivePanel },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (batteryOptimizationIgnored) {
                                            "后台保活：已忽略电池优化"
                                        } else {
                                            "后台保活：未开启电池无限制（建议设置）"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (batteryOptimizationIgnored) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = if (showBatteryKeepAlivePanel) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null
                                    )
                                }
                                AnimatedVisibility(visible = showBatteryKeepAlivePanel) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "国产系统在锁屏或低电量时可能强杀后台服务。建议依次点下方两项开启电池无限制、允许后台高耗电与自启动。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                            }
                        }

                        // 子折叠 3：实时诊断日志
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showDebugLogPanel = !showDebugLogPanel },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "通知与无障碍实时诊断（${debugEntries.size} 条）",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = if (showDebugLogPanel) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null
                                    )
                                }
                                AnimatedVisibility(visible = showDebugLogPanel) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                                    text = "仅存内存，方便定位特殊版本银行/钱包包名",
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
                                                    text = "仅监控微信/支付宝/TNG/中行支付页面",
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
                                                        copySensitiveTextWithAutoClear(
                                                            context = context,
                                                            label = "smart_ledger_notify_log",
                                                            text = logText
                                                        )
                                                        Toast.makeText(
                                                            context,
                                                            "已安全复制日志（已隐藏系统预览，60 秒后自动清空剪贴板）",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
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
                                                text = "暂未收到支付通知。触发一次支付后这里会实时显示原文和解析结果。",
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
                        }
                    }
                }
            }

            AppSection.MORE_EXCHANGE_RATE -> {
                val rateSubtitle = "1 USD=¥${"%.2f".format(snap.usdToCny)} · 1 MYR=¥${"%.2f".format(snap.myrToCny)} · 100 JPY=¥${"%.2f".format(snap.jpyToCny * 100)}"
                CollapsibleMoreCard(
                    title = "汇率转化（美元 / 日元 / 马币）",
                    subtitle = rateSubtitle,
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "当前来源：${snap.updatedAtText} · 自动作用于外币记账与农行短信折算。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showCustomRatesPanel = !showCustomRatesPanel },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (showCustomRatesPanel) "收起手动参数" else "手动调整汇率")
                            }
                            Button(
                                onClick = onRefreshExchangeRates,
                                enabled = !exchangeRateState.isRefreshing,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (exchangeRateState.isRefreshing) "刷新中..." else "联网刷新汇率")
                            }
                        }

                        AnimatedVisibility(visible = showCustomRatesPanel) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                Button(
                                    onClick = {
                                        val u = usdRateInput.trim().toDoubleOrNull() ?: 0.0
                                        val j100 = jpy100RateInput.trim().toDoubleOrNull() ?: 0.0
                                        val m = myrRateInput.trim().toDoubleOrNull() ?: 0.0
                                        onSaveCustomExchangeRates(u, j100 / 100.0, m)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("保存手动汇率")
                                }
                            }
                        }
                    }
                }
            }

            AppSection.MORE_EXCLUSION_RULES -> {
                val rulesSubtitle = "排除规则 ${state.exclusionRules.size} 条 · 固定分类 ${state.categoryRules.size} 条"
                CollapsibleMoreCard(
                    title = "收款对象排除与固定分类规则",
                    subtitle = rulesSubtitle,
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "添加不想计入统计的收款对象（如家人转账、理财转入、报销等），保存后自动重算历史账单。",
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

                        if (state.exclusionRules.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                text = "已配置的忽略规则 (${state.exclusionRules.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            state.exclusionRules.forEach { rule ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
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

                        if (state.categoryRules.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                text = "收款方固定分类规则 (${state.categoryRules.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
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
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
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

            AppSection.MORE_PRIVACY_SECURITY -> {
                val auditReport by produceState<SecurityAuditReport?>(
                    initialValue = null,
                    securityState,
                    updateState.updateSource,
                    captureAllApps,
                    traceAccessibilityNodes,
                    auditRefreshNonce
                ) {
                    value = withContext(Dispatchers.IO) {
                        SecurityAuditor.runAudit(context, securityState, updateState.updateSource)
                    }
                }
                val secSummary = buildString {
                    if (auditReport != null) {
                        append("安全分 ${auditReport!!.score}/100")
                        if (auditReport!!.riskCount > 0) append(" · ${auditReport!!.riskCount} 项风险")
                        append(" · ")
                    }
                    append(if (securityState.appLockEnabled) "隐私锁已开" else "隐私锁未开")
                }
                CollapsibleMoreCard(
                    title = "隐私与安全防护",
                    subtitle = secSummary,
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // 1. 实时本地安全体检看板（后台 IO 线程异步计算，不阻塞滑动）
                        val report = auditReport
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showAuditDetails = !showAuditDetails },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (report != null) {
                                                "本地安全体检：${report.score} / 100 分"
                                            } else {
                                                "本地安全体检：检测中..."
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = when {
                                                report == null -> "正在后台核查设备环境与安全项"
                                                report.riskCount > 0 ->
                                                    "发现 ${report.riskCount} 项高风险、${report.warnCount} 项建议，点击展开查看"
                                                report.warnCount > 0 ->
                                                    "无高风险项 · ${report.warnCount} 项可进一步加固，点击展开查看"
                                                else ->
                                                    "全部 7 项本地环境与防护指标已达标"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (report != null && report.riskCount > 0) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(onClick = {
                                            auditRefreshNonce++
                                            showAuditDetails = true
                                        }) {
                                            Text("复检")
                                        }
                                        Icon(
                                            imageVector = if (showAuditDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null
                                        )
                                    }
                                }
                                AnimatedVisibility(visible = showAuditDetails && report != null) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        report?.items.orEmpty().forEach { item ->
                                            val tagColor = when (item.level) {
                                                SecurityCheckLevel.PASS -> Color(0xFF4CAF50)
                                                SecurityCheckLevel.WARN -> Color(0xFFFFA000)
                                                SecurityCheckLevel.RISK -> MaterialTheme.colorScheme.error
                                            }
                                            val tagText = when (item.level) {
                                                SecurityCheckLevel.PASS -> "通过"
                                                SecurityCheckLevel.WARN -> "建议"
                                                SecurityCheckLevel.RISK -> "风险"
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                Text(
                                                    text = "[$tagText]",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = tagColor
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = item.title,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Text(
                                                        text = item.detail,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                Text("应用隐私锁（指纹 / 人脸 / 锁屏密码）", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = when {
                                        securityState.appLockEnabled ->
                                            "已开启 · 后台超 30 秒自动锁定，清空账单/改更新源/关脱敏均需二次验证"
                                        deviceSecureAvailable ->
                                            "未开启 · 开启后可防止他人翻看本地消费记录"
                                        else ->
                                            "请先在系统设置开启锁屏密码/指纹"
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
                                        "已开启 · 已禁止截屏录屏并遮挡多任务卡片"
                                    } else {
                                        "关闭状态 · 开启后可防止恶意录屏暴露金额"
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
                                Text("极简存储：不留原始短信与通知原文", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = if (securityState.minimalRawStorageEnabled) {
                                        "已开启 · 仅保存金额/商户/时间/分类，绝不落盘原始短信或通知文本"
                                    } else {
                                        "关闭状态 · 新入账原文将先脱敏再用 Keystore AES-256-GCM 硬件密钥加密"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (securityState.minimalRawStorageEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Switch(
                                checked = securityState.minimalRawStorageEnabled,
                                onCheckedChange = onToggleMinimalRawStorage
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
                                        "已开启（推荐）· 自动打码余额/验证码/卡号/手机号/身份证"
                                    } else {
                                        "已关闭 · 仅建议短时排障使用"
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onHardenHistoricalRawTexts,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("加密历史原文")
                            }
                            OutlinedButton(
                                onClick = { showPurgeRawConfirmDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("清空历史原文")
                            }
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "已默认生效的底层安全加固",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = "• 硬件级 Keystore AES-256-GCM 加密原始文本；纯离线禁云备份/迁移\n" +
                                        "• 防悬浮窗点击劫持（Tapjacking）；剪贴板敏感标记 + 60 秒自动清空\n" +
                                        "• 更新强制 SHA-256 + GitHub 官方域锁 + 同签名指纹 + 防降级\n" +
                                        "• 全链路公开 HTTPS 拒抓包证书 + 防 SSRF 变形；排障开关 10 分钟自动复原",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            AppSection.MORE_APP_UPDATE -> {
                val updateSub = if (updateState.statusText.isNotBlank()) {
                    "当前 v${BuildConfig.VERSION_NAME} · ${updateState.statusText}"
                } else {
                    "当前版本 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
                }
                CollapsibleMoreCard(
                    title = "应用版本与自动更新",
                    subtitle = updateSub,
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                            label = { Text("更新源（GitHub 仓库 owner/repo 或 HTTPS 地址）") },
                            placeholder = { Text("例：yarmurasame/smart-ledger") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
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

            AppSection.MORE_DATA_MANAGE -> {
                val dataSub = "本地共 ${state.allTransactions.size} 条流水 · 支持加密备份与跨机一键恢复"
                CollapsibleMoreCard(
                    title = "本地加密备份与数据管理",
                    subtitle = dataSub,
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "加密备份使用 PBKDF2 + AES-256-GCM 独立口令加密，完整保存全部流水、手动记账、排除规则、固定分类规则与月度预算。建议保存到手机「下载」或「文档」目录，卸载重装或换新手机均可一键原样恢复。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onExportEncryptedBackup,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("导出加密备份")
                            }
                            OutlinedButton(
                                onClick = onImportEncryptedBackup,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("从备份一键恢复")
                            }
                        }
                        HorizontalDivider()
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

            AppSection.MORE_SIMULATOR -> {
                CollapsibleMoreCard(
                    title = "内置模拟采集测试",
                    subtitle = "一键模拟微信 / 支付宝 / TNG / MAE / 中行 / 农行短信",
                    expanded = expanded,
                    onToggle = { toggleSectionExpanded(section) }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "无需真实消费，点击即可快速验证汇率折算、分类匹配与防重逻辑。",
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
                            OutlinedButton(onClick = { onSimulateCapture("mae") }) {
                                Text("模拟 MAE 马币")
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

            else -> Unit
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(modifier = Modifier.height(6.dp)) }

        // 顶部快捷偏好入口条
        item(key = "more_prefs_banner") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenSectionPrefs),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DashboardCustomize,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "自定义显示板块（偏好设置）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "当前已显示 ${visibleMoreSections.size}/${AppSection.byGroup(SectionGroup.MORE).size} 项 · 点击自由增减统计与更多板块",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = "设置",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 主显区：用户已选择的常用板块
        visibleMoreSections.forEach { section ->
            item(key = section.key) {
                renderMoreSection(section)
            }
        }

        // 底部归类区：未置顶的低频工具收纳进「更多工具与设置」
        if (hiddenMoreSections.isNotEmpty()) {
            item(key = "more_hidden_drawer") {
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
                                .clickable { showMoreHiddenDrawer = !showMoreHiddenDrawer },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "更多工具与设置（${hiddenMoreSections.size} 项已归类）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = hiddenMoreSections.joinToString(" · ") { it.title },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = onOpenSectionPrefs) {
                                    Text("管理")
                                }
                                Icon(
                                    imageVector = if (showMoreHiddenDrawer) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (showMoreHiddenDrawer) "收起" else "展开"
                                )
                            }
                        }

                        AnimatedVisibility(visible = showMoreHiddenDrawer) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                hiddenMoreSections.forEach { section ->
                                    renderMoreSection(section)
                                }
                            }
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

    if (showPurgeRawConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showPurgeRawConfirmDialog = false },
            title = { Text("清空全部历史原始原文？") },
            text = {
                Text("将彻底清除本地所有账单中的原始短信与通知文本，仅保留金额、商户、时间、分类与备注，不影响任何记账统计。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onPurgeHistoricalRawTexts()
                        showPurgeRawConfirmDialog = false
                    }
                ) {
                    Text("确认清空原文")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPurgeRawConfirmDialog = false }) { Text("取消") }
            }
        )
    }
}

private val clipboardClearHandler = Handler(Looper.getMainLooper())
private var pendingClipboardClearTask: Runnable? = null

private fun copySensitiveTextWithAutoClear(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, text).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
    }
    cm.setPrimaryClip(clip)

    pendingClipboardClearTask?.let { clipboardClearHandler.removeCallbacks(it) }
    val appCtx = context.applicationContext
    val task = Runnable {
        runCatching {
            val manager = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching
            val currentLabel = manager.primaryClipDescription?.label?.toString()
            if (currentLabel == label) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    manager.clearPrimaryClip()
                } else {
                    manager.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
    }
    pendingClipboardClearTask = task
    clipboardClearHandler.postDelayed(task, 60_000L)
}

@Composable
private fun CollapsibleMoreCard(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggle),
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
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    content()
                }
            }
        }
    }
}
