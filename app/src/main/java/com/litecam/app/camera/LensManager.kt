package com.litecam.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 列舉後置鏡頭並換算相對倍率。
 *
 * S25U 實測：availableCameraInfos 只回傳超廣角與主鏡頭；望遠鏡頭只存在於「邏輯鏡頭」之下。
 * 所以這裡改為：展開每顆邏輯鏡頭的 physicalCameraIds（0.5× / 1× / 3× / 5×），
 * 鎖定時用 CameraSelector.Builder.setPhysicalCameraId() 指定實體鏡頭。
 */
@OptIn(ExperimentalCamera2Interop::class)
object LensManager {

    private data class Raw(val id: String, val equiv: Float, val standalone: Boolean, val physical: Boolean)

    fun listBackLenses(context: Context, infos: List<CameraInfo> = emptyList()): List<LensOption> {
        val standaloneIds = infos.mapNotNull {
            runCatching { Camera2CameraInfo.from(it).cameraId }.getOrNull()
        }.toSet()
        val raws = mutableListOf<Raw>()

        runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            for (id in cm.cameraIdList) {
                val c = cm.getCameraCharacteristics(id)
                if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                var added = 0
                for (pid in c.physicalCameraIds) {
                    val pc = runCatching { cm.getCameraCharacteristics(pid) }.getOrNull() ?: continue
                    val e = equivFocal(pc) ?: continue
                    raws += Raw(pid, e, pid in standaloneIds, true)
                    added++
                }
                if (added == 0) equivFocal(c)?.let { raws += Raw(id, it, id in standaloneIds, false) }
            }
        }

        if (raws.isEmpty()) {   // 後備：只用 CameraX 看得到的鏡頭
            for (info in infos) runCatching {
                val c2 = Camera2CameraInfo.from(info)
                if (c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) return@runCatching
                val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    ?.firstOrNull() ?: return@runCatching
                val size = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    ?: return@runCatching
                val diag = hypot(size.width.toDouble(), size.height.toDouble()).toFloat()
                raws += Raw(c2.cameraId, focal * 43.27f / diag, true, false)
            }
        }
        if (raws.isEmpty()) return emptyList()

        // 以最接近 24mm 等效者當作 1×
        val ref = raws.minByOrNull { abs(it.equiv - 24f) }!!.equiv
        return raws
            .map { r -> LensOption(r.id, roundHint(r.equiv / ref), "", r.standalone, r.physical) }
            .map { it.copy(label = formatZoom(it.zoomHint)) }
            .sortedWith(compareBy<LensOption> { it.zoomHint }.thenBy { !it.standalone })
            .distinctBy { it.zoomHint }
    }

    private fun equivFocal(c: CameraCharacteristics): Float? {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val diag = hypot(size.width.toDouble(), size.height.toDouble()).toFloat()
        return focal * 43.27f / diag   // 35mm 等效焦距
    }

    /** <2× 取 0.5 的倍數，≥2× 取整數（4.6× → 5×）。 */
    private fun roundHint(x: Float): Float =
        if (x >= 2f) x.roundToInt().toFloat() else (x * 2f).roundToInt() / 2f

    fun mainLensId(lenses: List<LensOption>): String? =
        lenses.minByOrNull { abs(it.zoomHint - 1f) }?.id

    /** 依序嘗試的 selector：先用實體鏡頭 id，再用 CameraX 可見的 id 過濾。 */
    fun selectorsFor(lens: LensOption): List<CameraSelector> = buildList {
        if (lens.physicalOfLogical) {
            add(
                CameraSelector.Builder()
                    .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                    .setPhysicalCameraId(lens.id)
                    .build()
            )
        }
        if (lens.standalone) add(selectorFor(lens.id))
    }

    fun selectorFor(id: String): CameraSelector =
        CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .addCameraFilter { infos ->
                infos.filter { Camera2CameraInfo.from(it).cameraId == id }
            }
            .build()

    /** 除錯用：列出每顆相機與其實體鏡頭的原始參數。 */
    fun diagnostics(context: Context): String = runCatching {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        buildString {
            for (id in cm.cameraIdList) {
                val c = cm.getCameraCharacteristics(id)
                appendLine(describe(id, c, "相機"))
                for (pid in c.physicalCameraIds) {
                    val pc = runCatching { cm.getCameraCharacteristics(pid) }.getOrNull()
                    if (pc != null) appendLine("   └ " + describe(pid, pc, "實體")) else appendLine("   └ [$pid] 無法讀取")
                }
            }
        }
    }.getOrElse { "無法讀取：${it.message}" }

    private fun describe(id: String, c: CameraCharacteristics, kind: String): String {
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_BACK -> "後"
            CameraCharacteristics.LENS_FACING_FRONT -> "前"
            else -> "?"
        }
        val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.joinToString(",") { "%.1f".format(it) } ?: "-"
        val sz = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            ?.let { "%.2fx%.2f".format(it.width, it.height) } ?: "-"
        val eq = equivFocal(c)?.let { "%.0fmm".format(it) } ?: "-"
        return "[$id] $kind/$facing 焦距$f 感光$sz 等效$eq"
    }

    fun formatZoom(z: Float): String =
        if (z % 1f == 0f) "${z.toInt()}×" else "%.1f×".format(z)
}
