package com.litecam.app.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object SizeReducer {
    private const val MAX_QUALITY = 92
    private const val MIN_QUALITY = 40
    private const val MIN_LONG_EDGE = 480

    fun readSize(file: File): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return o.outWidth to o.outHeight
    }

    /** 檔案格式（例如 image/jpeg）；讀不出來時回傳 null。 */
    fun readMime(file: File): String? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return o.outMimeType
    }

    /** 解碼（用 inSampleSize 控制記憶體）、縮到長邊上限、依 EXIF 轉正。 */
    fun decodeOriented(file: File, maxLongEdge: Int): Bitmap {
        val (w, h) = readSize(file)
        val long = max(w, h)
        var sample = 1
        if (maxLongEdge > 0) while (long / (sample * 2) >= maxLongEdge) sample *= 2

        var bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("無法解碼照片")

        if (maxLongEdge > 0) {
            val l = max(bmp.width, bmp.height)
            if (l > maxLongEdge) {
                val f = maxLongEdge.toFloat() / l
                bmp = Bitmap.createScaledBitmap(
                    bmp, (bmp.width * f).roundToInt(), (bmp.height * f).roundToInt(), true
                )
            }
        }

        val orientation = ExifInterface(file.path)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    /**
     * 編碼成 JPEG。targetBytes>0 時先估算品質，再搜尋符合上限的最高品質；
     * 品質壓到底仍超標才縮小解析度（×0.85）再試。
     */
    fun encode(source: Bitmap, targetBytes: Long, sharpen: Float = 0f): ByteArray {
        if (targetBytes <= 0) return compress(source, MAX_QUALITY)

        var bmp = source
        while (true) {
            val highestQuality = compress(bmp, MAX_QUALITY)
            if (highestQuality.size <= targetBytes) return highestQuality

            val estimate = (
                MAX_QUALITY * sqrt(targetBytes.toDouble() / highestQuality.size)
                ).roundToInt().coerceIn(MIN_QUALITY, MAX_QUALITY - 1)
            val estimated = compress(bmp, estimate)
            var best: ByteArray? = null
            var lo: Int
            var hi: Int
            if (estimated.size <= targetBytes) {
                best = estimated
                lo = estimate + 1
                hi = MAX_QUALITY - 1
            } else {
                lo = MIN_QUALITY
                hi = estimate - 1
            }
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                val out = compress(bmp, mid)
                if (out.size <= targetBytes) { best = out; lo = mid + 1 } else hi = mid - 1
            }
            if (best != null) return best

            val long = max(bmp.width, bmp.height)
            if (long <= MIN_LONG_EDGE) return compress(bmp, MIN_QUALITY)   // 已到下限，盡力而為
            // 再縮小一次會讓細節更軟，縮完補一次同強度的銳化
            val scaled = Bitmap.createScaledBitmap(
                bmp, (bmp.width * 0.85f).roundToInt(), (bmp.height * 0.85f).roundToInt(), true
            )
            bmp = Sharpen.apply(scaled, sharpen)
        }
    }

    private fun compress(b: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(256 * 1024)
        b.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
