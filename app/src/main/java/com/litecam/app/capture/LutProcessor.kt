package com.litecam.app.capture

import android.graphics.Bitmap
import com.litecam.app.filter.Lut3D
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.min

/** 以 CPU 對成品照片套用 3D LUT（三線性內插，共用執行緒池）。與預覽的 GPU 版本使用同一份資料。 */
class LutProcessor(
    private val lut: Lut3D,
    private val strength: Float,
) : PhotoProcessor {

    override fun process(bitmap: Bitmap): Bitmap {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0f) return bitmap

        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)

        val n = lut.size
        val d = lut.data
        val maxIdx = n - 1
        val scale = maxIdx / 255f
        val inv255 = 1f / 255f
        val strideG = n * 3
        val strideB = n * n * 3

        val workerCount = if (w * h < 4096) 1 else threads
        val chunk = (h + workerCount - 1) / workerCount
        val latch = CountDownLatch(workerCount - 1)

        fun runSlice(startY: Int, endY: Int) {
            for (y in startY until endY) {
                var i = y * w
                val endX = i + w
                while (i < endX) {
                    val p = px[i]
                    val ri = (p shr 16) and 0xFF
                    val gi = (p shr 8) and 0xFF
                    val bi = p and 0xFF

                    val fr = ri * scale
                    val fg = gi * scale
                    val fb = bi * scale
                    val r0 = fr.toInt()
                    val g0 = fg.toInt()
                    val b0 = fb.toInt()
                    val r1 = if (r0 < maxIdx) r0 + 1 else maxIdx
                    val g1 = if (g0 < maxIdx) g0 + 1 else maxIdx
                    val b1 = if (b0 < maxIdx) b0 + 1 else maxIdx
                    val dr = fr - r0
                    val dg = fg - g0
                    val db = fb - b0

                    val br0 = b0 * strideB
                    val br1 = b1 * strideB
                    val gg0 = g0 * strideG
                    val gg1 = g1 * strideG
                    val rr0 = r0 * 3
                    val rr1 = r1 * 3

                    val i000 = br0 + gg0 + rr0
                    val i100 = br0 + gg0 + rr1
                    val i010 = br0 + gg1 + rr0
                    val i110 = br0 + gg1 + rr1
                    val i001 = br1 + gg0 + rr0
                    val i101 = br1 + gg0 + rr1
                    val i011 = br1 + gg1 + rr0
                    val i111 = br1 + gg1 + rr1

                    val c00R = d[i000] + (d[i100] - d[i000]) * dr
                    val c10R = d[i010] + (d[i110] - d[i010]) * dr
                    val c01R = d[i001] + (d[i101] - d[i001]) * dr
                    val c11R = d[i011] + (d[i111] - d[i011]) * dr
                    val outR = (c00R + (c10R - c00R) * dg) + ((c01R + (c11R - c01R) * dg) - (c00R + (c10R - c00R) * dg)) * db

                    val c00G = d[i000 + 1] + (d[i100 + 1] - d[i000 + 1]) * dr
                    val c10G = d[i010 + 1] + (d[i110 + 1] - d[i010 + 1]) * dr
                    val c01G = d[i001 + 1] + (d[i101 + 1] - d[i001 + 1]) * dr
                    val c11G = d[i011 + 1] + (d[i111 + 1] - d[i011 + 1]) * dr
                    val outG = (c00G + (c10G - c00G) * dg) + ((c01G + (c11G - c01G) * dg) - (c00G + (c10G - c00G) * dg)) * db

                    val c00B = d[i000 + 2] + (d[i100 + 2] - d[i000 + 2]) * dr
                    val c10B = d[i010 + 2] + (d[i110 + 2] - d[i010 + 2]) * dr
                    val c01B = d[i001 + 2] + (d[i101 + 2] - d[i001 + 2]) * dr
                    val c11B = d[i011 + 2] + (d[i111 + 2] - d[i011 + 2]) * dr
                    val outB = (c00B + (c10B - c00B) * dg) + ((c01B + (c11B - c01B) * dg) - (c00B + (c10B - c00B) * dg)) * db

                    val r = ri * inv255
                    val g = gi * inv255
                    val b = bi * inv255
                    val rr = (r + (outR - r) * s).coerceIn(0f, 1f)
                    val gg = (g + (outG - g) * s).coerceIn(0f, 1f)
                    val bb = (b + (outB - b) * s).coerceIn(0f, 1f)

                    px[i] = (p and 0xFF000000.toInt()) or
                        ((rr * 255f + 0.5f).toInt() shl 16) or
                        ((gg * 255f + 0.5f).toInt() shl 8) or
                        (bb * 255f + 0.5f).toInt()
                    i++
                }
            }
        }

        for (t in 1 until workerCount) {
            val startY = t * chunk
            val endY = min(h, (t + 1) * chunk)
            pool.execute {
                try {
                    if (startY < endY) runSlice(startY, endY)
                } finally {
                    latch.countDown()
                }
            }
        }
        runSlice(0, min(h, chunk))
        latch.await()

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private companion object {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val pool = Executors.newFixedThreadPool(threads) { r ->
            Thread(r, "LiteCamLUT").apply { isDaemon = true }
        }
    }
}
