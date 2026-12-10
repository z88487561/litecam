package com.litecam.app.settings

import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.FlashSetting

enum class GridMode(val label: String) { OFF("關閉"), THIRDS("九宮格"), CENTER("中心十字") }
enum class VolumeKeyAction(val label: String) { SHUTTER("快門"), ZOOM("縮放"), OFF("無動作") }
enum class ShutterSoundType(val label: String) { OFF("靜音"), SYSTEM("系統快門聲"), CLICK("機械喀嚓"), SOFT("輕柔") }
enum class GalleryMode(val label: String) {
    BUILTIN("內建相簿（可左右滑動）"),
    SYSTEM_VIEW("系統檢視器（通常只顯示單張）"),
    SYSTEM_APP("開啟系統相簿 App"),
}

enum class TimelapseLimit(val label: String) { NONE("不限"), COUNT("張數"), DURATION("時間") }

enum class ThemeMode(val label: String) { SYSTEM("跟隨系統"), LIGHT("淺色"), DARK("深色") }

/** 場景模式：對應一組預設濾鏡（見 ScenePresets）。 */
enum class SceneMode { AUTO, LANDSCAPE, PORTRAIT, NIGHT, FOOD }

data class CameraSettings(
    // 拍攝
    val useFrontCamera: Boolean = false,
    val aspect: AspectMode = AspectMode.R4_3,
    val flash: FlashSetting = FlashSetting.OFF,
    val timerSec: Int = 0,
    val burst: Boolean = false,
    val grid: GridMode = GridMode.THIRDS,
    val levelEnabled: Boolean = true,
    /** true：邏輯多鏡頭（縮放時由系統自動切換）；false：鎖定單一實體鏡頭，只做數位縮放。 */
    val autoLensSwitch: Boolean = true,
    val selectedLensId: String? = null,
    val volumeKey: VolumeKeyAction = VolumeKeyAction.SHUTTER,
    // 聲音
    val shutterSound: ShutterSoundType = ShutterSoundType.CLICK,
    val shutterVolume: Float = 0.8f,
    // 輸出（小檔）
    /** 目標檔案大小上限（KB），0 = 不限制。 */
    val targetSizeKb: Int = 400,
    /** 長邊像素上限，0 = 不限制（1920 → 1920×1440 @4:3）。 */
    val maxLongEdge: Int = 1920,
    val alsoSaveOriginal: Boolean = false,
    val saveTreeUri: String? = null,
    // 介面
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val leftHanded: Boolean = false,
    /** 前鏡頭：true = 儲存結果與預覽相同（左右鏡像）；false = 儲存實際方向。 */
    val frontMirror: Boolean = false,
    val galleryMode: GalleryMode = GalleryMode.BUILTIN,
    // 間隔攝影（縮時）
    val tlIntervalSec: Int = 5,
    val tlLimit: TimelapseLimit = TimelapseLimit.COUNT,
    val tlCount: Int = 200,
    val tlDurationMin: Int = 30,
    /** 開始時鎖定曝光、白平衡、對焦，並關閉閃光燈。 */
    val tlLockParams: Boolean = true,
    // ---- P2 預留欄位 ----
    val filterId: String? = null,
    val filterStrength: Float = 0.6f,
    /** LUT 與內建濾鏡各自獨立，可同時使用（先 LUT、後濾鏡）。 */
    val lutId: String? = null,
    val lutStrength: Float = 1f,
    val sceneMode: SceneMode = SceneMode.AUTO,
)
