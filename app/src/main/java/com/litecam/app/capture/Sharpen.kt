package com.litecam.app.capture

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * 縮圖後的輕度銳化（3×3 拉普拉斯核：中心 1+4a、上下左右 -a）。
 * 縮小解析度會讓細節變軟，Samsung 原生相機輸出前會補銳化，這裡補上同樣的步驟。
 * amount：0 = 不處理；0.3–0.5 = 輕度（預設）；1 = 強烈。邊緣一格像素維持原值。
 */
object Sharpen {
    fun apply(src: Bitmap, amount: Float): Bitmap {
        val a = amount.coerceIn(0f, 1f)
        val w = src.width
        val h = src.height
        if (a <= 0f || w < 3 || h < 3) return src

        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = pixels.copyOf()

        val neighbor = (a * 256f).roundToInt()          // 8 位小數定點數，避免逐點浮點運算
        val center = 256 + 4 * neighbor

        for (y in 1 until h - 1) {
            var i = y * w + 1
            for (x in 1 until w - 1) {
                val c = pixels[i]
                val l = pixels[i - 1]
                val r = pixels[i + 1]
                val u = pixels[i - w]
                val d = pixels[i + w]

                val red = ((c shr 16 and 0xff) * center -
                    ((l shr 16 and 0xff) + (r shr 16 and 0xff) + (u shr 16 and 0xff) + (d shr 16 and 0xff)) * neighbor) shr 8
                val green = ((c shr 8 and 0xff) * center -
                    ((l shr 8 and 0xff) + (r shr 8 and 0xff) + (u shr 8 and 0xff) + (d shr 8 and 0xff)) * neighbor) shr 8
                val blue = ((c and 0xff) * center -
                    ((l and 0xff) + (r and 0xff) + (u and 0xff) + (d and 0xff)) * neighbor) shr 8

                out[i] = (c and -0x1000000) or
                    (clamp255(red) shl 16) or (clamp255(green) shl 8) or clamp255(blue)
                i++
            }
        }

        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    private fun clamp255(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v
}
