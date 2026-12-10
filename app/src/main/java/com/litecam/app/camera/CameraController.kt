package com.litecam.app.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** UI／ViewModel 只依賴這個介面；P2 換成 OpenGL 管線時不需要改 UI。 */
interface CameraController {
    val info: StateFlow<CameraInfoState>

    fun prewarm()

    /** 在背景重新讀取鏡頭資訊（結果會快取，下次啟動直接使用）。可在任何執行緒呼叫。 */
    fun refreshLenses()
    suspend fun bind(owner: LifecycleOwner, previewView: PreviewView, config: CameraConfig)
    fun unbind()
    fun setFlash(mode: FlashSetting)
    fun setZoomRatio(ratio: Float)
    fun zoomBy(factor: Float)
    fun setExposureIndex(index: Int)

    /** 鎖定／解除 曝光(AE)、白平衡(AWB)、對焦(AF)。縮時攝影用，讓每一張的參數一致。 */
    fun setCaptureLock(locked: Boolean)

    /** 套用／清除 Camera2 手動曝光參數。 */
    suspend fun setManualExposure(exposureTimeNs: Long, sensitivityIso: Int)
    suspend fun clearManualExposure()

    /** 更新預覽的 LUT 與強度（GPU 管線已掛上時即時生效）。 */
    fun setLut(lut: com.litecam.app.filter.Lut3D?, strength: Float)
    fun focusAt(x: Float, y: Float)

    /** 拍一張，回傳暫存 JPEG。後續縮檔／存檔由 pipeline 處理。 */
    suspend fun capture(): File
}
