package com.smartledger.app.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SectionGroup(val label: String) {
    STATS("统计页"),
    MORE("更多页")
}

enum class AppSection(
    val key: String,
    val title: String,
    val subtitle: String,
    val group: SectionGroup,
    val defaultVisible: Boolean,
    val accentColorHex: Long
) {
    // ---- 统计页板块 ----
    STATS_MONTHLY_CHART(
        key = "stats_monthly_chart",
        title = "每月柱状图",
        subtitle = "全年收支对比",
        group = SectionGroup.STATS,
        defaultVisible = true,
        accentColorHex = 0xFF42A5F5
    ),
    STATS_DAILY_CHART(
        key = "stats_daily_chart",
        title = "每天柱状图",
        subtitle = "单月每日消费",
        group = SectionGroup.STATS,
        defaultVisible = true,
        accentColorHex = 0xFF26A69A
    ),
    STATS_CATEGORY_PIE(
        key = "stats_category_pie",
        title = "分类占比",
        subtitle = "环形图与排行",
        group = SectionGroup.STATS,
        defaultVisible = true,
        accentColorHex = 0xFFFF7043
    ),
    STATS_TOP_COUNTERPARTIES(
        key = "stats_top_counterparties",
        title = "收款方排行",
        subtitle = "高频消费商户",
        group = SectionGroup.STATS,
        defaultVisible = true,
        accentColorHex = 0xFFAB47BC
    ),
    STATS_INCOME_LIST(
        key = "stats_income_list",
        title = "收入明细",
        subtitle = "当期收入清单",
        group = SectionGroup.STATS,
        defaultVisible = false,
        accentColorHex = 0xFF66BB6A
    ),
    STATS_BUDGET(
        key = "stats_budget",
        title = "月度预算",
        subtitle = "预算与超支提醒",
        group = SectionGroup.STATS,
        defaultVisible = false,
        accentColorHex = 0xFFFFCA28
    ),
    STATS_SOURCE_DIST(
        key = "stats_source_dist",
        title = "渠道分布",
        subtitle = "各支付渠道占比",
        group = SectionGroup.STATS,
        defaultVisible = false,
        accentColorHex = 0xFF5C6BC0
    ),

    // ---- 更多页板块 ----
    MORE_CAPTURE_IMPORT(
        key = "more_capture_import",
        title = "采集与导入",
        subtitle = "监听/短信/账单",
        group = SectionGroup.MORE,
        defaultVisible = true,
        accentColorHex = 0xFF29B6F6
    ),
    MORE_EXCHANGE_RATE(
        key = "more_exchange_rate",
        title = "汇率换算",
        subtitle = "美元/日元/马币",
        group = SectionGroup.MORE,
        defaultVisible = true,
        accentColorHex = 0xFF26C6DA
    ),
    MORE_EXCLUSION_RULES(
        key = "more_exclusion_rules",
        title = "排除与分类",
        subtitle = "忽略与固定规则",
        group = SectionGroup.MORE,
        defaultVisible = true,
        accentColorHex = 0xFFEC407A
    ),
    MORE_PRIVACY_SECURITY(
        key = "more_privacy_security",
        title = "隐私与安全",
        subtitle = "应用锁与脱敏",
        group = SectionGroup.MORE,
        defaultVisible = true,
        accentColorHex = 0xFF7E57C2
    ),
    MORE_APP_UPDATE(
        key = "more_app_update",
        title = "版本与更新",
        subtitle = "在线检查新版",
        group = SectionGroup.MORE,
        defaultVisible = true,
        accentColorHex = 0xFF66BB6A
    ),
    MORE_DATA_MANAGE(
        key = "more_data_manage",
        title = "备份与数据",
        subtitle = "加密备份/恢复/清空",
        group = SectionGroup.MORE,
        defaultVisible = true,
        accentColorHex = 0xFFEF5350
    ),
    MORE_SIMULATOR(
        key = "more_simulator",
        title = "模拟采集",
        subtitle = "一键测试解析",
        group = SectionGroup.MORE,
        defaultVisible = false,
        accentColorHex = 0xFFFFA726
    );

    companion object {
        fun defaultVisibleSections(): Set<AppSection> =
            entries.filter { it.defaultVisible }.toSet()

        fun byGroup(group: SectionGroup): List<AppSection> =
            entries.filter { it.group == group }

        fun fromKey(key: String): AppSection? =
            entries.firstOrNull { it.key == key }
    }
}

data class SectionVisibilityState(
    val visibleSections: Set<AppSection> = AppSection.defaultVisibleSections()
) {
    fun isVisible(section: AppSection): Boolean = section in visibleSections

    fun visibleInGroup(group: SectionGroup): List<AppSection> =
        AppSection.byGroup(group).filter { it in visibleSections }

    fun hiddenInGroup(group: SectionGroup): List<AppSection> =
        AppSection.byGroup(group).filter { it !in visibleSections }

    fun toggle(section: AppSection): SectionVisibilityState {
        val next = if (section in visibleSections) {
            visibleSections - section
        } else {
            visibleSections + section
        }
        return copy(visibleSections = next)
    }

    fun setVisible(section: AppSection, visible: Boolean): SectionVisibilityState {
        val next = if (visible) visibleSections + section else visibleSections - section
        return copy(visibleSections = next)
    }

    fun resetGroup(group: SectionGroup): SectionVisibilityState {
        val groupDefaults = AppSection.byGroup(group).filter { it.defaultVisible }.toSet()
        val others = visibleSections.filter { it.group != group }.toSet()
        return copy(visibleSections = others + groupDefaults)
    }
}

object SectionPreferences {
    private const val PREF_NAME = "smart_ledger_section_prefs"
    private const val KEY_INITIALIZED = "section_prefs_initialized_v1"
    private const val KEY_VISIBLE_KEYS = "visible_section_keys_v1"

    private val _state = MutableStateFlow(SectionVisibilityState())
    val state: StateFlow<SectionVisibilityState> = _state.asStateFlow()

    fun init(context: Context): SectionVisibilityState {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val loaded = if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
            SectionVisibilityState(AppSection.defaultVisibleSections())
        } else {
            val rawKeys = prefs.getStringSet(KEY_VISIBLE_KEYS, emptySet()).orEmpty()
            SectionVisibilityState(parseVisibleKeys(rawKeys))
        }
        _state.value = loaded
        return loaded
    }

    fun setSectionVisible(context: Context, section: AppSection, visible: Boolean): SectionVisibilityState {
        val updated = _state.value.setVisible(section, visible)
        persist(context, updated)
        return updated
    }

    fun saveState(context: Context, state: SectionVisibilityState) {
        persist(context, state)
    }

    fun resetToDefault(context: Context, group: SectionGroup? = null): SectionVisibilityState {
        val updated = if (group == null) {
            SectionVisibilityState(AppSection.defaultVisibleSections())
        } else {
            _state.value.resetGroup(group)
        }
        persist(context, updated)
        return updated
    }

    internal fun serializeVisibleKeys(sections: Set<AppSection>): Set<String> =
        sections.map { it.key }.toSet()

    internal fun parseVisibleKeys(keys: Set<String>): Set<AppSection> =
        keys.mapNotNull { AppSection.fromKey(it) }.toSet()

    private fun persist(context: Context, state: SectionVisibilityState) {
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIALIZED, true)
            .putStringSet(KEY_VISIBLE_KEYS, serializeVisibleKeys(state.visibleSections))
            .apply()
        _state.value = state
    }
}
