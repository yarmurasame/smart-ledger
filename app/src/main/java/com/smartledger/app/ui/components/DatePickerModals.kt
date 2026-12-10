package com.smartledger.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartledger.app.ui.clampDateToToday
import com.smartledger.app.ui.currentDateString
import com.smartledger.app.ui.currentYearMonth
import com.smartledger.app.ui.dateDaysAgoString
import com.smartledger.app.ui.dateStringToEndExclusiveMs
import com.smartledger.app.ui.dateStringToStartMs
import com.smartledger.app.ui.firstDayOfMonthString
import com.smartledger.app.ui.lastDayOfMonthString
import com.smartledger.app.ui.localDateStringToUtcMillis
import com.smartledger.app.ui.utcMillisToLocalDateString
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerSingleDatePickerDialog(
    initialDate: String,
    title: String = "选择日期",
    allowFutureDates: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val today = remember { currentDateString() }
    val todayYear = remember(today) { today.substringBefore("-").toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR) }
    val maxUtcMillis = remember(today) { localDateStringToUtcMillis(today) ?: Long.MAX_VALUE }
    val safeInitialDate = remember(initialDate, allowFutureDates, today) {
        if (allowFutureDates) initialDate else clampDateToToday(initialDate, today)
    }
    val initialUtc = remember(safeInitialDate, today) {
        localDateStringToUtcMillis(safeInitialDate) ?: localDateStringToUtcMillis(today)
    }
    val selectableDates = remember(allowFutureDates, maxUtcMillis, todayYear) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                return allowFutureDates || utcTimeMillis <= maxUtcMillis
            }

            override fun isSelectableYear(year: Int): Boolean {
                return allowFutureDates || year <= todayYear
            }
        }
    }
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialUtc,
        yearRange = if (allowFutureDates) 2000..(todayYear + 10) else 2000..todayYear,
        selectableDates = selectableDates
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = {
                    val rawSelected = pickerState.selectedDateMillis?.let { utcMillisToLocalDateString(it) }
                        ?: safeInitialDate
                    val finalSelected = if (allowFutureDates) rawSelected else clampDateToToday(rawSelected, today)
                    onConfirm(finalSelected)
                }
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onConfirm(dateDaysAgoString(1)) }) {
                    Text("昨天")
                }
                TextButton(onClick = { onConfirm(today) }) {
                    Text("今天")
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        }
    ) {
        DatePicker(
            state = pickerState,
            title = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)
                )
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedgerDateRangeDialog(
    initialStartDate: String,
    initialEndDate: String,
    title: String = "选择日期范围",
    allowFutureDates: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    val today = remember { currentDateString() }
    var startDate by remember(initialStartDate, allowFutureDates, today) {
        mutableStateOf(if (allowFutureDates) initialStartDate else clampDateToToday(initialStartDate, today))
    }
    var endDate by remember(initialEndDate, allowFutureDates, today) {
        mutableStateOf(if (allowFutureDates) initialEndDate else clampDateToToday(initialEndDate, today))
    }
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }

    val orderedStart = if (startDate <= endDate) startDate else endDate
    val orderedEnd = if (startDate <= endDate) endDate else startDate
    val daySpan = remember(orderedStart, orderedEnd) {
        val s = dateStringToStartMs(orderedStart)
        val e = dateStringToEndExclusiveMs(orderedEnd)
        if (s != null && e != null && e > s) {
            (((e - s) + 43_200_000L) / 86_400_000L).toInt().coerceAtLeast(1)
        } else {
            1
        }
    }

    val lastMonthYm = remember {
        val cal = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }
        "%04d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }
    val thisYearStart = remember {
        "%04d-01-01".format(Calendar.getInstance().get(Calendar.YEAR))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("快捷范围：", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val today = currentDateString()
                    val presets = listOf(
                        "近7天" to (dateDaysAgoString(6) to today),
                        "近30天" to (dateDaysAgoString(29) to today),
                        "本月" to (firstDayOfMonthString(currentYearMonth()) to today),
                        "上月" to (firstDayOfMonthString(lastMonthYm) to lastDayOfMonthString(lastMonthYm)),
                        "今年至今" to (thisYearStart to today)
                    )
                    presets.forEach { (label, pair) ->
                        val active = orderedStart == pair.first && orderedEnd == pair.second
                        FilterChip(
                            selected = active,
                            onClick = {
                                startDate = pair.first
                                endDate = pair.second
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Text("自定义起止日期（含起止当日）：", style = MaterialTheme.typography.labelMedium)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pickingStart = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Column(modifier = Modifier.padding(start = 6.dp)) {
                            Text("开始日期", style = MaterialTheme.typography.labelSmall)
                            Text(orderedStart, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    OutlinedButton(
                        onClick = { pickingEnd = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Column(modifier = Modifier.padding(start = 6.dp)) {
                            Text("结束日期", style = MaterialTheme.typography.labelSmall)
                            Text(orderedEnd, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Text(
                    text = "当前范围：$orderedStart ~ $orderedEnd（共 $daySpan 天）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(orderedStart, orderedEnd) }) {
                Text("应用范围")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )

    if (pickingStart) {
        LedgerSingleDatePickerDialog(
            initialDate = orderedStart,
            title = "选择开始日期",
            allowFutureDates = allowFutureDates,
            onDismiss = { pickingStart = false },
            onConfirm = { picked ->
                startDate = picked
                pickingStart = false
            }
        )
    }

    if (pickingEnd) {
        LedgerSingleDatePickerDialog(
            initialDate = orderedEnd,
            title = "选择结束日期",
            allowFutureDates = allowFutureDates,
            onDismiss = { pickingEnd = false },
            onConfirm = { picked ->
                endDate = picked
                pickingEnd = false
            }
        )
    }
}
