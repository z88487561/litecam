package com.litecam.app.camera

import android.util.Rational

data class LensOption(
    val id: String,
    /** 相對主鏡頭的倍率（0.5 / 1 / 3 / 5…）。 */
    val zoomHint: Float,
    val label: String,
    /** CameraX 能直接以此 id 開啟（availableCameraInfos 有列出）。 */
    val standalone: Boolean = true,
    /** 這是某顆邏輯鏡頭底下的實體鏡頭（要用 setPhysicalCameraId 指定）。 */
    val physicalOfLogical: Boolean = false,
)

data class CameraInfoState(
    val zoomRatio: Float = 1f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0f,
    val manualSensorSupported: Boolean = false,
    val minExposureTimeNs: Long = 0L,
    val maxExposureTimeNs: Long = 0L,
    val minSensitivityIso: Int = 0,
    val maxSensitivityIso: Int = 0,
    val hasFlash: Boolean = false,
    /** 後置實體鏡頭（裝置有開放時）。少於 2 顆時，「自動切換鏡頭」開關不顯示。 */
    val lenses: List<LensOption> = emptyList(),
    val boundLensId: String? = null,
    /** 要求鎖定鏡頭，但裝置不允許，已退回自動鏡頭。 */
    val lockFailed: Boolean = false,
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
    /** 選了 LUT：把 GPU 預覽管線掛進 CameraX。 */
    val useLutEffect: Boolean = false,
)
