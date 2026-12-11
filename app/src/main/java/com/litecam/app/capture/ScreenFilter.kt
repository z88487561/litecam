package com.litecam.app.capture

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 螢幕模式的核心：拍電腦螢幕時，螢幕的像素格線會在照片裡變成接近奈奎斯特頻率（每 2 像素一個週期）的細紋。
 * 這種紋路對文字沒有任何資訊，卻會吃掉近一半的 JPEG 位元組，逼得品質掉到 40 以下。
 * 這裡用可分離的 windowed-sinc 低通只濾亮度（色度不動），把格線濾掉、保留字的筆畫。
 */
object ScreenFilter {
    /** 截止頻率（週期／像素）。0.40 在樣本照片上能濾掉格線、3px 筆畫仍保有完整對比。 */
    const val DEFAULT_CUTOFF = 0.40f
    private const val TAPS = 9
    /** 濾波核半徑：分段處理時上下各多取這麼多列才能和整張一次處理的結果一致。 */
    const val RADIUS = TAPS / 2

    fun kernel(cutoff: Float, taps: Int = TAPS): FloatArray {
        val c = (taps - 1) / 2.0
        val k = FloatArray(taps)
        var sum = 0.0
        for (i in 0 until taps) {
            val x = i - c
            val a = 2.0 * PI * cutoff * x
            val sinc = if (x == 0.0) 1.0 else sin(a) / a
            val hann = 0.5 - 0.5 * cos(2.0 * PI * (i + 1) / (taps + 1))
            val v = 2.0 * cutoff * sinc * hann
            k[i] = v.toFloat()
            sum += v
        }
        for (i in 0 until taps) k[i] = (k[i] / sum).toFloat()
        return k
    }

    /** pixels 為 ARGB。只改亮度：把亮度濾波前後的差值加回 R/G/B，色度維持不變。 */
    fun lowpassLuma(pixels: IntArray, w: Int, h: Int, cutoff: Float = DEFAULT_CUTOFF): IntArray {
        val n = w * h
        val k = kernel(cutoff)
        val r = k.size / 2

        val y0 = FloatArray(n)
        for (i in 0 until n) {
            val p = pixels[i]
            y0[i] = 0.299f * (p shr 16 and 0xff) + 0.587f * (p shr 8 and 0xff) + 0.114f * (p and 0xff)
        }

        // 水平方向（兩端用邊緣像素延伸）
        val tmp = FloatArray(n)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var acc = 0f
                if (x >= r && x < w - r) {
                    for (t in -r..r) acc += y0[row + x + t] * k[t + r]
                } else {
                    for (t in -r..r) {
                        val xx = (x + t).coerceIn(0, w - 1)
                        acc += y0[row + xx] * k[t + r]
                    }
                }
                tmp[row + x] = acc
            }
        }

        // 垂直方向：逐列累加，內層迴圈是連續記憶體
        val y1 = FloatArray(n)
        for (y in 0 until h) {
            val outRow = y * w
            for (t in -r..r) {
                val src = (y + t).coerceIn(0, h - 1) * w
                val kv = k[t + r]
                for (x in 0 until w) y1[outRow + x] += tmp[src + x] * kv
            }
        }

        val out = IntArray(n)
        for (i in 0 until n) {
            val d = y1[i] - y0[i]
            val p = pixels[i]
            out[i] = (p and -0x1000000) or
                (clampAdd(p shr 16 and 0xff, d) shl 16) or
                (clampAdd(p shr 8 and 0xff, d) shl 8) or
                clampAdd(p and 0xff, d)
        }
        return out
    }

    private fun clampAdd(c: Int, d: Float): Int {
        val v = c + d
        return if (v <= 0f) 0 else if (v >= 255f) 255 else (v + 0.5f).toInt()
    }
}

/**
 * 螢幕模式：放在處理順序中浮水印之前，避免浮水印文字也被濾掉。
 * 分段（每段 256 列，上下各多取濾波半徑）處理，大圖也不會一次吃掉幾百 MB 記憶體；結果和整張一次處理相同。
 */
class ScreenModeProcessor(private val cutoff: Float = ScreenFilter.DEFAULT_CUTOFF) : PhotoProcessor {
    override fun process(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var y = 0
        while (y < h) {
            val end = minOf(h, y + BAND_ROWS)
            val top = maxOf(0, y - ScreenFilter.RADIUS)
            val bottom = minOf(h, end + ScreenFilter.RADIUS)
            val rows = bottom - top
            val px = IntArray(w * rows)
            bitmap.getPixels(px, 0, w, 0, top, w, rows)
            val filtered = ScreenFilter.lowpassLuma(px, w, rows, cutoff)
            result.setPixels(filtered, (y - top) * w, w, 0, y, w, end - y)
            y = end
        }
        return result
    }

    private companion object {
        const val BAND_ROWS = 256
    }
}
