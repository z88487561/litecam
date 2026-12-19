package com.litecam.app.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litecam.app.capture.LongExposureMode
import com.litecam.app.settings.CameraSettings

private val TRAIL_INTERVALS_SEC = listOf(0, 1, 2, 5)
private val TRAIL_DURATIONS_MIN = listOf(0, 1, 5, 15, 30, 60)
private val STATIC_COUNTS = listOf(5, 9, 15, 21)
private val STATIC_INTERVALS_MS = listOf(500, 1000, 2000, 3000)

@Composable
private fun LeScrollRow(label: String, content: @Composable RowScope.() -> Unit) {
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
internal fun LongExposurePanel(
    s: CameraSettings,
    onUpdate: ((CameraSettings) -> CameraSettings) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LeScrollRow("模式") {
            LongExposureMode.values().forEach { m ->
                Chip(m.label, s.leMode == m) { onUpdate { it.copy(leMode = m) } }
            }
        }
        when (s.leMode) {
            LongExposureMode.LIGHT_TRAILS -> {
                LeScrollRow("間隔") {
                    TRAIL_INTERVALS_SEC.forEach { sec ->
                        val label = if (sec == 0) "連續" else "${sec}秒"
                        Chip(label, s.leTrailIntervalSec == sec) { onUpdate { it.copy(leTrailIntervalSec = sec) } }
                    }
                }
                LeScrollRow("時間") {
                    TRAIL_DURATIONS_MIN.forEach { min ->
                        val label = if (min == 0) "手動停止" else "${min}分"
                        Chip(label, s.leTrailDurationMin == min) { onUpdate { it.copy(leTrailDurationMin = min) } }
                    }
                }
                Text(
                    "保留每張最亮軌跡（適合星軌、車燈尾跡、光繪）；建議架設腳架並可隨時停止存檔",
                    color = Color(0xAAFFFFFF), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            LongExposureMode.STATIC_ONLY -> {
                LeScrollRow("張數") {
                    STATIC_COUNTS.forEach { count ->
                        Chip("${count}張", s.leStaticCount == count) { onUpdate { it.copy(leStaticCount = count) } }
                    }
                }
                LeScrollRow("間隔") {
                    STATIC_INTERVALS_MS.forEach { ms ->
                        val label = if (ms < 1000) "0.5秒" else "${ms / 1000}秒"
                        Chip(label, s.leStaticIntervalMs == ms) { onUpdate { it.copy(leStaticIntervalMs = ms) } }
                    }
                }
                Text(
                    "以多張中位數合成，自動濾除移動中的行人與車輛，只保留固定不動的場景（請固定手機）",
                    color = Color(0xAAFFFFFF), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (s.leLockParams) "🔒固定參數" else "🔓固定參數", s.leLockParams) {
                onUpdate { it.copy(leLockParams = !it.leLockParams) }
            }
        }
    }
}

@Composable
internal fun LongExposureStatus(le: LongExposureState, onStop: () -> Unit, onBlack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp)).background(Color(0xCC000000)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val title = if (le.processing) {
                "正在合成長曝光（${le.taken} 張）…"
            } else {
                "● ${le.mode.label}　${le.taken}" + (if (le.total > 0) " / ${le.total}" else "") + " 張"
            }
            Text(title, color = Accent, fontSize = 14.sp)
            if (!le.processing) {
                Text("已過 ${formatLeClock(le.elapsedMs)}", color = Color(0xCCFFFFFF), fontSize = 12.sp)
            }
        }
        if (!le.processing) {
            Chip("黑屏省電") { onBlack() }
            Chip("■ 完成", true) { onStop() }
        }
    }
}

@Composable
internal fun LongExposureSummary(s: CameraSettings, expanded: Boolean, onClick: () -> Unit) {
    val detail = when (s.leMode) {
        LongExposureMode.LIGHT_TRAILS -> {
            val dur = if (s.leTrailDurationMin == 0) "手動停止" else "${s.leTrailDurationMin}分"
            val iv = if (s.leTrailIntervalSec == 0) "連續" else "${s.leTrailIntervalSec}秒"
            "${s.leMode.label}・$iv・$dur"
        }
        LongExposureMode.STATIC_ONLY -> {
            val iv = if (s.leStaticIntervalMs < 1000) "0.5秒" else "${s.leStaticIntervalMs / 1000}秒"
            "${s.leMode.label}・${s.leStaticCount}張・每$iv"
        }
    }
    Chip("$detail ${if (expanded) "▲" else "▼"}", expanded, onClick = onClick)
}

private fun formatLeClock(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
