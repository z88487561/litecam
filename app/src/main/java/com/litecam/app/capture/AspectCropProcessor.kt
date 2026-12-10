package com.litecam.app.capture

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

class AspectCropProcessor(private val targetAspectRatio: Float) : PhotoProcessor {
    init {
        require(targetAspectRatio.isFinite() && targetAspectRatio > 0f)
    }

    override fun process(bitmap: Bitmap): Bitmap {
        val currentRatio = bitmap.width.toFloat() / bitmap.height
        if (abs(currentRatio - targetAspectRatio) < 0.001f) return bitmap

        return if (currentRatio > targetAspectRatio) {
            val cropWidth = (bitmap.height * targetAspectRatio).roundToInt().coerceIn(1, bitmap.width)
            Bitmap.createBitmap(bitmap, (bitmap.width - cropWidth) / 2, 0, cropWidth, bitmap.height)
        } else {
            val cropHeight = (bitmap.width / targetAspectRatio).roundToInt().coerceIn(1, bitmap.height)
            Bitmap.createBitmap(bitmap, 0, (bitmap.height - cropHeight) / 2, bitmap.width, cropHeight)
        }
    }
}
