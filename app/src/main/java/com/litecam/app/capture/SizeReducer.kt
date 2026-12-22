package com.litecam.app.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

enum class OutputFormat { JPEG, WEBP, PNG }

object SizeReducer {
    const val INITIAL_QUALITY = 75
    /** 合理的品質下限：低於 40 易出現明顯方塊雜訊與文字毛邊；降到此值仍超過時不再限制檔案大小（維持下限品質輸出）。 */
    const val MIN_QUALITY = 40
    private const val UNLIMITED_QUALITY = 92
    const val TOLERANCE_BYTES = 50 * 1024L
    private const val SIZE_LOG_PER_QUALITY = 0.026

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
                val scaled = Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * f).roundToInt().coerceAtLeast(1),
                    (bmp.height * f).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
        }

        val orientation = runCatching {
            ExifInterface(file.path)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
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
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated !== bmp) bmp.recycle()
        return rotated
    }

    /**
     * 維持目前解析度（不再縮小像素），以檔案大小為目標動態調整 JPEG 品質：
     * 1. 先用 Quality 75 壓縮。
     * 2. 若落在 0 ~ (目標值 + 50 KB) 容許範圍內，直接輸出。
     * 3. 高於上限 → 往 [MIN_QUALITY, INITIAL_QUALITY - 1] 降低品質，取仍在容許範圍內的最高品質。
     * 4. 若降到品質下限 [MIN_QUALITY] 仍超過上限，維持品質下限輸出（此時不再限制檔案大小，也不縮小解析度）。
     *
     * 第 3 步以「估算品質 + 內插」逼近，結果與逐步二分搜尋相同（取仍在上限內的最高品質），
     * 但平均只需約 2 次額外編碼（二分搜尋約 5 次）。
     */
    fun encode(source: Bitmap, targetBytes: Long, format: OutputFormat = OutputFormat.JPEG): ByteArray {
        if (format == OutputFormat.PNG) return compress(source, 100, OutputFormat.PNG)
        return encode(source, targetBytes) { bmp, quality -> compress(bmp, quality, format) }
    }

    internal inline fun encode(
        source: Bitmap,
        targetBytes: Long,
        compressFn: (Bitmap, Int) -> ByteArray,
    ): ByteArray {
        if (targetBytes <= 0L) return compressFn(source, UNLIMITED_QUALITY)

        val maxBytes = targetBytes + TOLERANCE_BYTES

        val initial = compressFn(source, INITIAL_QUALITY)
        if (initial.size <= maxBytes) return initial

        return searchLower(source, maxBytes, initial.size.toLong(), compressFn)
    }

    /**
     * 在 [MIN_QUALITY, INITIAL_QUALITY - 1] 中找「檔案 <= maxBytes 的最高品質」。
     * lo = 已知符合（或虛擬下界 MIN_QUALITY - 1），hi = 已知超標（起點是 INITIAL_QUALITY）。
     * 前幾次用 JPEG 大小與品質近似指數關係來估算下一個要試的品質，之後改用二分，確保一定收斂。
     */
    private inline fun searchLower(
        bmp: Bitmap,
        maxBytes: Long,
        initialSize: Long,
        compressFn: (Bitmap, Int) -> ByteArray,
    ): ByteArray {
        var lo = MIN_QUALITY - 1
        var hi = INITIAL_QUALITY
        var loSize = 0L
        var hiSize = initialSize
        var best: ByteArray? = null
        var floorOut: ByteArray? = null
        var step = 0
        while (hi - lo > 1) {
            val q = nextQuality(lo, loSize, hi, hiSize, maxBytes, step++)
            val out = compressFn(bmp, q)
            if (q == MIN_QUALITY) floorOut = out
            if (out.size <= maxBytes) {
                best = out
                lo = q
                loSize = out.size.toLong()
            } else {
                hi = q
                hiSize = out.size.toLong()
            }
        }
        return best ?: floorOut ?: compressFn(bmp, MIN_QUALITY)
    }

    /** 下一個要試的品質（落在 lo+1..hi-1）。 */
    internal fun nextQuality(lo: Int, loSize: Long, hi: Int, hiSize: Long, maxBytes: Long, step: Int): Int {
        val guess = when {
            step >= 3 -> (lo + hi) / 2.0
            // 只知道上界：JPEG 大小約每降 1 品質少 2.6%
            loSize <= 0L -> hi - ln(hiSize.toDouble() / maxBytes) / SIZE_LOG_PER_QUALITY
            // 上下界都已量測：以對數大小線性內插
            else -> lo + ln(maxBytes.toDouble() / loSize) / ln(hiSize.toDouble() / loSize) * (hi - lo)
        }
        return guess.roundToInt().coerceIn(lo + 1, hi - 1)
    }

    private fun compress(b: Bitmap, quality: Int, format: OutputFormat = OutputFormat.JPEG): ByteArray {
        val out = ByteArrayOutputStream(256 * 1024)
        val fmt = when (format) {
            OutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
            OutputFormat.PNG -> Bitmap.CompressFormat.PNG
            OutputFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
        b.compress(fmt, quality, out)
        return out.toByteArray()
    }

    /** 清除原檔中的 GPS、裝置、時間等隱私 EXIF 標籤，僅保留方向標籤避免圖片轉向錯誤。 */
    fun stripExif(src: File): ByteArray {
        val tmp = File.createTempFile("exif_", ".jpg", src.parentFile)
        return try {
            src.copyTo(tmp, overwrite = true)
            val exif = ExifInterface(tmp.path)
            for (tag in PRIVACY_EXIF_TAGS) {
                exif.setAttribute(tag, null)
            }
            exif.saveAttributes()
            tmp.readBytes()
        } finally {
            tmp.delete()
        }
    }

    private val PRIVACY_EXIF_TAGS = arrayOf(
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_IMAGE_UNIQUE_ID,
        ExifInterface.TAG_CAMERA_OWNER_NAME,
        ExifInterface.TAG_BODY_SERIAL_NUMBER,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_LENS_SERIAL_NUMBER,
    )
}
