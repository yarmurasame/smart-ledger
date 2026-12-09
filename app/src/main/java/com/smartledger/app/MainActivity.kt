package com.smartledger.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartledger.app.service.PaymentAccessibilityService
import com.smartledger.app.ui.LedgerViewModel
import com.smartledger.app.ui.screens.RulesAndSettingsScreen
import com.smartledger.app.ui.screens.StatsScreen
import com.smartledger.app.ui.screens.TransactionsScreen
import com.smartledger.app.ui.theme.SmartLedgerTheme

class MainActivity : ComponentActivity() {
    private val viewModel: LedgerViewModel by viewModels {
        LedgerViewModel.Factory((application as SmartLedgerApp).repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SmartLedgerTheme {
                SmartLedgerRoot(viewModel = viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartLedgerRoot(viewModel: LedgerViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingPasswordRequest by viewModel.pendingPasswordRequest.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val exchangeRateState by viewModel.exchangeRateState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var currentTab by rememberSaveable { mutableIntStateOf(0) }

    var notificationAccessEnabled by remember { mutableStateOf(isNotificationListenerEnabled(context)) }
    var accessibilityEnabled by remember { mutableStateOf(PaymentAccessibilityService.isEnabledInSettings(context)) }
    var ignoringBatteryOpt by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var smsGranted by remember { mutableStateOf(hasSmsPermissions(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAccessEnabled = isNotificationListenerEnabled(context)
                accessibilityEnabled = PaymentAccessibilityService.isEnabledInSettings(context)
                ignoringBatteryOpt = isIgnoringBatteryOptimizations(context)
                smsGranted = hasSmsPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.initUpdateSettings(context)
        viewModel.toastMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        smsGranted = result[Manifest.permission.READ_SMS] == true &&
            result[Manifest.permission.RECEIVE_SMS] == true
    }

    val billFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveFileName(context, uri) ?: "bill.csv"
            viewModel.importBillUri(context, uri, fileName)
        }
    }

    val tabs = listOf(
        Triple("流水", Icons.AutoMirrored.Filled.ReceiptLong, "星记账 · 账单流水"),
        Triple("统计", Icons.Default.BarChart, "星记账 · 统计与预算"),
        Triple("采集与排除", Icons.Default.Tune, "星记账 · 采集与排除规则")
    )

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(tabs[currentTab].third) })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, (label, icon, _) ->
                    NavigationBarItem(
                        selected = currentTab == index,
                        onClick = { currentTab = index },
                        icon = {
                            if (index == 0 && uiState.pendingDuplicates.isNotEmpty()) {
                                BadgedBox(
                                    badge = {
                                        Badge { Text(uiState.pendingDuplicates.size.toString()) }
                                    }
                                ) {
                                    Icon(icon, contentDescription = label)
                                }
                            } else {
                                Icon(icon, contentDescription = label)
                            }
                        },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                0 -> TransactionsScreen(
                    state = uiState,
                    exchangeRates = exchangeRateState.snapshot,
                    onSetDateScopeMode = viewModel::setDateScopeMode,
                    onShiftPeriod = viewModel::shiftPeriod,
                    onSelectMonth = viewModel::selectMonth,
                    onSelectSingleDate = viewModel::selectSingleDate,
                    onSelectDateRange = viewModel::selectDateRange,
                    onSearchChange = viewModel::updateSearchQuery,
                    onTypeFilterChange = viewModel::updateTypeFilter,
                    onToggleSourceFilter = viewModel::toggleSourceFilter,
                    onClearSourceFilters = viewModel::clearSourceFilters,
                    onToggleSourceFilterMode = viewModel::toggleSourceFilterMode,
                    onToggleCategoryFilter = viewModel::toggleCategoryFilter,
                    onClearCategoryFilters = viewModel::clearCategoryFilters,
                    onToggleCategoryFilterMode = viewModel::toggleCategoryFilterMode,
                    onToggleHideExcluded = viewModel::toggleHideExcluded,
                    onAddManual = viewModel::addManualTransaction,
                    onToggleExcluded = viewModel::toggleTransactionExcluded,
                    onExcludeCounterpartyRule = viewModel::excludeCounterpartyByRule,
                    onUnblockCounterpartyRule = viewModel::unblockCounterpartyByRule,
                    onUpdateCategory = viewModel::updateTransactionCategory,
                    onApplyCategoryToCounterparty = viewModel::applyCategoryToCounterparty,
                    onDelete = viewModel::deleteTransaction,
                    onDeleteBatch = viewModel::deleteTransactions,
                    onDeleteAll = viewModel::deleteAllTransactions,
                    onApprovePendingDuplicate = viewModel::approvePendingDuplicate,
                    onDismissPendingDuplicate = viewModel::dismissPendingDuplicate,
                    onApproveAllPendingDuplicates = viewModel::approveAllPendingDuplicates,
                    onDismissAllPendingDuplicates = viewModel::dismissAllPendingDuplicates
                )

                1 -> StatsScreen(
                    state = uiState,
                    onSetDateScopeMode = viewModel::setDateScopeMode,
                    onSelectSingleDate = viewModel::selectSingleDate,
                    onSelectDateRange = viewModel::selectDateRange,
                    onSaveBudget = viewModel::saveBudget,
                    onJumpToMonth = { ym ->
                        viewModel.selectMonth(ym)
                        currentTab = 0
                    },
                    onJumpToDate = { dateStr ->
                        viewModel.selectSingleDate(dateStr)
                        currentTab = 0
                    },
                    onApplyCategoryToCounterparty = viewModel::applyCategoryToCounterparty
                )

                2 -> RulesAndSettingsScreen(
                    state = uiState,
                    exchangeRateState = exchangeRateState,
                    updateState = updateState,
                    notificationAccessEnabled = notificationAccessEnabled,
                    accessibilityServiceEnabled = accessibilityEnabled,
                    batteryOptimizationIgnored = ignoringBatteryOpt,
                    smsPermissionGranted = smsGranted,
                    onOpenNotificationSettings = {
                        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(intent) }
                    },
                    onOpenAccessibilitySettings = {
                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(intent) }
                    },
                    onRequestIgnoreBatteryOptimization = {
                        openBatteryOptimizationSettings(context)
                    },
                    onOpenAppDetailsSettings = {
                        openAppDetailsSettings(context)
                    },
                    onRequestSmsPermission = {
                        val perms = buildList {
                            add(Manifest.permission.RECEIVE_SMS)
                            add(Manifest.permission.READ_SMS)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        smsPermissionLauncher.launch(perms)
                    },
                    onScanSmsRange = { start, end, label ->
                        viewModel.scanSmsRange(context, start, end, label)
                    },
                    onResetAndRescanSmsRange = { start, end, label ->
                        viewModel.resetAndRescanSmsRange(context, start, end, label)
                    },
                    onPickBillFile = {
                        billFileLauncher.launch(
                            arrayOf(
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "application/vnd.ms-excel",
                                "application/zip",
                                "application/x-zip-compressed",
                                "text/csv",
                                "text/comma-separated-values",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    onRefreshExchangeRates = { viewModel.refreshExchangeRates(context) },
                    onSaveCustomExchangeRates = { usd, jpy, myr ->
                        viewModel.saveCustomExchangeRates(context, usd, jpy, myr)
                    },
                    onAddExclusionRule = viewModel::addExclusionRule,
                    onToggleExclusionRule = viewModel::toggleExclusionRule,
                    onDeleteExclusionRule = viewModel::deleteExclusionRule,
                    onDeleteCategoryRule = viewModel::deleteCategoryRule,
                    onSimulateCapture = viewModel::simulateSampleCapture,
                    onDeleteAllTransactions = viewModel::deleteAllTransactions,
                    onSaveUpdateSettings = { source, autoCheck ->
                        viewModel.saveUpdateSettings(context, source, autoCheck)
                    },
                    onCheckUpdateNow = { viewModel.checkForUpdate(context, manual = true) }
                )
            }
        }
    }

    // 微信 / 支付宝加密账单 ZIP 密码输入弹窗
    val pwdReq = pendingPasswordRequest
    if (pwdReq != null) {
        var passwordInput by remember(pwdReq) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = viewModel::dismissPasswordRequest,
            title = { Text("输入账单解压密码") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "文件「${pwdReq.displayName}」已加密，请输入微信/支付宝发送的解压密码（通常为 6 位数字）：",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (pwdReq.wrongPassword) {
                        Text(
                            text = "密码错误，请核对微信服务通知中的解压密码后重试。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("解压密码") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (passwordInput.isNotBlank()) {
                            viewModel.importBillUri(context, pwdReq.uri, pwdReq.displayName, passwordInput.trim())
                        }
                    }
                ) { Text("解密并导入") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissPasswordRequest) { Text("取消") }
            }
        )
    }

    // App 自动更新弹窗（含下载进度与一键安装）
    val updateInfo = updateState.availableUpdate
    if (updateInfo != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateDialog,
            title = { Text("发现新版本 v${updateInfo.versionName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = updateInfo.releaseNotes,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (updateState.isDownloading) {
                        if (updateState.downloadProgress >= 0f) {
                            LinearProgressIndicator(
                                progress = { updateState.downloadProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "正在下载安装包：${(updateState.downloadProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "正在下载安装包...",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else if (updateState.downloadedApk != null) {
                        Text(
                            text = "安装包已下载完成，点击「立即安装」即可升级。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {
                when {
                    updateState.isDownloading -> {
                        TextButton(onClick = {}, enabled = false) { Text("下载中...") }
                    }
                    updateState.downloadedApk != null -> {
                        TextButton(onClick = { viewModel.installDownloadedApk(context) }) {
                            Text("立即安装")
                        }
                    }
                    else -> {
                        TextButton(onClick = { viewModel.downloadAndInstallUpdate(context) }) {
                            Text("下载并更新")
                        }
                    }
                }
            },
            dismissButton = {
                if (!updateState.isDownloading) {
                    TextButton(onClick = viewModel::dismissUpdateDialog) { Text("稍后再说") }
                }
            }
        )
    }
}

private fun isNotificationListenerEnabled(context: android.content.Context): Boolean {
    return NotificationManagerCompat.getEnabledListenerPackages(context)
        .contains(context.packageName)
}

private fun isIgnoringBatteryOptimizations(context: android.content.Context): Boolean {
    return try {
        val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    } catch (_: Throwable) {
        false
    }
}

private fun openBatteryOptimizationSettings(context: android.content.Context) {
    val requestIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(requestIntent) }.isSuccess) return

    val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(listIntent) }.isSuccess) return

    openAppDetailsSettings(context)
}

private fun openAppDetailsSettings(context: android.content.Context) {
    val detailIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(detailIntent) }
}

private fun hasSmsPermissions(context: android.content.Context): Boolean {
    val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
        PackageManager.PERMISSION_GRANTED
    val receive = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
        PackageManager.PERMISSION_GRANTED
    return read && receive
}

private fun resolveFileName(context: android.content.Context, uri: Uri): String? {
    val cursor: Cursor? = context.contentResolver.query(uri, null, null, null, null)
    return cursor?.use {
        val nameIdx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIdx >= 0 && it.moveToFirst()) it.getString(nameIdx) else null
    }
}
