package com.litecam.app.capture

import android.graphics.Bitmap
import android.graphics.Matrix

/** 左右翻轉（前鏡頭「儲存與預覽相同」）。此時 bitmap 已依 EXIF 轉正，所以直接水平翻轉即可。 */
class MirrorProcessor : PhotoProcessor {
    override fun process(bitmap: Bitmap): Bitmap {
        val m = Matrix().apply { setScale(-1f, 1f) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }
}
