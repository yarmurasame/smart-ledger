package com.smartledger.app.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SecuritySettingsSnapshot(
    val appLockEnabled: Boolean = false,
    val screenPrivacyEnabled: Boolean = false,
    val debugSanitizationEnabled: Boolean = true
)

/**
 * 本地安全策略配置管理（仅存储布尔开关，不保存任何密码/生物识别数据）。
 */
object SecurityPreferences {
    private const val PREF_NAME = "smart_ledger_security_prefs"
    private const val KEY_APP_LOCK = "security_app_lock_enabled"
    private const val KEY_SCREEN_PRIVACY = "security_screen_privacy_enabled"
    private const val KEY_DEBUG_SANITIZE = "security_debug_sanitize_enabled"

    /** 退到后台超过该时长后再回到前台需重新解锁（防止跳转系统设置/挑文件时频繁打断） */
    const val BACKGROUND_LOCK_GRACE_MS = 30_000L

    private val _state = MutableStateFlow(SecuritySettingsSnapshot())
    val state: StateFlow<SecuritySettingsSnapshot> = _state

    fun init(context: Context): SecuritySettingsSnapshot {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val snap = SecuritySettingsSnapshot(
            appLockEnabled = prefs.getBoolean(KEY_APP_LOCK, false),
            screenPrivacyEnabled = prefs.getBoolean(KEY_SCREEN_PRIVACY, false),
            debugSanitizationEnabled = prefs.getBoolean(KEY_DEBUG_SANITIZE, true)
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
}
