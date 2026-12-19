package com.litecam.app.filter

import java.io.InputStream

/** 3D LUT：size³ 個 RGB（0..1）。排列：紅色變化最快，其次綠、最後藍（.cube 規格）。 */
class Lut3D(val size: Int, val data: FloatArray)

object CubeLut {
    /** 解析 Adobe/Resolve `.cube`（僅支援 3D）。 */
    fun parse(input: InputStream): Lut3D {
        var size = 0
        var data: FloatArray? = null
        var count = 0
        var dMin = floatArrayOf(0f, 0f, 0f)
        var dMax = floatArrayOf(1f, 1f, 1f)
        val ws = Regex("\\s+")

        input.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(ws)
                when {
                    line.startsWith("LUT_1D_SIZE") -> error("不支援 1D LUT")
                    line.startsWith("LUT_3D_SIZE") -> {
                        size = parts.last().toInt()
                        require(size in 2..128) { "LUT 大小不合理：$size" }
                        data = FloatArray(size * size * size * 3)
                    }
                    line.startsWith("DOMAIN_MIN") -> dMin = floatArrayOf(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat())
                    line.startsWith("DOMAIN_MAX") -> dMax = floatArrayOf(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat())
                    line[0].isLetter() -> Unit   // TITLE 等其他關鍵字
                    else -> {
                        val d = data ?: error("找不到 LUT_3D_SIZE")
                        if (parts.size >= 3 && count + 3 <= d.size) {
                            d[count++] = parts[0].toFloat()
                            d[count++] = parts[1].toFloat()
                            d[count++] = parts[2].toFloat()
                        }
                    }
                }
            }
        }
        val d = data ?: error("不是有效的 .cube 檔")
        require(count == d.size) { "資料筆數不符（預期 ${d.size / 3}，實際 ${count / 3}）" }

        // 若 DOMAIN 不是 0..1，先正規化到 0..1
        if (dMin.any { it != 0f } || dMax.any { it != 1f }) {
            for (c in 0 until 3) require(dMax[c] > dMin[c]) { "DOMAIN 範圍無效" }
            for (i in d.indices) {
                val c = i % 3
                d[i] = ((d[i] - dMin[c]) / (dMax[c] - dMin[c])).coerceIn(0f, 1f)
            }
        }
        return Lut3D(size, d)
    }
}
