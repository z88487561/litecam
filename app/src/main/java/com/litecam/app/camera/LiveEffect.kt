package com.litecam.app.camera

import androidx.camera.core.CameraEffect

/**
 * P2 預留：即時濾鏡／一鍵美化。
 * 實作時回傳以 SurfaceProcessor（OpenGL ES）建立的 CameraEffect，
 * CameraXController 會把它掛進 UseCaseGroup（預覽與輸出都套用）。
 */
interface LiveEffectProvider {
    fun createEffect(filterId: String?, strength: Float): CameraEffect?
}

object NoLiveEffect : LiveEffectProvider {
    override fun createEffect(filterId: String?, strength: Float): CameraEffect? = null
}
