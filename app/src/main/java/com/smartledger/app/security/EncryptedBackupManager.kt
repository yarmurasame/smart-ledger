package com.smartledger.app.security

import com.smartledger.app.data.model.BudgetEntity
import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class LedgerBackupPayload(
    val exportedAtMs: Long,
    val appVersion: String,
    val transactions: List<TransactionEntity>,
    val exclusionRules: List<ExclusionRuleEntity>,
    val categoryRules: List<CounterpartyCategoryRuleEntity>,
    val budgets: List<BudgetEntity>
)

data class BackupRestoreSummary(
    val restoredTransactions: Int,
    val skippedDuplicateTransactions: Int,
    val restoredExclusionRules: Int,
    val restoredCategoryRules: Int,
    val restoredBudgets: Int,
    val replaceMode: Boolean
)

class BackupPasswordException(message: String) : Exception(message)
class InvalidBackupFileException(message: String) : Exception(message)

/**
 * 跨设备本地加密备份引擎：
 * - 使用用户自定口令 + 16 字节随机盐 + PBKDF2WithHmacSHA256 (120,000 次) 派生 AES-256 密钥；
 * - 明文载荷先 GZIP 压缩，再用 12 字节随机 IV + AES-256-GCM 认证加密（防篡改、错密码立即检出）；
 * - 不绑定本机 AndroidKeyStore，卸载重装或换新手机后均可凭借备份文件与密码一键完整恢复。
 */
object EncryptedBackupManager {
    private const val MAGIC = "SMART_LEDGER_BACKUP"
    private const val FORMAT_VERSION = 1
    private const val KDF_NAME = "PBKDF2WithHmacSHA256"
    private const val DEFAULT_ITERATIONS = 120_000
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    const val MIN_PASSWORD_LENGTH = 6
    private const val MAX_BACKUP_FILE_BYTES = 32 * 1024 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 64 * 1024 * 1024

    private val secureRandom = SecureRandom()

    fun encryptBackup(
        payload: LedgerBackupPayload,
        password: String,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        val cleanPwd = password.trim()
        if (cleanPwd.length < MIN_PASSWORD_LENGTH) {
            throw BackupPasswordException("备份密码至少需要 $MIN_PASSWORD_LENGTH 位字符")
        }
        val safeIterations = iterations.coerceIn(MIN_ITERATIONS, MAX_ITERATIONS)
        val plainJsonBytes = serializePayload(payload).toByteArray(Charsets.UTF_8)
        val compressed = gzipCompress(plainJsonBytes)

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveAes256Key(cleanPwd, salt, safeIterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(compressed)

        val envelope = JSONObject().apply {
            put("magic", MAGIC)
            put("formatVersion", FORMAT_VERSION)
            put("kdf", KDF_NAME)
            put("iterations", safeIterations)
            put("salt", Base64.getEncoder().encodeToString(salt))
            put("iv", Base64.getEncoder().encodeToString(iv))
            put("ciphertext", Base64.getEncoder().encodeToString(ciphertext))
        }
        return envelope.toString(2).toByteArray(Charsets.UTF_8)
    }

    fun decryptBackup(inputStream: InputStream, password: String): LedgerBackupPayload {
        val rawBytes = readBoundedBytes(inputStream, MAX_BACKUP_FILE_BYTES)
        return decryptBackupBytes(rawBytes, password)
    }

    fun decryptBackupBytes(rawBytes: ByteArray, password: String): LedgerBackupPayload {
        val cleanPwd = password.trim()
        if (cleanPwd.isEmpty()) {
            throw BackupPasswordException("请输入备份密码")
        }
        if (rawBytes.size > MAX_BACKUP_FILE_BYTES) {
            throw InvalidBackupFileException("备份文件超过安全体积上限（32MB）")
        }

        val envelope = runCatching {
            JSONObject(String(rawBytes, Charsets.UTF_8))
        }.getOrElse {
            throw InvalidBackupFileException("不是有效的星记账加密备份文件（格式无法解析）")
        }

        if (envelope.optString("magic") != MAGIC) {
            throw InvalidBackupFileException("不是星记账加密备份文件，请确认选择了 .sledger 备份文件")
        }
        val fmtVer = envelope.optInt("formatVersion", -1)
        if (fmtVer != FORMAT_VERSION) {
            throw InvalidBackupFileException("不支持的备份文件版本（v$fmtVer），请升级到最新版星记账")
        }
        val iterations = envelope.optInt("iterations", DEFAULT_ITERATIONS)
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw InvalidBackupFileException("备份文件加密参数异常")
        }

        val salt = runCatching { Base64.getDecoder().decode(envelope.getString("salt")) }.getOrNull()
            ?: throw InvalidBackupFileException("备份文件缺少加密盐值")
        val iv = runCatching { Base64.getDecoder().decode(envelope.getString("iv")) }.getOrNull()
            ?: throw InvalidBackupFileException("备份文件缺少随机向量")
        val ciphertext = runCatching { Base64.getDecoder().decode(envelope.getString("ciphertext")) }.getOrNull()
            ?: throw InvalidBackupFileException("备份文件缺少密文内容")

        if (salt.size < 8 || iv.size != IV_BYTES || ciphertext.size <= 16) {
            throw InvalidBackupFileException("备份文件结构不完整或已损坏")
        }

        val key = deriveAes256Key(cleanPwd, salt, iterations)
        val compressed = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (_: AEADBadTagException) {
            throw BackupPasswordException("备份密码错误，或备份文件已被篡改/损坏")
        } catch (e: Exception) {
            throw BackupPasswordException("解密失败：${e.message ?: "请核对备份密码"}")
        }

        val plainBytes = gzipDecompressBounded(compressed, MAX_DECOMPRESSED_BYTES)
        return deserializePayload(String(plainBytes, Charsets.UTF_8))
    }

    private fun deriveAes256Key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_NAME)
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun serializePayload(payload: LedgerBackupPayload): String {
        val root = JSONObject().apply {
            put("exportedAtMs", payload.exportedAtMs)
            put("appVersion", payload.appVersion)
            put("transactions", JSONArray().apply {
                payload.transactions.forEach { tx ->
                    put(JSONObject().apply {
                        put("amountCents", tx.amountCents)
                        put("type", tx.type.name)
                        put("source", tx.source.name)
                        put("counterparty", tx.counterparty)
                        put("category", tx.category.name)
                        if (tx.cardLast4 != null) put("cardLast4", tx.cardLast4)
                        if (tx.bankName != null) put("bankName", tx.bankName)
                        put("note", tx.note)
                        put("rawText", tx.rawText)
                        put("timestamp", tx.timestamp)
                        put("dedupKey", tx.dedupKey)
                        put("isExcluded", tx.isExcluded)
                        if (tx.excludedReason != null) put("excludedReason", tx.excludedReason)
                    })
                }
            })
            put("exclusionRules", JSONArray().apply {
                payload.exclusionRules.forEach { r ->
                    put(JSONObject().apply {
                        put("pattern", r.pattern)
                        put("matchType", r.matchType.name)
                        put("action", r.action.name)
                        put("enabled", r.enabled)
                        put("note", r.note)
                        put("createdAt", r.createdAt)
                    })
                }
            })
            put("categoryRules", JSONArray().apply {
                payload.categoryRules.forEach { r ->
                    put(JSONObject().apply {
                        put("counterparty", r.counterparty)
                        put("category", r.category.name)
                        put("updatedAt", r.updatedAt)
                    })
                }
            })
            put("budgets", JSONArray().apply {
                payload.budgets.forEach { b ->
                    put(JSONObject().apply {
                        put("yearMonth", b.yearMonth)
                        put("limitCents", b.limitCents)
                        put("alertThresholdPercent", b.alertThresholdPercent)
                    })
                }
            })
        }
        return root.toString()
    }

    private fun deserializePayload(jsonText: String): LedgerBackupPayload {
        val root = runCatching { JSONObject(jsonText) }.getOrElse {
            throw InvalidBackupFileException("备份载荷 JSON 解析失败")
        }

        val txArr = root.optJSONArray("transactions") ?: JSONArray()
        val transactions = ArrayList<TransactionEntity>(txArr.length())
        for (i in 0 until txArr.length()) {
            val o = txArr.optJSONObject(i) ?: continue
            val amountCents = o.optLong("amountCents", -1L)
            if (amountCents < 0L) continue
            val type = parseEnum(o.optString("type"), TransactionType.EXPENSE)
            val source = parseEnum(o.optString("source"), TransactionSource.MANUAL)
            val category = parseEnum(o.optString("category"), ExpenseCategory.OTHER)
            val counterparty = o.optString("counterparty").ifBlank { "未知商户" }
            val timestamp = o.optLong("timestamp", System.currentTimeMillis())
            val dedupKey = o.optString("dedupKey").ifBlank {
                "backup_${source.name}_${amountCents}_${timestamp}_$i"
            }
            transactions += TransactionEntity(
                id = 0L,
                amountCents = amountCents,
                type = type,
                source = source,
                counterparty = counterparty,
                category = category,
                cardLast4 = o.optString("cardLast4").takeIf { it.isNotBlank() },
                bankName = o.optString("bankName").takeIf { it.isNotBlank() },
                note = o.optString("note"),
                rawText = o.optString("rawText"),
                timestamp = timestamp,
                dedupKey = dedupKey,
                isExcluded = o.optBoolean("isExcluded", false),
                excludedReason = o.optString("excludedReason").takeIf { it.isNotBlank() }
            )
        }

        val exArr = root.optJSONArray("exclusionRules") ?: JSONArray()
        val exclusionRules = ArrayList<ExclusionRuleEntity>(exArr.length())
        for (i in 0 until exArr.length()) {
            val o = exArr.optJSONObject(i) ?: continue
            val pattern = o.optString("pattern").trim()
            if (pattern.isEmpty()) continue
            val matchType = parseEnum(o.optString("matchType"), ExclusionMatchType.CONTAINS)
            if (matchType == ExclusionMatchType.REGEX && PrivacySanitizer.validateSafeRegex(pattern) != null) {
                continue
            }
            exclusionRules += ExclusionRuleEntity(
                id = 0L,
                pattern = pattern,
                matchType = matchType,
                action = parseEnum(o.optString("action"), ExclusionAction.MARK_EXCLUDED),
                enabled = o.optBoolean("enabled", true),
                note = o.optString("note"),
                createdAt = o.optLong("createdAt", System.currentTimeMillis())
            )
        }

        val catArr = root.optJSONArray("categoryRules") ?: JSONArray()
        val categoryRules = ArrayList<CounterpartyCategoryRuleEntity>(catArr.length())
        for (i in 0 until catArr.length()) {
            val o = catArr.optJSONObject(i) ?: continue
            val party = o.optString("counterparty").trim()
            if (party.isEmpty()) continue
            categoryRules += CounterpartyCategoryRuleEntity(
                id = 0L,
                counterparty = party,
                category = parseEnum(o.optString("category"), ExpenseCategory.OTHER),
                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
            )
        }

        val budgetArr = root.optJSONArray("budgets") ?: JSONArray()
        val budgets = ArrayList<BudgetEntity>(budgetArr.length())
        for (i in 0 until budgetArr.length()) {
            val o = budgetArr.optJSONObject(i) ?: continue
            val ym = o.optString("yearMonth").trim()
            if (!Regex("^\\d{4}-\\d{2}$").matches(ym)) continue
            budgets += BudgetEntity(
                yearMonth = ym,
                limitCents = o.optLong("limitCents", 0L).coerceAtLeast(0L),
                alertThresholdPercent = o.optInt("alertThresholdPercent", 80).coerceIn(10, 100)
            )
        }

        return LedgerBackupPayload(
            exportedAtMs = root.optLong("exportedAtMs", System.currentTimeMillis()),
            appVersion = root.optString("appVersion"),
            transactions = transactions,
            exclusionRules = exclusionRules,
            categoryRules = categoryRules,
            budgets = budgets
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String, fallback: T): T {
        return runCatching { enumValueOf<T>(raw.trim()) }.getOrDefault(fallback)
    }

    private fun gzipCompress(data: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(data) }
        return baos.toByteArray()
    }

    private fun gzipDecompressBounded(data: ByteArray, maxBytes: Int): ByteArray {
        return GZIPInputStream(ByteArrayInputStream(data)).use { gis ->
            readBoundedBytes(gis, maxBytes)
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw InvalidBackupFileException("安全拦截：备份文件解压后超过安全体积上限")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
