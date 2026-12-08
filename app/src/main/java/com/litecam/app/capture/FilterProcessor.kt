package com.litecam.app.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.litecam.app.filter.Filters

/** 把目前濾鏡套到成品照片（與預覽使用同一組 ColorMatrix，所見即所得）。 */
class FilterProcessor(
    private val filterId: String,
    private val strength: Float,
) : PhotoProcessor {
    override fun process(bitmap: Bitmap): Bitmap {
        val cm = Filters.colorMatrix(filterId, strength) ?: return bitmap
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        Canvas(out).drawBitmap(bitmap, 0f, 0f, paint)
        return out
    }
}
