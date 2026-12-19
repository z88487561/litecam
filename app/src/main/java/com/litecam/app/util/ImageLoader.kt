package com.litecam.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import java.io.FileDescriptor
import java.io.FileInputStream
import kotlin.math.max

/**
 * 載入照片並「依 EXIF 方向轉正」（含鏡像旗標）。
 * BitmapFactory 本身不會處理 EXIF，所以直接用它解碼會出現轉 90 度或左右相反的縮圖。
 */
object ImageLoader {
    /** width/height 是轉正後的原始尺寸（不是縮小後的）。 */
    class Loaded(val bitmap: Bitmap, val width: Int, val height: Int)

    // 相簿用的記憶體快取：縮圖與大圖分開，看大圖不會把整面縮圖牆擠掉；左右滑回已看過的照片不必重新解碼
    private fun newCache(share: Int) = object : LruCache<String, Loaded>(
        (Runtime.getRuntime().maxMemory() / share / 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Loaded): Int = value.bitmap.byteCount / 1024
    }
    private val thumbCache = newCache(12)
    private val largeCache = newCache(8)

    private const val THUMB_MAX_EDGE = 512

    /**
     * 載入並快取。小尺寸（縮圖牆、底部縮圖列）若是 MediaStore 的照片，優先用系統的縮圖快取
     * （ContentResolver.loadThumbnail，已轉正），失敗再退回自己解碼；
     * 這種情況下 [Loaded.width]/[Loaded.height] 是縮圖本身的尺寸，不是原圖尺寸。
     */
    fun loadCached(context: Context, uri: Uri, maxEdge: Int): Loaded? {
        val isThumb = maxEdge <= THUMB_MAX_EDGE
        val cache = if (isThumb) thumbCache else largeCache
        val key = "$uri#$maxEdge"
        cache.get(key)?.let { return it }
        val loaded = (if (isThumb) loadSystemThumbnail(context, uri, maxEdge) else null)
            ?: loadOriented(context, uri, maxEdge)
        return loaded?.also { cache.put(key, it) }
    }

    private fun loadSystemThumbnail(context: Context, uri: Uri, maxEdge: Int): Loaded? {
        if (uri.authority != MediaStore.AUTHORITY) return null
        return runCatching {
            // 要的邊長放大 1.5 倍：縮圖牆以「填滿裁切」顯示，需要比格子稍大一點才不糊
            val edge = maxEdge * 3 / 2
            val bmp = context.contentResolver.loadThumbnail(uri, Size(edge, edge), null)
            Loaded(bmp, bmp.width, bmp.height)
        }.getOrNull()
    }

    fun readDimensions(context: Context, uri: Uri): Pair<Int, Int>? = runCatching {
        val r = context.contentResolver
        var width = 0
        var height = 0
        var orientation = ExifInterface.ORIENTATION_NORMAL
        val usedFd = r.openFileDescriptor(uri, "r")?.use { pfd ->
            val fd = pfd.fileDescriptor
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(fd, null, bounds)
            width = bounds.outWidth
            height = bounds.outHeight
            if (width <= 0 || height <= 0) return@runCatching null
            orientation = readOrientationFromFd(fd)
            true
        } ?: false

        if (!usedFd) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            width = bounds.outWidth
            height = bounds.outHeight
            if (width <= 0 || height <= 0) return@runCatching null
            orientation = readOrientation(context, uri)
        }
        val swap = orientation in 5..8
        if (swap) height to width else width to height
    }.getOrNull()

    fun loadOriented(context: Context, uri: Uri, maxEdge: Int): Loaded? = runCatching {
        val r = context.contentResolver
        var rawW = 0
        var rawH = 0
        var orientation = ExifInterface.ORIENTATION_NORMAL
        var decoded: Bitmap? = null

        // 優先用單一可搜尋的 FileDescriptor 完成讀尺寸、EXIF 與解碼，減少 SAF/MediaStore IPC 開檔次數
        r.openFileDescriptor(uri, "r")?.use { pfd ->
            val fd = pfd.fileDescriptor
            val seekOk = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(fd, null, bounds)
                rawW = bounds.outWidth
                rawH = bounds.outHeight
                if (rawW <= 0 || rawH <= 0) return@runCatching false

                orientation = readOrientationFromFd(fd)
                rewindFd(fd)
                var sample = 1
                while (max(rawW, rawH) / (sample * 2) >= maxEdge) sample *= 2
                decoded = BitmapFactory.decodeFileDescriptor(fd, null, BitmapFactory.Options().apply { inSampleSize = sample })
                decoded != null
            }.getOrDefault(false)
            if (!seekOk) decoded = null
        }

        if (decoded == null) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            rawW = bounds.outWidth
            rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return@runCatching null

            var sample = 1
            while (max(rawW, rawH) / (sample * 2) >= maxEdge) sample *= 2
            decoded = r.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            orientation = readOrientation(context, uri)
        }

        val src = decoded ?: return@runCatching null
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
        val bmp = if (needs) Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true).also {
            if (it !== src) src.recycle()
        } else src
        val swap = orientation in 5..8
        Loaded(bmp, if (swap) rawH else rawW, if (swap) rawW else rawH)
    }.getOrNull()

    private fun rewindFd(fd: FileDescriptor) {
        FileInputStream(fd).channel.position(0)
    }

    private fun readOrientationFromFd(fd: FileDescriptor): Int = runCatching {
        rewindFd(fd)
        ExifInterface(fd).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun readOrientation(context: Context, uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
}
