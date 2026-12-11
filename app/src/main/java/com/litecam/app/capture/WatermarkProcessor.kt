package com.litecam.app.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import com.litecam.app.settings.WatermarkPosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.min

/** 浮水印文字：自訂文字一行、拍攝時間一行（兩者都可關閉）。 */
object WatermarkText {
    fun lines(showTime: Boolean, custom: String, takenAtMs: Long, tz: TimeZone = TimeZone.getDefault()): List<String> {
        val out = mutableListOf<String>()
        custom.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { out += it }
        if (showTime) {
            val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = tz }
            out += f.format(Date(takenAtMs))
        }
        return out
    }
}

/** 在最終尺寸的照片上畫浮水印（半透明深色底＋白字）。放在處理順序的最後，才不會被鏡像或裁切影響。 */
class WatermarkProcessor(
    private val lines: List<String>,
    private val position: WatermarkPosition,
) : PhotoProcessor {
    override fun process(bitmap: Bitmap): Bitmap {
        if (lines.isEmpty()) return bitmap
        val out = if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) bitmap
        else bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: return bitmap

        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val base = min(w, h)
        val margin = base * 0.025f
        val pad = base * 0.014f
        val maxTextWidth = w - 2 * (margin + pad)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            typeface = Typeface.DEFAULT_BOLD
            textSize = base * 0.032f
        }
        // 最長的一行超出寬度時先縮小字，縮到一半仍太長才截斷
        val longest = lines.maxOf { paint.measureText(it) }
        if (longest > maxTextWidth) paint.textSize = (paint.textSize * (maxTextWidth / longest)).coerceAtLeast(base * 0.016f)
        val shown = lines.map { TextUtils.ellipsize(it, android.text.TextPaint(paint), maxTextWidth, TextUtils.TruncateAt.END).toString() }

        val fm = paint.fontMetrics
        val lineH = fm.descent - fm.ascent
        val gap = lineH * 0.15f
        val boxW = shown.maxOf { paint.measureText(it) } + 2 * pad
        val boxH = shown.size * lineH + (shown.size - 1) * gap + 2 * pad

        val right = position == WatermarkPosition.BOTTOM_RIGHT || position == WatermarkPosition.TOP_RIGHT
        val bottom = position == WatermarkPosition.BOTTOM_RIGHT || position == WatermarkPosition.BOTTOM_LEFT
        val left = if (right) w - margin - boxW else margin
        val top = if (bottom) h - margin - boxH else margin

        val canvas = Canvas(out)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88000000.toInt() }
        canvas.drawRoundRect(RectF(left, top, left + boxW, top + boxH), pad, pad, bg)

        shown.forEachIndexed { i, text ->
            val x = if (right) left + boxW - pad - paint.measureText(text) else left + pad
            val y = top + pad + i * (lineH + gap) - fm.ascent
            canvas.drawText(text, x, y, paint)
        }
        return out
    }
}
