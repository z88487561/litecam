package com.litecam.app.capture

import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object NightStackMerger {
    private const val MAX_SHIFT = 12
    private const val SAMPLE_STEP = 16

    fun merge(files: List<File>, maxLongEdge: Int, cacheDir: File): File {
        require(files.size >= 2) { "夜景合成至少需要兩張照片" }
        require(maxLongEdge > 0) { "夜景合成解析度必須大於 0" }

        var width = 0
        var height = 0
        val frames = files.map { file ->
            val decoded = SizeReducer.decodeOriented(file, maxLongEdge)
            val bitmap = if (width == 0) {
                width = decoded.width
                height = decoded.height
                decoded
            } else if (decoded.width != width || decoded.height != height) {
                Bitmap.createScaledBitmap(decoded, width, height, true).also { decoded.recycle() }
            } else {
                decoded
            }
            IntArray(width * height).also { pixels ->
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                bitmap.recycle()
            }
        }

        val shifts = frames.mapIndexed { index, frame ->
            if (index == 0) 0 to 0 else estimateShift(frames.first(), frame, width, height)
        }
        val left = shifts.maxOf { max(0, -it.first) }
        val top = shifts.maxOf { max(0, -it.second) }
        val right = shifts.minOf { min(width, width - it.first) }
        val bottom = shifts.minOf { min(height, height - it.second) }
        val outputWidth = right - left
        val outputHeight = bottom - top
        check(outputWidth > 0 && outputHeight > 0) { "照片間位移過大，無法合成" }

        val outputPixels = IntArray(outputWidth * outputHeight)
        for (y in 0 until outputHeight) {
            for (x in 0 until outputWidth) {
                var red = 0
                var green = 0
                var blue = 0
                val referenceX = x + left
                val referenceY = y + top
                for (i in frames.indices) {
                    val (dx, dy) = shifts[i]
                    val color = frames[i][(referenceY + dy) * width + referenceX + dx]
                    red += color ushr 16 and 0xff
                    green += color ushr 8 and 0xff
                    blue += color and 0xff
                }
                outputPixels[y * outputWidth + x] =
                    (0xff shl 24) or
                        ((red / frames.size) shl 16) or
                        ((green / frames.size) shl 8) or
                        (blue / frames.size)
            }
        }

        val file = File.createTempFile("night_merged_", ".jpg", cacheDir)
        val output = try {
            Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        try {
            output.setPixels(outputPixels, 0, outputWidth, 0, 0, outputWidth, outputHeight)
            FileOutputStream(file).use { stream ->
                check(output.compress(Bitmap.CompressFormat.JPEG, 92, stream)) { "夜景照片編碼失敗" }
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally {
            output.recycle()
        }
    }

    private fun estimateShift(reference: IntArray, image: IntArray, width: Int, height: Int): Pair<Int, Int> {
        val limit = min(MAX_SHIFT, min(width, height) / 8).coerceAtLeast(1)
        var bestX = 0
        var bestY = 0
        var bestScore = Long.MAX_VALUE
        var sampleCount = 0L

        for (y in limit until height - limit step SAMPLE_STEP) {
            for (x in limit until width - limit step SAMPLE_STEP) sampleCount++
        }
        if (sampleCount == 0L) return 0 to 0

        for (dy in -limit..limit step 2) {
            for (dx in -limit..limit step 2) {
                var error = 0L
                for (y in limit until height - limit step SAMPLE_STEP) {
                    for (x in limit until width - limit step SAMPLE_STEP) {
                        val first = reference[y * width + x]
                        val second = image[(y + dy) * width + x + dx]
                        error += abs(luma(first) - luma(second))
                    }
                }
                val score = error + (abs(dx) + abs(dy)) * sampleCount * 2
                if (score < bestScore) {
                    bestScore = score
                    bestX = dx
                    bestY = dy
                }
            }
        }
        return bestX to bestY
    }

    private fun luma(color: Int): Int =
        ((color ushr 16 and 0xff) * 77 + (color ushr 8 and 0xff) * 150 + (color and 0xff) * 29) shr 8
}
