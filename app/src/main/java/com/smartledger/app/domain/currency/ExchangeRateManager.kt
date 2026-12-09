package com.smartledger.app.domain.currency

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

enum class CurrencyCode(
    val code: String,
    val displayName: String,
    val symbol: String
) {
    CNY("CNY", "人民币", "¥"),
    USD("USD", "美元", "$"),
    JPY("JPY", "日元", "JPY"),
    MYR("MYR", "马币", "RM")
}

data class ExchangeRatesSnapshot(
    val usdToCny: Double = DEFAULT_USD_TO_CNY,
    val jpyToCny: Double = DEFAULT_JPY_TO_CNY,
    val myrToCny: Double = DEFAULT_MYR_TO_CNY,
    val updatedAtText: String = "内置默认汇率"
) {
    fun rateToCny(currency: CurrencyCode): Double = when (currency) {
        CurrencyCode.CNY -> 1.0
        CurrencyCode.USD -> usdToCny
        CurrencyCode.JPY -> jpyToCny
        CurrencyCode.MYR -> myrToCny
    }

    companion object {
        const val DEFAULT_USD_TO_CNY = 7.25
        const val DEFAULT_JPY_TO_CNY = 0.048
        const val DEFAULT_MYR_TO_CNY = 1.63
    }
}

object ExchangeRateManager {
    private const val PREF_NAME = "smart_ledger_exchange_rates"
    private const val KEY_USD = "rate_usd_to_cny"
    private const val KEY_JPY = "rate_jpy_to_cny"
    private const val KEY_MYR = "rate_myr_to_cny"
    private const val KEY_UPDATED_AT = "rate_updated_at"

    private val apiEndpoints = listOf(
        "https://open.er-api.com/v6/latest/CNY",
        "https://api.exchangerate-api.com/v4/latest/CNY"
    )

    @Volatile
    private var cachedSnapshot: ExchangeRatesSnapshot = ExchangeRatesSnapshot()

    fun init(context: Context): ExchangeRatesSnapshot {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val usd = prefs.getString(KEY_USD, null)?.toDoubleOrNull()
            ?.takeIf { it > 0.0 } ?: ExchangeRatesSnapshot.DEFAULT_USD_TO_CNY
        val jpy = prefs.getString(KEY_JPY, null)?.toDoubleOrNull()
            ?.takeIf { it > 0.0 } ?: ExchangeRatesSnapshot.DEFAULT_JPY_TO_CNY
        val myr = prefs.getString(KEY_MYR, null)?.toDoubleOrNull()
            ?.takeIf { it > 0.0 } ?: ExchangeRatesSnapshot.DEFAULT_MYR_TO_CNY
        val updatedAt = prefs.getString(KEY_UPDATED_AT, null) ?: "内置默认汇率"

        val snap = ExchangeRatesSnapshot(
            usdToCny = usd,
            jpyToCny = jpy,
            myrToCny = myr,
            updatedAtText = updatedAt
        )
        cachedSnapshot = snap
        return snap
    }

    fun currentSnapshot(): ExchangeRatesSnapshot = cachedSnapshot

    fun saveCustomRates(
        context: Context,
        usdToCny: Double,
        jpyToCny: Double,
        myrToCny: Double,
        sourceLabel: String = "手动设置"
    ): ExchangeRatesSnapshot {
        val nowText = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date())
        val updatedLabel = "$sourceLabel ($nowText)"
        val snap = ExchangeRatesSnapshot(
            usdToCny = usdToCny,
            jpyToCny = jpyToCny,
            myrToCny = myrToCny,
            updatedAtText = updatedLabel
        )
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_USD, usdToCny.toString())
            .putString(KEY_JPY, jpyToCny.toString())
            .putString(KEY_MYR, myrToCny.toString())
            .putString(KEY_UPDATED_AT, updatedLabel)
            .apply()
        cachedSnapshot = snap
        return snap
    }

    /**
     * 将指定币种金额换算为人民币（分）。
     */
    fun convertToCnyCents(
        amount: Double,
        currency: CurrencyCode,
        snapshot: ExchangeRatesSnapshot = cachedSnapshot
    ): Long {
        if (amount <= 0.0) return 0L
        val cny = amount * snapshot.rateToCny(currency)
        return (cny * 100.0).roundToLong().coerceAtLeast(1L)
    }

    /**
     * 将人民币（元）换算为目标币种金额。
     */
    fun convertCnyTo(
        cnyAmount: Double,
        target: CurrencyCode,
        snapshot: ExchangeRatesSnapshot = cachedSnapshot
    ): Double {
        val rate = snapshot.rateToCny(target)
        return if (rate > 0.0) cnyAmount / rate else 0.0
    }

    /**
     * 联网拉取最新 CNY 基准汇率（USD / JPY / MYR -> CNY）。
     */
    fun fetchLatestOnlineRates(context: Context): Result<ExchangeRatesSnapshot> {
        var lastError: Throwable? = null
        for (urlStr in apiEndpoints) {
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 10_000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    lastError = IllegalStateException("HTTP $code")
                    continue
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()

                val parsed = parseRatesJson(body)
                if (parsed != null) {
                    val (usdToCny, jpyToCny, myrToCny) = parsed
                    val snap = saveCustomRates(
                        context = context,
                        usdToCny = round4(usdToCny),
                        jpyToCny = round5(jpyToCny),
                        myrToCny = round4(myrToCny),
                        sourceLabel = "在线实时汇率"
                    )
                    return Result.success(snap)
                }
            } catch (e: Throwable) {
                lastError = e
            }
        }
        return Result.failure(lastError ?: IllegalStateException("获取汇率失败"))
    }

    /**
     * 解析 `{"rates": {"USD": 0.138, "JPY": 20.8, "MYR": 0.613}}`（基准为 1 CNY）
     * 返回 Triple(1 USD -> CNY, 1 JPY -> CNY, 1 MYR -> CNY)。
     */
    internal fun parseRatesJson(rawJson: String): Triple<Double, Double, Double>? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val rates = root.optJSONObject("rates") ?: return null
        val cnyToUsd = rates.optDouble("USD", Double.NaN)
        val cnyToJpy = rates.optDouble("JPY", Double.NaN)
        val cnyToMyr = rates.optDouble("MYR", Double.NaN)
        if (cnyToUsd.isNaN() || cnyToJpy.isNaN() || cnyToMyr.isNaN()) return null
        if (cnyToUsd <= 0.0 || cnyToJpy <= 0.0 || cnyToMyr <= 0.0) return null
        return Triple(1.0 / cnyToUsd, 1.0 / cnyToJpy, 1.0 / cnyToMyr)
    }

    private fun round4(v: Double): Double = (v * 10_000.0).roundToLong() / 10_000.0
    private fun round5(v: Double): Double = (v * 100_000.0).roundToLong() / 100_000.0
}
