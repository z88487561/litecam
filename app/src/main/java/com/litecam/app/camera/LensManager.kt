package com.litecam.app.camera

import android.hardware.camera2.CameraCharacteristics
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 列舉後置實體鏡頭並換算相對倍率。
 * ⚠ 各家手機對第三方 app 開放的鏡頭不同：S25U 需實機確認 availableCameraInfos 回傳哪些鏡頭。
 * 若只開放一顆邏輯鏡頭，lenses 會 <2，UI 會隱藏「鎖定鏡頭」功能。
 */
@OptIn(ExperimentalCamera2Interop::class)
object LensManager {

    fun listBackLenses(infos: List<CameraInfo>): List<LensOption> {
        data class Raw(val id: String, val equiv: Float)

        val raws = infos.mapNotNull { info ->
            runCatching {
                val c2 = Camera2CameraInfo.from(info)
                val facing = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
                if (facing != CameraCharacteristics.LENS_FACING_BACK) return@runCatching null
                val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    ?.firstOrNull() ?: return@runCatching null
                val size = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    ?: return@runCatching null
                val diag = hypot(size.width.toDouble(), size.height.toDouble()).toFloat()
                Raw(c2.cameraId, focal * 43.27f / diag)   // 35mm 等效焦距
            }.getOrNull()
        }
        if (raws.isEmpty()) return emptyList()

        // 以最接近 24mm 等效者當作 1×
        val ref = raws.minByOrNull { abs(it.equiv - 24f) }!!.equiv
        return raws
            .map { Raw(it.id, it.equiv) }
            .map { r ->
                val hint = (r.equiv / ref * 2f).roundToInt() / 2f   // 四捨五入到 0.5
                LensOption(r.id, hint, formatZoom(hint))
            }
            .distinctBy { it.zoomHint }
            .sortedBy { it.zoomHint }
    }

    fun mainLensId(lenses: List<LensOption>): String? =
        lenses.minByOrNull { abs(it.zoomHint - 1f) }?.id

    fun selectorFor(id: String): CameraSelector =
        CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .addCameraFilter { infos ->
                infos.filter { Camera2CameraInfo.from(it).cameraId == id }
            }
            .build()

    fun formatZoom(z: Float): String =
        if (z % 1f == 0f) "${z.toInt()}×" else "%.1f×".format(z)
}
