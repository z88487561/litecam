# LiteCam / 隨手拍 — P1 + P2

Kotlin + Jetpack Compose + CameraX。全部依賴皆為 Apache 2.0，可商用。

## 建置
1. Android Studio（Ladybug 以上）→ Open → 選此資料夾，等 Gradle Sync（Wrapper 使用 Gradle 8.9，與 AGP 8.7.3 相容；CI 也是 8.9）。
2. 接上 S25 Ultra（開啟 USB 偵錯）→ Run。
3. 專案已包含 `gradlew.bat` 與 `gradle-wrapper.jar`。PowerShell 可執行 `.\gradlew.bat :app:assembleDebug` 建置，或執行 `.\gradlew.bat :app:testDebugUnitTest` 跑單元測試。

> 需要先在 Android Studio 設定 Android SDK，或設定 `ANDROID_HOME`／`local.properties` 的 SDK 路徑。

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

自訂 SAF 資料夾無法寫入時會回退至 `DCIM/LiteCam`，並在相機畫面提示實際儲存位置；未完成的檔案會嘗試清理。

## 小檔輸出邏輯（預設 長邊 1920、目標 300 KB、上限 目標 +50 KB）
1. 拍照解析度直接取最接近 1920×1440（4:3）的尺寸，省處理時間（開「同時保留原圖」時改拍最大解析度再縮）。
2. 暫存檔已符合大小且不需任何處理 → 原檔直接輸出。
3. 否則解碼 → 依 EXIF 轉正 → **銳化**（螢幕模式除外）→ 裁切／鏡像／LUT／濾鏡／螢幕模式／浮水印 → 只編碼一次。
4. 先以 Quality 75 壓縮；落在 0～上限內直接輸出，超過才往下找「仍在上限內的最高品質」（40–74，以估算＋內插搜尋，平均約 2 次額外編碼）。
5. 品質降到下限 40 仍超過上限 → 維持 40 輸出，**不再限制檔案大小**，解析度不變。

銳化：拍照輸出一律套用（不論相機端是否已縮到目標解析度），強度可在 設定 → 拍攝 → 輸出銳化 調整（弱／中／強／關閉）；
「螢幕模式」開啟時不銳化。分享壓縮只在真的縮小解析度時才銳化。

## 冷啟動
- SplashScreen API；`App.onCreate` 就預熱 CameraX Provider。
- SoundPool／縮圖／感測器都延後到第一幀之後。
- Logcat 過濾 `LiteCam`，看 `cold start → first frame: N ms`。

## 實機驗證清單（S25U）
- [ ] 冷啟動 → 第一幀 < 1000 ms（Logcat）
- [ ] 比例 4:3 / 16:9 / 1:1 / 全螢幕：預覽與輸出一致
- [ ] 縮放跨焦段是否無縫；倍率按鈕是否列出 0.6× / 1× / 3× / 5×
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


## 鏡頭（S25U 實測後的結論）
- 實體鏡頭 id 對應不可靠（Samsung 回報的焦距／感光元件資料與實際鏡頭不符），**鎖定鏡頭功能已停用**。
- 倍率按鈕（0.6× / 1× / 3× / 5×）改為「邏輯鏡頭的縮放倍率」：拉到對應值，系統自己切到該顆鏡頭（與原廠相機相同）。
  超廣角按鈕 = 裝置實際的最小倍率。
- 設定 → 進階 → 「鏡頭資訊（除錯用）」可看到每顆相機／實體鏡頭的原始參數。

## 濾鏡（兩條路徑）
| 類型 | 預覽 | 成品照片 |
|---|---|---|
| 內建濾鏡／場景（ColorMatrix） | PreviewView 切成 TextureView + layer paint | `FilterProcessor` |
| 匯入的 `.cube` LUT | **GPU**：`LutGl.kt`（CameraX SurfaceProcessor + OpenGL ES 2，只在選了 LUT 時才掛上） | `LutProcessor`（CPU、多執行緒、三線性內插） |

- 沒有濾鏡時完全不經過 GL／TextureView，冷啟動不受影響。
- LUT：點「🎨濾鏡」→「＋匯入LUT」選 `.cube`（僅支援 3D）；長按 LUT 可刪除。LUT 存在 app 私有資料夾。
- 「美化」只是整體調色，不是磨皮（磨皮需人臉分割，P3）。
- 場景模式 = 預設濾鏡組合，可再手動調整。
- 存檔套用的是「按下快門當下」的設定。


## 0.4.0 變更
- **拍攝穩定性**：拍照請求改為一次一張、其餘排隊；倒數取消與拍攝分離（以前快速連按會把正在拍的照片取消，並誤顯示「拍攝失敗」）；
  拍攝加上 10 秒逾時，逾時或連續失敗會自動重新綁定相機；暫存檔在取消／逾時時會清除，啟動時也會清掉殘留。
  失敗訊息會附上 CameraX 錯誤代碼，方便判斷原因。
- **濾鏡切換不再閃爍**：預覽固定使用 TextureView，開關濾鏡只更新色彩參數，不重建預覽、不重新綁定相機。
  GPU（LUT）管線第一次使用後保持掛著，之後在 LUT／無 LUT 間切換同樣不需重新綁定。
- **LUT 獨立**：有自己的「🎞LUT」按鈕與面板，可與內建濾鏡同時使用（先 LUT、後濾鏡）；
  「⚙管理」可改名與刪除。
- **前鏡頭**：設定 → 拍攝 →「前鏡頭：儲存與預覽相同（鏡像）」。
- **啟動速度**：鏡頭倍率清單改為背景讀取並快取（以前每次綁定相機都會在主執行緒列舉所有相機）。

## 正式簽名（release）
1. 產生 keystore（只做一次，**務必另外備份檔案與密碼**）：
   `keytool -genkeypair -v -keystore litecam.jks -alias litecam -keyalg RSA -keysize 2048 -validity 10000`
2. 轉成文字：`base64 -w0 litecam.jks`（Windows：`certutil -encode litecam.jks out.txt`，去掉頭尾標記行與換行）
3. GitHub repo → Settings → Secrets and variables → Actions，新增：
   `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`
4. 設好之後，每次 push 會多產生 `LiteCam-release`（簽名的 APK 與 AAB）。沒設定時自動略過，debug 版不受影響。
- 上架 Google Play 要用 AAB。release 版啟用了 R8 縮減，第一次建出後請完整實測一遍。


## 0.5.0 變更
- **縮圖方向／鏡像修正**：縮圖以前直接用 BitmapFactory 解碼，不會處理 EXIF，所以「沒套濾鏡／LUT／鏡像、原檔直接輸出」的照片
  會轉 90 度，前鏡頭則可能左右相反。現在改用 `util/ImageLoader`（依 EXIF 轉正，含鏡像旗標），縮圖與相簿共用。
- **內建相簿**：點左下縮圖開啟，停在最新一張，可左右滑動看其他張。
  顯示檔名、解析度與檔案大小；雙擊放大、拖曳平移；可分享、用其他 App 開啟、刪除。
  範圍：Pictures/LiteCam 與你指定的儲存資料夾。
- **Workflow**：簽名 Secrets 改在步驟內用 shell 檢查，並把結果顯示在 Annotations（缺哪個、或已偵測到），方便排錯。


## 0.6.0 變更
- **縮圖會同步刪除**：回到前景時檢查縮圖對應的照片是否還在（例如在系統相簿刪掉了），不在就改成最新的一張或清空。
- **相簿開啟方式**（設定 → 介面 → 點縮圖開啟）：內建相簿／系統檢視器（通常只顯示單張）／開啟系統相簿 App。
  Android 沒有「用系統相簿從某個資料夾開始左右滑動」的標準做法，所以保留內建相簿並加強：
  雙指縮放、單擊隱藏上下列、預先載入前後各一張與記憶體快取。
- **間隔攝影（縮時）**：⏲縮時 → 設定間隔（預設 1 秒～30 分，可自訂）與上限（不限／張數／時間）→ 開始。
  - 固定參數：開始時鎖定曝光（AE）、白平衡（AWB）、對焦（AF），並關閉閃光燈；結束後自動還原。
  - 檔名 `TL_日期_序號.jpg`，沿用小檔輸出設定（大小／長邊）、濾鏡與 LUT。
  - 進行中顯示張數、已過時間、倒數；可「黑屏省電」（OLED 全黑並壓低亮度，點一下喚醒）；螢幕保持開啟。
  - 限制：App 離開前景（切換 App、鎖屏）相機會被系統停掉，縮時會自動停止。長時間無人看管的縮時需要前景服務（下一步）。
- **Workflow**：有簽名 Secrets 時只產生簽名的 release APK（artifact：LiteCam-release）；
  手動執行（Run workflow）可勾選「同時產生 AAB」。沒有 Secrets 時才退回 debug APK。不再上傳 build-log。


## 0.7.0 變更
- **相機介面改版（參考 Google 相機）**：
  - 直角取景框；縮放按鈕（0.6／1×／3／5）浮在取景框下方，目前倍率放大並標示「×」。
  - 上方列：閃光燈｜⌄ 快速設定｜設定。快速設定面板（圖示＋文字）：閃光燈、計時、比例、連拍、輔助線、水平儀、濾鏡、LUT。
  - 下方：模式列（縮時／相機，目前模式以淡藍膠囊標示）＋「縮圖｜快門｜切換鏡頭」。
  - 縮時變成一個模式：快門鍵 = 開始／停止（錄影式紅色），設定收在一行摘要，點開展開。
  - 使用 Material Icons（material-icons-extended），配色改為深色半透明面板＋淡藍選取色。
- **內建相簿改版（互動參考三星相簿）**，並移除「系統檢視器／開啟系統相簿 App」兩個選項：
  - 縮圖總覽：依日期分組（今天／昨天／M月d日）；雙指縮放調整欄數（2～6）。
  - 選取：長按進入選取，不放手拖曳可連續選取；日期標題可整天全選；上方「全選」；底部 分享／刪除（支援多張）。
  - 檢視：左右滑動、雙指縮放、雙擊放大、單擊隱藏介面、下滑返回、上滑或「詳細資料」看檔名／日期／解析度／大小／位置、底部縮圖列。
  - 從相機縮圖進入時停在最新一張，返回回到相機；按 ▦ 進入縮圖總覽，返回再回到檢視。
  - 「編輯」會呼叫系統的編輯程式（三星為相片編輯器）。

## 相機體驗修正
- 快門使用明確點擊事件啟動倒數；比例切換不再重新綁定相機，預覽不中斷，成品依選擇比例裁切。
- 相簿長按拖曳選取時，靠近上下邊緣會自動捲動。
- 小檔 JPEG 品質搜尋先估算品質再細調，減少重複編碼；連拍放開快門後不會再開始下一張，但已開始的曝光會完成，且待處理數量達上限時會等待以避免堆積。
- Debug/Release APK 檔名使用 `LiteCam-<versionName>.apk`。

## 1.0 變更
- 回歸隨手拍核心：移除夜景與長曝光拍攝模式及其設定。
- 一般拍照不再排隊補拍：相機拍攝中、連拍/縮時佔用相機，或存檔佇列已滿時，重複快門會被忽略，避免稍後突然拍出多張。
- 倒數秒數顯示於快門按鈕；倒數與連拍互斥，避免倒數設定被連拍手勢繞過。
- APK 版本改為 `1.0`，檔名為 `LiteCam-1.0.apk`。

## 1.0.1 變更（審查後修正）
- **銳化**：改為不依賴「有沒有縮圖」，拍照輸出一律銳化（強度可調），螢幕模式維持不銳化；銳化在浮水印之前，文字不會被一起銳化。
- **畫質優先（設定 → 拍攝，預設關）**：拍照改用 `CAPTURE_MODE_MAXIMIZE_QUALITY`，並在有支援時要求高品質降噪／邊緣強化（只作用於拍照請求，不影響預覽）。供拍靜止畫面時 A/B 比較。
- **快門聲／倒數音一律跟隨手機的靜音、震動與勿擾模式**（「系統」音效仍由系統規則決定）。
- **Bug 修正**：進設定頁會釋放相機（以前只有相簿會，設定頁相機在背景空轉）；相機權限從系統設定授權回來會自動更新，被永久拒絕時改顯示「開啟系統設定」；
  分享壓縮畫面旋轉不再中斷壓縮；App 切到背景時取消倒數與連拍；相簿查詢路徑改為 `DCIM/LiteCam/%`，不再誤抓 `DCIM/LiteCamera` 等資料夾；
  進相簿／設定時若剛好有拍照在進行，不再誤報「拍攝失敗」。
- **效能**：JPEG 品質搜尋改為估算＋內插；存檔改為 2 個 worker 並行（連拍待處理上限 4 → 6）；
  相簿縮圖優先使用系統縮圖快取（`loadThumbnail`）、縮圖與大圖快取分開；存檔後新照片直接插入相簿快取；設定只寫入有變動的欄位。
- **建置**：Gradle Wrapper 改為 8.9（原 9.7.1 與 AGP 8.7.3 不相容）；`versionCode` = 100 + GitHub Actions 執行序號；CI 加跑單元測試（不擋建置）。
- **介面重疊修正**：縮放按鈕（0.6／1／3／5）改放在底部控制欄最上方、模式列（縮時／相機／長曝光）正上方；以前它貼在取景框底部，比例為 9:16 時取景框會延伸到控制欄後面，兩者疊在一起。底部一律加漸層，文字在取景畫面上也看得清楚。
- 移除殘留的鎖定鏡頭相關程式與設定（`selectLens`、`autoLensSwitch`、`selectedLensId` 等）。
- 注意：`1.0 變更` 中「移除長曝光」已過時，目前保留「縮時」與「長曝光（星軌／消除移動物）」模式。
