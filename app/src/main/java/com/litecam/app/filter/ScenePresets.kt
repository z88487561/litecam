package com.litecam.app.filter

import com.litecam.app.settings.SceneMode

/** 場景模式 = 預設好的濾鏡組合；使用者之後仍可手動調整濾鏡與強度。 */
object ScenePresets {
    class Preset(val filterId: String?, val strength: Float)

    fun of(mode: SceneMode): Preset = when (mode) {
        SceneMode.AUTO -> Preset(null, 0.6f)
        SceneMode.LANDSCAPE -> Preset("scene_landscape", 0.8f)
        SceneMode.PORTRAIT -> Preset("scene_portrait", 0.8f)
        SceneMode.NIGHT -> Preset("scene_night", 0.8f)
        SceneMode.FOOD -> Preset("scene_food", 0.8f)
    }

    fun label(mode: SceneMode): String = when (mode) {
        SceneMode.AUTO -> "自動"
        SceneMode.LANDSCAPE -> "風景"
        SceneMode.PORTRAIT -> "人像"
        SceneMode.NIGHT -> "夜景"
        SceneMode.FOOD -> "美食"
    }
}
