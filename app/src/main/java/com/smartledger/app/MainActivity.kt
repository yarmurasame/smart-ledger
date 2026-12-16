package com.smartledger.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartledger.app.security.AppLockAuthenticator
import com.smartledger.app.security.EncryptedBackupManager
import com.smartledger.app.security.SecurityPreferences
import com.smartledger.app.security.SensitiveFieldCipher
import com.smartledger.app.service.NotificationDebugStore
import com.smartledger.app.service.PaymentAccessibilityService
import com.smartledger.app.ui.LedgerViewModel
import com.smartledger.app.ui.SectionGroup
import com.smartledger.app.ui.SectionPreferences
import com.smartledger.app.ui.components.SectionPreferencesDialog
import com.smartledger.app.ui.screens.RulesAndSettingsScreen
import com.smartledger.app.ui.screens.StatsScreen
import com.smartledger.app.ui.screens.TransactionsScreen
import com.smartledger.app.ui.theme.SmartLedgerTheme
import com.smartledger.app.update.AppUpdateManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: LedgerViewModel by viewModels {
        LedgerViewModel.Factory((application as SmartLedgerApp).repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SectionPreferences.init(this)
        // 防点击劫持（Tapjacking）：窗口被其他悬浮窗遮挡时自动拒绝触摸事件
        window.decorView.filterTouchesWhenObscured = true
        applyScreenPrivacyFlag(SecurityPreferences.isScreenPrivacyEnabled(this))
        setContent {
            SmartLedgerTheme {
                SmartLedgerRoot(
                    viewModel = viewModel,
                    onScreenPrivacyChanged = { enabled -> applyScreenPrivacyFlag(enabled) }
                )
            }
        }
    }

    private fun applyScreenPrivacyFlag(enabled: Boolean) {
        if (enabled) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartLedgerRoot(
    viewModel: LedgerViewModel,
    onScreenPrivacyChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingPasswordRequest by viewModel.pendingPasswordRequest.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val exchangeRateState by viewModel.exchangeRateState.collectAsStateWithLifecycle()
    val securityState by SecurityPreferences.state.collectAsStateWithLifecycle()
    val sectionState by SectionPreferences.state.collectAsStateWithLifecycle()
    var sectionPrefsDialogGroup by remember { mutableStateOf<SectionGroup?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val tabs = remember {
        listOf(
            Triple("流水", Icons.AutoMirrored.Filled.ReceiptLong, "星记账 · 账单流水"),
            Triple("统计", Icons.Default.BarChart, "星记账 · 统计与预算"),
            Triple("更多", Icons.Default.Tune, "星记账 · 更多与设置")
        )
    }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { tabs.size })

    var notificationAccessEnabled by remember { mutableStateOf(isNotificationListenerEnabled(context)) }
    var accessibilityEnabled by remember { mutableStateOf(PaymentAccessibilityService.isEnabledInSettings(context)) }
    var ignoringBatteryOpt by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var smsGranted by remember { mutableStateOf(hasSmsPermissions(context)) }
    var postNotificationGranted by remember { mutableStateOf(hasPostNotificationPermission(context)) }

    // 应用隐私锁状态（冷启动锁定 + 后台超时 30s 自动锁定）
    var isAppLocked by rememberSaveable { mutableStateOf(SecurityPreferences.isAppLockEnabled(context)) }
    var backgroundedAtMs by remember { mutableLongStateOf(0L) }
    var lockErrorText by remember { mutableStateOf("") }
    var pendingAuthAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val deviceCredentialLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val action = pendingAuthAction
        pendingAuthAction = null
        if (result.resultCode == Activity.RESULT_OK) {
            lockErrorText = ""
            action?.invoke()
        } else {
            lockErrorText = "身份验证未通过或已取消"
        }
    }

    fun triggerAuth(
        title: String,
        subtitle: String,
        onVerified: () -> Unit
    ) {
        lockErrorText = ""
        AppLockAuthenticator.authenticate(
            context = context,
            title = title,
            subtitle = subtitle,
            launchFallbackIntent = { intent ->
                pendingAuthAction = onVerified
                deviceCredentialLauncher.launch(intent)
            },
            onSuccess = {
                lockErrorText = ""
                onVerified()
            },
            onError = { msg ->
                lockErrorText = msg
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        )
    }

    /**
     * 高危敏感操作二次验证护盾：已开启应用隐私锁时，要求先通过指纹/锁屏认证再执行。
     */
    fun runSensitiveAction(
        title: String,
        subtitle: String,
        action: () -> Unit
    ) {
        if (securityState.appLockEnabled && AppLockAuthenticator.isDeviceSecure(context)) {
            triggerAuth(title = title, subtitle = subtitle, onVerified = action)
        } else {
            action()
        }
    }

    LaunchedEffect(securityState.screenPrivacyEnabled) {
        onScreenPrivacyChanged(securityState.screenPrivacyEnabled)
    }

    // 锁定页面出现时清空内存解密缓存并弹出一次系统指纹/锁屏认证
    LaunchedEffect(isAppLocked) {
        if (isAppLocked) {
            SensitiveFieldCipher.clearMemoryCache()
            triggerAuth(
                title = "解锁星记账",
                subtitle = "请验证指纹、人脸或设备锁屏密码查看账单"
            ) {
                isAppLocked = false
            }
        }
    }

    DisposableEffect(lifecycleOwner, securityState.appLockEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (securityState.appLockEnabled) {
                        backgroundedAtMs = SystemClock.elapsedRealtime()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (securityState.appLockEnabled && backgroundedAtMs > 0L) {
                        val elapsed = SystemClock.elapsedRealtime() - backgroundedAtMs
                        if (elapsed >= SecurityPreferences.BACKGROUND_LOCK_GRACE_MS) {
                            isAppLocked = true
                        }
                        backgroundedAtMs = 0L
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    notificationAccessEnabled = isNotificationListenerEnabled(context)
                    accessibilityEnabled = PaymentAccessibilityService.isEnabledInSettings(context)
                    ignoringBatteryOpt = isIgnoringBatteryOptimizations(context)
                    smsGranted = hasSmsPermissions(context)
                    postNotificationGranted = hasPostNotificationPermission(context)
                }
                else -> Unit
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            postNotificationGranted = hasPostNotificationPermission(context)
        }
    }

    val postNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        postNotificationGranted = granted || hasPostNotificationPermission(context)
        if (postNotificationGranted) {
            Toast.makeText(context, "已授予通知权限，入账时将弹出 4.5 秒自动消失的简短提示", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "未授予通知权限，可在系统应用信息中允许通知", Toast.LENGTH_SHORT).show()
        }
    }

    val billFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveFileName(context, uri) ?: "bill.csv"
            viewModel.importBillUri(context, uri, fileName)
        }
    }

    var pendingExportBackupUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestoreBackupUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestoreBackupName by remember { mutableStateOf("") }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            pendingExportBackupUri = uri
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingRestoreBackupUri = uri
            pendingRestoreBackupName = resolveFileName(context, uri) ?: "backup.sledger"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tabs[pagerState.currentPage].third) },
                actions = {
                    IconButton(
                        onClick = {
                            sectionPrefsDialogGroup = if (pagerState.currentPage == 1) {
                                SectionGroup.STATS
                            } else {
                                SectionGroup.MORE
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.DashboardCustomize,
                            contentDescription = "自定义显示板块"
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, (label, icon, _) ->
                    NavigationBarItem(
                        selected = pagerState.currentPage == index,
                        onClick = {
                            if (pagerState.currentPage != index) {
                                coroutineScope.launch { pagerState.animateScrollToPage(index) }
                            }
                        },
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
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) { page ->
            Box(modifier = Modifier.fillMaxSize()) {
                when (page) {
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
                    onUpdateTimestamp = viewModel::updateTransactionTimestamp,
                    onUpdateCounterparty = viewModel::updateTransactionCounterparty,
                    onApplyCategoryToCounterparty = viewModel::applyCategoryToCounterparty,
                    onDelete = viewModel::deleteTransaction,
                    onDeleteBatch = viewModel::deleteTransactions,
                    onDeleteAll = {
                        runSensitiveAction(
                            title = "确认清空全部账单",
                            subtitle = "请验证身份以永久清空本地全部记账流水"
                        ) {
                            viewModel.deleteAllTransactions()
                        }
                    },
                    onApprovePendingDuplicate = viewModel::approvePendingDuplicate,
                    onDismissPendingDuplicate = viewModel::dismissPendingDuplicate,
                    onApproveAllPendingDuplicates = viewModel::approveAllPendingDuplicates,
                    onDismissAllPendingDuplicates = viewModel::dismissAllPendingDuplicates
                )

                1 -> StatsScreen(
                    state = uiState,
                    sectionState = sectionState,
                    onOpenSectionPrefs = { sectionPrefsDialogGroup = SectionGroup.STATS },
                    onSetDateScopeMode = viewModel::setDateScopeMode,
                    onShiftPeriod = viewModel::shiftPeriod,
                    onSelectMonth = viewModel::selectMonth,
                    onSelectSingleDate = viewModel::selectSingleDate,
                    onSelectDateRange = viewModel::selectDateRange,
                    onSaveBudget = viewModel::saveBudget,
                    onJumpToMonth = { ym ->
                        viewModel.selectMonth(ym)
                        coroutineScope.launch { pagerState.animateScrollToPage(0) }
                    },
                    onJumpToDate = { dateStr ->
                        viewModel.selectSingleDate(dateStr)
                        coroutineScope.launch { pagerState.animateScrollToPage(0) }
                    },
                    onApplyCategoryToCounterparty = viewModel::applyCategoryToCounterparty
                )

                2 -> RulesAndSettingsScreen(
                    state = uiState,
                    sectionState = sectionState,
                    onOpenSectionPrefs = { sectionPrefsDialogGroup = SectionGroup.MORE },
                    exchangeRateState = exchangeRateState,
                    updateState = updateState,
                    securityState = securityState,
                    deviceSecureAvailable = AppLockAuthenticator.isDeviceSecure(context),
                    notificationAccessEnabled = notificationAccessEnabled,
                    accessibilityServiceEnabled = accessibilityEnabled,
                    batteryOptimizationIgnored = ignoringBatteryOpt,
                    smsPermissionGranted = smsGranted,
                    postNotificationGranted = postNotificationGranted,
                    onRequestPostNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            postNotificationGranted = true
                        }
                    },
                    onToggleSkipWeChatAccessibility = { skip ->
                        SecurityPreferences.setSkipWeChatAccessibility(context, skip)
                        Toast.makeText(
                            context,
                            if (skip) "已跳过微信无障碍读屏（降低触发微信风险交易提醒）" else "已允许微信无障碍读屏（如遇风险提醒请关闭）",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onToggleRecordPopup = { enabled ->
                        SecurityPreferences.setRecordPopupEnabled(context, enabled)
                        if (enabled && !postNotificationGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            Toast.makeText(
                                context,
                                if (enabled) "已开启入账简短提示通知（4.5秒自动消失）" else "已关闭入账提示通知",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onToggleAppLock = { wantEnable ->
                        if (wantEnable) {
                            if (!AppLockAuthenticator.isDeviceSecure(context)) {
                                Toast.makeText(
                                    context,
                                    "请先在手机系统设置中开启锁屏密码或指纹，再启用应用隐私锁",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                triggerAuth(
                                    title = "开启应用隐私锁",
                                    subtitle = "验证身份后启用本地账单锁屏保护"
                                ) {
                                    SecurityPreferences.setAppLockEnabled(context, true)
                                    Toast.makeText(context, "已开启应用隐私锁（退后台超 30 秒自动上锁）", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            triggerAuth(
                                title = "关闭应用隐私锁",
                                subtitle = "请验证身份以确认关闭隐私保护"
                            ) {
                                SecurityPreferences.setAppLockEnabled(context, false)
                                isAppLocked = false
                                Toast.makeText(context, "已关闭应用隐私锁", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onLockAppNow = {
                        if (securityState.appLockEnabled) {
                            isAppLocked = true
                        }
                    },
                    onToggleScreenPrivacy = { enabled ->
                        SecurityPreferences.setScreenPrivacyEnabled(context, enabled)
                        onScreenPrivacyChanged(enabled)
                        Toast.makeText(
                            context,
                            if (enabled) "已开启防截屏与后台防偷窥保护" else "已关闭防截屏保护",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onToggleDebugSanitization = { enabled ->
                        if (!enabled) {
                            runSensitiveAction(
                                title = "关闭诊断日志脱敏",
                                subtitle = "关闭后将临时显示明文通知日志，请先验证身份"
                            ) {
                                SecurityPreferences.setDebugSanitizationEnabled(context, false)
                                NotificationDebugStore.setSanitizationEnabled(false)
                                Toast.makeText(context, "已关闭脱敏（仅建议短时排障使用）", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            SecurityPreferences.setDebugSanitizationEnabled(context, true)
                            NotificationDebugStore.setSanitizationEnabled(true)
                            Toast.makeText(context, "已开启诊断日志敏感字段自动脱敏", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onToggleMinimalRawStorage = { enabled ->
                        SecurityPreferences.setMinimalRawStorageEnabled(context, enabled)
                        Toast.makeText(
                            context,
                            if (enabled) "已开启极简存储：新入账将不留任何短信/通知原文" else "已恢复脱敏加密存储原始文本",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onHardenHistoricalRawTexts = viewModel::hardenHistoricalRawTexts,
                    onPurgeHistoricalRawTexts = {
                        runSensitiveAction(
                            title = "清空历史原始原文",
                            subtitle = "请验证身份以清除全部历史短信/通知原文（不影响统计）"
                        ) {
                            viewModel.purgeHistoricalRawTexts()
                        }
                    },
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
                    onExportEncryptedBackup = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        exportBackupLauncher.launch("smart-ledger-backup-$stamp.sledger")
                    },
                    onImportEncryptedBackup = {
                        restoreBackupLauncher.launch(arrayOf("*/*"))
                    },
                    onDeleteAllTransactions = {
                        runSensitiveAction(
                            title = "确认清空全部账单",
                            subtitle = "请验证身份以永久清空本地全部记账流水"
                        ) {
                            viewModel.deleteAllTransactions()
                        }
                    },
                    onSaveUpdateSettings = { source, autoCheck ->
                        val trimmed = source.trim()
                        val changedToCustom = trimmed.isNotEmpty() &&
                            !trimmed.equals(updateState.updateSource.trim(), ignoreCase = true) &&
                            !trimmed.equals(AppUpdateManager.DEFAULT_UPDATE_SOURCE, ignoreCase = true)
                        if (changedToCustom) {
                            runSensitiveAction(
                                title = "修改自定义更新源",
                                subtitle = "变更安装包下载源属于高危操作，请验证身份"
                            ) {
                                viewModel.saveUpdateSettings(context, source, autoCheck)
                            }
                        } else {
                            viewModel.saveUpdateSettings(context, source, autoCheck)
                        }
                    },
                    onCheckUpdateNow = { viewModel.checkForUpdate(context, manual = true) }
                )
                }
            }
        }
    }

    // 板块偏好设置弹层（自定义主视图显示哪些板块）
    sectionPrefsDialogGroup?.let { group ->
        SectionPreferencesDialog(
            initialGroup = group,
            currentState = sectionState,
            onDismiss = { sectionPrefsDialogGroup = null },
            onSave = { updated ->
                SectionPreferences.saveState(context, updated)
                sectionPrefsDialogGroup = null
                Toast.makeText(context, "已保存板块显示偏好", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // 导出加密备份密码设置弹窗
    val exportUri = pendingExportBackupUri
    if (exportUri != null) {
        var pwd1 by remember(exportUri) { mutableStateOf("") }
        var pwd2 by remember(exportUri) { mutableStateOf("") }
        var showPwd by remember(exportUri) { mutableStateOf(false) }
        var errMsg by remember(exportUri) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingExportBackupUri = null },
            title = { Text("设置加密备份密码") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "备份文件将使用 AES-256-GCM + PBKDF2 独立加密，请牢记该密码（卸载重装或换机恢复时必须输入）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = pwd1,
                        onValueChange = {
                            pwd1 = it
                            errMsg = ""
                        },
                        label = { Text("备份密码（至少 ${EncryptedBackupManager.MIN_PASSWORD_LENGTH} 位）") },
                        singleLine = true,
                        visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPwd = !showPwd }) {
                                Icon(
                                    imageVector = if (showPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPwd) "隐藏密码" else "显示密码"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pwd2,
                        onValueChange = {
                            pwd2 = it
                            errMsg = ""
                        },
                        label = { Text("再次确认密码") },
                        singleLine = true,
                        visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (errMsg.isNotBlank()) {
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = pwd1.trim()
                        when {
                            cleaned.length < EncryptedBackupManager.MIN_PASSWORD_LENGTH ->
                                errMsg = "密码长度至少需要 ${EncryptedBackupManager.MIN_PASSWORD_LENGTH} 位"
                            cleaned != pwd2.trim() ->
                                errMsg = "两次输入的密码不一致，请核对"
                            else -> {
                                pendingExportBackupUri = null
                                viewModel.exportEncryptedBackup(context, exportUri, cleaned)
                            }
                        }
                    }
                ) { Text("开始加密导出") }
            },
            dismissButton = {
                TextButton(onClick = { pendingExportBackupUri = null }) { Text("取消") }
            }
        )
    }

    // 从加密备份一键恢复弹窗
    val restoreUri = pendingRestoreBackupUri
    if (restoreUri != null) {
        var restorePwd by remember(restoreUri) { mutableStateOf("") }
        var showPwd by remember(restoreUri) { mutableStateOf(false) }
        var replaceExisting by remember(restoreUri) { mutableStateOf(false) }
        var errMsg by remember(restoreUri) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingRestoreBackupUri = null },
            title = { Text("从加密备份一键恢复") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "文件：$pendingRestoreBackupName",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = restorePwd,
                        onValueChange = {
                            restorePwd = it
                            errMsg = ""
                        },
                        label = { Text("输入备份密码") },
                        singleLine = true,
                        visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPwd = !showPwd }) {
                                Icon(
                                    imageVector = if (showPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPwd) "隐藏密码" else "显示密码"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !replaceExisting,
                            onClick = { replaceExisting = false },
                            label = { Text("合并恢复（推荐）") }
                        )
                        FilterChip(
                            selected = replaceExisting,
                            onClick = { replaceExisting = true },
                            label = { Text("清空并覆盖还原") }
                        )
                    }
                    Text(
                        text = if (replaceExisting) {
                            "覆盖模式：将先清空本地现有账单和规则，再按备份文件完全还原。"
                        } else {
                            "合并模式：保留本地已有账单，按防重键自动跳过重复流水并合并规则与预算。"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (replaceExisting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (errMsg.isNotBlank()) {
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = restorePwd.trim()
                        if (cleaned.isEmpty()) {
                            errMsg = "请输入备份密码"
                        } else {
                            val targetUri = restoreUri
                            val isReplace = replaceExisting
                            pendingRestoreBackupUri = null
                            if (isReplace) {
                                runSensitiveAction(
                                    title = "覆盖还原本地账本",
                                    subtitle = "该操作将先清空当前数据再从备份还原，请验证身份"
                                ) {
                                    viewModel.restoreEncryptedBackup(context, targetUri, cleaned, true)
                                }
                            } else {
                                viewModel.restoreEncryptedBackup(context, targetUri, cleaned, false)
                            }
                        }
                    }
                ) { Text("解密并恢复") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreBackupUri = null }) { Text("取消") }
            }
        )
    }

    // 微信 / 支付宝加密账单 ZIP 密码输入弹窗（默认密文掩码保护）
    val pwdReq = pendingPasswordRequest
    if (pwdReq != null) {
        var passwordInput by remember(pwdReq) { mutableStateOf("") }
        var passwordVisible by remember(pwdReq) { mutableStateOf(false) }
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
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                                )
                            }
                        },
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

    // 应用隐私锁全屏遮罩（完全遮挡敏感流水与统计金额）
    if (isAppLocked) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp)
                )
                Text(
                    text = "星记账已锁定",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "你的本地账单与财务统计已受系统安全锁保护",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (lockErrorText.isNotBlank()) {
                    Text(
                        text = lockErrorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        triggerAuth(
                            title = "解锁星记账",
                            subtitle = "请验证指纹、人脸或设备锁屏密码查看账单"
                        ) {
                            isAppLocked = false
                        }
                    }
                ) {
                    Text("指纹 / 锁屏密码解锁")
                }
            }
        }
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

private fun hasPostNotificationPermission(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}

private fun resolveFileName(context: android.content.Context, uri: Uri): String? {
    val cursor: Cursor? = context.contentResolver.query(uri, null, null, null, null)
    return cursor?.use {
        val nameIdx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIdx >= 0 && it.moveToFirst()) it.getString(nameIdx) else null
    }
}
