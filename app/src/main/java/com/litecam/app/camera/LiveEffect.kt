package com.litecam.app.camera

import androidx.camera.core.CameraEffect
import com.litecam.app.filter.Lut3D

/**
 * 預覽用的即時效果（GPU）。只有在需要時（目前＝選了 LUT）才會被掛進 CameraX，
 * 沒有濾鏡或使用 ColorMatrix 濾鏡時完全不經過 GL，維持最快的啟動與預覽路徑。
 */
interface LiveEffectProvider {
    fun createEffect(): CameraEffect?

    /** 更新目前使用的 LUT 與強度（不需重新綁定相機）。 */
    fun update(lut: Lut3D?, strength: Float)
}

object NoLiveEffect : LiveEffectProvider {
    override fun createEffect(): CameraEffect? = null
    override fun update(lut: Lut3D?, strength: Float) = Unit
}
