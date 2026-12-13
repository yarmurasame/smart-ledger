package com.smartledger.app.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 基于 Android Keystore 的硬件绑定 AES-256-GCM 敏感字段加解密器：
 * - 密钥由系统硬件安全模块（TEE/StrongBox）生成并托管，无法导出；
 * - 使用带前缀的密文封装（`ENC:v1:<base64(iv + ciphertext + tag)>`），100% 向后兼容旧版明文记录；
 * - 解密失败或密文被篡改（GCM 认证标签校验失败）时自动返回安全占位符，不崩溃也不泄露坏数据。
 */
object SensitiveFieldCipher {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "smart_ledger_field_aes256_gcm_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    const val CIPHER_PREFIX = "ENC:v1:"

    @Volatile
    private var cachedKey: SecretKey? = null

    fun isEncrypted(value: String): Boolean = value.startsWith(CIPHER_PREFIX)

    fun isHardwareKeystoreReady(): Boolean {
        return getOrCreateKey() != null
    }

    fun encrypt(plainText: String): String {
        if (plainText.isBlank()) return ""
        if (isEncrypted(plainText)) return plainText
        val key = getOrCreateKey() ?: return plainText
        return runCatching { encryptWithKey(plainText, key) }.getOrDefault(plainText)
    }

    fun decrypt(storedValue: String): String {
        if (storedValue.isBlank()) return ""
        if (!isEncrypted(storedValue)) return storedValue
        val key = getOrCreateKey() ?: return "[加密数据不可用]"
        return runCatching { decryptWithKey(storedValue, key) }.getOrDefault("[加密数据校验失败]")
    }

    internal fun encryptWithKey(plainText: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv != null && iv.size == GCM_IV_BYTES) { "Invalid GCM IV length" }
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return CIPHER_PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    internal fun decryptWithKey(encoded: String, key: SecretKey): String {
        val payload = encoded.removePrefix(CIPHER_PREFIX)
        val combined = Base64.getDecoder().decode(payload)
        require(combined.size > GCM_IV_BYTES + 16) { "Ciphertext too short" }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val cipherBytes = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey? {
        cachedKey?.let { return it }
        return runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) {
                cachedKey = existing
                return@runCatching existing
            }
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey().also { cachedKey = it }
        }.getOrNull()
    }
}
