package com.smartledger.app.security

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

/**
 * 零三方依赖的原生身份验证器：
 * - Android 11+ (API 30+): BiometricPrompt（指纹/人脸 + 系统锁屏凭据）
 * - Android 9-10 (API 28-29): BiometricPrompt.setDeviceCredentialAllowed(true)
 * - 回退方案 / Android 8.x: KeyguardManager.createConfirmDeviceCredentialIntent
 */
object AppLockAuthenticator {

    fun isDeviceSecure(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    fun authenticate(
        context: Context,
        title: String = "验证身份以解锁星记账",
        subtitle: String = "请使用指纹、人脸或设备锁屏密码",
        launchFallbackIntent: (Intent) -> Unit,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isDeviceSecure(context)) {
            onError("请先在手机系统设置中开启锁屏密码或指纹，再启用应用隐私锁")
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val started = runCatching {
                val builder = BiometricPrompt.Builder(context)
                    .setTitle(title)
                    .setSubtitle(subtitle)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else {
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                }

                val prompt = builder.build()
                val cancellation = CancellationSignal()
                prompt.authenticate(
                    cancellation,
                    ContextCompat.getMainExecutor(context),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            onSuccess()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            val msg = errString?.toString()?.takeIf { it.isNotBlank() } ?: "已取消身份验证"
                            onError(msg)
                        }

                        override fun onAuthenticationFailed() {
                            // 单次指纹不匹配由系统弹窗提示重试，不立即中断
                        }
                    }
                )
            }
            if (started.isSuccess) return
        }

        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        @Suppress("DEPRECATION")
        val confirmIntent = km?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (confirmIntent != null) {
            launchFallbackIntent(confirmIntent)
        } else {
            onError("当前设备不支持系统锁屏验证")
        }
    }
}
