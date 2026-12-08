package com.litecam.app.camera

import android.util.Rational

data class LensOption(
    val id: String,
    /** 相對主鏡頭的倍率（0.5 / 1 / 3 / 5…）。 */
    val zoomHint: Float,
    val label: String,
)

data class CameraInfoState(
    val zoomRatio: Float = 1f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0f,
    val hasFlash: Boolean = false,
    /** 後置實體鏡頭（裝置有開放時）。少於 2 顆時，「自動切換鏡頭」開關不顯示。 */
    val lenses: List<LensOption> = emptyList(),
    val boundLensId: String? = null,
)

data class CameraConfig(
    val front: Boolean,
    val aspect: AspectMode,
    val fullRatio: Rational,
    val autoLensSwitch: Boolean,
    val lensId: String?,
    /** 拍攝解析度長邊，0 = 感光元件最大。 */
    val targetLongEdge: Int,
    val flash: FlashSetting,
)
