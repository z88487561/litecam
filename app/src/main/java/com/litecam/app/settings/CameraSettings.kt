package com.litecam.app.settings

import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.FlashSetting
import com.litecam.app.capture.LongExposureMode

enum class GridMode(val label: String) { OFF("關閉"), THIRDS("九宮格"), CENTER("中心十字") }
enum class VolumeKeyAction(val label: String) { SHUTTER("快門"), ZOOM("縮放"), OFF("無動作") }
enum class ShutterSoundType(val label: String) {
    OFF("靜音"), SYSTEM("系統快門聲"), CLICK("機械喀嚓"), SOFT("輕柔"),
    SLR("單眼反光鏡"), RANGEFINDER("旁軸輕響"), FILM("底片捲片"), INSTANT("拍立得"), COMPACT("小數位 嗶‧喀")
}
enum class TimelapseLimit(val label: String) { NONE("不限"), COUNT("張數"), DURATION("時間") }

enum class ThemeMode(val label: String) { SYSTEM("跟隨系統"), LIGHT("淺色"), DARK("深色") }

enum class VideoSizePreset(val label: String) {
    SMALL("小"), MEDIUM("中"), LARGE("大")
}

enum class PhotoFormat(val label: String, val ext: String, val mime: String) {
    JPEG("JPEG", "jpg", "image/jpeg"),
    WEBP("WebP", "webp", "image/webp"),
}

enum class WatermarkTemplate(val label: String) {
    NONE("無模板"), BRAND("品牌"), LOCATION("地點"), CAMERA("相機")
}

/** 場景模式：對應一組預設濾鏡（見 ScenePresets）。 */
enum class SceneMode { AUTO, LANDSCAPE, PORTRAIT, FOOD }

enum class WatermarkPosition(val label: String) {
    BOTTOM_RIGHT("右下"), BOTTOM_LEFT("左下"), TOP_RIGHT("右上"), TOP_LEFT("左上")
}

data class CameraSettings(
    // 拍攝
    val useFrontCamera: Boolean = false,
    val aspect: AspectMode = AspectMode.R4_3,
    val flash: FlashSetting = FlashSetting.OFF,
    val timerSec: Int = 0,
    val burst: Boolean = false,
    val grid: GridMode = GridMode.THIRDS,
    val levelEnabled: Boolean = true,
    /** 按快門前先對畫面中心重新對焦（預設關閉；連拍與縮時不套用）。 */
    val focusBeforeShot: Boolean = false,
    /** 畫質優先：拍照改用 MAXIMIZE_QUALITY 並要求高品質降噪／邊緣強化（較慢；拍靜止畫面如螢幕時值得 A/B 比較）。 */
    val qualityFirst: Boolean = false,
    val volumeKey: VolumeKeyAction = VolumeKeyAction.SHUTTER,
    // 聲音
    val shutterSound: ShutterSoundType = ShutterSoundType.CLICK,
    val shutterVolume: Float = 0.8f,
    // 輸出（小檔）
    /** 目標檔案大小（KB，容許上限 +50 KB；品質降到下限 40 仍超過時不再限制大小），0 = 不限制。 */
    val targetSizeKb: Int = 300,
    /** 長邊像素上限，0 = 不限制（1920 → 1920×1440 @4:3）。 */
    val maxLongEdge: Int = 1920,
    val alsoSaveOriginal: Boolean = false,
    /** 輸出銳化強度 0..1（0 = 關）。「螢幕模式」開啟時一律不銳化。 */
    val sharpenAmount: Float = 0.4f,
    val photoFormat: PhotoFormat = PhotoFormat.JPEG,
    val stripExif: Boolean = false,
    val saveTreeUri: String? = null,
    // 介面
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val leftHanded: Boolean = false,
    /** 前鏡頭：true = 儲存結果與預覽相同（左右鏡像）；false = 儲存實際方向。 */
    val frontMirror: Boolean = true,
    // 間隔攝影（縮時）
    val tlIntervalSec: Int = 5,
    val tlLimit: TimelapseLimit = TimelapseLimit.COUNT,
    val tlCount: Int = 200,
    val tlDurationMin: Int = 30,
    /** 開始時鎖定曝光、白平衡、對焦，並關閉閃光燈。 */
    val tlLockParams: Boolean = true,
    // 長曝光
    val leMode: LongExposureMode = LongExposureMode.LIGHT_TRAILS,
    val leTrailIntervalSec: Int = 0,
    val leTrailDurationMin: Int = 0,
    val leStaticCount: Int = 9,
    val leStaticIntervalMs: Int = 1000,
    val leLockParams: Boolean = true,
    // ---- P2 預留欄位 ----
    val filterId: String? = null,
    val filterStrength: Float = 0.6f,
    /** LUT 與內建濾鏡各自獨立，可同時使用（先 LUT、後濾鏡）。 */
    val lutId: String? = null,
    val lutStrength: Float = 1f,
    val sceneMode: SceneMode = SceneMode.AUTO,
    // ---- 分組資料夾 ----
    /** 照片依「yyyyMMdd-序號」分到子資料夾；快門旁出現「下一組」按鈕。 */
    val groupFolders: Boolean = false,
    /** 螢幕模式：拍電腦螢幕用。濾掉像素格線（省位元組、字更乾淨），並關閉銳化。 */
    val screenMode: Boolean = false,
    // ---- 浮水印 ----
    val watermarkEnabled: Boolean = false,
    val watermarkTime: Boolean = true,
    val watermarkText: String = "",
    val watermarkPos: WatermarkPosition = WatermarkPosition.BOTTOM_RIGHT,
    val watermarkTemplate: WatermarkTemplate = WatermarkTemplate.NONE,
    // 錄影：比例沿用拍照 aspect；以下為碼率／解析度檔位與常用長邊設定。
    val videoSizePreset: VideoSizePreset = VideoSizePreset.MEDIUM,
    val videoMaxLongEdge: Int = 1080,   // 720 / 1080 / 2160 (4K)
    val videoFps: Int = 30,
    val videoAspect: AspectMode = AspectMode.R16_9,
    /** H.265 (HEVC) 高效率錄影：直接走硬體 HEVC 編碼並將目標碼率折半，縮小檔案。 */
    val videoHevc: Boolean = false,
)
