package com.smartledger.app.domain.parser

import com.smartledger.app.data.model.TransactionSource
import com.smartledger.app.data.model.TransactionType
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.inputstream.ZipInputStream as Zip4jInputStream
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToLong

class BillPasswordRequiredException(
    val wrongPassword: Boolean = false,
    message: String = if (wrongPassword) "解压密码错误，请重新输入" else "该账单压缩包已加密，请输入解压密码"
) : Exception(message)

class UnsupportedLegacyXlsException(
    message: String = "检测到旧版 .xls 文件，请使用微信/支付宝直接导出的 .xlsx 或另存为 .xlsx/.csv 后导入"
) : Exception(message)

object BillImportParser {
    private val dateFormats = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy/MM/dd HH:mm",
        "yyyy-M-d H:mm:ss",
        "yyyy/M/d H:mm:ss",
        "yyyy-M-d H:mm",
        "yyyy/M/d H:mm",
        "yyyy-MM-dd",
        "yyyy/MM/dd"
    )

    fun parseStream(
        fileName: String,
        inputStream: InputStream,
        password: String? = null
    ): List<ParsedTransaction> {
        val bytes = inputStream.readBytes()
        return parseBytes(fileName, bytes, password)
    }

    fun parseBytes(
        fileName: String,
        bytes: ByteArray,
        password: String? = null
    ): List<ParsedTransaction> {
        if (bytes.isEmpty()) return emptyList()

        // 1. 检测旧版二进制 .xls (OLE2 Compound File: D0 CF 11 E0)
        if (isOle2Header(bytes)) {
            throw UnsupportedLegacyXlsException()
        }

        // 2. 通过 ZIP 魔数 (PK\x03\x04) 或后缀自动识别 XLSX / ZIP 压缩包
        if (isZipHeader(bytes) || fileName.lowercase(Locale.ROOT).endsWith(".xlsx") || fileName.lowercase(Locale.ROOT).endsWith(".zip")) {
            val zipEntries = inspectZipContainer(bytes, password)
            // 如果是 XLSX（包含 xl/worksheets/*.xml）
            val hasWorksheet = zipEntries.keys.any {
                it.lowercase(Locale.ROOT).startsWith("xl/worksheets/") && it.lowercase(Locale.ROOT).endsWith(".xml")
            }
            if (hasWorksheet) {
                val allRows = readXlsxRowsFromEntries(zipEntries)
                return allRows.flatMap { sheetRows -> parseRows(sheetRows, fileName) }
            }

            // 如果是微信 / 支付宝导出的 ZIP 压缩包（里面装着 .xlsx 或 .csv）
            val innerBill = zipEntries.entries.firstOrNull { (name, _) ->
                val lower = name.lowercase(Locale.ROOT)
                !lower.startsWith("__macosx/") && (lower.endsWith(".xlsx") || lower.endsWith(".csv"))
            }
            if (innerBill != null) {
                return parseBytes(innerBill.key, innerBill.value, password = null)
            }

            // 若包内是旧版 .xls
            if (zipEntries.keys.any { it.lowercase(Locale.ROOT).endsWith(".xls") }) {
                throw UnsupportedLegacyXlsException()
            }
        }

        // 3. 兜底按 CSV 文本解析（自动识别 UTF-8 / GBK）
        val text = decodeCsvBytes(bytes)
        val rows = text.lineSequence().map { parseCsvLine(it) }.toList()
        return parseRows(rows, fileName)
    }

    fun parseCsvText(csvText: String, fileName: String = "bill.csv"): List<ParsedTransaction> {
        val rows = csvText.lineSequence().map { parseCsvLine(it) }.toList()
        return parseRows(rows, fileName)
    }

    private fun isZipHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
    }

    private fun isOle2Header(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0xD0.toByte() &&
            bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() &&
            bytes[3] == 0xE0.toByte()
    }

    private fun inspectZipContainer(bytes: ByteArray, password: String?): Map<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        try {
            Zip4jInputStream(ByteArrayInputStream(bytes), password?.toCharArray()).use { zis ->
                var header = zis.nextEntry
                while (header != null) {
                    if (!header.isDirectory) {
                        if (header.isEncrypted && password.isNullOrEmpty()) {
                            throw BillPasswordRequiredException(wrongPassword = false)
                        }
                        entries[header.fileName] = zis.readBytes()
                    }
                    header = zis.nextEntry
                }
            }
            return entries
        } catch (e: BillPasswordRequiredException) {
            throw e
        } catch (e: ZipException) {
            val isPasswordIssue = e.type == ZipException.Type.WRONG_PASSWORD ||
                e.message?.contains("password", ignoreCase = true) == true ||
                e.message?.contains("encrypt", ignoreCase = true) == true
            if (isPasswordIssue) {
                throw BillPasswordRequiredException(wrongPassword = !password.isNullOrEmpty())
            }
            // 回退标准 ZipInputStream（兼容极少数特殊 XLSX 头）
            return readStandardZip(bytes)
        } catch (_: Exception) {
            return readStandardZip(bytes)
        }
    }

    private fun readStandardZip(bytes: ByteArray): Map<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    private fun parseRows(rows: List<List<String>>, fileName: String): List<ParsedTransaction> {
        if (rows.isEmpty()) return emptyList()

        // 定位表头行（同时包含“交易时间”与“金额”或“交易对方”）
        val headerIndex = rows.indexOfFirst { row ->
            val joined = row.joinToString(",")
            joined.contains("交易时间") && (joined.contains("交易对方") || joined.contains("金额"))
        }
        if (headerIndex < 0) return emptyList()

        val headers = rows[headerIndex].map { it.trim().removePrefix("\uFEFF") }
        val isAlipay = rows.take(headerIndex + 1).any { row ->
            row.any { it.contains("支付宝") || it.contains("Alipay", ignoreCase = true) }
        } || fileName.contains("alipay", ignoreCase = true) ||
            fileName.contains("支付宝") ||
            headers.any { it.contains("商品说明") || it.contains("收/付款方式") }

        val source = if (isAlipay) {
            TransactionSource.ALIPAY_BILL_IMPORT
        } else {
            TransactionSource.WECHAT_BILL_IMPORT
        }

        val timeIdx = headers.indexOfFirst { it.contains("交易时间") }
        val txTypeIdx = headers.indexOfFirst { it.contains("交易类型") || it.contains("交易分类") }
        val partyIdx = headers.indexOfFirst { it.contains("交易对方") }
        val itemIdx = headers.indexOfFirst { it.contains("商品") }
        val directionIdx = headers.indexOfFirst { it.contains("收/支") || it == "收支" }
        val amountIdx = headers.indexOfFirst { it.contains("金额") }
        val statusIdx = headers.indexOfFirst { it.contains("状态") }
        val payMethodIdx = headers.indexOfFirst { it.contains("支付方式") || it.contains("收/付款方式") }
        val remarkIdx = headers.indexOfFirst { it.contains("备注") }

        if (timeIdx < 0 || amountIdx < 0) return emptyList()

        val skipStatusKeywords = listOf(
            "已全额退款", "已退款", "交易关闭", "已撤销", "已退还", "对方已退还", "已退回", "支付失败", "已关闭"
        )
        val refundKeywords = listOf(
            "退还", "退款", "退回", "原路退回", "返还", "退货", "退费", "退票", "冲正", "撤销"
        )

        val result = mutableListOf<ParsedTransaction>()
        for (i in (headerIndex + 1) until rows.size) {
            val row = rows[i]
            if (row.size <= maxOf(timeIdx, amountIdx)) continue

            val rawTime = row.getOrNull(timeIdx)?.trim().orEmpty()
            val rawAmount = row.getOrNull(amountIdx)?.trim().orEmpty()
            val direction = row.getOrNull(directionIdx)?.trim().orEmpty()
            val status = row.getOrNull(statusIdx)?.trim().orEmpty()
            val txTypeCol = row.getOrNull(txTypeIdx)?.trim().orEmpty()
            val counterpartyRaw = row.getOrNull(partyIdx)?.trim().orEmpty()
            val goods = row.getOrNull(itemIdx)?.trim().orEmpty().takeIf { it != "/" }.orEmpty()
            val remark = row.getOrNull(remarkIdx)?.trim().orEmpty().takeIf { it != "/" }.orEmpty()

            if (rawTime.isBlank() || rawAmount.isBlank()) continue
            if (skipStatusKeywords.any { status.contains(it) }) {
                continue
            }

            val refundProbeText = "$direction $status $txTypeCol $goods $remark"
            val isRefundRow = refundKeywords.any { refundProbeText.contains(it) }

            val type = when {
                direction.contains("收入") -> TransactionType.INCOME
                direction.contains("不计收支") || direction == "/" || direction.isBlank() -> TransactionType.TRANSFER
                direction.contains("支出") || direction.contains("付款") -> {
                    // 退还/退款类记录绝不算进支出
                    if (isRefundRow) TransactionType.TRANSFER else TransactionType.EXPENSE
                }
                else -> TransactionType.TRANSFER
            }

            // 默认只导入有效支出与收入（“不计收支”及退还/退款不作为支出）
            if (type == TransactionType.TRANSFER) continue

            val amountCents = AmountParser.parseToCents(rawAmount) ?: continue
            val timestamp = parseTimestamp(rawTime) ?: continue
            val counterparty = counterpartyRaw.ifBlank { "未知商户" }
            val payMethod = row.getOrNull(payMethodIdx)?.trim().orEmpty().takeIf { it != "/" }
            val combinedNote = listOf(goods, remark).filter { it.isNotBlank() }.distinct().joinToString(" · ")

            result += ParsedTransaction(
                amountCents = amountCents,
                type = type,
                source = source,
                counterparty = counterparty,
                category = CategoryClassifier.classify(counterparty, combinedNote),
                bankName = payMethod ?: if (isAlipay) "支付宝" else "微信支付",
                note = combinedNote,
                rawText = row.joinToString(" | "),
                timestamp = timestamp
            )
        }
        return result
    }

    private fun decodeCsvBytes(bytes: ByteArray): String {
        val utf8 = bytes.toString(Charsets.UTF_8)
        return if (utf8.contains("交易时间") || utf8.contains("交易对方") || !utf8.contains('\uFFFD')) {
            utf8
        } else {
            runCatching { String(bytes, Charset.forName("GBK")) }.getOrDefault(utf8)
        }
    }

    internal fun parseCsvLine(line: String): List<String> {
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    cells.add(current.toString().trim())
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        cells.add(current.toString().trim())
        return cells
    }

    internal fun parseTimestamp(raw: String): Long? {
        val cleaned = raw.trim().removePrefix("'")
        // 1. 先尝试常见日期时间字符串格式
        for (pattern in dateFormats) {
            val fmt = SimpleDateFormat(pattern, Locale.CHINA)
            fmt.isLenient = false
            val parsed = runCatching { fmt.parse(cleaned)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        // 2. 兼容 Excel 数字日期序列号（如 45634.3854166 -> 2024-12-08 09:15:00）
        val serial = cleaned.toDoubleOrNull()
        if (serial != null && serial in 30000.0..80000.0) {
            return excelSerialToMillis(serial)
        }
        return null
    }

    internal fun excelSerialToMillis(serial: Double): Long {
        val days = serial.toInt()
        val fractionalDay = serial - days
        val millisInDay = (fractionalDay * 86_400_000.0).roundToLong()
        val cal = Calendar.getInstance(TimeZone.getDefault(), Locale.CHINA).apply {
            clear()
            // Excel 1900 日期系统基准（含 1900 闰年偏移）：1899-12-30
            set(1899, Calendar.DECEMBER, 30, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, days)
        }
        return cal.timeInMillis + millisInDay
    }

    /**
     * 轻量 XLSX 读取器：解析 sharedStrings 与全部工作表 xl/worksheets/sheet*.xml。
     */
    internal fun readXlsxRows(bytes: ByteArray): List<List<String>> {
        val entries = inspectZipContainer(bytes, password = null)
        return readXlsxRowsFromEntries(entries).firstOrNull().orEmpty()
    }

    private fun readXlsxRowsFromEntries(entries: Map<String, ByteArray>): List<List<List<String>>> {
        val sharedStringsXml = entries.entries.firstOrNull {
            it.key.equals("xl/sharedStrings.xml", ignoreCase = true)
        }?.value
        val sharedStrings = sharedStringsXml?.let { parseSharedStrings(it) }.orEmpty()

        val sheets = entries.entries
            .filter { (k, _) ->
                val lower = k.lowercase(Locale.ROOT)
                lower.startsWith("xl/worksheets/sheet") && lower.endsWith(".xml")
            }
            .sortedBy { it.key.lowercase(Locale.ROOT) }

        return sheets.map { (_, xmlBytes) ->
            parseSheetXml(xmlBytes, sharedStrings)
        }
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(xmlBytes))
        val siNodes = doc.getElementsByTagName("si")
        val list = ArrayList<String>(siNodes.length)
        for (i in 0 until siNodes.length) {
            val si = siNodes.item(i) as? Element ?: continue
            val tNodes = si.getElementsByTagName("t")
            val sb = StringBuilder()
            for (j in 0 until tNodes.length) {
                sb.append(tNodes.item(j).textContent.orEmpty())
            }
            list.add(sb.toString())
        }
        return list
    }

    private fun parseSheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(xmlBytes))
        val rowNodes = doc.getElementsByTagName("row")
        val rows = ArrayList<List<String>>(rowNodes.length)

        for (i in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val cellNodes = rowEl.getElementsByTagName("c")
            val rowMap = linkedMapOf<Int, String>()
            var maxCol = -1
            for (j in 0 until cellNodes.length) {
                val cell = cellNodes.item(j) as? Element ?: continue
                val ref = cell.getAttribute("r")
                val colIndex = columnIndexFromRef(ref, j)
                if (colIndex > maxCol) maxCol = colIndex
                val cellType = cell.getAttribute("t")
                val value = when (cellType) {
                    "s" -> {
                        val idx = cell.getElementsByTagName("v").item(0)?.textContent?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        val tNodes = cell.getElementsByTagName("t")
                        val sb = StringBuilder()
                        for (k in 0 until tNodes.length) {
                            sb.append(tNodes.item(k).textContent.orEmpty())
                        }
                        sb.toString()
                    }
                    else -> cell.getElementsByTagName("v").item(0)?.textContent.orEmpty()
                }
                rowMap[colIndex] = value.trim()
            }
            if (maxCol >= 0) {
                val rowList = (0..maxCol).map { idx -> rowMap[idx].orEmpty() }
                rows.add(rowList)
            }
        }
        return rows
    }

    private fun columnIndexFromRef(ref: String, fallback: Int): Int {
        val letters = ref.takeWhile { it.isLetter() }.uppercase(Locale.ROOT)
        if (letters.isEmpty()) return fallback
        var index = 0
        for (ch in letters) {
            index = index * 26 + (ch - 'A' + 1)
        }
        return index - 1
    }
}
