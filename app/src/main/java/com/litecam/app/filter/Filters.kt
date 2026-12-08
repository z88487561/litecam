package com.litecam.app.filter

import android.graphics.ColorMatrix

/** 濾鏡：以 4×5 ColorMatrix 描述「強度 100%」時的樣子；實際強度以線性內插。 */
class FilterSpec(
    val id: String,
    val label: String,
    val target: FloatArray,
    /** 場景模式專用的預設（不顯示在濾鏡列）。 */
    val isScene: Boolean = false,
)

object Filters {
    private val IDENTITY = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /**
     * brightness：-1..1（加減亮度）　contrast：1=不變　saturation：1=不變、0=黑白
     * warmth：-1 冷 .. +1 暖　tint：-1 偏綠 .. +1 偏洋紅
     */
    private fun make(
        brightness: Float = 0f,
        contrast: Float = 1f,
        saturation: Float = 1f,
        warmth: Float = 0f,
        tint: Float = 0f,
    ): FloatArray {
        val m = ColorMatrix()
        m.setSaturation(saturation)
        val t = 128f * (1f - contrast) + 255f * brightness
        m.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, t,
                    0f, contrast, 0f, 0f, t,
                    0f, 0f, contrast, 0f, t,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
        m.postConcat(
            ColorMatrix(
                floatArrayOf(
                    1f + 0.15f * warmth, 0f, 0f, 0f, 0f,
                    0f, 1f - 0.08f * tint, 0f, 0f, 0f,
                    0f, 0f, 1f - 0.15f * warmth, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
        return m.array.copyOf()
    }

    val all: List<FilterSpec> = listOf(
        // 一鍵美化：整體提亮、微增對比與飽和、略偏暖（不是磨皮；磨皮需人臉分割，列入 P3）
        FilterSpec("beauty", "美化", make(0.03f, 1.06f, 1.12f, 0.15f)),
        FilterSpec("vivid", "鮮豔", make(0f, 1.10f, 1.35f)),
        FilterSpec("fresh", "清新", make(0.05f, 0.96f, 1.10f, -0.2f, -0.1f)),
        FilterSpec("warm", "暖陽", make(0f, 1.04f, 1.10f, 0.6f)),
        FilterSpec("cool", "冷調", make(0f, 1.05f, 0.95f, -0.6f)),
        FilterSpec("retro", "復古", make(0.04f, 0.88f, 0.70f, 0.5f, 0.2f)),
        FilterSpec("film", "底片", make(0.02f, 1.12f, 0.85f, 0.25f, -0.15f)),
        FilterSpec("mono", "黑白", make(0f, 1.15f, 0f)),
        // 場景模式
        FilterSpec("scene_landscape", "風景", make(0f, 1.12f, 1.30f, 0.05f), isScene = true),
        FilterSpec("scene_portrait", "人像", make(0.04f, 0.95f, 1.05f, 0.25f), isScene = true),
        FilterSpec("scene_night", "夜景", make(0.10f, 1.12f, 1.15f, -0.1f), isScene = true),
        FilterSpec("scene_food", "美食", make(0f, 1.08f, 1.35f, 0.3f), isScene = true),
    )

    private val byId = all.associateBy { it.id }

    fun label(id: String?): String = when {
        id == null -> "原色"
        id.startsWith("lut:") -> id.removePrefix("lut:")
        else -> byId[id]?.label ?: "原色"
    }

    /** strength 0..1：0 = 原色，1 = 完整效果。 */
    fun colorMatrix(id: String, strength: Float): ColorMatrix? {
        val spec = byId[id] ?: return null
        val s = strength.coerceIn(0f, 1f)
        return ColorMatrix(FloatArray(20) { IDENTITY[it] * (1f - s) + spec.target[it] * s })
    }
}
