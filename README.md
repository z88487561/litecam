# LiteCam / 隨手拍 — P1

Kotlin + Jetpack Compose + CameraX。全部依賴皆為 Apache 2.0，可商用。

## 建置
1. Android Studio（Ladybug 以上）→ Open → 選此資料夾，等 Gradle Sync（會自動依 `gradle-wrapper.properties` 下載 Gradle 8.9）。
2. 接上 S25 Ultra（開啟 USB 偵錯）→ Run。
3. 專案內沒有 `gradlew`／`gradle-wrapper.jar`；Studio 會自行處理，或在終端機執行 `gradle wrapper` 產生。

> ⚠ 這份程式碼在沙盒中撰寫，未實際編譯。第一次 Sync／Build 若有 API 名稱或版本小錯誤，把錯誤訊息貼給我即可快速修正。

## 結構
```
camera/    CameraController(介面) · CameraXController · LensManager · LiveEffect(P2 插槽)
capture/   PhotoPipeline · SizeReducer(指定檔案大小) · ImageSaver · PhotoProcessor(P3/P4 插槽)
settings/  CameraSettings · SettingsRepository(SharedPreferences，同步讀取)
sound/     ShutterSound(SoundPool，第一幀後才載入)
sensor/    LevelSensor(水平儀)
ui/        camera/ CameraScreen · Overlays · CameraViewModel   settings/ SettingsScreen
```

## 資料流
UI → CameraViewModel → CameraController(CameraX) → 暫存 JPEG → 存檔佇列 → PhotoPipeline(縮檔) → ImageSaver(MediaStore / SAF)

## 小檔輸出邏輯（預設 長邊 1920、≤400 KB）
1. 拍照解析度直接取最接近 1920×1440（4:3）的尺寸，省處理時間。
2. 暫存檔已符合大小 → 原檔直接輸出。
3. 否則解碼 → 依 EXIF 轉正 → 二分搜尋 JPEG 品質（40–92）取 ≤ 目標的最高品質。
4. 品質壓到底仍超標 → 解析度 ×0.85 再試（最小長邊 480）。

## 冷啟動
- SplashScreen API；`App.onCreate` 就預熱 CameraX Provider。
- SoundPool／縮圖／感測器都延後到第一幀之後。
- Logcat 過濾 `LiteCam`，看 `cold start → first frame: N ms`。

## 實機驗證清單（S25U）
- [ ] 冷啟動 → 第一幀 < 1000 ms（Logcat）
- [ ] 比例 4:3 / 16:9 / 1:1 / 全螢幕：預覽與輸出一致
- [ ] 「自動鏡頭」開：縮放跨焦段是否無縫；「鎖定鏡頭」：Chip 是否列出 0.5× / 1× / 3× / 5×
      （若只出現 1 顆，代表 S25U 只開放邏輯鏡頭 → 需改用 CameraSelector.Builder.setPhysicalCameraId 或 Camera2Interop）
- [ ] 檔案大小：看實際輸出 KB 是否落在 300–400 KB
- [ ] 音量鍵快門、連拍（長按）、定時器、水平儀、輔助線
- [ ] 自訂儲存資料夾（SAF）

## 後續階段插槽
- P2 即時濾鏡：實作 `LiveEffectProvider`（CameraEffect + OpenGL SurfaceProcessor），`CameraSettings` 已有 filterId/filterStrength/sceneMode。
- P3 人像虛化／美化：實作 `PhotoProcessor`，加進 `AppContainer.pipeline`。
- P4 浮水印、構圖引導：同上（PhotoProcessor／新的 overlay）。

## 授權注意
- 勿複製 Open Camera / Fossify Camera 程式碼（GPL）。
- 內附快門音效為程式合成，無版權問題；日後換成商用音效請確認授權。
