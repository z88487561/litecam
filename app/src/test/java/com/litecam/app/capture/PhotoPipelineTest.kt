package com.litecam.app.capture

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PhotoPipelineTest {
    private val files = mutableListOf<File>()

    @After
    fun cleanUp() {
        files.forEach { it.delete() }
    }

    @Test
    fun returnsOriginalJpegWhenNoProcessingIsNeeded() {
        val source = createJpeg(320, 240)
        val originalBytes = source.readBytes()

        val result = PhotoPipeline().process(source, OutputOptions(targetBytes = 0, maxLongEdge = 0))

        assertArrayEquals(originalBytes, result)
    }

    @Test
    fun appliesPerShotProcessorAndHonorsSizeLimits() {
        val source = createJpeg(1200, 900)
        var processorCalls = 0
        val processor = PhotoProcessor { bitmap ->
            processorCalls++
            bitmap
        }

        val result = PhotoPipeline().process(
            source,
            OutputOptions(targetBytes = 72 * 1024L, maxLongEdge = 480),
            perShot = listOf(processor),
        )

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(result, 0, result.size, bounds)
        assertEquals(1, processorCalls)
        assertTrue("Output exceeded target size: ${result.size}", result.size <= 72 * 1024)
        assertTrue("Output exceeded long-edge limit: ${bounds.outWidth}x${bounds.outHeight}",
            maxOf(bounds.outWidth, bounds.outHeight) <= 480)
    }

    @Test
    fun cropsPhotoToSelectedAspectRatio() {
        val source = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)

        val result = AspectCropProcessor(9f / 16f).process(source)

        assertEquals(169, result.width)
        assertEquals(300, result.height)
    }

    @Test
    fun mergesNightStackIntoAnAlignedJpeg() {
        val source = createJpeg(320, 240)
        val second = createJpeg(320, 240)
        val third = createJpeg(320, 240)

        val merged = NightStackMerger.merge(listOf(source, second, third), 320, source.parentFile!!)
        files += merged

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(merged.path, bounds)
        assertEquals(320, bounds.outWidth)
        assertEquals(240, bounds.outHeight)
    }

    private fun createJpeg(width: Int, height: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        val random = Random(42)
        for (i in pixels.indices) {
            pixels[i] = (0xff shl 24) or (random.nextInt(256) shl 16) or
                (random.nextInt(256) shl 8) or random.nextInt(256)
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 98, out)
        bitmap.recycle()

        val file = File.createTempFile("litecam-pipeline-", ".jpg")
        file.writeBytes(out.toByteArray())
        files += file
        return file
    }
}
