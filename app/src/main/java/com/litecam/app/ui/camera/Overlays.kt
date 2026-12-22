package com.litecam.app.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.litecam.app.sensor.LevelState
import com.litecam.app.settings.GridMode

// 配色參考 Google 相機：深色半透明面板、淡藍色的「選取／啟用」狀態
val Accent = Color(0xFFD2E3FC)
val OnAccent = Color(0xFF041E49)
val Scrim = Color(0x99202124)

@Composable
fun GridOverlay(mode: GridMode, modifier: Modifier = Modifier) {
    if (mode == GridMode.OFF) return
    Canvas(modifier) {
        val c = Color(0x88FFFFFF)
        val w = size.width; val h = size.height
        when (mode) {
            GridMode.THIRDS -> {
                for (i in 1..2) {
                    drawLine(c, Offset(w * i / 3f, 0f), Offset(w * i / 3f, h), 1.5f)
                    drawLine(c, Offset(0f, h * i / 3f), Offset(w, h * i / 3f), 1.5f)
                }
            }
            GridMode.CENTER -> {
                val s = 24.dp.toPx()
                drawLine(c, Offset(w / 2 - s, h / 2), Offset(w / 2 + s, h / 2), 2f)
                drawLine(c, Offset(w / 2, h / 2 - s), Offset(w / 2, h / 2 + s), 2f)
            }
            GridMode.OFF -> Unit
        }
    }
}

@Composable
fun LevelOverlay(state: LevelState, modifier: Modifier = Modifier) {
    if (!state.active) return
    Canvas(modifier) {
        val color = if (state.isLevel) Accent else Color(0xCCFFFFFF)
        val cx = size.width / 2; val cy = size.height / 2
        val arm = 72.dp.toPx()
        val tick = 12.dp.toPx()
        drawLine(color.copy(alpha = 0.55f), Offset(cx - arm, cy), Offset(cx - tick, cy), 2f)
        drawLine(color.copy(alpha = 0.55f), Offset(cx + tick, cy), Offset(cx + arm, cy), 2f)
        drawLine(color.copy(alpha = 0.55f), Offset(cx, cy - arm), Offset(cx, cy - tick), 2f)
        drawLine(color.copy(alpha = 0.55f), Offset(cx, cy + tick), Offset(cx, cy + arm), 2f)
        val bubbleRange = 52.dp.toPx()
        val bx = (cx + (state.rollDeg / 45f).coerceIn(-1f, 1f) * bubbleRange)
        val by = (cy + (state.pitchDeg / 45f).coerceIn(-1f, 1f) * bubbleRange)
        drawCircle(color, radius = 10.dp.toPx(), center = Offset(bx, by))
        drawCircle(Color.Black.copy(alpha = 0.55f), radius = 3.dp.toPx(), center = Offset(bx, by))
    }
}

@Composable
fun FocusRing(center: Offset, modifier: Modifier = Modifier) {
    val r = 36.dp
    val rPx = with(LocalDensity.current) { r.toPx() }
    Box(
        modifier
            .offset { IntOffset((center.x - rPx).roundToInt(), (center.y - rPx).roundToInt()) }
            .size(r * 2)
            .border(2.dp, Accent, CircleShape)
    )
}

@Composable
fun Chip(text: String, active: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val base = Modifier
        .clip(RoundedCornerShape(50))
        .background(if (active) Accent else Color(0x66FFFFFF).copy(alpha = 0.16f))
    val gesture = if (onLongClick == null) Modifier.clickable(onClick = onClick)
    else Modifier.pointerInput(onClick, onLongClick) {
        detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick() })
    }
    Box(base.then(gesture).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Text(text, color = if (active) OnAccent else Color.White, fontSize = 13.sp)
    }
}


/** 圓形圖示按鈕（上方工具列、翻轉鏡頭等）。 */
@Composable
fun CircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (active) Accent else Scrim)
            .clickable(onClick = onClick),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.material3.Icon(
            icon, contentDescription = description,
            tint = if (active) OnAccent else Color.White,
            modifier = Modifier.followDevice().size(size * 0.5f),
        )
    }
}

/** 快速設定面板的圖示＋文字方塊。 */
@Composable
fun QuickTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    /** 目前模式不適用：灰顯（點了仍會提示原因）。 */
    dimmed: Boolean = false,
    onClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 6.dp)
            .alpha(if (dimmed) 0.35f else 1f),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(if (active) Accent else Color(0x33FFFFFF)),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                icon, contentDescription = label,
                tint = if (active) OnAccent else Color.White, modifier = Modifier.size(24.dp)
            )
        }
        Text(label, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}
