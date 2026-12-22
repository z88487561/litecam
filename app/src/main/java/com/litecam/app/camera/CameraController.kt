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

    /** 更新預覽的 LUT 與強度（GPU 管線已掛上時即時生效）。 */
    fun setLut(lut: com.litecam.app.filter.Lut3D?, strength: Float)
    fun focusAt(x: Float, y: Float)

    /** 長按取景畫面：在指定位置鎖定對焦與曝光（不自動取消）。 */
    fun lockAeAfAt(x: Float, y: Float)
    /** 解除對焦與曝光鎖定，恢復自動對焦與測光。 */
    fun unlockAeAf()

    /**
     * 拍照前對畫面中心重新對焦並等待結果（最多 timeoutMs）。
     * 3 秒內剛點擊過對焦或已鎖定 AE/AF 時略過，保留使用者指定的對焦點。
     */
    suspend fun focusBeforeCapture(timeoutMs: Long = 1500L)

    /** 拍一張，回傳暫存 JPEG。後續縮檔／存檔由 pipeline 處理。 */
    suspend fun capture(): File

    fun startVideo(file: File, audioEnabled: Boolean): Boolean
    fun pauseVideo(): Boolean
    fun resumeVideo(): Boolean
    /** 停止錄影；若錄影失敗或尚未完成即中斷，callback 傳入 null。 */
    fun stopVideo(onStopped: (File?) -> Unit)
}
