package com.smartledger.app.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SecuritySettingsSnapshot(
    val appLockEnabled: Boolean = false,
    val screenPrivacyEnabled: Boolean = false,
    val debugSanitizationEnabled: Boolean = true,
    val skipWeChatAccessibility: Boolean = true,
    val recordPopupEnabled: Boolean = true,
    val minimalRawStorageEnabled: Boolean = false
)

/**
 * 本地安全策略配置管理（仅存储布尔开关，不保存任何密码/生物识别数据）。
 */
object SecurityPreferences {
    private const val PREF_NAME = "smart_ledger_security_prefs"
    private const val KEY_APP_LOCK = "security_app_lock_enabled"
    private const val KEY_SCREEN_PRIVACY = "security_screen_privacy_enabled"
    private const val KEY_DEBUG_SANITIZE = "security_debug_sanitize_enabled"
    private const val KEY_SKIP_WECHAT_ACCESSIBILITY = "security_skip_wechat_accessibility"
    private const val KEY_RECORD_POPUP_ENABLED = "record_popup_notification_enabled"
    private const val KEY_MINIMAL_RAW_STORAGE = "security_minimal_raw_storage_enabled"

    /** 退到后台超过该时长后再回到前台需重新解锁（防止跳转系统设置/挑文件时频繁打断） */
    const val BACKGROUND_LOCK_GRACE_MS = 30_000L

    private val _state = MutableStateFlow(SecuritySettingsSnapshot())
    val state: StateFlow<SecuritySettingsSnapshot> = _state

    fun init(context: Context): SecuritySettingsSnapshot {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val snap = SecuritySettingsSnapshot(
            appLockEnabled = prefs.getBoolean(KEY_APP_LOCK, false),
            screenPrivacyEnabled = prefs.getBoolean(KEY_SCREEN_PRIVACY, false),
            debugSanitizationEnabled = prefs.getBoolean(KEY_DEBUG_SANITIZE, true),
            skipWeChatAccessibility = prefs.getBoolean(KEY_SKIP_WECHAT_ACCESSIBILITY, true),
            recordPopupEnabled = prefs.getBoolean(KEY_RECORD_POPUP_ENABLED, true),
            minimalRawStorageEnabled = prefs.getBoolean(KEY_MINIMAL_RAW_STORAGE, false)
        )
        _state.value = snap
        return snap
    }

    fun isAppLockEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_APP_LOCK, false)
    }

    fun setAppLockEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_APP_LOCK, enabled)
            .apply()
        _state.value = _state.value.copy(appLockEnabled = enabled)
    }

    fun isScreenPrivacyEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCREEN_PRIVACY, false)
    }

    fun setScreenPrivacyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SCREEN_PRIVACY, enabled)
            .apply()
        _state.value = _state.value.copy(screenPrivacyEnabled = enabled)
    }

    fun isDebugSanitizationEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEBUG_SANITIZE, true)
    }

    fun setDebugSanitizationEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DEBUG_SANITIZE, enabled)
            .apply()
        _state.value = _state.value.copy(debugSanitizationEnabled = enabled)
    }

    fun isSkipWeChatAccessibility(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SKIP_WECHAT_ACCESSIBILITY, true)
    }

    fun setSkipWeChatAccessibility(context: Context, skip: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SKIP_WECHAT_ACCESSIBILITY, skip)
            .apply()
        _state.value = _state.value.copy(skipWeChatAccessibility = skip)
    }

    fun isRecordPopupEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RECORD_POPUP_ENABLED, true)
    }

    fun setRecordPopupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RECORD_POPUP_ENABLED, enabled)
            .apply()
        _state.value = _state.value.copy(recordPopupEnabled = enabled)
    }

    fun isMinimalRawStorageEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MINIMAL_RAW_STORAGE, false)
    }

    fun setMinimalRawStorageEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MINIMAL_RAW_STORAGE, enabled)
            .apply()
        _state.value = _state.value.copy(minimalRawStorageEnabled = enabled)
    }
}
