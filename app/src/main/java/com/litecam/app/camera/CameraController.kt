package com.litecam.app.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** UI／ViewModel 只依賴這個介面；P2 換成 OpenGL 管線時不需要改 UI。 */
interface CameraController {
    val info: StateFlow<CameraInfoState>

    fun prewarm()
    suspend fun bind(owner: LifecycleOwner, previewView: PreviewView, config: CameraConfig)
    fun unbind()
    fun setFlash(mode: FlashSetting)
    fun setZoomRatio(ratio: Float)
    fun zoomBy(factor: Float)
    fun setExposureIndex(index: Int)
    fun focusAt(x: Float, y: Float)

    /** 拍一張，回傳暫存 JPEG。後續縮檔／存檔由 pipeline 處理。 */
    suspend fun capture(): File
}
