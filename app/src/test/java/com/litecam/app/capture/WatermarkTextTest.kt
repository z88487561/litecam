package com.litecam.app.capture

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class WatermarkTextTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val takenAt = 1796970600000L   // 2026-12-11 06:30 UTC

    @Test
    fun customTextThenTime() {
        assertEquals(listOf("工地 A", "2026-12-11 06:30"), WatermarkText.lines(true, "工地 A", takenAt, utc))
    }

    @Test
    fun timeCanBeTurnedOffAndBlankLinesAreDropped() {
        assertEquals(listOf("第一行", "第二行"), WatermarkText.lines(false, " 第一行 \n\n第二行 ", takenAt, utc))
        assertEquals(emptyList<String>(), WatermarkText.lines(false, "  ", takenAt, utc))
    }
}
