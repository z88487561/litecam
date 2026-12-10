package com.litecam.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import kotlin.math.max

/**
 * 載入照片並「依 EXIF 方向轉正」（含鏡像旗標）。
 * BitmapFactory 本身不會處理 EXIF，所以直接用它解碼會出現轉 90 度或左右相反的縮圖。
 */
object ImageLoader {
    /** width/height 是轉正後的原始尺寸（不是縮小後的）。 */
    class Loaded(val bitmap: Bitmap, val width: Int, val height: Int)

    // 相簿用的記憶體快取（約 1/8 可用記憶體）：左右滑回已看過的照片不必重新解碼
    private val cache = object : LruCache<String, Loaded>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Loaded): Int = value.bitmap.byteCount / 1024
    }

    fun loadCached(context: Context, uri: Uri, maxEdge: Int): Loaded? {
        val key = "$uri#$maxEdge"
        cache.get(key)?.let { return it }
        return loadOriented(context, uri, maxEdge)?.also { cache.put(key, it) }
    }

    fun loadOriented(context: Context, uri: Uri, maxEdge: Int): Loaded? = runCatching {
        val r = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val decoded = r.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null

        val orientation = runCatching {
            r.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val m = Matrix()
        val needs = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> { m.postRotate(90f); true }
            ExifInterface.ORIENTATION_ROTATE_180 -> { m.postRotate(180f); true }
            ExifInterface.ORIENTATION_ROTATE_270 -> { m.postRotate(270f); true }
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { m.postScale(-1f, 1f); true }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { m.postScale(1f, -1f); true }
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f); true }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f); true }
            else -> false
        }
        val bmp = if (needs) Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true) else decoded
        val swap = orientation in 5..8
        Loaded(bmp, if (swap) bounds.outHeight else bounds.outWidth, if (swap) bounds.outWidth else bounds.outHeight)
    }.getOrNull()
}
