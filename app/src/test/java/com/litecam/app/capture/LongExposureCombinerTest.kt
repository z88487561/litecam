package com.litecam.app.capture

import android.app.Application
import android.graphics.Bitmap
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LongExposureCombinerTest {
    private val files = mutableListOf<File>()

    @After
    fun cleanUp() {
        files.forEach { it.delete() }
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xff shl 24) or ((r and 0xff) shl 16) or ((g and 0xff) shl 8) or (b and 0xff)

    @Test
    fun lightenInPlaceKeepsBrightestChannelsForStarTrails() {
        val sky = argb(10, 12, 20)
        val starA = argb(255, 220, 180)
        val starB = argb(180, 240, 255)

        val acc = intArrayOf(sky, starA, sky)
        val frame2 = intArrayOf(sky, sky, starB)
        LongExposureCombiner.lightenInPlace(acc, frame2)

        assertEquals(sky, acc[0])
        assertEquals(starA, acc[1])
        assertEquals(starB, acc[2])
    }

    @Test
    fun medianRangeRemovesMovingOutliersAndKeepsStaticBackground() {
        val bg = argb(80, 120, 160)
        val walker = argb(250, 250, 250)
        val shadow = argb(5, 5, 5)

        // 5 幀中：第 0 幀與第 3 幀在像素 0 出現移動物，其餘 3 幀是靜止背景
        val frames = arrayOf(
            intArrayOf(walker, bg),
            intArrayOf(bg, bg),
            intArrayOf(bg, shadow),
            intArrayOf(walker, bg),
            intArrayOf(bg, bg),
        )
        val out = IntArray(2)
        LongExposureCombiner.medianRange(frames, out, 0, 2)

        assertEquals(bg, out[0])
        assertEquals(bg, out[1])
    }

    @Test
    fun medianRangeAveragesMiddleTwoOnEvenFrameCount() {
        val frames = arrayOf(
            intArrayOf(argb(10, 10, 10)),
            intArrayOf(argb(100, 100, 100)),
            intArrayOf(argb(120, 120, 120)),
            intArrayOf(argb(250, 250, 250)),
        )
        val out = IntArray(1)
        LongExposureCombiner.medianRange(frames, out, 0, 1)

        assertEquals(argb(110, 110, 110), out[0])
    }

    @Test
    fun medianRawFilesSynthesizesTempFramesIntoStaticBitmap() {
        val bg = argb(40, 90, 140)
        val mover = argb(255, 255, 255)

        val f1 = writeSolidWithPatch(bg, mover, patch = false)
        val f2 = writeSolidWithPatch(bg, mover, patch = true)
        val f3 = writeSolidWithPatch(bg, mover, patch = false)

        val result = LongExposureCombiner.medianRawFiles(listOf(f1, f2, f3), 32, 32)
        assertEquals(bg, result.getPixel(16, 16))
        assertEquals(bg, result.getPixel(0, 0))
        result.recycle()
    }

    private fun writeSolidWithPatch(bg: Int, patchColor: Int, patch: Boolean): File {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(bg)
        if (patch) {
            for (y in 8 until 24) for (x in 8 until 24) bmp.setPixel(x, y, patchColor)
        }
        val f = File.createTempFile("le-test-", ".raw")
        LongExposureCombiner.writeRawFrame(f, bmp)
        bmp.recycle()
        files += f
        return f
    }
}
