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

        val neighbor = (a * 256f).roundToInt()          // 8 位小數定點數，避免逐點浮點運算
        val center = 256 + 4 * neighbor

        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // 分帶處理（每帶 BAND_ROWS 列，上下各多取 1 列），避免大圖一次配置多份整張像素陣列造成 OOM
        var y = 0
        while (y < h) {
            val end = minOf(h, y + BAND_ROWS)
            val top = maxOf(0, y - 1)
            val bottom = minOf(h, end + 1)
            val bandH = bottom - top

            val srcPx = IntArray(w * bandH)
            src.getPixels(srcPx, 0, w, 0, top, w, bandH)
            val outH = end - y
            val outPx = IntArray(w * outH)

            for (row in y until end) {
                val srcRowOffset = (row - top) * w
                val outRowOffset = (row - y) * w
                if (row == 0 || row == h - 1) {
                    System.arraycopy(srcPx, srcRowOffset, outPx, outRowOffset, w)
                    continue
                }
                outPx[outRowOffset] = srcPx[srcRowOffset]
                outPx[outRowOffset + w - 1] = srcPx[srcRowOffset + w - 1]
                for (x in 1 until w - 1) {
                    val i = srcRowOffset + x
                    val c = srcPx[i]
                    val l = srcPx[i - 1]
                    val r = srcPx[i + 1]
                    val u = srcPx[i - w]
                    val d = srcPx[i + w]

                    val red = ((c shr 16 and 0xff) * center -
                        ((l shr 16 and 0xff) + (r shr 16 and 0xff) + (u shr 16 and 0xff) + (d shr 16 and 0xff)) * neighbor) shr 8
                    val green = ((c shr 8 and 0xff) * center -
                        ((l shr 8 and 0xff) + (r shr 8 and 0xff) + (u shr 8 and 0xff) + (d shr 8 and 0xff)) * neighbor) shr 8
                    val blue = ((c and 0xff) * center -
                        ((l and 0xff) + (r and 0xff) + (u and 0xff) + (d and 0xff)) * neighbor) shr 8

                    outPx[outRowOffset + x] = (c and -0x1000000) or
                        (clamp255(red) shl 16) or (clamp255(green) shl 8) or clamp255(blue)
                }
            }
            result.setPixels(outPx, 0, w, 0, y, w, outH)
            y = end
        }
        return result
    }

    private const val BAND_ROWS = 256

    private fun clamp255(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v
}
