package com.litecam.app.ui.camera

import android.view.OrientationEventListener
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext

/** 畫面鎖直向；圖示依手機握持方向旋轉（角度，順時針）。 */
val LocalIconRotation = compositionLocalOf { 0f }

@Composable
fun rememberIconRotation(): Float {
    val context = LocalContext.current
    var target by remember { mutableStateOf(0f) }
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                // 走最短路徑；超過 60 度才換方向，避免在 45 度附近來回跳
                val delta = ((-o - target) % 360f + 540f) % 360f - 180f
                if (kotlin.math.abs(delta) > 60f) target += Math.round(delta / 90f) * 90f
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }
    val angle by animateFloatAsState(target, label = "iconRotation")
    return angle
}

@Composable
fun Modifier.followDevice(): Modifier = rotate(LocalIconRotation.current)
