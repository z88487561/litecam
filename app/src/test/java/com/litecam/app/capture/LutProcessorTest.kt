package com.litecam.app.capture

import android.app.Application
import android.graphics.Bitmap
import com.litecam.app.filter.Lut3D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LutProcessorTest {

    private fun swapRedBlueLut(): Lut3D {
        val n = 2
        val data = FloatArray(n * n * n * 3)
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val idx = ((b * n + g) * n + r) * 3
            data[idx] = b.toFloat()     // R <- B
            data[idx + 1] = g.toFloat() // G <- G
            data[idx + 2] = r.toFloat() // B <- R
        }
        return Lut3D(n, data)
    }

    @Test
    fun swapsChannelsAtFullStrengthAndBlendsAtHalfStrength() {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFF_C8_64_28.toInt()) // R=200, G=100, B=40

        val full = LutProcessor(swapRedBlueLut(), 1f).process(bmp)
        assertEquals(0xFF_28_64_C8.toInt(), full.getPixel(1, 1))

        val half = LutProcessor(swapRedBlueLut(), 0.5f).process(bmp)
        assertEquals(0xFF_78_64_78.toInt(), half.getPixel(1, 1)) // R=(200+40)/2=120, G=100, B=120

        val zero = LutProcessor(swapRedBlueLut(), 0f).process(bmp)
        assertSame(bmp, zero)
    }
}
