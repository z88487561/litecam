package com.litecam.app.capture

import java.io.File
import kotlin.math.max

data class OutputOptions(
    /** 0 = 不限制 */
    val targetBytes: Long,
    /** 0 = 不限制 */
    val maxLongEdge: Int,
)

/** 暫存 JPEG →（解碼轉正 → 後處理 → 縮檔）→ 最終 JPEG bytes。 */
class PhotoPipeline(
    private val processors: () -> List<PhotoProcessor> = { emptyList() },
) {
    fun process(src: File, opt: OutputOptions): ByteArray {
        val procs = processors()
        val (w, h) = SizeReducer.readSize(src)
        val needResize = opt.maxLongEdge > 0 && max(w, h) > opt.maxLongEdge
        val needShrink = opt.targetBytes > 0 && src.length() > opt.targetBytes

        // 已符合條件：原檔直接輸出（保留 EXIF，也最省時間）
        if (procs.isEmpty() && !needResize && !needShrink) return src.readBytes()

        var bmp = SizeReducer.decodeOriented(src, opt.maxLongEdge)
        for (p in procs) bmp = p.process(bmp)
        return SizeReducer.encode(bmp, opt.targetBytes)
    }
}
