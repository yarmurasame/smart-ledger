package com.smartledger.app

import com.smartledger.app.data.model.CounterpartyCategoryRuleEntity
import com.smartledger.app.data.model.ExclusionAction
import com.smartledger.app.data.model.ExclusionMatchType
import com.smartledger.app.data.model.ExclusionRuleEntity
import com.smartledger.app.data.model.ExpenseCategory
import com.smartledger.app.data.model.TransactionEntity
import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import com.smartledger.app.data.repository.LedgerRepository
import com.smartledger.app.data.repository.RecordedTransactionNotice
import com.smartledger.app.domain.parser.ParsedTransaction
import com.smartledger.app.service.BudgetNotifier
import com.smartledger.app.service.PaymentAccessibilityService
import com.smartledger.app.ui.AppSection
import com.smartledger.app.ui.DateScope
import com.smartledger.app.ui.DateScopeMode
import com.smartledger.app.ui.FilterState
import com.smartledger.app.ui.MultiMonthFilterState
import com.smartledger.app.ui.SectionGroup
import com.smartledger.app.ui.SectionPreferences
import com.smartledger.app.ui.SectionVisibilityState
import com.smartledger.app.ui.SourceFilter
import com.smartledger.app.ui.buildCounterpartyHistorySummary
import com.smartledger.app.ui.buildCounterpartySuggestions
import com.smartledger.app.ui.buildDailySummariesForMonth
import com.smartledger.app.ui.buildDateTimeTimestampMs
import com.smartledger.app.ui.canShiftScopeForward
import com.smartledger.app.ui.clampDateToToday
import com.smartledger.app.ui.clampYearMonthToCurrent
import com.smartledger.app.ui.defaultManualDateForScope
import com.smartledger.app.ui.manualDateToTimestampMs
import com.smartledger.app.ui.manualYearMonthToTimestampMs
import com.smartledger.app.ui.matchesLedgerFilter
import com.smartledger.app.ui.matchesMultiMonthFilter
import com.smartledger.app.ui.matchesSourceFilter
import com.smartledger.app.ui.replaceDatePreserveClock
import com.smartledger.app.ui.shiftDateScope
import com.smartledger.app.ui.summarizeMonthsWithFilter
import com.smartledger.app.ui.timestampToDateString
import com.smartledger.app.ui.timestampToYearMonth
import com.smartledger.app.domain.currency.CurrencyCode
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.domain.currency.ExchangeRatesSnapshot
import com.smartledger.app.domain.parser.AmountParser
import com.smartledger.app.domain.parser.BillImportParser
import com.smartledger.app.domain.parser.BillPasswordRequiredException
import com.smartledger.app.domain.parser.CategoryClassifier
import com.smartledger.app.domain.parser.CreditCardSmsParser
import com.smartledger.app.domain.parser.DedupKeyGenerator
import com.smartledger.app.domain.parser.ExclusionMatcher
import com.smartledger.app.domain.parser.NotificationParser
import com.smartledger.app.domain.parser.PaymentAccessibilityParser
import com.smartledger.app.update.AppUpdateManager
import net.lingala.zip4j.io.outputstream.ZipOutputStream as Zip4jOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ParserAndExclusionTest {

    @Test
    fun parseWeChatAndAlipayNotifications() {
        val wx = NotificationParser.parse(
            packageName = NotificationParser.WECHAT_PACKAGE,
            title = "微信支付",
            content = "你已向瑞幸咖啡付款19.80元",
            timestampMs = 1733630400000L
        )
        assertNotNull(wx)
        assertEquals(1980L, wx!!.amountCents)
        assertEquals("瑞幸咖啡", wx.counterparty)
        assertEquals(ExpenseCategory.DINING, wx.category)
        assertEquals(TransactionSource.WECHAT_NOTIFICATION, wx.source)

        // 普通好友聊天包含金额，不应被误识别为支付通知
        val chat = NotificationParser.parse(
            packageName = NotificationParser.WECHAT_PACKAGE,
            title = "张三",
            content = "中午吃饭花了50元"
        )
        assertNull(chat)

        val ali = NotificationParser.parse(
            packageName = NotificationParser.ALIPAY_PACKAGE,
            title = "支付宝通知",
            content = "你通过支付宝向滴滴出行付款1528.50元"
        )
        assertNotNull(ali)
        assertEquals(152850L, ali!!.amountCents)
        assertEquals("滴滴出行", ali.counterparty)
        assertEquals(ExpenseCategory.TRANSPORT, ali.category)
    }

    @Test
    fun parseAgriculturalBankSmsOnlyAndConvertForeignCurrency() {
        val rates = ExchangeRatesSnapshot(
            usdToCny = 7.20,
            jpyToCny = 0.05,
            myrToCny = 1.60
        )

        // 1. 中国农业银行人民币消费应正常采集
        val abcCny = CreditCardSmsParser.parse(
            sender = "95599",
            body = "【中国农业银行】您尾号8848的信用卡于12月08日在山姆会员商店完成网上消费交易人民币268.50元。",
            ratesSnapshot = rates
        )
        assertNotNull(abcCny)
        assertEquals(26850L, abcCny!!.amountCents)
        assertEquals("8848", abcCny.cardLast4)
        assertEquals("中国农业银行", abcCny.bankName)
        assertEquals("山姆会员商店", abcCny.counterparty)
        assertEquals(ExpenseCategory.GROCERIES, abcCny.category)

        // 2. 真实农行马来西亚林吉特消费（后跟美元可用余额，绝不能把5371.53美元当成支出！）
        val realAbcMyr1 = CreditCardSmsParser.parse(
            sender = "1069095599",
            body = "【中国农业银行】您7898的信用卡(附属卡)12月8日11:24消费9.20马来西亚林吉特，可用余额5371.53美元，如有外币欠款以入账为准。",
            ratesSnapshot = rates
        )
        assertNotNull(realAbcMyr1)
        assertEquals(1472L, realAbcMyr1!!.amountCents) // 9.20 * 1.60 = 14.72 元
        assertEquals("7898", realAbcMyr1.cardLast4)
        assertEquals("农业银行(7898)消费", realAbcMyr1.counterparty)
        assertTrue(realAbcMyr1.note.contains("MYR 9.20"))
        assertFalse(realAbcMyr1.note.contains("USD"))

        val realAbcMyr2 = CreditCardSmsParser.parse(
            sender = "1069095599",
            body = "【中国农业银行】您7898的信用卡(附属卡)12月9日9:59消费14.20马来西亚林吉特，可用余额5368.10美元，如有外币欠款以入账为准。",
            ratesSnapshot = rates
        )
        assertNotNull(realAbcMyr2)
        assertEquals(2272L, realAbcMyr2!!.amountCents) // 14.20 * 1.60 = 22.72 元
        assertEquals("7898", realAbcMyr2.cardLast4)

        // 2b. 真实农行返现短信必须忽略不计入
        val realAbcCashback = CreditCardSmsParser.parse(
            sender = "1069095599",
            body = "【中国农业银行】您尾号7898的信用卡(附属卡)12月8日20:21返现1.00美元，戳go.abchina.com/k/A9D查询可用余额。",
            ratesSnapshot = rates
        )
        assertNull(realAbcCashback)

        // 2c. 其他外币（马币 / 美元 / 日元）与带余额场景测试
        val abcMyr = CreditCardSmsParser.parse(
            sender = "95599",
            body = "【中国农业银行】您尾号8848的信用卡于12月08日在GRAB消费马币25.00元，可用余额3200.00美元。",
            ratesSnapshot = rates
        )
        assertNotNull(abcMyr)
        assertEquals(4000L, abcMyr!!.amountCents) // 25.00 * 1.60 = 40.00 元
        assertTrue(abcMyr.note.contains("MYR 25.00"))

        val abcUsd = CreditCardSmsParser.parse(
            sender = "95599",
            body = "【中国农业银行】您尾号8848信用卡在Amazon消费美元10.00，可用余额5000.00美元。",
            ratesSnapshot = rates
        )
        assertNotNull(abcUsd)
        assertEquals(7200L, abcUsd!!.amountCents) // 10.00 * 7.20 = 72.00 元
        assertTrue(abcUsd.note.contains("USD 10.00"))

        val abcJpy = CreditCardSmsParser.parse(
            sender = "95599",
            body = "【中国农业银行】您尾号8848信用卡在LAWSON消费日元2000，可用余额5000.00美元。",
            ratesSnapshot = rates
        )
        assertNotNull(abcJpy)
        assertEquals(10000L, abcJpy!!.amountCents) // 2000 * 0.05 = 100.00 元
        assertTrue(abcJpy.note.contains("JPY 2000"))

        // 3. 其他银行（招行、工行等）消费短信一律不采集
        val cmb = CreditCardSmsParser.parse(
            sender = "95555",
            body = "【招商银行】您尾号8848的信用卡于12月08日在山姆会员商店消费人民币268.50元。",
            ratesSnapshot = rates
        )
        assertNull(cmb)

        val icbc = CreditCardSmsParser.parse(
            sender = "95588",
            body = "【工商银行】您尾号1234的信用卡消费人民币120.00元。",
            ratesSnapshot = rates
        )
        assertNull(icbc)

        // 4. 农行验证码与还款通知必须过滤
        val otp = CreditCardSmsParser.parse(
            sender = "95599",
            body = "【中国农业银行】验证码123456，您正在支付100.00元，请勿泄露。",
            ratesSnapshot = rates
        )
        assertNull(otp)

        val repay = CreditCardSmsParser.parse(
            sender = "95599",
            body = "【中国农业银行】您尾号1234的信用卡已还款3500.00元。",
            ratesSnapshot = rates
        )
        assertNull(repay)
    }

    @Test
    fun parseOnlineExchangeRatesAndConvertCurrencies() {
        val sampleJson = """
            {"result":"success","base_code":"CNY","rates":{"USD":0.1388888889,"JPY":20.0,"MYR":0.625}}
        """.trimIndent()
        val parsed = ExchangeRateManager.parseRatesJson(sampleJson)
        assertNotNull(parsed)
        val (usdToCny, jpyToCny, myrToCny) = parsed!!
        assertEquals(7.20, usdToCny, 0.01)
        assertEquals(0.05, jpyToCny, 0.001)
        assertEquals(1.60, myrToCny, 0.01)

        val snap = ExchangeRatesSnapshot(usdToCny = 7.20, jpyToCny = 0.05, myrToCny = 1.60)
        assertEquals(7200L, ExchangeRateManager.convertToCnyCents(10.0, CurrencyCode.USD, snap))
        assertEquals(500L, ExchangeRateManager.convertToCnyCents(100.0, CurrencyCode.JPY, snap))
        assertEquals(16000L, ExchangeRateManager.convertToCnyCents(100.0, CurrencyCode.MYR, snap))
        assertEquals(100.0, ExchangeRateManager.convertCnyTo(160.0, CurrencyCode.MYR, snap), 0.01)
    }

    @Test
    fun parseWeChatCsvBillAndSkipRefund() {
        val csv = """
            微信支付账单明细
            导出时间：2026-12-08
            ----------------------
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态
            2026-12-08 09:15:00,商户消费,星巴克咖啡,拿铁,支出,¥36.00,零钱,支付成功
            2026-12-08 10:00:00,商户消费,淘宝商家,耳机,支出,¥199.00,招商银行(8848),已全额退款
            2026-12-08 12:30:00,转入零钱通,零钱通,转入,/,¥500.00,零钱,支付成功
        """.trimIndent()

        val list = BillImportParser.parseCsvText(csv, "微信支付账单.csv")
        assertEquals(1, list.size)
        assertEquals("星巴克咖啡", list[0].counterparty)
        assertEquals(3600L, list[0].amountCents)
        assertEquals(TransactionType.EXPENSE, list[0].type)
    }

    @Test
    fun matchCounterpartyExclusionRules() {
        val rules = listOf(
            ExclusionRuleEntity(
                id = 1,
                pattern = "零钱通",
                matchType = ExclusionMatchType.CONTAINS,
                action = ExclusionAction.MARK_EXCLUDED,
                enabled = true
            ),
            ExclusionRuleEntity(
                id = 2,
                pattern = "公司报销专用",
                matchType = ExclusionMatchType.EXACT,
                action = ExclusionAction.DROP_ON_CAPTURE,
                enabled = true
            ),
            ExclusionRuleEntity(
                id = 3,
                pattern = "^测试商户\\d+$",
                matchType = ExclusionMatchType.REGEX,
                action = ExclusionAction.MARK_EXCLUDED,
                enabled = true
            ),
            ExclusionRuleEntity(
                id = 4,
                pattern = "瑞幸咖啡",
                matchType = ExclusionMatchType.CONTAINS,
                action = ExclusionAction.MARK_EXCLUDED,
                enabled = false
            )
        )

        assertEquals(1L, ExclusionMatcher.findMatchingRule("转入零钱通", rules)?.id)
        assertEquals(2L, ExclusionMatcher.findMatchingRule("公司报销专用", rules)?.id)
        assertNull(ExclusionMatcher.findMatchingRule("公司报销专用店", rules))
        assertEquals(3L, ExclusionMatcher.findMatchingRule("测试商户007", rules)?.id)
        // 已禁用的规则不应生效
        assertNull(ExclusionMatcher.findMatchingRule("瑞幸咖啡", rules))
    }

    @Test
    fun amountParserAndDedupKeyStability() {
        assertEquals(123456L, AmountParser.parseToCents("¥1,234.56"))
        assertEquals("1234.56", AmountParser.formatCents(123456L))
        assertEquals(ExpenseCategory.HOUSING, CategoryClassifier.classify("国家电网电费"))

        val k1 = DedupKeyGenerator.generate(
            TransactionSource.WECHAT_NOTIFICATION, 1980L, "瑞幸咖啡", 1733630410000L
        )
        val k2 = DedupKeyGenerator.generate(
            TransactionSource.WECHAT_NOTIFICATION, 1980L, "瑞幸咖啡 ", 1733630425000L
        )
        assertEquals(k1, k2)
    }

    @Test
    fun parseWeChatXlsxAndEncryptedZipBill() {
        val xlsxBytes = buildSampleWeChatXlsx()
        val directList = BillImportParser.parseBytes("微信支付账单流水文件.xlsx", xlsxBytes)
        assertEquals(2, directList.size)
        assertEquals("瑞幸咖啡", directList[0].counterparty)
        assertEquals(1980L, directList[0].amountCents)
        assertEquals(TransactionSource.WECHAT_BILL_IMPORT, directList[0].source)
        assertEquals("山姆会员商店", directList[1].counterparty)
        assertEquals(26850L, directList[1].amountCents)
        assertTrue(directList[1].note.contains("周末采购"))

        // 打包成微信风格的加密 ZIP（6位数字密码）
        val encryptedZip = ByteArrayOutputStream().use { bos ->
            Zip4jOutputStream(bos, "123456".toCharArray()).use { zos ->
                val params = ZipParameters().apply {
                    fileNameInZip = "微信支付账单流水文件.xlsx"
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.ZIP_STANDARD
                }
                zos.putNextEntry(params)
                zos.write(xlsxBytes)
                zos.closeEntry()
            }
            bos.toByteArray()
        }

        // 不传密码应抛出 BillPasswordRequiredException
        try {
            BillImportParser.parseBytes("微信支付账单.zip", encryptedZip)
            fail("Expected BillPasswordRequiredException")
        } catch (e: BillPasswordRequiredException) {
            assertFalse(e.wrongPassword)
        }

        // 传入正确密码应成功解密并解析内部 Excel
        val decryptedList = BillImportParser.parseBytes("微信支付账单.zip", encryptedZip, password = "123456")
        assertEquals(2, decryptedList.size)
        assertEquals("瑞幸咖啡", decryptedList[0].counterparty)
    }

    @Test
    fun parseUpdateManifestsAndCompareVersions() {
        val githubJson = """
            {
              "tag_name": "v1.2.0",
              "body": "1. 适配微信 Excel 账单\n2. 新增自动更新",
              "assets": [
                {"name": "checksums.txt", "browser_download_url": "https://example.com/checksums.txt"},
                {"name": "smart-ledger-v1.2.0.apk", "browser_download_url": "https://example.com/smart-ledger-v1.2.0.apk"}
              ]
            }
        """.trimIndent()
        val ghInfo = AppUpdateManager.parseUpdateInfo(githubJson)
        assertNotNull(ghInfo)
        assertEquals("1.2.0", ghInfo!!.versionName)
        assertEquals("https://example.com/smart-ledger-v1.2.0.apk", ghInfo.apkUrl)

        val customJson = """
            {
              "versionCode": 3,
              "versionName": "1.2.1",
              "apkUrl": "http://192.168.1.10:8080/smart-ledger.apk",
              "releaseNotes": "局域网测试更新包"
            }
        """.trimIndent()
        val customInfo = AppUpdateManager.parseUpdateInfo(customJson)
        assertNotNull(customInfo)
        assertEquals(3, customInfo!!.versionCode)
        assertEquals("1.2.1", customInfo.versionName)

        assertTrue(AppUpdateManager.isNewerVersion("1.2.0", null, "1.1.0", 2))
        assertTrue(AppUpdateManager.isNewerVersion("1.1.0", 3, "1.1.0", 2))
        assertFalse(AppUpdateManager.isNewerVersion("1.1.0", 2, "1.1.0", 2))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.9", 1, "1.1.0", 2))
        assertEquals(
            "https://api.github.com/repos/demo/smart-ledger/releases/latest",
            AppUpdateManager.normalizeSourceUrl("demo/smart-ledger")
        )
    }

    @Test
    fun ignoreRefundAndReturnAcrossAllParsers() {
        val rates = ExchangeRatesSnapshot(usdToCny = 7.20, jpyToCny = 0.048, myrToCny = 1.62)

        // 1. 农行信用卡退还/退回短信不应算进支出
        assertNull(
            CreditCardSmsParser.parse(
                sender = "1069095599",
                body = "【中国农业银行】您7898的信用卡(附属卡)12月8日消费退还9.20马来西亚林吉特，可用余额5380.73美元。",
                ratesSnapshot = rates
            )
        )
        assertNull(
            CreditCardSmsParser.parse(
                sender = "95599",
                body = "【中国农业银行】您尾号7898的信用卡12月9日入账退回50.00元。",
                ratesSnapshot = rates
            )
        )

        // 2. 微信/支付宝退还通知不应算进支出
        assertNull(
            NotificationParser.parse(
                packageName = "com.tencent.mm",
                title = "微信支付",
                content = "商户已退还您¥39.90，已原路退回至零钱"
            )
        )
        assertNull(
            NotificationParser.parse(
                packageName = "com.eg.android.AlipayGphone",
                title = "支付宝",
                content = "退款到账¥128.00，已退回银行卡"
            )
        )

        // 3. 账单 CSV/Excel 中的退还、已退还、对方已退还均不计入支出
        val csv = """
            支付宝交易记录明细
            交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态
            2026-10-05 12:00:00,日用百货,哔哩哔哩会员购,毛绒娃娃,支出,10.00,账户余额,交易成功
            2026-10-05 12:05:00,退款,哔哩哔哩会员购,退还押金,支出,10.00,账户余额,已退还
            2026-10-05 12:08:00,商户消费,某商家,商品退还,支出,25.00,余额宝,支付成功
            2026-10-05 12:10:00,商户消费,某商家,退回差价,其他,15.00,余额宝,对方已退还
        """.trimIndent()
        val parsed = BillImportParser.parseCsvText(csv, "支付宝账单.csv")
        assertEquals(1, parsed.size)
        assertEquals("哔哩哔哩会员购", parsed[0].counterparty)
        assertEquals(1000L, parsed[0].amountCents)
        assertEquals(TransactionType.EXPENSE, parsed[0].type)
    }

    private fun buildSampleWeChatXlsx(): ByteArray {
        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="12" uniqueCount="12">
              <si><t>微信支付账单明细</t></si>
              <si><t>交易时间</t></si>
              <si><t>交易类型</t></si>
              <si><t>交易对方</t></si>
              <si><t>商品</t></si>
              <si><t>收/支</t></si>
              <si><t>金额(元)</t></si>
              <si><t>支付方式</t></si>
              <si><t>当前状态</t></si>
              <si><t>备注</t></si>
              <si><t>瑞幸咖啡</t></si>
              <si><t>支出</t></si>
            </sst>
        """.trimIndent()

        // 第 1 行标题，第 2 行表头，第 3 行字符串时间+sharedString，第 4 行 Excel 序列号日期+inlineStr 富文本
        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c></row>
                <row r="2">
                  <c r="A2" t="s"><v>1</v></c>
                  <c r="B2" t="s"><v>2</v></c>
                  <c r="C2" t="s"><v>3</v></c>
                  <c r="D2" t="s"><v>4</v></c>
                  <c r="E2" t="s"><v>5</v></c>
                  <c r="F2" t="s"><v>6</v></c>
                  <c r="G2" t="s"><v>7</v></c>
                  <c r="H2" t="s"><v>8</v></c>
                  <c r="I2" t="s"><v>9</v></c>
                </row>
                <row r="3">
                  <c r="A3" t="inlineStr"><is><t>2026-12-08 09:15:00</t></is></c>
                  <c r="B3" t="inlineStr"><is><t>商户消费</t></is></c>
                  <c r="C3" t="s"><v>10</v></c>
                  <c r="D3" t="inlineStr"><is><t>生椰拿铁</t></is></c>
                  <c r="E3" t="s"><v>11</v></c>
                  <c r="F3" t="inlineStr"><is><t>¥19.80</t></is></c>
                  <c r="G3" t="inlineStr"><is><t>零钱</t></is></c>
                  <c r="H3" t="inlineStr"><is><t>支付成功</t></is></c>
                  <c r="I3" t="inlineStr"><is><t>/</t></is></c>
                </row>
                <row r="4">
                  <c r="A4"><v>46364.5</v></c>
                  <c r="B4" t="inlineStr"><is><t>商户消费</t></is></c>
                  <c r="C4" t="inlineStr"><is><r><t>山姆</t></r><r><t>会员商店</t></r></is></c>
                  <c r="D4" t="inlineStr"><is><t>日用品</t></is></c>
                  <c r="E4" t="s"><v>11</v></c>
                  <c r="F4"><v>268.50</v></c>
                  <c r="G4" t="inlineStr"><is><t>招商银行(8848)</t></is></c>
                  <c r="H4" t="inlineStr"><is><t>支付成功</t></is></c>
                  <c r="I4" t="inlineStr"><is><t>周末采购</t></is></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        return ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
                zos.write(sharedStringsXml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zos.write(sheet1Xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            bos.toByteArray()
        }
    }

    @Test
    fun filterExcludeSingleCategoryAndSource() {
        val sample = listOf(
            TransactionEntity(
                id = 1, amountCents = 2500, type = TransactionType.EXPENSE,
                source = TransactionSource.WECHAT_NOTIFICATION, category = ExpenseCategory.DINING,
                counterparty = "沙县小吃", timestamp = 1_760_000_000_000L, dedupKey = "k1"
            ),
            TransactionEntity(
                id = 2, amountCents = 12000, type = TransactionType.EXPENSE,
                source = TransactionSource.ALIPAY_BILL_IMPORT, category = ExpenseCategory.SHOPPING,
                counterparty = "淘宝购物", timestamp = 1_760_000_000_000L, dedupKey = "k2"
            ),
            TransactionEntity(
                id = 3, amountCents = 500, type = TransactionType.EXPENSE,
                source = TransactionSource.CREDIT_CARD_SMS, category = ExpenseCategory.TRANSPORT,
                counterparty = "地铁出行", timestamp = 1_760_000_000_000L, dedupKey = "k3"
            )
        )

        // 排除单个分类：只排掉购物，其余全部保留
        val excludeShopping = FilterState(
            selectedCategories = setOf(ExpenseCategory.SHOPPING),
            excludeCategories = true
        )
        val afterCatExclude = sample.filter { matchesLedgerFilter(it, excludeShopping) }
        assertEquals(listOf(1L, 3L), afterCatExclude.map { it.id })

        // 包含模式：仅看购物
        val includeShopping = FilterState(
            selectedCategories = setOf(ExpenseCategory.SHOPPING),
            excludeCategories = false
        )
        assertEquals(listOf(2L), sample.filter { matchesLedgerFilter(it, includeShopping) }.map { it.id })

        // 排除单个渠道：排除微信，保留支付宝与农行信用卡
        val excludeWechat = FilterState(
            selectedSources = setOf(SourceFilter.WECHAT),
            excludeSources = true
        )
        assertEquals(listOf(2L, 3L), sample.filter { matchesLedgerFilter(it, excludeWechat) }.map { it.id })
    }

    @Test
    fun manualDateAndMonthTimestamps() {
        val dayTs = manualDateToTimestampMs("2026-10-05", nowMs = 1_796_800_000_000L)
        assertEquals("2026-10-05", timestampToDateString(dayTs))
        assertEquals("2026-10", timestampToYearMonth(dayTs))

        val monthTs = manualYearMonthToTimestampMs("2026-08")
        assertEquals("2026-08", timestampToYearMonth(monthTs))
        assertEquals("2026-08-01", timestampToDateString(monthTs))
    }

    @Test
    fun parseWeChatCollapsedTngAndBocNotifications() {
        val rates = ExchangeRatesSnapshot(usdToCny = 7.20, jpyToCny = 0.048, myrToCny = 1.62)

        // 1. 微信多条折叠前缀 & 扣费/无重复关键词格式 & 余额尾部剥离
        val wcCollapsed = NotificationParser.parse(
            packageName = NotificationParser.WECHAT_PACKAGE,
            title = "微信支付",
            content = "[2条]微信支付: 已扣费¥23.50，商户：蜜雪冰城，零钱余额520.00元",
            ratesSnapshot = rates
        )
        assertNotNull(wcCollapsed)
        assertEquals(TransactionSource.WECHAT_NOTIFICATION, wcCollapsed!!.source)
        assertEquals(2350L, wcCollapsed.amountCents)
        assertEquals("蜜雪冰城", wcCollapsed.counterparty)

        // 标题已明确是“微信支付”，正文仅给金额也能识别
        val wcCompact = NotificationParser.parse(
            packageName = NotificationParser.WECHAT_PACKAGE,
            title = "微信支付",
            content = "微信支付: ¥16.80",
            ratesSnapshot = rates
        )
        assertNotNull(wcCompact)
        assertEquals(1680L, wcCompact!!.amountCents)

        // 2. Touch 'n Go eWallet (TNG) 马币消费自动换算人民币
        val tngPay = NotificationParser.parse(
            packageName = NotificationParser.TNG_PACKAGE,
            title = "Payment Successful",
            content = "You have paid RM 12.50 to Zus Coffee via DuitNow QR. Remaining balance RM 200.00",
            ratesSnapshot = rates
        )
        assertNotNull(tngPay)
        assertEquals(TransactionSource.TNG_NOTIFICATION, tngPay!!.source)
        assertEquals(TransactionType.EXPENSE, tngPay.type)
        assertEquals(2025L, tngPay.amountCents) // 12.50 * 1.62 = 20.25 CNY
        assertEquals("Zus Coffee", tngPay.counterparty)
        assertTrue(tngPay.note.contains("MYR 12.50"))

        // TNG 充值应忽略（防止与银行卡支出重复计算）
        val tngReload = NotificationParser.parse(
            packageName = NotificationParser.TNG_PACKAGE,
            title = "Reload Successful",
            content = "You have reloaded RM 100.00 to your Touch 'n Go eWallet.",
            ratesSnapshot = rates
        )
        assertNull(tngReload)

        // 3. 中国银行 App 人民币与外币通知（含余额剥离与缤纷生活包名）
        val bocCny = NotificationParser.parse(
            packageName = NotificationParser.BOC_PACKAGE,
            title = "动账提醒",
            content = "您尾号6688的借记卡消费人民币42.50元，商户：全家便利店，交易后余额3210.00元。",
            ratesSnapshot = rates
        )
        assertNotNull(bocCny)
        assertEquals(TransactionSource.BOC_NOTIFICATION, bocCny!!.source)
        assertEquals(TransactionType.EXPENSE, bocCny.type)
        assertEquals(4250L, bocCny.amountCents)
        assertEquals("全家便利店", bocCny.counterparty)
        assertEquals("中国银行(尾号6688)", bocCny.bankName)

        val bocCreditUsd = NotificationParser.parse(
            packageName = NotificationParser.BOC_CREDIT_PACKAGE,
            title = "缤纷生活消费提醒",
            content = "您尾号9012的信用卡消费USD 10.00，可用余额5000.00美元。",
            ratesSnapshot = rates
        )
        assertNotNull(bocCreditUsd)
        assertEquals(TransactionSource.BOC_NOTIFICATION, bocCreditUsd!!.source)
        assertEquals(7200L, bocCreditUsd.amountCents)
        assertTrue(bocCreditUsd.note.contains("USD 10.00"))

        // 中国银行退款通知应忽略
        val bocRefund = NotificationParser.parse(
            packageName = NotificationParser.BOC_PACKAGE,
            title = "动账提醒",
            content = "您尾号6688的借记卡退款入账人民币42.50元，当前余额3252.50元。",
            ratesSnapshot = rates
        )
        assertNull(bocRefund)

        // 渠道筛选匹配验证
        assertTrue(matchesSourceFilter(TransactionSource.TNG_NOTIFICATION, SourceFilter.TNG))
        assertTrue(matchesSourceFilter(TransactionSource.BOC_NOTIFICATION, SourceFilter.BOC))
    }

    @Test
    fun parseAccessibilityPaymentSuccessScreensAndRejectHistoryPages() {
        val rates = ExchangeRatesSnapshot(usdToCny = 7.20, jpyToCny = 0.048, myrToCny = 1.62)

        // 1. 微信小程序支付成功页（¥ 与数字拆成两行节点）
        val wechatMiniProgram = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf("支付成功", "霸王茶姬点单小程序", "¥", "18.50", "完成"),
            ratesSnapshot = rates
        )
        assertNotNull(wechatMiniProgram.transaction)
        assertEquals(TransactionSource.WECHAT_NOTIFICATION, wechatMiniProgram.transaction!!.source)
        assertEquals(1850L, wechatMiniProgram.transaction!!.amountCents)
        assertEquals("霸王茶姬点单小程序", wechatMiniProgram.transaction!!.counterparty)

        // 2. TNG 支付成功页（RM 折算）
        val tngScreen = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.TNG_PACKAGE,
            screenTexts = listOf("Payment Successful", "RM 12.80", "Paid to", "Zus Coffee", "Done"),
            ratesSnapshot = rates
        )
        assertNotNull(tngScreen.transaction)
        assertEquals(TransactionSource.TNG_NOTIFICATION, tngScreen.transaction!!.source)
        assertEquals(2074L, tngScreen.transaction!!.amountCents) // 12.80 * 1.62 = 20.736 -> 2074
        assertEquals("Zus Coffee", tngScreen.transaction!!.counterparty)

        // 3. 历史账单详情页与退款页必须拒绝
        val historyPage = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf("账单详情", "支付成功", "瑞幸咖啡", "¥29.00", "交易单号", "42000023456"),
            ratesSnapshot = rates
        )
        assertNull(historyPage.transaction)

        val refundPage = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf("退款成功", "哔哩哔哩会员购", "¥10.00", "完成"),
            ratesSnapshot = rates
        )
        assertNull(refundPage.transaction)
    }

    @Test
    fun buildDailySummariesAggregatesMonthDaysAndSkipsExcluded() {
        val tsDay5 = manualDateToTimestampMs("2026-12-05")
        val tsDay12 = manualDateToTimestampMs("2026-12-12")
        val txs = listOf(
            TransactionEntity(
                amountCents = 2500L,
                type = TransactionType.EXPENSE,
                source = TransactionSource.WECHAT_NOTIFICATION,
                category = ExpenseCategory.DINING,
                counterparty = "蜜雪冰城",
                timestamp = tsDay5,
                dedupKey = "d1"
            ),
            TransactionEntity(
                amountCents = 9900L,
                type = TransactionType.EXPENSE,
                source = TransactionSource.ALIPAY_NOTIFICATION,
                category = ExpenseCategory.OTHER,
                counterparty = "屏蔽项",
                timestamp = tsDay5,
                isExcluded = true,
                dedupKey = "d2"
            ),
            TransactionEntity(
                amountCents = 50000L,
                type = TransactionType.INCOME,
                source = TransactionSource.MANUAL,
                category = ExpenseCategory.OTHER,
                counterparty = "兼职收入",
                timestamp = tsDay12,
                dedupKey = "d3"
            )
        )

        val days = buildDailySummariesForMonth("2026-12", txs)
        assertEquals(31, days.size)
        val day5 = days.first { it.date == "2026-12-05" }
        assertEquals(2500L, day5.expenseCents)
        assertEquals(0L, day5.incomeCents)
        assertEquals(2, day5.txCount)

        val day12 = days.first { it.date == "2026-12-12" }
        assertEquals(0L, day12.expenseCents)
        assertEquals(50000L, day12.incomeCents)
        assertEquals(1, day12.txCount)
    }

    @Test
    fun parseRealAlipayPromoNotificationAndBocFoldedAlert() {
        // 真实支付宝交易提醒（末尾带“点击领1元话费券”，必须精准抓出 49.50 元而非 1 元）
        val alipayReal = NotificationParser.parse(
            packageName = NotificationParser.ALIPAY_PACKAGE,
            title = "交易提醒",
            content = "你有一笔49.50元的支出，点击领1元话费券。"
        )
        assertNotNull(alipayReal)
        assertEquals(TransactionSource.ALIPAY_NOTIFICATION, alipayReal!!.source)
        assertEquals(TransactionType.EXPENSE, alipayReal.type)
        assertEquals(4950L, alipayReal.amountCents)

        // 真实中国银行隐私折叠通知：不崩溃并给出明确诊断原因
        val bocFolded = NotificationParser.parseWithReason(
            packageName = NotificationParser.BOC_PACKAGE,
            title = "您有1条消息",
            content = "借记卡动账提醒"
        )
        assertNull(bocFolded.transaction)
        assertTrue(bocFolded.reason.contains("隐私折叠"))

        // 更新源安全 HTTPS 校验
        assertTrue(AppUpdateManager.isSafeHttpsUrl("https://api.github.com/repos/yarmurasame/smart-ledger/releases/latest"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("http://192.168.1.10:8080/smart-ledger.apk"))
        assertFalse(AppUpdateManager.isSafeHttpsUrl("file:///sdcard/evil.apk"))
    }

    @Test
    fun buildCounterpartySuggestionsMatchesHistoryAndPreferredCategory() {
        val txs = listOf(
            TransactionEntity(
                id = 1, amountCents = 1800, source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "瑞幸咖啡", category = ExpenseCategory.DINING, timestamp = 1000L, dedupKey = "s1"
            ),
            TransactionEntity(
                id = 2, amountCents = 2100, source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "瑞幸咖啡", category = ExpenseCategory.DINING, timestamp = 2000L, dedupKey = "s2"
            ),
            TransactionEntity(
                id = 3, amountCents = 1500, source = TransactionSource.ALIPAY_NOTIFICATION,
                counterparty = "瑞幸咖啡", category = ExpenseCategory.OTHER, timestamp = 3000L, dedupKey = "s3"
            ),
            TransactionEntity(
                id = 4, amountCents = 4950, source = TransactionSource.ALIPAY_NOTIFICATION,
                counterparty = "哔哩哔哩会员购", category = ExpenseCategory.SHOPPING, timestamp = 4000L, dedupKey = "s4"
            ),
            TransactionEntity(
                id = 5, amountCents = 1000, source = TransactionSource.MANUAL,
                counterparty = "手动记账", category = ExpenseCategory.OTHER, timestamp = 5000L, dedupKey = "s5"
            )
        )
        val rules = listOf(
            CounterpartyCategoryRuleEntity(
                id = 1, counterparty = "哔哩哔哩会员购", category = ExpenseCategory.ENTERTAINMENT, updatedAt = 6000L
            )
        )

        // 空查询按历史频次优先，且排除占位名“手动记账”
        val top = buildCounterpartySuggestions(txs, rules, query = "")
        assertEquals(listOf("瑞幸咖啡", "哔哩哔哩会员购"), top.map { it.name })
        // 瑞幸咖啡历史 2 次餐饮 > 1 次其他 -> 自动推荐餐饮美食
        assertEquals(ExpenseCategory.DINING, top[0].suggestedCategory)
        assertEquals(3, top[0].txCount)
        // 哔哩哔哩会员购有固定规则 -> 优先使用固定规则分类（娱乐休闲）
        assertEquals(ExpenseCategory.ENTERTAINMENT, top[1].suggestedCategory)

        // 输入关键词模糊匹配
        val matched = buildCounterpartySuggestions(txs, rules, query = "瑞幸")
        assertEquals(1, matched.size)
        assertEquals("瑞幸咖啡", matched[0].name)
    }

    @Test
    fun dualCaptureAutoMergeAndWeChatResultPageWithRateAndDetailBtn() {
        // 1. 真实支付宝港币汇率支付成功页（截图 19:58:12）
        val alipayHkd = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.ALIPAY_PACKAGE,
            screenTexts = listOf(
                "支付成功 ¥ 139.54",
                "BILIBILI GAME",
                "¥ 139.54",
                "付款方式",
                "中国银行储蓄卡(0038)",
                "汇率",
                "1 港币 = 0.85722 人民币",
                "去看看",
                "完成",
                "回首页"
            )
        )
        assertNotNull(alipayHkd.transaction)
        assertEquals(13954L, alipayHkd.transaction!!.amountCents)
        assertEquals("BILIBILI GAME", alipayHkd.transaction!!.counterparty)

        // 2. 微信支付成功页即使带「账单详情」按钮与「标价/汇率」行，只要有「完成/返回商家」也应正常采集
        val wechatGamePay = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf(
                "支付成功",
                "BILIBILI GAME",
                "使用零钱通支付",
                "¥ 6.91",
                "账单详情",
                "标价 8.07港币",
                "汇率 1港币=0.856480人民币",
                "返回商家"
            )
        )
        assertNotNull(wechatGamePay.transaction)
        assertEquals(691L, wechatGamePay.transaction!!.amountCents)
        assertEquals("BILIBILI GAME", wechatGamePay.transaction!!.counterparty)

        // 3. 同渠道 1 秒内「通知监听 + 无障碍屏幕采集」应自动合并，不进待确认弹窗
        val existingNotify = TransactionEntity(
            id = 10,
            amountCents = 13954L,
            type = TransactionType.EXPENSE,
            source = TransactionSource.ALIPAY_NOTIFICATION,
            counterparty = "支付宝商户",
            note = "交易提醒",
            rawText = "交易提醒 你有一笔139.54元的支出",
            timestamp = 1_796_817_491_000L,
            dedupKey = "notify1"
        )
        val incomingScreen = ParsedTransaction(
            amountCents = 13954L,
            type = TransactionType.EXPENSE,
            source = TransactionSource.ALIPAY_NOTIFICATION,
            counterparty = "BILIBILI GAME",
            note = "屏幕自动采集",
            rawText = "[屏幕采集] 支付成功 ¥ 139.54 | BILIBILI GAME",
            timestamp = 1_796_817_492_000L
        )
        assertTrue(LedgerRepository.shouldAutoMergeDualCapture(existingNotify, incomingScreen))
        assertTrue(LedgerRepository.isGenericCounterparty(existingNotify.counterparty))
        assertFalse(LedgerRepository.isGenericCounterparty(incomingScreen.counterparty))

        // 跨渠道（例如支付宝 vs 中国银行）则不应静默合并，保留给用户确认
        val incomingBoc = incomingScreen.copy(source = TransactionSource.BOC_NOTIFICATION)
        assertFalse(LedgerRepository.shouldAutoMergeDualCapture(existingNotify, incomingBoc))
    }

    @Test
    fun parseMinimalWeChatScanPayResultPage() {
        // 真实微信扫码支付结果页：仅 4 个极简节点（图 1：支付成功 / 异环 / ¥ 98.00 / 完成）
        val scanResult = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf("支付成功", "异环", "¥ 98.00", "完成")
        )
        assertNotNull(scanResult.transaction)
        assertEquals(TransactionSource.WECHAT_NOTIFICATION, scanResult.transaction!!.source)
        assertEquals(9800L, scanResult.transaction!!.amountCents)
        assertEquals("异环", scanResult.transaction!!.counterparty)

        // 兼容微信单节点多行换行合并或 contentDescription 逗号合并文案
        val mergedNewline = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf("支付成功\n异环\n¥ 98.00\n完成")
        )
        assertNotNull(mergedNewline.transaction)
        assertEquals(9800L, mergedNewline.transaction!!.amountCents)
        assertEquals("异环", mergedNewline.transaction!!.counterparty)

        val mergedCommaDesc = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.WECHAT_PACKAGE,
            screenTexts = listOf("支付成功，异环，¥98.00，完成")
        )
        assertNotNull(mergedCommaDesc.transaction)
        assertEquals(9800L, mergedCommaDesc.transaction!!.amountCents)
        assertEquals("异环", mergedCommaDesc.transaction!!.counterparty)
    }

    @Test
    fun rejectAlipayHomeMessageCardAndParseAlipayPlusMerchant() {
        // 1. 支付宝首页带「1小时前 ¥139.54」或「1条新支付消息 ¥4.24」卡片必须彻底跳过
        val alipayHomeOldTx = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.ALIPAY_PACKAGE,
            screenTexts = listOf(
                "松开刷新", "雪兰莪", "搜索框", "搜索", "惠出境", "更多操作",
                "扫一扫", "境外支付", "境外出行", "支付成功", "1小时前", "¥139.54"
            )
        )
        assertNull(alipayHomeOldTx.transaction)

        val alipayHomeNewMsg = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.ALIPAY_PACKAGE,
            screenTexts = listOf(
                "松开刷新", "雪兰莪", "搜索框", "扫一扫", "1条新支付消息", "支付成功", "¥4.24"
            )
        )
        assertNull(alipayHomeNewMsg.transaction)

        // 2. 真实 Alipay+ 境外支付成功页：跳过「商家处理中 / 商家收款成功」，精准提取 SUPERMOM SDN BHD 和 ¥4.24
        val alipayPlusSuccess = PaymentAccessibilityParser.parseWithReason(
            packageName = NotificationParser.ALIPAY_PACKAGE,
            screenTexts = listOf(
                "商家处理中，请稍候 ¥ 4.24",
                "商家处理中，请稍候",
                "4.24",
                "订单金额：2.60马来西亚林吉特",
                "支付成功",
                "商家处理中",
                "商家收款成功",
                "SUPERMOM SDN BHD",
                "¥ 4.24",
                "付款方式"
            )
        )
        assertNotNull(alipayPlusSuccess.transaction)
        assertEquals(424L, alipayPlusSuccess.transaction!!.amountCents)
        assertEquals("SUPERMOM SDN BHD", alipayPlusSuccess.transaction!!.counterparty)
    }

    @Test
    fun defaultManualDateFollowsViewedMonthAndEditTimestampPreservesClock() {
        // 在 10 月页面手动添加，默认日期自动落在 10 月
        val octScope = DateScope(mode = DateScopeMode.MONTH, yearMonth = "2026-10")
        assertEquals("2026-10-10", defaultManualDateForScope(octScope, todayDate = "2026-12-10"))

        // 若今天是 31 日但查看 2 月，自动夹紧到 2 月末，绝不越界
        val febScope = DateScope(mode = DateScopeMode.MONTH, yearMonth = "2026-02")
        assertEquals("2026-02-28", defaultManualDateForScope(febScope, todayDate = "2026-03-31"))

        // 当月页面保持今天
        val curScope = DateScope(mode = DateScopeMode.MONTH, yearMonth = "2026-12")
        assertEquals("2026-12-10", defaultManualDateForScope(curScope, todayDate = "2026-12-10"))

        // 日期范围页面：今天不在范围内时落在范围结束日
        val rangeScope = DateScope(mode = DateScopeMode.DATE_RANGE, startDate = "2026-11-01", endDate = "2026-11-15")
        assertEquals("2026-11-15", defaultManualDateForScope(rangeScope, todayDate = "2026-12-10"))

        // 详情页修改日期与时分秒
        val orig = buildDateTimeTimestampMs("2026-12-09", 20, 47, 29)
        val moved = replaceDatePreserveClock(orig, "2026-10-15")
        assertEquals("2026-10-15", timestampToDateString(moved))
        assertEquals("2026-10", timestampToYearMonth(moved))
    }

    @Test
    fun blockFuturePeriodNavigationAndClampDates() {
        val today = "2026-12-11"
        val maxYm = "2026-12"

        assertEquals("2026-12-11", clampDateToToday("2026-12-25", today))
        assertEquals("2026-12-05", clampDateToToday("2026-12-05", today))
        assertEquals("2026-12", clampYearMonthToCurrent("2027-01", maxYm))
        assertEquals("2026-11", clampYearMonthToCurrent("2026-11", maxYm))

        // 按月：当前月禁止继续向未来翻页
        val curMonthScope = DateScope(mode = DateScopeMode.MONTH, yearMonth = "2026-12")
        assertFalse(canShiftScopeForward(curMonthScope, today))
        val stayedMonth = shiftDateScope(curMonthScope, +1, today)
        assertEquals("2026-12", stayedMonth.yearMonth)

        // 按月：上月可以翻到当月，且结束日夹紧到今天
        val prevMonthScope = DateScope(mode = DateScopeMode.MONTH, yearMonth = "2026-11")
        assertTrue(canShiftScopeForward(prevMonthScope, today))
        val movedToCurMonth = shiftDateScope(prevMonthScope, +1, today)
        assertEquals("2026-12", movedToCurMonth.yearMonth)
        assertEquals("2026-12-11", movedToCurMonth.endDate)

        // 按单日：今天禁止继续向未来翻页
        val todayScope = DateScope(mode = DateScopeMode.SINGLE_DAY, singleDate = "2026-12-11", yearMonth = "2026-12")
        assertFalse(canShiftScopeForward(todayScope, today))
        assertEquals("2026-12-11", shiftDateScope(todayScope, +1, today).singleDate)
        assertEquals("2026-12-10", shiftDateScope(todayScope, -1, today).singleDate)

        // 日期范围：向后平移若超出今天，右对齐夹紧到今天并保持跨度
        val nearTodayRange = DateScope(
            mode = DateScopeMode.DATE_RANGE,
            startDate = "2026-12-05",
            endDate = "2026-12-09",
            yearMonth = "2026-12"
        )
        assertTrue(canShiftScopeForward(nearTodayRange, today))
        val shiftedRange = shiftDateScope(nearTodayRange, +1, today)
        assertEquals("2026-12-07", shiftedRange.startDate)
        assertEquals("2026-12-11", shiftedRange.endDate)
        assertFalse(canShiftScopeForward(shiftedRange, today))
    }

    @Test
    fun multiMonthFilterSupportsIncludeExcludeAndSearch() {
        val txs = listOf(
            TransactionEntity(
                id = 1L,
                amountCents = 2000L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.DINING,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "瑞幸咖啡",
                note = "早茶",
                timestamp = buildDateTimeTimestampMs("2026-11-10", 9, 0),
                dedupKey = "k1"
            ),
            TransactionEntity(
                id = 2L,
                amountCents = 5000L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.ENTERTAINMENT,
                source = TransactionSource.ALIPAY_NOTIFICATION,
                counterparty = "哔哩哔哩",
                note = "大会员",
                timestamp = buildDateTimeTimestampMs("2026-11-15", 12, 0),
                dedupKey = "k2"
            ),
            TransactionEntity(
                id = 3L,
                amountCents = 3000L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.DINING,
                source = TransactionSource.ALIPAY_NOTIFICATION,
                counterparty = "星巴克",
                note = "下午茶",
                timestamp = buildDateTimeTimestampMs("2026-12-02", 15, 0),
                dedupKey = "k3"
            ),
            TransactionEntity(
                id = 4L,
                amountCents = 1000L,
                type = TransactionType.INCOME,
                category = ExpenseCategory.OTHER,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "退款AA",
                note = "",
                timestamp = buildDateTimeTimestampMs("2026-12-03", 16, 0),
                dedupKey = "k4"
            ),
            TransactionEntity(
                id = 5L,
                amountCents = 9900L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.DINING,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "已屏蔽商户",
                note = "",
                timestamp = buildDateTimeTimestampMs("2026-12-05", 10, 0),
                isExcluded = true,
                dedupKey = "k5"
            )
        )

        // 1. 仅看餐饮美食：11月=2000，12月=3000（已排除的 9900 不计入有效支出），两月均值=2500
        val diningOnly = MultiMonthFilterState(selectedCategories = setOf(ExpenseCategory.DINING))
        val diningMap = summarizeMonthsWithFilter(txs, diningOnly)
        assertEquals(2000L, diningMap["2026-11"]?.expenseCents)
        assertEquals(3000L, diningMap["2026-12"]?.expenseCents)
        assertEquals(9900L, diningMap["2026-12"]?.excludedExpenseCents)

        // 2. 排除休闲娱乐 + 排除微信：只剩 12月 支付宝 星巴克 3000
        val excludeFilter = MultiMonthFilterState(
            selectedSources = setOf(SourceFilter.WECHAT),
            excludeSources = true,
            selectedCategories = setOf(ExpenseCategory.ENTERTAINMENT),
            excludeCategories = true
        )
        val excludedMap = summarizeMonthsWithFilter(txs, excludeFilter)
        assertNull(excludedMap["2026-11"])
        assertEquals(3000L, excludedMap["2026-12"]?.expenseCents)

        // 3. 关键词筛选：只匹配「咖啡」
        val searchFilter = MultiMonthFilterState(searchQuery = "咖啡")
        assertTrue(matchesMultiMonthFilter(txs[0], searchFilter))
        assertFalse(matchesMultiMonthFilter(txs[1], searchFilter))
        assertEquals(2000L, summarizeMonthsWithFilter(txs, searchFilter)["2026-11"]?.expenseCents)
    }

    @Test
    fun sectionPreferencesToggleResetAndSerialize() {
        val defaultState = SectionVisibilityState()
        assertTrue(defaultState.isVisible(AppSection.STATS_MONTHLY_CHART))
        assertFalse(defaultState.isVisible(AppSection.STATS_BUDGET))
        assertTrue(defaultState.isVisible(AppSection.MORE_CAPTURE_IMPORT))
        assertFalse(defaultState.isVisible(AppSection.MORE_SIMULATOR))

        val customized = defaultState
            .setVisible(AppSection.STATS_BUDGET, true)
            .setVisible(AppSection.STATS_MONTHLY_CHART, false)
            .setVisible(AppSection.MORE_SIMULATOR, true)

        assertTrue(customized.isVisible(AppSection.STATS_BUDGET))
        assertFalse(customized.isVisible(AppSection.STATS_MONTHLY_CHART))
        assertTrue(customized.isVisible(AppSection.MORE_SIMULATOR))

        // 序列化与反序列化保持一致，忽略未知键
        val encoded = SectionPreferences.serializeVisibleKeys(customized.visibleSections) + "unknown_key"
        val restored = SectionPreferences.parseVisibleKeys(encoded)
        assertEquals(customized.visibleSections, restored)

        // 仅重置统计页分组，不影响更多页已修改的偏好
        val resetStatsOnly = customized.resetGroup(SectionGroup.STATS)
        assertTrue(resetStatsOnly.isVisible(AppSection.STATS_MONTHLY_CHART))
        assertFalse(resetStatsOnly.isVisible(AppSection.STATS_BUDGET))
        assertTrue(resetStatsOnly.isVisible(AppSection.MORE_SIMULATOR))
    }

    @Test
    fun counterpartyHistorySummaryAggregatesMultipleRecords() {
        val t1 = buildDateTimeTimestampMs("2026-10-05", 10, 0)
        val t2 = buildDateTimeTimestampMs("2026-11-12", 14, 30)
        val t3 = buildDateTimeTimestampMs("2026-12-09", 18, 20)
        val t4 = buildDateTimeTimestampMs("2026-12-10", 9, 15)

        val all = listOf(
            TransactionEntity(
                id = 1L,
                amountCents = 1980L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.DINING,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "瑞幸咖啡",
                timestamp = t1,
                dedupKey = "c1"
            ),
            TransactionEntity(
                id = 2L,
                amountCents = 2420L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.DINING,
                source = TransactionSource.ALIPAY_NOTIFICATION,
                counterparty = " 瑞幸咖啡 ",
                timestamp = t3,
                dedupKey = "c2"
            ),
            TransactionEntity(
                id = 3L,
                amountCents = 500L,
                type = TransactionType.INCOME,
                category = ExpenseCategory.OTHER,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "瑞幸咖啡",
                timestamp = t2,
                dedupKey = "c3"
            ),
            TransactionEntity(
                id = 4L,
                amountCents = 3000L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.DINING,
                source = TransactionSource.MANUAL,
                counterparty = "瑞幸咖啡",
                timestamp = t4,
                isExcluded = true,
                dedupKey = "c4"
            ),
            TransactionEntity(
                id = 5L,
                amountCents = 8800L,
                type = TransactionType.EXPENSE,
                category = ExpenseCategory.SHOPPING,
                source = TransactionSource.WECHAT_NOTIFICATION,
                counterparty = "星巴克",
                timestamp = t4,
                dedupKey = "c5"
            )
        )

        val summary = buildCounterpartyHistorySummary("瑞幸咖啡", all)
        assertEquals(4, summary.totalCount)
        assertEquals(2, summary.validExpenseCount)
        assertEquals(4400L, summary.validExpenseCents)
        assertEquals(2200L, summary.avgExpenseCents)
        assertEquals(500L, summary.validIncomeCents)
        assertEquals(1, summary.excludedCount)
        assertEquals(t1, summary.firstTimestampMs)
        assertEquals(t4, summary.lastTimestampMs)
        // 默认按时间倒序排列
        assertEquals(listOf(4L, 2L, 3L, 1L), summary.records.map { it.id })
    }

    @Test
    fun sensitivePaymentInputClassesAreSkippedToAvoidRiskAlerts() {
        assertTrue(PaymentAccessibilityService.isSensitivePaymentInputClass("com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI"))
        assertTrue(PaymentAccessibilityService.isSensitivePaymentInputClass("com.alipay.android.msp.ui.widget.FpFullViewCompatDialog"))
        assertTrue(PaymentAccessibilityService.isSensitivePaymentInputClass("com.tencent.mm.plugin.remittance.ui.RemittanceAdapterUI"))
        assertTrue(PaymentAccessibilityService.isSensitivePaymentInputClass("com.tencent.mm.wallet_core.ui.SafePasswordKeyboard"))
        // 支付成功结果页允许放行
        assertFalse(PaymentAccessibilityService.isSensitivePaymentInputClass("com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoNewUI"))
        assertFalse(PaymentAccessibilityService.isSensitivePaymentInputClass("com.tencent.mm.plugin.mall.ui.PaidOrderSuccessUI"))
        assertFalse(PaymentAccessibilityService.isSensitivePaymentInputClass("com.alipay.mobile.nebulax.integration.mpaas.activity.XRiverActivity"))
    }

    @Test
    fun recordNoticeFormatIsShortAndClear() {
        val (expTitle, expBody) = BudgetNotifier.formatRecordNoticeText(
            RecordedTransactionNotice(
                amountCents = 1980L,
                type = TransactionType.EXPENSE,
                counterparty = "瑞幸咖啡",
                category = ExpenseCategory.DINING,
                source = TransactionSource.WECHAT_NOTIFICATION,
                isExcluded = false
            )
        )
        assertEquals("已记账 -¥19.80", expTitle)
        assertEquals("瑞幸咖啡 · 餐饮美食 · 微信", expBody)

        val (incTitle, incBody) = BudgetNotifier.formatRecordNoticeText(
            RecordedTransactionNotice(
                amountCents = 12345L,
                type = TransactionType.INCOME,
                counterparty = "一个特别长特别长的境外收款商户有限公司名称",
                category = ExpenseCategory.OTHER,
                source = TransactionSource.ALIPAY_NOTIFICATION,
                isExcluded = true
            )
        )
        assertEquals("已记账(不计入) +¥123.45", incTitle)
        assertTrue(incBody.startsWith("一个特别长特别长的境外收款…"))
        assertTrue(incBody.endsWith("· 支付宝"))
    }

    @Test
    fun parseMaeMaybankNotificationsAndKeepAccessibilityIsolated() {
        val rates = ExchangeRatesSnapshot(usdToCny = 7.25, jpyToCny = 0.048, myrToCny = 1.60)

        // 1. DuitNow QR 支出（马币自动折算人民币）
        val qrSpend = NotificationParser.parse(
            packageName = NotificationParser.MAE_PACKAGE,
            title = "MAE DuitNow QR Payment",
            content = "You have paid RM 15.00 to ZUS COFFEE via DuitNow QR.",
            ratesSnapshot = rates
        )
        assertNotNull(qrSpend)
        assertEquals(TransactionSource.MAE_NOTIFICATION, qrSpend!!.source)
        assertEquals(TransactionType.EXPENSE, qrSpend.type)
        assertEquals(2400L, qrSpend.amountCents)
        assertEquals("ZUS COFFEE", qrSpend.counterparty)
        assertTrue(matchesSourceFilter(qrSpend.source, SourceFilter.MAE))

        // 2. MAE 实体卡消费 + 尾号识别
        val cardSpend = NotificationParser.parse(
            packageName = NotificationParser.M2U_PACKAGE,
            title = "Maybank Card Alert",
            content = "Your Maybank card ending 4321 was used for MYR 20.00 at 99 SPEEDMART on 16/12/2026.",
            ratesSnapshot = rates
        )
        assertNotNull(cardSpend)
        assertEquals(3200L, cardSpend!!.amountCents)
        assertEquals("4321", cardSpend.cardLast4)
        assertEquals("99 SPEEDMART", cardSpend.counterparty)

        // 3. 收款收入通知
        val incoming = NotificationParser.parse(
            packageName = NotificationParser.MAE_PACKAGE,
            title = "Money Received",
            content = "You have received RM 50.00 from ALICE TAN.",
            ratesSnapshot = rates
        )
        assertNotNull(incoming)
        assertEquals(TransactionType.INCOME, incoming!!.type)
        assertEquals(8000L, incoming.amountCents)

        // 4. Secure2u 审批、失败交易、推广必须忽略
        assertNull(
            NotificationParser.parse(
                packageName = NotificationParser.MAE_PACKAGE,
                title = "Secure2u Approval",
                content = "Tap to approve payment of RM 88.00 to SHOPEE.",
                ratesSnapshot = rates
            )
        )
        assertNull(
            NotificationParser.parse(
                packageName = NotificationParser.MAE_PACKAGE,
                title = "Payment Failed",
                content = "Your payment of RM 35.00 to GRAB was unsuccessful.",
                ratesSnapshot = rates
            )
        )

        // 5. 无障碍服务白名单绝对隔离 MAE
        assertTrue(NotificationParser.isWatchedPackage(NotificationParser.MAE_PACKAGE))
        assertFalse(NotificationParser.isAccessibilityWatchedPackage(NotificationParser.MAE_PACKAGE))
        assertFalse(NotificationParser.isAccessibilityWatchedPackage(NotificationParser.M2U_PACKAGE))
    }
}
