package com.litecam.app.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litecam.app.settings.CameraSettings
import com.litecam.app.settings.TimelapseLimit
import kotlinx.coroutines.launch

// ======================= 縮時（間隔攝影）=======================

private val INTERVAL_PRESETS = listOf(1, 2, 3, 5, 10, 15, 30, 60, 120, 300, 600, 1800)
private val COUNT_PRESETS = listOf(30, 60, 100, 200, 300, 500, 1000)
private val DURATION_PRESETS_MIN = listOf(5, 10, 30, 60, 120, 240, 480)

@Composable
private fun ScrollRow(label: String, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Accent, fontSize = 12.sp)
        content()
    }
}

@Composable
internal fun TimelapsePanel(
    s: CameraSettings,
    onUpdate: ((CameraSettings) -> CameraSettings) -> Unit,
) {
    var input by remember { mutableStateOf<String?>(null) }   // "interval" | "count" | "duration"
    val interval = s.tlIntervalSec.coerceAtLeast(1)

    val frames = when (s.tlLimit) {
        TimelapseLimit.COUNT -> s.tlCount
        TimelapseLimit.DURATION -> s.tlDurationMin * 60 / interval + 1
        TimelapseLimit.NONE -> 0
    }
    val totalSec = when (s.tlLimit) {
        TimelapseLimit.COUNT -> (s.tlCount - 1).coerceAtLeast(0).toLong() * interval
        TimelapseLimit.DURATION -> s.tlDurationMin * 60L
        TimelapseLimit.NONE -> 0L
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScrollRow("間隔") {
            INTERVAL_PRESETS.forEach { sec ->
                Chip(formatDuration(sec), interval == sec) { onUpdate { it.copy(tlIntervalSec = sec) } }
            }
            val custom = interval !in INTERVAL_PRESETS
            Chip(if (custom) "自訂：${formatDuration(interval)}" else "自訂…", custom) { input = "interval" }
        }
        ScrollRow("上限") {
            TimelapseLimit.values().forEach { l ->
                Chip(l.label, s.tlLimit == l) { onUpdate { it.copy(tlLimit = l) } }
            }
        }
        when (s.tlLimit) {
            TimelapseLimit.COUNT -> ScrollRow("張數") {
                COUNT_PRESETS.forEach { n -> Chip("$n", s.tlCount == n) { onUpdate { it.copy(tlCount = n) } } }
                val custom = s.tlCount !in COUNT_PRESETS
                Chip(if (custom) "自訂：${s.tlCount}" else "自訂…", custom) { input = "count" }
            }
            TimelapseLimit.DURATION -> ScrollRow("時間") {
                DURATION_PRESETS_MIN.forEach { m ->
                    Chip(formatDuration(m * 60), s.tlDurationMin == m) { onUpdate { it.copy(tlDurationMin = m) } }
                }
                val custom = s.tlDurationMin !in DURATION_PRESETS_MIN
                Chip(if (custom) "自訂：${formatDuration(s.tlDurationMin * 60)}" else "自訂…", custom) { input = "duration" }
            }
            TimelapseLimit.NONE -> Unit
        }

        Text(
            if (s.tlLimit == TimelapseLimit.NONE) "持續拍攝，直到手動停止"
            else "預計 $frames 張・約 ${formatDuration(totalSec)}" +
                (if (s.targetSizeKb > 0) "・約 ${frames.toLong() * s.targetSizeKb / 1024} MB" else ""),
            color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp)
        )
        if (s.tlLockParams) {
            Text(
                "開始後會鎖定曝光、白平衡與對焦，並關閉閃光燈；請保持螢幕開啟（建議接上電源）",
                color = Color(0xAAFFFFFF), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (s.tlLockParams) "🔒固定參數" else "🔓固定參數", s.tlLockParams) {
                onUpdate { it.copy(tlLockParams = !it.tlLockParams) }
            }
        }
    }

    when (input) {
        "interval" -> DurationWheelDialog(
            title = "拍攝間隔",
            initialSeconds = interval.coerceIn(1, 86400),
            allowManualStop = false,
            onConfirm = { v ->
                onUpdate { it.copy(tlIntervalSec = v.coerceIn(1, 86400)) }; input = null
            },
            onDismiss = { input = null },
        )
        "count" -> NumberInputDialog("拍攝張數", "張", s.tlCount, { v ->
            onUpdate { it.copy(tlCount = v.coerceIn(1, 100000)) }; input = null
        }) { input = null }
        "duration" -> DurationWheelDialog(
            title = "拍攝時間",
            initialSeconds = s.tlDurationMin.coerceIn(1, 14400) * 60,
            allowManualStop = false,
            onConfirm = { v ->
                onUpdate { it.copy(tlDurationMin = (v / 60).coerceIn(1, 14400)) }; input = null
            },
            onDismiss = { input = null },
        )
    }
}

@Composable
private fun DurationWheelDialog(
    title: String,
    initialSeconds: Int,
    allowManualStop: Boolean,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var hours by remember { mutableStateOf(initialSeconds / 3600) }
    var minutes by remember { mutableStateOf((initialSeconds % 3600) / 60) }
    var seconds by remember { mutableStateOf(initialSeconds % 60) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                WheelColumn((0..23).toList(), hours, "時") { hours = it }
                WheelColumn((0..59).toList(), minutes, "分") { minutes = it }
                WheelColumn((0..59).toList(), seconds, "秒") { seconds = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = hours * 3600 + minutes * 60 + seconds
                if (allowManualStop || value > 0) onConfirm(if (value > 0) value else 1)
            }) { Text("確定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun WheelColumn(values: List<Int>, selected: Int, suffix: String, onSelected: (Int) -> Unit) {
    val index = values.indexOf(selected).coerceAtLeast(0)
    val state = rememberLazyListState(index)
    val scope = rememberCoroutineScope()
    LaunchedEffect(index) { if (state.firstVisibleItemIndex != index) state.scrollToItem(index) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) values.getOrNull(state.firstVisibleItemIndex)?.let(onSelected)
        }
    }
    LazyColumn(
        state = state,
        modifier = Modifier.height(144.dp).width(72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 48.dp),
    ) {
        itemsIndexed(values) { i, v ->
            val active = i == state.firstVisibleItemIndex
            Text(
                "$v$suffix",
                fontSize = if (active) 18.sp else 15.sp,
                color = if (active) Accent else Color(0xAAFFFFFF),
                modifier = Modifier.padding(vertical = 10.dp).clickable {
                    onSelected(v)
                    scope.launch { state.animateScrollToItem(i) }
                },
            )
        }
    }
}

@Composable
private fun NumberInputDialog(
    title: String,
    unit: String,
    initial: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(6) },
                singleLine = true,
                suffix = { Text(unit) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { text.toIntOrNull()?.takeIf { it > 0 }?.let(onConfirm) }) { Text("確定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun TimelapseStatus(tl: TimelapseState, onStop: () -> Unit, onBlack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp)).background(Color(0xCC000000)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "● 縮時拍攝中　${tl.taken}" + (if (tl.total > 0) " / ${tl.total}" else "") + " 張",
                color = Accent, fontSize = 14.sp
            )
            Text(
                "已過 ${formatClock(tl.elapsedMs)}　下一張 ${(tl.nextInMs + 999) / 1000} 秒後",
                color = Color(0xCCFFFFFF), fontSize = 12.sp
            )
        }
        Chip("黑屏省電") { onBlack() }
        Chip("■ 停止", true) { onStop() }
    }
}

private fun formatDuration(sec: Int): String = formatDuration(sec.toLong())

private fun formatDuration(sec: Long): String = when {
    sec < 60 -> "${sec}秒"
    sec < 3600 -> if (sec % 60 == 0L) "${sec / 60}分" else "${sec / 60}分${sec % 60}秒"
    else -> {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        if (m == 0L) "${h}小時" else "${h}小時${m}分"
    }
}

private fun formatClock(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/** 縮時模式下的一行摘要（點一下展開／收合設定）。 */
@Composable
internal fun TimelapseSummary(s: CameraSettings, expanded: Boolean, onClick: () -> Unit) {
    val limit = when (s.tlLimit) {
        TimelapseLimit.NONE -> "不限"
        TimelapseLimit.COUNT -> "${s.tlCount} 張"
        TimelapseLimit.DURATION -> formatDuration(s.tlDurationMin * 60)
    }
    Chip("每 ${formatDuration(s.tlIntervalSec)}・$limit ${if (expanded) "▲" else "▼"}", expanded, onClick = onClick)
}
