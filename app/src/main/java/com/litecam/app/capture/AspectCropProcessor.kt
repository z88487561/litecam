package com.litecam.app.capture

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

class AspectCropProcessor(
    private val targetAspectRatio: Float,
    private val matchOrientation: Boolean = false,
) : PhotoProcessor {
    init {
        require(targetAspectRatio.isFinite() && targetAspectRatio > 0f)
    }

    override fun process(bitmap: Bitmap): Bitmap {
        val desiredRatio = when {
            !matchOrientation -> targetAspectRatio
            bitmap.width > bitmap.height && targetAspectRatio < 1f -> 1f / targetAspectRatio
            bitmap.width < bitmap.height && targetAspectRatio > 1f -> 1f / targetAspectRatio
            else -> targetAspectRatio
        }
        val currentRatio = bitmap.width.toFloat() / bitmap.height
        if (abs(currentRatio - desiredRatio) < 0.001f) return bitmap

        return if (currentRatio > desiredRatio) {
            val cropWidth = (bitmap.height * desiredRatio).roundToInt().coerceIn(1, bitmap.width)
            Bitmap.createBitmap(bitmap, (bitmap.width - cropWidth) / 2, 0, cropWidth, bitmap.height)
        } else {
            val cropHeight = (bitmap.width / desiredRatio).roundToInt().coerceIn(1, bitmap.height)
            Bitmap.createBitmap(bitmap, 0, (bitmap.height - cropHeight) / 2, bitmap.width, cropHeight)
        }
    }
}
