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
    fun returnsOriginalJpegWhenAlreadyWithinTolerance() {
        val source = createJpeg(1920, 1440, smooth = true)
        val target = source.length() + 20 * 1024L

        val result = PhotoPipeline().process(
            source,
            OutputOptions(targetBytes = target, maxLongEdge = 1920),
        )

        assertArrayEquals(source.readBytes(), result)
    }

    @Test
    fun keepsSelectedResolutionAndOutputsQuality75WhenWithinZeroToTargetPlus50Kb() {
        val bmp = Bitmap.createBitmap(1920, 1440, Bitmap.Config.ARGB_8888)

        // q=75 -> 320 KB (<= 350 KB) 直接輸出
        val tried320 = mutableListOf<Int>()
        val res320 = SizeReducer.encode(bmp, 300 * 1024L) { _, q ->
            tried320 += q
            ByteArray(320 * 1024)
        }
        assertEquals(listOf(75), tried320)
        assertEquals(320 * 1024, res320.size)

        // q=75 -> 120 KB (落在 0..350 KB) 同樣直接輸出，不再硬拉品質撐大檔案
        val tried120 = mutableListOf<Int>()
        val res120 = SizeReducer.encode(bmp, 300 * 1024L) { _, q ->
            tried120 += q
            ByteArray(120 * 1024)
        }
        assertEquals(listOf(75), tried120)
        assertEquals(120 * 1024, res120.size)
        bmp.recycle()
    }

    @Test
    fun lowersQualityDownToFloorWithoutChangingResolution() {
        val bmp = Bitmap.createBitmap(1920, 1440, Bitmap.Config.ARGB_8888)
        val triedQualities = mutableListOf<Int>()

        // q=75 -> 520 KB (>350 KB), 在 40..74 中找 <= 350 KB 的最高品質 (q=50 -> 345 KB)
        val inRange = SizeReducer.encode(bmp, 300 * 1024L) { _, q ->
            triedQualities += q
            ByteArray((q * 7 - 5) * 1024)
        }
        assertEquals(75, triedQualities.first())
        assertTrue("Expected <= 350 KB, got ${inRange.size}", inRange.size <= 350 * 1024)
        assertEquals(345 * 1024, inRange.size)

        // 就算降到品質下限仍然超過上限，停在 MIN_QUALITY 並保留原解析度（寧可超過一點大小）
        val triedFloor = mutableListOf<Int>()
        val overFloor = SizeReducer.encode(bmp, 300 * 1024L) { _, q ->
            triedFloor += q
            ByteArray((360 + q) * 1024)
        }
        assertTrue(SizeReducer.MIN_QUALITY in triedFloor)
        assertTrue(triedFloor.none { it < SizeReducer.MIN_QUALITY })
        assertEquals((360 + SizeReducer.MIN_QUALITY) * 1024, overFloor.size)
        bmp.recycle()
    }

    @Test
    fun appliesPerShotProcessorAndPreservesSelectedResolution() {
        val source = createJpeg(1920, 1440)
        var processorCalls = 0
        val processor = PhotoProcessor { bitmap ->
            processorCalls++
            bitmap
        }

        val result = PhotoPipeline().process(
            source,
            OutputOptions(targetBytes = 300 * 1024L, maxLongEdge = 1920, sharpen = 0f),
            perShot = listOf(processor),
        )

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(result, 0, result.size, bounds)
        assertEquals(1, processorCalls)
        assertEquals(1920, bounds.outWidth)
        assertEquals(1440, bounds.outHeight)
    }

    @Test
    fun alwaysSharpenAppliesEvenWithoutResizeButScreenModeSkipsIt() {
        // 已是目標解析度（沒有縮圖）：alwaysSharpen 仍要銳化；sharpen=0（螢幕模式）則不動
        val tiny = 1024 * 1024L
        var seen: Bitmap? = null
        val probe = PhotoProcessor { bitmap -> seen = bitmap.copy(Bitmap.Config.ARGB_8888, false); bitmap }

        // 邊緣圖：左暗右亮，銳化後邊緣兩側應更暗／更亮
        val edge = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        for (y in 0 until 480) for (x in 0 until 640) edge.setPixel(x, y, if (x < 320) 0xff404040.toInt() else 0xffc0c0c0.toInt())
        val out = ByteArrayOutputStream().also { edge.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val edgeFile = File.createTempFile("litecam-edge-", ".png").also { it.writeBytes(out.toByteArray()); files += it }

        PhotoPipeline().process(
            edgeFile,
            OutputOptions(targetBytes = tiny, maxLongEdge = 640, sharpen = 0.5f, alwaysSharpen = true, forceEncode = true),
            perShot = listOf(probe),
        )
        val sharpened = seen!!
        assertTrue("dark side should get darker", (sharpened.getPixel(319, 240) and 0xff) < 0x40)
        assertTrue("light side should get lighter", (sharpened.getPixel(320, 240) and 0xff) > 0xc0)

        seen = null
        PhotoPipeline().process(
            edgeFile,
            OutputOptions(targetBytes = tiny, maxLongEdge = 640, sharpen = 0f, alwaysSharpen = true, forceEncode = true),
            perShot = listOf(probe),
        )
        assertEquals(0x40, seen!!.getPixel(319, 240) and 0xff)
        assertEquals(0xc0, seen!!.getPixel(320, 240) and 0xff)
    }

    @Test
    fun processBitmapSharpensOnlyWhenAlwaysSharpenIsSet() {
        fun edgeBitmap() = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).also { b ->
            for (y in 0 until 480) for (x in 0 until 640) b.setPixel(x, y, if (x < 320) 0xff404040.toInt() else 0xffc0c0c0.toInt())
        }
        var seen: Bitmap? = null
        val probe = PhotoProcessor { bitmap -> seen = bitmap.copy(Bitmap.Config.ARGB_8888, false); bitmap }

        PhotoPipeline().processBitmap(edgeBitmap(), OutputOptions(sharpen = 0.5f, alwaysSharpen = true), listOf(probe))
        assertTrue((seen!!.getPixel(319, 240) and 0xff) < 0x40)
        assertTrue((seen!!.getPixel(320, 240) and 0xff) > 0xc0)

        seen = null
        PhotoPipeline().processBitmap(edgeBitmap(), OutputOptions(sharpen = 0.5f, alwaysSharpen = false), listOf(probe))
        assertEquals(0x40, seen!!.getPixel(319, 240) and 0xff)

        seen = null
        PhotoPipeline().processBitmap(edgeBitmap(), OutputOptions(sharpen = 0f, alwaysSharpen = true), listOf(probe))
        assertEquals(0xc0, seen!!.getPixel(320, 240) and 0xff)
    }

    @Test
    fun interpolatedSearchFindsSameQualityAsExhaustiveSearchWithFewerEncodes() {
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        var cases = 0
        var totalCalls = 0
        for (s75Kb in listOf(400, 800)) for (k in listOf(0.015, 0.026, 0.04)) for (targetKb in listOf(100, 200, 300)) {
            val sizeOf = { q: Int -> (s75Kb * 1024 * Math.exp(k * (q - 75))).toInt() }
            val maxBytes = targetKb * 1024L + SizeReducer.TOLERANCE_BYTES
            if (sizeOf(SizeReducer.INITIAL_QUALITY) <= maxBytes) continue
            // 逐一檢查的標準答案：<= 上限的最高品質（40..74），都不行就停在 40
            val expected = (SizeReducer.MIN_QUALITY until SizeReducer.INITIAL_QUALITY)
                .lastOrNull { sizeOf(it) <= maxBytes } ?: SizeReducer.MIN_QUALITY
            var calls = 0
            val res = SizeReducer.encode(bmp, targetKb * 1024L) { _, q ->
                calls++
                ByteArray(sizeOf(q))
            }
            assertEquals("s75=$s75Kb k=$k target=$targetKb", sizeOf(expected), res.size)
            assertTrue("encodes=$calls", calls <= 9)
            totalCalls += calls
            cases++
        }
        assertTrue(cases > 0)
        // 二分搜尋平均約 6 次（含第一次 q75）；估算內插平均要明顯更少
        assertTrue("avg encodes=${totalCalls.toDouble() / cases}", totalCalls < cases * 5)
        bmp.recycle()
    }

    @Test
    fun cropsPhotoToSelectedAspectRatio() {
        val source = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)

        val result = AspectCropProcessor(9f / 16f).process(source)

        assertEquals(169, result.width)
        assertEquals(300, result.height)
    }

    @Test
    fun cropsLandscape16By9WhenMatchingOrientation() {
        val landscape = Bitmap.createBitmap(1920, 1440, Bitmap.Config.ARGB_8888)
        val outLandscape = AspectCropProcessor(9f / 16f, matchOrientation = true).process(landscape)
        assertEquals(1920, outLandscape.width)
        assertEquals(1080, outLandscape.height)

        val portrait = Bitmap.createBitmap(1440, 1920, Bitmap.Config.ARGB_8888)
        val outPortrait = AspectCropProcessor(9f / 16f, matchOrientation = true).process(portrait)
        assertEquals(1080, outPortrait.width)
        assertEquals(1920, outPortrait.height)
    }

    @Test
    fun sharpenKeepsFlatAreasAndBoostsEdges() {
        val flat = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff808080.toInt()) }
        val flatOut = Sharpen.apply(flat, 0.5f)
        assertEquals(0xff808080.toInt(), flatOut.getPixel(4, 4))

        val edge = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        for (y in 0 until 8) for (x in 0 until 8) edge.setPixel(x, y, if (x < 4) 0xff404040.toInt() else 0xffc0c0c0.toInt())
        val edgeOut = Sharpen.apply(edge, 0.5f)
        val darkSide = edgeOut.getPixel(3, 4) and 0xff
        val lightSide = edgeOut.getPixel(4, 4) and 0xff
        assertTrue("dark side should get darker: $darkSide", darkSide < 0x40)
        assertTrue("light side should get lighter: $lightSide", lightSide > 0xc0)
    }

    @Test
    fun stripExifRemovesPrivacyTagsButKeepsOrientation() {
        val source = createJpeg(320, 240)
        val exif = androidx.exifinterface.media.ExifInterface(source.path)
        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL, "TestPhone")
        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LATITUDE, "25/1,2/1,3/1")
        exif.setAttribute(
            androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString(),
        )
        exif.saveAttributes()

        val stripped = PhotoPipeline().process(source, OutputOptions(targetBytes = 0, maxLongEdge = 0, stripExif = true))
        val outFile = File.createTempFile("litecam-stripped-", ".jpg").also { it.writeBytes(stripped); files += it }
        val outExif = androidx.exifinterface.media.ExifInterface(outFile.path)

        assertEquals(null, outExif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL))
        assertEquals(null, outExif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LATITUDE))
        assertEquals(
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90,
            outExif.getAttributeInt(
                androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL,
            ),
        )
    }

    @Test
    fun encodesWebpAndPngFormats() {
        val source = createJpeg(160, 120)

        val webp = PhotoPipeline().process(source, OutputOptions(targetBytes = 100 * 1024L, format = OutputFormat.WEBP))
        assertTrue(webp.size >= 12 && webp[0] == 'R'.code.toByte() && webp[1] == 'I'.code.toByte() && webp[8] == 'W'.code.toByte())

        val png = PhotoPipeline().process(source, OutputOptions(targetBytes = 0, format = OutputFormat.PNG))
        assertTrue(png.size >= 8 && png[0] == 0x89.toByte() && png[1] == 'P'.code.toByte() && png[2] == 'N'.code.toByte())
    }

    private fun createJpeg(width: Int, height: Int, smooth: Boolean = false): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        if (smooth) {
            for (y in 0 until height) {
                val v = (y * 255 / height).coerceIn(0, 255)
                val c = (0xff shl 24) or (v shl 16) or (v shl 8) or v
                pixels.fill(c, y * width, (y + 1) * width)
            }
        } else {
            val random = Random(42)
            for (i in pixels.indices) {
                pixels[i] = (0xff shl 24) or (random.nextInt(256) shl 16) or
                    (random.nextInt(256) shl 8) or random.nextInt(256)
            }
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
