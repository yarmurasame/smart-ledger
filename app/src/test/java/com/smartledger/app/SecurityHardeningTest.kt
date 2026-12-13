package com.smartledger.app

import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.parser.BillImportParser
import com.smartledger.app.domain.parser.ExclusionMatcher
import com.smartledger.app.domain.parser.UnsafeBillFileException
import com.smartledger.app.security.PrivacySanitizer
import com.smartledger.app.security.SecurityAuditor
import com.smartledger.app.security.SecurityCheckLevel
import com.smartledger.app.security.SensitiveFieldCipher
import com.smartledger.app.service.NotificationDebugStore
import com.smartledger.app.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator

class SecurityHardeningTest {

    @Test
    fun sanitizerMasksSensitiveFieldsWhileKeepingTradeInfo() {
        val raw = "【中国农业银行】卡号6228480012345678消费14.20马币，可用余额5368.10美元，联系13812345678或alice@example.com，商户Zus Coffee"
        val masked = PrivacySanitizer.sanitizeLogText(raw)

        assertFalse(masked.contains("6228480012345678"))
        assertTrue(masked.contains("6228****5678"))
        assertFalse(masked.contains("5368.10"))
        assertTrue(masked.contains("可用余额 ***"))
        assertFalse(masked.contains("13812345678"))
        assertTrue(masked.contains("138****5678"))
        assertFalse(masked.contains("alice@example.com"))
        assertTrue(masked.contains("al***@example.com"))
        // 关键交易字段保留便于排查
        assertTrue(masked.contains("14.20"))
        assertTrue(masked.contains("Zus Coffee"))
    }

    @Test
    fun regexValidationRejectsReDoSAndInvalidPatterns() {
        assertNull(PrivacySanitizer.validateSafeRegex("^(滴滴|高德).*出行$"))
        assertNotNull(PrivacySanitizer.validateSafeRegex("(a+)+"))
        assertNotNull(PrivacySanitizer.validateSafeRegex("(.*)*foo"))
        assertNotNull(PrivacySanitizer.validateSafeRegex("a".repeat(130)))
        assertNotNull(PrivacySanitizer.validateSafeRegex("[unclosed"))

        val evilRule = ExclusionRuleEntity(
            id = 1L,
            pattern = "(a+)+$",
            matchType = ExclusionMatchType.REGEX,
            action = ExclusionAction.MARK_EXCLUDED,
            enabled = true
        )
        assertNull(ExclusionMatcher.findMatchingRule("aaaaaaaaaaaaaaaaaaaaaaaaaaaa!", listOf(evilRule)))

        val safeRule = ExclusionRuleEntity(
            id = 2L,
            pattern = "哔哩哔哩|bilibili",
            matchType = ExclusionMatchType.REGEX,
            action = ExclusionAction.MARK_EXCLUDED,
            enabled = true
        )
        assertNotNull(ExclusionMatcher.findMatchingRule("BILIBILI GAME", listOf(safeRule)))
    }

    @Test
    fun updateUrlValidationBlocksCleartextAndPrivateHosts() {
        assertTrue(AppUpdateManager.isSafeHttpsUrl("https://api.github.com/repos/yarmurasame/smart-ledger/releases/latest"))
        assertTrue(AppUpdateManager.isSafeHttpsUrl("https://github.com/yarmurasame/smart-ledger/releases/download/v1.4.4/app.apk"))

        assertFalse(AppUpdateManager.isSafeHttpsUrl("http://github.com/yarmurasame/smart-ledger"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://localhost/version.json"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://127.0.0.1/version.json"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://192.168.1.5:8080/version.json"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://10.0.0.2/version.json"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://172.16.0.10/version.json"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://[::1]/version.json"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("https://user:pass@github.com/version.json"))
    }

    @Test
    fun updateInfoParsesSha256FromCustomJsonAndGithubBody() {
        val fakeHash = "A".repeat(64)
        val customJson = """
            {
              "versionCode": 13,
              "versionName": "1.4.4",
              "apkUrl": "https://example.com/app.apk",
              "sha256": "$fakeHash",
              "releaseNotes": "安全更新"
            }
        """.trimIndent()
        val parsedCustom = AppUpdateManager.parseUpdateInfo(customJson)
        assertNotNull(parsedCustom)
        assertEquals(fakeHash.lowercase(), parsedCustom?.sha256)

        val ghJson = """
            {
              "tag_name": "v1.4.4",
              "body": "安全加固更新\n\nSHA256: $fakeHash",
              "assets": [
                {"name": "smart-ledger-v1.4.4-debug.apk", "browser_download_url": "https://github.com/a/b/releases/download/v1.4.4/a.apk"}
              ]
            }
        """.trimIndent()
        val parsedGh = AppUpdateManager.parseUpdateInfo(ghJson)
        assertNotNull(parsedGh)
        assertEquals(fakeHash.lowercase(), parsedGh?.sha256)
    }

    @Test
    fun billParserBlocksXxePathTraversalAndZipBomb() {
        // 1. XXE 外部实体注入拦截
        val xxeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <worksheet><sheetData><row><c r="A1" t="inlineStr"><is><t>&xxe;</t></is></c></row></sheetData></worksheet>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val xxeBlocked = runCatching { BillImportParser.parseSecureXml(xxeXml) }.exceptionOrNull()
        assertTrue(xxeBlocked is UnsafeBillFileException)

        // 2. 路径穿越 ZIP 拦截
        val traversalZip = buildZipBytes(mapOf("../../evil.csv" to "a,b,c".toByteArray()))
        val traversalBlocked = runCatching {
            BillImportParser.parseBytes("evil.zip", traversalZip)
        }.exceptionOrNull()
        assertTrue(traversalBlocked is UnsafeBillFileException)

        // 3. 超高压缩比 Zip 炸弹拦截（3MB 全零压成数 KB，膨胀比远超 100x）
        val bombZip = buildZipBytes(mapOf("bomb.csv" to ByteArray(3 * 1024 * 1024)))
        val bombBlocked = runCatching {
            BillImportParser.parseBytes("bomb.zip", bombZip)
        }.exceptionOrNull()
        assertTrue(bombBlocked is UnsafeBillFileException)
    }

    @Test
    fun exchangeRateParserRejectsOutOfRangeValues() {
        val valid = ExchangeRateManager.parseRatesJson(
            """{"rates":{"USD":0.138,"JPY":20.8,"MYR":0.613}}"""
        )
        assertNotNull(valid)

        val absurdUsd = ExchangeRateManager.parseRatesJson(
            """{"rates":{"USD":0.0001,"JPY":20.8,"MYR":0.613}}"""
        )
        assertNull(absurdUsd)

        val negativeRate = ExchangeRateManager.parseRatesJson(
            """{"rates":{"USD":-0.138,"JPY":20.8,"MYR":0.613}}"""
        )
        assertNull(negativeRate)
    }

    @Test
    fun debugStoreSanitizesRecordedNotificationsByDefault() {
        NotificationDebugStore.clear()
        NotificationDebugStore.setSanitizationEnabled(true)
        NotificationDebugStore.record(
            packageName = "com.tencent.mm",
            title = "微信支付",
            content = "付款12.50元，可用余额9999.99元，手机13900001234",
            outcome = "已入账",
            matched = true
        )
        val exported = NotificationDebugStore.exportAsText()
        assertFalse(exported.contains("9999.99"))
        assertFalse(exported.contains("13900001234"))
        assertTrue(exported.contains("12.50"))
        NotificationDebugStore.clear()
    }

    @Test
    fun sanitizerMasksOtpSpacedCardAndSupportsMinimalStorage() {
        val raw = "【银行】您尾号1234卡号6228 4800 1234 5678消费¥66.00，验证码：482910，可用余额 8888.88"
        val stored = PrivacySanitizer.sanitizeForStorage(raw, minimalMode = false)
        assertFalse(stored.contains("482910"))
        assertTrue(stored.contains("验证码 ******"))
        assertFalse(stored.contains("6228 4800 1234 5678"))
        assertTrue(stored.contains("6228 **** **** 5678"))
        assertFalse(stored.contains("8888.88"))
        assertTrue(stored.contains("66.00"))

        assertEquals("", PrivacySanitizer.sanitizeForStorage(raw, minimalMode = true))

        val huge = "商户消费 " + "A".repeat(500)
        val truncated = PrivacySanitizer.sanitizeForStorage(huge, minimalMode = false)
        assertTrue(truncated.length <= PrivacySanitizer.MAX_STORED_RAW_TEXT_LENGTH)
    }

    @Test
    fun ssrfDefenseBlocksEncodedAndMappedPrivateIps() {
        assertFalse(PrivacySanitizer.isSafePublicHttpsUrl("https://2130706433/version.json"))
        assertFalse(PrivacySanitizer.isSafePublicHttpsUrl("https://0x7f000001/version.json"))
        assertFalse(PrivacySanitizer.isSafePublicHttpsUrl("https://0177.0.0.1/version.json"))
        assertFalse(PrivacySanitizer.isSafePublicHttpsUrl("https://[::ffff:127.0.0.1]/version.json"))
        assertFalse(PrivacySanitizer.isSafePublicHttpsUrl("https://[::ffff:192.168.1.1]/version.json"))
    }

    @Test
    fun sensitiveFieldCipherEncryptsDecryptsAndDetectsTampering() {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = keyGen.generateKey()

        val plain = "【农行】消费 14.20 MYR 商户 Zus Coffee"
        val enc1 = SensitiveFieldCipher.encryptWithKey(plain, key)
        val enc2 = SensitiveFieldCipher.encryptWithKey(plain, key)

        assertTrue(SensitiveFieldCipher.isEncrypted(enc1))
        assertNotEquals(plain, enc1)
        // 随机 IV 保证同明文每次密文不同
        assertNotEquals(enc1, enc2)
        assertEquals(plain, SensitiveFieldCipher.decryptWithKey(enc1, key))
        assertEquals(plain, SensitiveFieldCipher.decryptWithKey(enc2, key))

        // 篡改密文末字节应触发 GCM 完整性校验异常
        val tampered = enc1.dropLast(2) + if (enc1.endsWith("AA")) "BB" else "AA"
        val err = runCatching { SensitiveFieldCipher.decryptWithKey(tampered, key) }.exceptionOrNull()
        assertNotNull(err)
    }

    @Test
    fun githubUpdateSourceLocksAllowedDownloadHosts() {
        assertTrue(AppUpdateManager.isGitHubRepoSource("yarmurasame/smart-ledger"))
        assertTrue(AppUpdateManager.isGitHubRepoSource("https://api.github.com/repos/yarmurasame/smart-ledger/releases/latest"))
        assertFalse(AppUpdateManager.isGitHubRepoSource("https://my-custom.example.com/version.json"))

        assertTrue(AppUpdateManager.isAllowedGitHubDownloadUrl("https://github.com/yarmurasame/smart-ledger/releases/download/v1.5.0/app.apk"))
        assertTrue(AppUpdateManager.isAllowedGitHubDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/app.apk"))
        assertFalse(AppUpdateManager.isAllowedGitHubDownloadUrl("https://evil-mirror.example.com/app.apk"))
        assertFalse(AppUpdateManager.isAllowedGitHubDownloadUrl("http://github.com/yarmurasame/smart-ledger/app.apk"))
    }

    @Test
    fun securityAuditorComputesPerfectAndDegradedScores() {
        val perfect = SecurityAuditor.evaluateAuditItems(
            deviceSecure = true,
            appLockEnabled = true,
            screenPrivacyEnabled = true,
            minimalRawStorageEnabled = true,
            debugSanitizationEnabled = true,
            keystoreReady = true,
            rootDetected = false,
            proxyConfigured = false,
            isOfficialUpdateSource = true,
            captureAllAppsOn = false,
            traceAccessibilityNodesOn = false
        )
        assertEquals(100, perfect.score)
        assertEquals(0, perfect.riskCount)
        assertEquals(0, perfect.warnCount)

        val risky = SecurityAuditor.evaluateAuditItems(
            deviceSecure = false,
            appLockEnabled = false,
            screenPrivacyEnabled = false,
            minimalRawStorageEnabled = false,
            debugSanitizationEnabled = false,
            keystoreReady = false,
            rootDetected = true,
            proxyConfigured = true,
            isOfficialUpdateSource = false,
            captureAllAppsOn = true,
            traceAccessibilityNodesOn = false
        )
        assertTrue(risky.score < 50)
        assertTrue(risky.riskCount >= 3)
        assertTrue(risky.items.any { it.level == SecurityCheckLevel.RISK })
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, data) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
