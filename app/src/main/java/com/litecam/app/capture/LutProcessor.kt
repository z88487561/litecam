package com.litecam.app.capture

import android.graphics.Bitmap
import com.litecam.app.filter.Lut3D
import kotlin.math.min

/** 以 CPU 對成品照片套用 3D LUT（三線性內插，多執行緒）。與預覽的 GPU 版本使用同一份資料。 */
class LutProcessor(
    private val lut: Lut3D,
    private val strength: Float,
) : PhotoProcessor {

    override fun process(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)

        val n = lut.size
        val d = lut.data
        val s = strength.coerceIn(0f, 1f)
        val maxI = (n - 1).toFloat()

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val chunk = (h + threads - 1) / threads
        val workers = (0 until threads).map { t ->
            Thread {
                for (y in t * chunk until min(h, (t + 1) * chunk)) {
                    var i = y * w
                    for (x in 0 until w) {
                        val p = px[i]
                        val r = ((p shr 16) and 0xFF) / 255f
                        val g = ((p shr 8) and 0xFF) / 255f
                        val b = (p and 0xFF) / 255f

                        val fr = r * maxI; val fg = g * maxI; val fb = b * maxI
                        val r0 = fr.toInt(); val g0 = fg.toInt(); val b0 = fb.toInt()
                        val r1 = min(r0 + 1, n - 1); val g1 = min(g0 + 1, n - 1); val b1 = min(b0 + 1, n - 1)
                        val dr = fr - r0; val dg = fg - g0; val db = fb - b0

                        var outR = 0f; var outG = 0f; var outB = 0f
                        for (c in 0 until 3) {
                            val c000 = d[((b0 * n + g0) * n + r0) * 3 + c]
                            val c100 = d[((b0 * n + g0) * n + r1) * 3 + c]
                            val c010 = d[((b0 * n + g1) * n + r0) * 3 + c]
                            val c110 = d[((b0 * n + g1) * n + r1) * 3 + c]
                            val c001 = d[((b1 * n + g0) * n + r0) * 3 + c]
                            val c101 = d[((b1 * n + g0) * n + r1) * 3 + c]
                            val c011 = d[((b1 * n + g1) * n + r0) * 3 + c]
                            val c111 = d[((b1 * n + g1) * n + r1) * 3 + c]
                            val c00 = c000 + (c100 - c000) * dr
                            val c10 = c010 + (c110 - c010) * dr
                            val c01 = c001 + (c101 - c001) * dr
                            val c11 = c011 + (c111 - c011) * dr
                            val c0 = c00 + (c10 - c00) * dg
                            val c1 = c01 + (c11 - c01) * dg
                            val v = c0 + (c1 - c0) * db
                            when (c) { 0 -> outR = v; 1 -> outG = v; else -> outB = v }
                        }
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
        }
        workers.forEach { it.start() }
        workers.forEach { it.join() }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }
}
