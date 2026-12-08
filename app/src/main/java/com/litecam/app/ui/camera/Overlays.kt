package com.litecam.app.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litecam.app.sensor.LevelState
import com.litecam.app.settings.GridMode

val Accent = Color(0xFFFFD60A)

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
        val half = 60.dp.toPx()
        // 固定刻度（左右）
        drawLine(color.copy(alpha = 0.5f), Offset(cx - half - 28.dp.toPx(), cy), Offset(cx - half - 8.dp.toPx(), cy), 3f)
        drawLine(color.copy(alpha = 0.5f), Offset(cx + half + 8.dp.toPx(), cy), Offset(cx + half + 28.dp.toPx(), cy), 3f)
        // 會旋轉的水平線
        rotate(degrees = -state.angleDeg, pivot = Offset(cx, cy)) {
            drawLine(color, Offset(cx - half, cy), Offset(cx + half, cy), 4f)
        }
    }
}

@Composable
fun FocusRing(center: Offset, modifier: Modifier = Modifier) {
    val r = 36.dp
    Box(
        modifier
            .padding(start = with(androidx.compose.ui.platform.LocalDensity.current) { center.x.toDp() - r },
                top = with(androidx.compose.ui.platform.LocalDensity.current) { center.y.toDp() - r })
            .size(r * 2)
            .border(2.dp, Accent, CircleShape)
    )
}

@Composable
fun Chip(text: String, active: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val base = Modifier
        .clip(RoundedCornerShape(50))
        .background(if (active) Accent else Color(0x88000000))
    val gesture = if (onLongClick == null) Modifier.clickable(onClick = onClick)
    else Modifier.pointerInput(onClick, onLongClick) {
        detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick() })
    }
    Box(base.then(gesture).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Text(text, color = if (active) Color.Black else Color.White, fontSize = 13.sp)
    }
}
