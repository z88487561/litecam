package com.litecam.app.camera

data class LensOption(
    val id: String,
    /** 相對主鏡頭的倍率（0.5 / 1 / 3 / 5…）。 */
    val zoomHint: Float,
    val label: String,
    /** CameraX 能直接以此 id 開啟（availableCameraInfos 有列出）。 */
    val standalone: Boolean = true,
    /** 這是某顆邏輯鏡頭底下的實體鏡頭。 */
    val physicalOfLogical: Boolean = false,
)

data class CameraInfoState(
    val zoomRatio: Float = 1f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0f,
    val hasFlash: Boolean = false,
    /** 後置實體鏡頭（裝置有開放時）。少於 2 顆時，「自動切換鏡頭」開關不顯示。 */
    val lenses: List<LensOption> = emptyList(),
    /** 目前鏡頭支援的錄影高度與是否有 60fps；空清單 = 還不知道。 */
    val videoHeights: List<Int> = emptyList(),
    val has60Fps: Boolean = false,
    /** 實際綁定成功的錄影幀率與編碼（不支援時會退回，可能和設定不同）。 */
    val videoFpsActive: Int = 30,
    val videoHevcActive: Boolean = false,
)

data class CameraConfig(
    val front: Boolean,
    /** 拍攝解析度長邊，0 = 感光元件最大。 */
    val targetLongEdge: Int,
    val flash: FlashSetting,
    /** 選了 LUT：把 GPU 預覽管線掛進 CameraX。 */
    val useLutEffect: Boolean = false,
    /** CameraX 輸出 JPEG 品質。之後還會重新壓縮時用 100，避免第一次壓縮先損失細節。 */
    val jpegQuality: Int = 92,
    /** 畫質優先：MAXIMIZE_QUALITY ＋ 高品質降噪／邊緣強化（只作用在拍照，不影響預覽）。 */
    val qualityFirst: Boolean = false,
    val videoSizePreset: com.litecam.app.settings.VideoSizePreset =
        com.litecam.app.settings.VideoSizePreset.MEDIUM,
    val videoMaxLongEdge: Int = 1080,
    val videoFps: Int = 30,
    val videoMode: Boolean = false,
    val video16x9: Boolean = true,
    val videoHevc: Boolean = false,
)
