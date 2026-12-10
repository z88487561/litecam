package com.litecam.app.capture

import android.graphics.Bitmap

/**
 * 後處理插槽（P3/P4）：一鍵美化、LUT、人像虛化、浮水印…
 * 在 PhotoPipeline 內、縮檔之前依序執行。
 */
fun interface PhotoProcessor {
    fun process(bitmap: Bitmap): Bitmap
}
