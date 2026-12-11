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
    /** 偏好的品質下限：低於這個值寧可縮小解析度（文字邊緣的壓縮雜訊比輕微縮小更難看）。 */
    private const val PREFERRED_MIN_QUALITY = 55
    private const val MAX_ROUNDS = 6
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
     * 編碼成 JPEG（輸出一律是 JPEG，不依賴 WebP/HEIC）。
     *
     * 策略：品質有一個「偏好下限」[PREFERRED_MIN_QUALITY]。
     * 1. 先試最高品質，已在上限內就直接輸出。
     * 2. 用偏好下限品質試一次：放得下 → 在「下限～最高」之間二分搜尋最高的可用品質。
     * 3. 放不下 → 不再把品質壓到更低，改縮小解析度。位元組數大致和像素數成正比，
     *    所以一次算出剛好的縮放比例（每次都從原圖縮，不會連續縮兩次），再回到步驟 2。
     * 4. 縮到解析度下限仍放不下，才允許品質低於偏好下限（盡力而為）。
     */
    fun encode(source: Bitmap, targetBytes: Long, sharpen: Float = 0f): ByteArray {
        if (targetBytes <= 0) return compress(source, MAX_QUALITY)

        val top = compress(source, MAX_QUALITY)
        if (top.size <= targetBytes) return top

        val longEdge = max(source.width, source.height)
        var bmp = source
        var scale = 1.0
        repeat(MAX_ROUNDS) {
            val atFloor = compress(bmp, PREFERRED_MIN_QUALITY)
            if (atFloor.size <= targetBytes) return searchHigher(bmp, atFloor, targetBytes)

            val ratio = (sqrt(targetBytes.toDouble() / atFloor.size) * 0.97).coerceIn(0.5, 0.97)
            val nextScale = scale * ratio
            if (longEdge * nextScale < MIN_LONG_EDGE) return searchLower(bmp, targetBytes)

            scale = nextScale
            val scaled = Bitmap.createScaledBitmap(
                source, (source.width * scale).roundToInt(), (source.height * scale).roundToInt(), true
            )
            // 縮小會讓細節變軟，縮完補一次銳化（螢幕模式傳 0，不銳化）
            bmp = Sharpen.apply(scaled, sharpen)
        }
        return searchLower(bmp, targetBytes)
    }

    /** floor 已放得下：往上找最高、仍在上限內的品質。 */
    private fun searchHigher(bmp: Bitmap, floorBytes: ByteArray, targetBytes: Long): ByteArray {
        var best = floorBytes
        var lo = PREFERRED_MIN_QUALITY + 1
        var hi = MAX_QUALITY - 1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val out = compress(bmp, mid)
            if (out.size <= targetBytes) { best = out; lo = mid + 1 } else hi = mid - 1
        }
        return best
    }

    /** 已縮到解析度下限：在 [MIN_QUALITY, 偏好下限) 之間找放得下的最高品質，都不行就用最低品質。 */
    private fun searchLower(bmp: Bitmap, targetBytes: Long): ByteArray {
        var best: ByteArray? = null
        var lo = MIN_QUALITY
        var hi = PREFERRED_MIN_QUALITY - 1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val out = compress(bmp, mid)
            if (out.size <= targetBytes) { best = out; lo = mid + 1 } else hi = mid - 1
        }
        return best ?: compress(bmp, MIN_QUALITY)
    }

    private fun compress(b: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(256 * 1024)
        b.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
