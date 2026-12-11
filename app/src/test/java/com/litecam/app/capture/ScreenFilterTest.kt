package com.litecam.app.capture

import android.app.Application
import android.graphics.Bitmap
import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScreenFilterTest {
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun lum(p: Int) = p and 0xff

    @Test
    fun kernelSumsToOne() {
        assertEquals(1.0, ScreenFilter.kernel(ScreenFilter.DEFAULT_CUTOFF).sum().toDouble(), 1e-5)
    }

    @Test
    fun flatImageIsUnchanged() {
        val w = 32
        val h = 32
        val out = ScreenFilter.lowpassLuma(IntArray(w * h) { gray(180) }, w, h)
        out.forEach { assertEquals(180, lum(it)) }
    }

    @Test
    fun nyquistGridIsStronglyAttenuated() {
        // 每 2 像素一個週期的格線（螢幕像素格線拍出來的樣子）：振幅 127 → 應該剩不到 1/4
        val w = 64
        val h = 64
        val src = IntArray(w * h) { gray(if ((it % w) % 2 == 0) 0 else 255) }
        val out = ScreenFilter.lowpassLuma(src, w, h)
        val v = lum(out[32 * w + 32])
        assertTrue("grid should flatten toward mid-gray, got $v", abs(v - 127.5) < 32)
    }

    @Test
    fun threePixelStrokeKeepsItsContrast() {
        // 白底 3px 寬的黑色筆畫：中心仍要夠黑，筆畫才不會糊掉
        val w = 40
        val h = 8
        val src = IntArray(w * h) { gray(if ((it % w) in 18..20) 0 else 255) }
        val out = ScreenFilter.lowpassLuma(src, w, h)
        assertTrue("stroke center too light: ${lum(out[4 * w + 19])}", lum(out[4 * w + 19]) < 40)
        assertTrue("background too dark: ${lum(out[4 * w + 5])}", lum(out[4 * w + 5]) > 245)
    }

    @Test
    fun chromaIsPreserved() {
        // 紅色平面：濾波前後的 R-G、R-B 差值（色度）不變
        val w = 16
        val h = 16
        val red = (0xFF shl 24) or (200 shl 16) or (40 shl 8) or 40
        val out = ScreenFilter.lowpassLuma(IntArray(w * h) { red }, w, h)
        assertEquals(red, out[8 * w + 8])
    }

    @Test
    fun bandedProcessingMatchesWholeImage() {
        // 高度 700 > 2 段（256 列），確認分段交界處沒有接縫
        val w = 24
        val h = 700
        val rnd = Random(3)
        val px = IntArray(w * h) { gray(rnd.nextInt(256)) }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, w, 0, 0, w, h)

        val banded = ScreenModeProcessor().process(bmp)
        val got = IntArray(w * h)
        banded.getPixels(got, 0, w, 0, 0, w, h)

        assertArrayEquals(ScreenFilter.lowpassLuma(px, w, h), got)
    }
}
