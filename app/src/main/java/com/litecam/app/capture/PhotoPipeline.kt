package com.litecam.app.capture

import android.graphics.Bitmap
import java.io.File
import kotlin.math.max

data class OutputOptions(
    /** 0 = 不限制 */
    val targetBytes: Long = 0,
    /** 0 = 不限制 */
    val maxLongEdge: Int = 0,
    /** 銳化強度 0..1（0 = 不銳化）。預設只在真的有縮圖時才套用；[alwaysSharpen] 為 true 時一律套用。 */
    val sharpen: Float = 0.4f,
    /** true：不論有沒有縮圖都銳化（相機拍照用；相機端縮圖的成品也會變軟）。螢幕模式請把 [sharpen] 設 0。 */
    val alwaysSharpen: Boolean = false,
    /** true：即使大小與尺寸都已符合，也一定重新編碼（來源可能是 PNG／HEIC 等）。 */
    val forceEncode: Boolean = false,
    val format: OutputFormat = OutputFormat.JPEG,
    /** true：移除 GPS、機型、拍攝時間等 EXIF 隱私資訊（僅保留方向）。 */
    val stripExif: Boolean = false,
)

/** 暫存 JPEG →（解碼轉正 → 後處理 → 縮檔）→ 最終影像 bytes。 */
class PhotoPipeline(
    private val processors: () -> List<PhotoProcessor> = { emptyList() },
) {
    /** perShot：只對這一張照片生效的處理（例如拍攝當下選的濾鏡）。 */
    fun process(src: File, opt: OutputOptions, perShot: List<PhotoProcessor> = emptyList()): ByteArray {
        val procs = processors() + perShot
        val (w, h) = SizeReducer.readSize(src)
        val needResize = opt.maxLongEdge > 0 && max(w, h) > opt.maxLongEdge
        val maxBytes = if (opt.targetBytes > 0) opt.targetBytes + SizeReducer.TOLERANCE_BYTES else 0L
        val needShrink = maxBytes > 0 && src.length() > maxBytes

        val needSharpen = opt.sharpen > 0f && (needResize || opt.alwaysSharpen)
        val mustEncode = opt.forceEncode || opt.format != OutputFormat.JPEG

        // 已符合條件：原檔直接輸出（保留 EXIF 或僅移除隱私欄位，最省時間）
        if (procs.isEmpty() && !needResize && !needShrink && !needSharpen && !mustEncode) {
            return if (opt.stripExif) SizeReducer.stripExif(src) else src.readBytes()
        }

        val bmp = SizeReducer.decodeOriented(src, opt.maxLongEdge)
        return encodeBitmap(bmp, opt, procs, applySharpen = needSharpen)
    }

    /** 對已在記憶體中的點陣圖套用後處理並編碼（會自動回收傳入的 bitmap）。 */
    fun processBitmap(bitmap: Bitmap, opt: OutputOptions, perShot: List<PhotoProcessor> = emptyList()): ByteArray =
        encodeBitmap(bitmap, opt, processors() + perShot, applySharpen = opt.alwaysSharpen && opt.sharpen > 0f)

    private fun encodeBitmap(
        initial: Bitmap,
        opt: OutputOptions,
        procs: List<PhotoProcessor>,
        applySharpen: Boolean,
    ): ByteArray {
        var bmp = initial
        try {
            // 先銳化、再做其餘處理：浮水印等疊在最上層的東西不會被一起銳化；
            // 之後只做「一次」影像編碼
            if (applySharpen && opt.sharpen > 0f) {
                val sharpened = Sharpen.apply(bmp, opt.sharpen)
                if (sharpened !== bmp) bmp.recycle()
                bmp = sharpened
            }
            for (p in procs) {
                val next = p.process(bmp)
                if (next !== bmp) bmp.recycle()
                bmp = next
            }
            return SizeReducer.encode(bmp, opt.targetBytes, opt.format)
        } finally {
            bmp.recycle()
        }
    }
}
