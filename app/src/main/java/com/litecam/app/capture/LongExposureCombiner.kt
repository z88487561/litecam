package com.litecam.app.capture

import android.graphics.Bitmap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

enum class LongExposureMode(val label: String) {
    LIGHT_TRAILS("星軌／光軌"),
    STATIC_ONLY("消除移動物"),
}

object LongExposureCombiner {
    private const val BAND_ROWS = 128

    private val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    private val pool = Executors.newFixedThreadPool(threads) { r ->
        Thread(r, "LiteCamLE").apply { isDaemon = true }
    }

    /** 星軌／光軌：逐像素各通道取最大值（Lighten），保留移動亮點與星軌。 */
    fun lightenInPlace(acc: IntArray, frame: IntArray) {
        val len = minOf(acc.size, frame.size)
        for (i in 0 until len) {
            val a = acc[i]
            val b = frame[i]
            val r = maxOf((a shr 16) and 0xff, (b shr 16) and 0xff)
            val g = maxOf((a shr 8) and 0xff, (b shr 8) and 0xff)
            val bl = maxOf(a and 0xff, b and 0xff)
            acc[i] = (0xff shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }

    /** 將預處理後的點陣圖以無損原始像素寫入暫存檔，避免多次 JPEG 壓縮失真與編解碼耗時。 */
    fun writeRawFrame(file: File, bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val buf = ByteBuffer.allocateDirect(px.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.asIntBuffer().put(px)
        FileOutputStream(file).channel.use { ch ->
            while (buf.hasRemaining()) ch.write(buf)
        }
    }

    /** 只保留固定不動的畫面：分帶讀取原始幀並依亮度排序取中位數像素，控制記憶體峰值。 */
    fun medianRawFiles(files: List<File>, width: Int, height: Int): Bitmap {
        require(files.isNotEmpty()) { "沒有可用的長曝光畫面" }
        val channels = files.map { FileInputStream(it).channel }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val rowBytes = width.toLong() * 4L
            val buf = ByteBuffer.allocateDirect(width * BAND_ROWS * 4).order(ByteOrder.LITTLE_ENDIAN)
            var y = 0
            while (y < height) {
                val end = minOf(height, y + BAND_ROWS)
                val rows = end - y
                val count = width * rows
                val bandPixels = Array(channels.size) { idx ->
                    buf.clear()
                    buf.limit(count * 4)
                    val ch = channels[idx]
                    ch.position(y.toLong() * rowBytes)
                    while (buf.hasRemaining()) {
                        if (ch.read(buf) <= 0) break
                    }
                    buf.flip()
                    IntArray(count).also { buf.asIntBuffer().get(it) }
                }
                val merged = IntArray(count)
                medianBandParallel(bandPixels, merged)
                out.setPixels(merged, 0, width, 0, y, width, rows)
                y = end
            }
            return out
        } finally {
            channels.forEach { runCatching { it.close() } }
        }
    }

    internal fun medianBandParallel(frames: Array<IntArray>, out: IntArray) {
        val total = out.size
        if (threads <= 1 || total < 4096) {
            medianRange(frames, out, 0, total)
            return
        }
        val chunk = (total + threads - 1) / threads
        val latch = CountDownLatch(threads - 1)
        for (t in 1 until threads) {
            val start = t * chunk
            val end = minOf(total, (t + 1) * chunk)
            pool.execute {
                try {
                    if (start < end) medianRange(frames, out, start, end)
                } finally {
                    latch.countDown()
                }
            }
        }
        medianRange(frames, out, 0, minOf(total, chunk))
        latch.await()
    }

    /** 依亮度排序取中位數像素；偶數張時取中間兩張平均，兼顧抗移動物與降噪。 */
    internal fun medianRange(frames: Array<IntArray>, out: IntArray, start: Int, end: Int) {
        val n = frames.size
        val mid = n / 2
        val lumas = IntArray(n)
        val sortedPixels = IntArray(n)
        for (i in start until end) {
            for (k in 0 until n) {
                val p = frames[k][i]
                sortedPixels[k] = p
                lumas[k] = 77 * ((p shr 16) and 0xff) + 150 * ((p shr 8) and 0xff) + 29 * (p and 0xff)
            }
            for (a in 1 until n) {
                val kl = lumas[a]
                val kp = sortedPixels[a]
                var b = a - 1
                while (b >= 0 && lumas[b] > kl) {
                    lumas[b + 1] = lumas[b]
                    sortedPixels[b + 1] = sortedPixels[b]
                    b--
                }
                lumas[b + 1] = kl
                sortedPixels[b + 1] = kp
            }
            out[i] = if (n % 2 == 1) {
                sortedPixels[mid]
            } else {
                val p1 = sortedPixels[mid - 1]
                val p2 = sortedPixels[mid]
                val r = (((p1 shr 16) and 0xff) + ((p2 shr 16) and 0xff)) shr 1
                val g = (((p1 shr 8) and 0xff) + ((p2 shr 8) and 0xff)) shr 1
                val b = ((p1 and 0xff) + (p2 and 0xff)) shr 1
                (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
}
