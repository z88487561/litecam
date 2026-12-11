package com.litecam.app.capture

import java.io.File
import kotlin.math.max

data class OutputOptions(
    /** 0 = 不限制 */
    val targetBytes: Long,
    /** 0 = 不限制 */
    val maxLongEdge: Int,
    /** 縮小解析度後的銳化強度 0..1（0 = 不銳化）。只在真的有縮圖時才套用。 */
    val sharpen: Float = 0.4f,
    /** true：即使大小與尺寸都已符合，也一定重新編碼成 JPEG（來源可能是 PNG／HEIC 等）。 */
    val forceEncode: Boolean = false,
)

/** 暫存 JPEG →（解碼轉正 → 後處理 → 縮檔）→ 最終 JPEG bytes。 */
class PhotoPipeline(
    private val processors: () -> List<PhotoProcessor> = { emptyList() },
) {
    /** perShot：只對這一張照片生效的處理（例如拍攝當下選的濾鏡）。 */
    fun process(src: File, opt: OutputOptions, perShot: List<PhotoProcessor> = emptyList()): ByteArray {
        val procs = processors() + perShot
        val (w, h) = SizeReducer.readSize(src)
        val needResize = opt.maxLongEdge > 0 && max(w, h) > opt.maxLongEdge
        val needShrink = opt.targetBytes > 0 && src.length() > opt.targetBytes

        // 已符合條件：原檔直接輸出（保留 EXIF，也最省時間）
        if (procs.isEmpty() && !needResize && !needShrink && !opt.forceEncode) return src.readBytes()

        var bmp = SizeReducer.decodeOriented(src, opt.maxLongEdge)
        for (p in procs) bmp = p.process(bmp)
        // 縮圖會讓細節變軟 → 縮完、壓縮前銳化一次；之後只做「一次」JPEG 編碼
        if (needResize && opt.sharpen > 0f) bmp = Sharpen.apply(bmp, opt.sharpen)
        return SizeReducer.encode(bmp, opt.targetBytes, opt.sharpen)   // 編碼器再縮小時也要補銳化（螢幕模式傳 0）
    }
}
