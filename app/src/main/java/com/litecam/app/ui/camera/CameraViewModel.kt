package com.litecam.app.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.ContentValues
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Rational
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.litecam.app.App
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.CameraConfig
import com.litecam.app.camera.FlashSetting
import com.litecam.app.capture.AspectCropProcessor
import com.litecam.app.capture.FilterProcessor
import com.litecam.app.capture.LongExposureCombiner
import com.litecam.app.capture.LongExposureMode
import com.litecam.app.capture.LutProcessor
import com.litecam.app.capture.MirrorProcessor
import com.litecam.app.filter.LutRepository
import com.litecam.app.capture.GroupInfo
import com.litecam.app.capture.OutputFormat
import com.litecam.app.capture.OutputOptions
import com.litecam.app.capture.ScreenModeProcessor
import com.litecam.app.capture.SizeReducer
import com.litecam.app.capture.WatermarkProcessor
import com.litecam.app.capture.WatermarkText
import com.litecam.app.capture.PhotoProcessor
import com.litecam.app.filter.Filters
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.util.ImageLoader
import com.litecam.app.filter.ScenePresets
import com.litecam.app.settings.PhotoFormat
import com.litecam.app.settings.SceneMode
import com.litecam.app.settings.ShutterSoundType
import com.litecam.app.settings.CameraSettings
import com.litecam.app.settings.TimelapseLimit
import com.litecam.app.settings.VolumeKeyAction
import com.litecam.app.sensor.LevelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** 拍攝模式（相機底部的模式列）。之後可再加：人像、文件、證件照… */
enum class CameraMode(val label: String) {
    TIMELAPSE("縮時"),
    PHOTO("相機"),
    LONG_EXPOSURE("長曝光"),
    VIDEO("影片"),
}

/** 間隔攝影狀態。total=0 表示不限張數。 */
data class TimelapseState(
    val running: Boolean = false,
    val taken: Int = 0,
    val total: Int = 0,
    val elapsedMs: Long = 0,
    val nextInMs: Long = 0,
)

/** 長曝光狀態。total=0 表示手動停止。 */
data class LongExposureState(
    val running: Boolean = false,
    val processing: Boolean = false,
    val mode: LongExposureMode = LongExposureMode.LIGHT_TRAILS,
    val taken: Int = 0,
    val total: Int = 0,
    val elapsedMs: Long = 0,
)

data class CameraUiState(
    val previewReady: Boolean = false,
    val countdown: Int = 0,
    val showExposure: Boolean = false,
    val thumb: Bitmap? = null,
    val message: String? = null,
    val pendingSaves: Int = 0,
    val lutNames: List<String> = emptyList(),
    /** 相機卡住／連續失敗時 +1，UI 會據此重新綁定相機。 */
    val rebindTick: Int = 0,
    /** 本次使用期間用過 LUT：GPU 管線保持掛著，之後在 LUT／無 LUT 間切換就不必重新綁定（避免閃一下）。 */
    val lutEffectAttached: Boolean = false,
    val tl: TimelapseState = TimelapseState(),
    val le: LongExposureState = LongExposureState(),
    val mode: CameraMode = CameraMode.PHOTO,
    /** 疊圖對位：固定的參考照片（開啟疊圖當下的最後一張）。 */
    val ghost: Bitmap? = null,
    /** 0 = 關；1/2/3 = 30%/50%/70% 不透明度。 */
    val ghostLevel: Int = 0,
    val videoRecording: Boolean = false,
    val videoPaused: Boolean = false,
    val aeAfLocked: Boolean = false,
) {
    val busyRecording: Boolean get() = tl.running || le.running || le.processing || videoRecording
}

class CameraViewModel(private val app: App) : ViewModel() {
    private val c = app.container
    private val settingsRepo = c.settings
    private val camera = c.camera

    val settings: StateFlow<CameraSettings> = settingsRepo.flow
    val camInfo = camera.info

    /** 目前這一組（分組資料夾）：資料夾名稱與已拍張數。 */
    val group: StateFlow<GroupInfo> = settingsRepo.groups.state

    private val _ui = MutableStateFlow(CameraUiState())
    val ui: StateFlow<CameraUiState> = _ui.asStateFlow()

    val level: StateFlow<LevelState> = c.level.flow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(2000), LevelState())

    private class SaveJob(
        val file: File,
        val settings: CameraSettings,
        val name: String?,
        val aspectRatio: Float?,
        /** 存進哪個子資料夾；null = 根目錄。拍攝當下就決定，之後按「下一組」不影響已排隊的照片。 */
        val folder: String?,
        val takenAt: Long,
    )
    private val saveQueue = Channel<SaveJob>(Channel.UNLIMITED)
    private var tlJob: Job? = null
    @Volatile private var tlStopReason: String? = null
    private var leJob: Job? = null
    @Volatile private var leStopReason: String? = null
    private val counter = AtomicInteger(0)
    private var countdownJob: Job? = null
    private var singleCaptureJob: Job? = null
    private val captureMutex = Mutex()          // 一次只讓一張照片在拍攝中，其餘排隊
    private var consecutiveFailures = 0
    private var burstJob: Job? = null
    private var exposureHideJob: Job? = null
    @Volatile private var inSettings = false
    @Volatile private var fullAspectRatio = 9f / 16f
    private val galleryLock = Any()
    private var galleryCache: List<GalleryItem>? = null
    private var galleryCacheTreeUri: String? = null

    init {
        // 匯入過的 LUT 清單
        viewModelScope.launch(Dispatchers.IO) { refreshLuts() }

        // 清掉上次殘留的拍照／分享壓縮／長曝光暫存檔
        viewModelScope.launch(Dispatchers.IO) {
            app.cacheDir.listFiles { f ->
                f.name.startsWith("cap_") || f.name.startsWith("share_") || f.name.startsWith("le_")
            }?.forEach { it.delete() }
        }

        // LUT 設定變更 → 更新 GPU 預覽用的 LUT
        viewModelScope.launch {
            settings.map { it.lutId to it.lutStrength }.distinctUntilChanged().collect { (id, st) ->
                if (id != null) _ui.update { it.copy(lutEffectAttached = true) }
                val lut = if (id != null) withContext(Dispatchers.IO) { c.luts.load(id) } else null
                camera.setLut(lut, st)
            }
        }

        // 存檔 worker：拍照與壓縮/寫檔分開，連拍時不會被存檔卡住；兩個 worker 並行處理
        repeat(SAVE_WORKERS) {
            viewModelScope.launch(Dispatchers.IO) {
                for (job in saveQueue) {
                    runCatching { saveOne(job) }.onFailure {
                        Log.e(TAG, "save failed", it)
                        postMessage("存檔失敗：${it.message}")
                    }
                    _ui.update { it.copy(pendingSaves = (it.pendingSaves - 1).coerceAtLeast(0)) }
                }
            }
        }
    }

    // ---------- 啟動 ----------
    fun onPreviewStreaming() {
        if (_ui.value.previewReady) return
        _ui.update { it.copy(previewReady = true) }
        Log.i(TAG, "cold start → first frame: ${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} ms")
        viewModelScope.launch(Dispatchers.Default) {
            c.sound.warmUp()
            camera.refreshLenses()
            refreshThumbSuspend()
        }
    }

    /**
     * 目前模式實際生效的設定。「同時保留原圖」「畫質優先」「閃光燈」「連拍」只在相機模式有作用，
     * 縮時與長曝光一律視為關閉（每幀用大尺寸或高品質處理會讓間隔和處理時間失控）。
     */
    private fun effectiveSettings(): CameraSettings {
        val s = settingsRepo.value
        return if (_ui.value.mode == CameraMode.PHOTO) s
        else s.copy(alsoSaveOriginal = false, qualityFirst = false, burst = false, flash = FlashSetting.OFF)
    }

    suspend fun bind(owner: LifecycleOwner, pv: PreviewView, fullRatio: Rational) {
        setFullAspectRatio(fullRatio)
        val s = effectiveSettings()
        try {
            camera.bind(
                owner, pv,
                CameraConfig(
                    front = s.useFrontCamera,
                    // 原生解析度先進入拍攝管線，再依使用者選擇縮到指定長邊；
                    // 這可避免相機端預先裁切造成的二次縮放與品質損失。
                    targetLongEdge = 0,
                    flash = if (s.useFrontCamera && s.flash == FlashSetting.TORCH) FlashSetting.OFF else s.flash,
                    // 之後會縮圖／重新壓縮：先用 100 輸出，最後只留一次有損壓縮
                    jpegQuality = when {
                        s.alsoSaveOriginal -> 95
                        s.targetSizeKb > 0 -> 100   // 一定會重新壓縮才用 100；只限制長邊時原檔可能直接輸出，維持 92 避免檔案過大
                        else -> 92
                    },
                    useLutEffect = s.lutId != null || _ui.value.lutEffectAttached,
                    qualityFirst = s.qualityFirst,
                    videoSizePreset = s.videoSizePreset,
                    videoMaxLongEdge = s.videoMaxLongEdge,
                    videoFps = s.videoFps,
                    videoMode = _ui.value.mode == CameraMode.VIDEO,
                    video16x9 = s.videoAspect == AspectMode.R16_9,
                    videoHevc = s.videoHevc,
                )
            )
            // 縮時／長曝光進行中若相機被重新綁定（例如自救），重新套用鎖定
            if ((_ui.value.tl.running && s.tlLockParams) || (_ui.value.le.running && s.leLockParams)) {
                camera.setCaptureLock(true)
            }
            _ui.update { it.copy(aeAfLocked = false) }
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            postMessage("相機啟動失敗")
        }
    }

    /** 進入相簿等非取景頁面時主動釋放相機資源，降低發熱與耗電。 */
    fun releaseCamera() {
        countdownJob?.cancel()
        burstJob?.cancel()
        singleCaptureJob?.cancel()   // 避免相機關掉後才失敗，誤顯示「拍攝失敗」
        _ui.update { it.copy(countdown = 0, aeAfLocked = false) }
        camera.unbind()
    }

    fun setFullAspectRatio(ratio: Rational) {
        val value = ratio.numerator.toFloat() / ratio.denominator.toFloat()
        if (value.isFinite() && value > 0f) fullAspectRatio = value
    }

    fun setInSettings(v: Boolean) { inSettings = v }

    // ---------- 相機控制 ----------
    fun focusAt(x: Float, y: Float) {
        camera.focusAt(x, y)
        _ui.update { it.copy(showExposure = true, aeAfLocked = false) }
        exposureHideJob?.cancel()
        exposureHideJob = viewModelScope.launch { delay(3500); _ui.update { it.copy(showExposure = false) } }
    }

    fun lockAeAfAt(x: Float, y: Float) {
        camera.lockAeAfAt(x, y)
        _ui.update { it.copy(showExposure = true, aeAfLocked = true) }
        exposureHideJob?.cancel()
        exposureHideJob = viewModelScope.launch { delay(3500); _ui.update { it.copy(showExposure = false) } }
        postMessage("已鎖定對焦與曝光")
    }

    fun unlockAeAf() {
        camera.unlockAeAf()
        _ui.update { it.copy(aeAfLocked = false) }
        postMessage("已解除對焦與曝光鎖定")
    }

    fun setExposure(index: Int) {
        camera.setExposureIndex(index)
        exposureHideJob?.cancel()
        exposureHideJob = viewModelScope.launch { delay(3500); _ui.update { it.copy(showExposure = false) } }
    }

    fun zoomBy(f: Float) = camera.zoomBy(f)
    fun setZoom(r: Float) = camera.setZoomRatio(r)

    fun toggleCamera() {
        if (_ui.value.videoRecording) return   // 重新綁定會中斷錄影
        _ui.update { it.copy(aeAfLocked = false) }
        update {
            val nextFront = !it.useFrontCamera
            it.copy(
                useFrontCamera = nextFront,
                // 切到前鏡頭時自動關閉常亮手電筒，避免切回後鏡頭時突然亮起
                flash = if (nextFront && it.flash == FlashSetting.TORCH) FlashSetting.OFF else it.flash,
            )
        }
    }

    fun cycleFlash() {
        if (_ui.value.mode != CameraMode.PHOTO) { postMessage("閃光燈只在相機模式使用"); return }
        val order = FlashSetting.values()
        val next = order[(settingsRepo.value.flash.ordinal + 1) % order.size]
        update { it.copy(flash = next) }
        camera.setFlash(next)
    }

    fun cycleTimer() {
        val steps = listOf(0, 3, 5, 10)
        val current = settingsRepo.value
        val cur = current.timerSec
        val next = steps[(steps.indexOf(cur).coerceAtLeast(0) + 1) % steps.size]
        if (next > 0) stopBurst()
        update { it.copy(timerSec = next, burst = if (next > 0) false else it.burst) }
        postMessage(
            when {
                next == 0 -> "倒數已關閉"
                current.burst -> "已設定 $next 秒倒數，連拍已關閉"
                else -> "已設定 $next 秒倒數"
            }
        )
    }

    fun cycleAspect() {
        if (_ui.value.videoRecording) return
        if (_ui.value.mode == CameraMode.VIDEO) {
            update { it.copy(videoAspect = if (it.videoAspect == AspectMode.R16_9) AspectMode.R4_3 else AspectMode.R16_9) }
            return
        }
        val order = AspectMode.values()
        update { it.copy(aspect = order[(it.aspect.ordinal + 1) % order.size]) }
    }

    fun toggleBurst() {
        if (_ui.value.mode != CameraMode.PHOTO) { postMessage("連拍只在相機模式使用"); return }
        val enabling = !settingsRepo.value.burst
        if (enabling && settingsRepo.value.timerSec > 0) {
            countdownJob?.cancel()
            _ui.update { it.copy(countdown = 0) }
            update { it.copy(burst = true, timerSec = 0) }
            postMessage("連拍已開啟，倒數已關閉")
        } else {
            update { it.copy(burst = !it.burst) }
        }
    }

    // ---------- 濾鏡 / 場景 ----------
    fun setFilter(id: String?) = update { it.copy(filterId = id, sceneMode = SceneMode.AUTO) }

    fun setFilterStrength(v: Float) = update { it.copy(filterStrength = v.coerceIn(0f, 1f)) }

    fun setScene(mode: SceneMode) {
        val p = ScenePresets.of(mode)
        update { it.copy(sceneMode = mode, filterId = p.filterId, filterStrength = p.strength) }
    }

    fun showMessage(msg: String) = postMessage(msg)

    // ---------- LUT（獨立於濾鏡）----------
    private fun refreshLuts() {
        val names = c.luts.names()
        _ui.update { it.copy(lutNames = names) }
    }

    fun setLut(id: String?) {
        if (id != null) _ui.update { it.copy(lutEffectAttached = true) }
        update { it.copy(lutId = id) }
    }

    fun setLutStrength(v: Float) = update { it.copy(lutStrength = v.coerceIn(0f, 1f)) }

    fun importLut(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val id = c.luts.import(uri)
                val lut = c.luts.load(id)
                refreshLuts()
                withContext(Dispatchers.Main) {
                    _ui.update { it.copy(lutEffectAttached = true) }
                    update { it.copy(lutId = id, lutStrength = 1f) }
                    camera.setLut(lut, 1f)
                }
                postMessage("已匯入 LUT：${Filters.label(id)}")
            } catch (e: Exception) {
                postMessage("LUT 匯入失敗：${e.message}")
            }
        }
    }

    fun renameLut(oldId: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val newId = c.luts.rename(oldId, newName)
                refreshLuts()
                if (settingsRepo.value.lutId == oldId) withContext(Dispatchers.Main) { update { it.copy(lutId = newId) } }
            } catch (e: Exception) {
                postMessage("重新命名失敗：${e.message}")
            }
        }
    }

    fun deleteLut(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            c.luts.delete(id)
            refreshLuts()
            if (settingsRepo.value.lutId == id) withContext(Dispatchers.Main) { update { it.copy(lutId = null) } }
        }
    }

    fun update(block: (CameraSettings) -> CameraSettings) = settingsRepo.update(block)

    // ---------- 拍照 ----------
    fun setMode(m: CameraMode) {
        if (_ui.value.busyRecording) return
        val previousMode = _ui.value.mode
        if (m != _ui.value.mode) {
            stopBurst()
            cancelCountdown()      // 倒數是為原本的模式設的，切換模式就取消
        }
        _ui.update { it.copy(mode = m) }
        if (m != previousMode) {
            // 閃光燈（含常亮）只在相機模式使用：離開相機模式就關掉，回來再依設定恢復
            val s = settingsRepo.value
            val photoFlash = if (s.useFrontCamera && s.flash == FlashSetting.TORCH) FlashSetting.OFF else s.flash
            camera.setFlash(if (m == CameraMode.PHOTO) photoFlash else FlashSetting.OFF)
        }
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _ui.update { it.copy(countdown = 0) }
    }

    /**
     * 快門鍵。三種模式都遵守「倒數」設定：
     * - 相機：倒數結束後拍一張
     * - 縮時／長曝光：倒數結束後才開始拍攝；已經在進行中時，快門鍵 = 立刻停止（不倒數）
     * 倒數中再按一次快門 = 取消倒數。
     */
    fun onShutter() {
        val state = _ui.value
        val mode = state.mode
        if (mode == CameraMode.VIDEO) {
            if (state.videoRecording) stopVideo()
            else startVideo(true)   // 沒有麥克風權限時，相機端會自動改錄無聲
            return
        }
        // 進行中的縮時／長曝光：快門鍵 = 停止／完成並合成
        if (mode == CameraMode.TIMELAPSE && state.tl.running) { stopTimelapse(); return }
        if (mode == CameraMode.LONG_EXPOSURE) {
            if (state.le.processing) return
            if (state.le.running) { stopLongExposure(); return }
        }
        if (state.busyRecording) return
        // 只有「倒數中」再按一次才是取消；拍攝中的照片不會被取消
        if (countdownJob?.isActive == true) { cancelCountdown(); return }

        val start: () -> Unit = when (mode) {
            CameraMode.PHOTO -> ::requestCapture
            CameraMode.TIMELAPSE -> ::startTimelapse
            CameraMode.LONG_EXPOSURE -> ::startLongExposure
            CameraMode.VIDEO -> { { startVideo(false) } }
        }
        val t = settingsRepo.value.timerSec
        if (t <= 0) { start(); return }
        countdownJob = viewModelScope.launch {
            for (i in t downTo 1) {
                _ui.update { it.copy(countdown = i) }
                c.sound.playTick(settingsRepo.value.shutterVolume)
                delay(1000)
            }
            _ui.update { it.copy(countdown = 0) }
            // start() 內會 cancel countdownJob；先清掉自己，避免倒數協程把自己取消
            countdownJob = null
            if (_ui.value.mode == mode) start()
        }
    }

    fun startVideo(audioEnabled: Boolean = false) {
        val file = File(app.cacheDir, "video_${System.currentTimeMillis()}.mp4")
        if (!camera.startVideo(file, audioEnabled)) {
            file.delete()
            postMessage("無法開始錄影")
            return
        }
        _ui.update { it.copy(videoRecording = true, videoPaused = false) }
    }

    fun toggleVideoPause() {
        val st = _ui.value
        if (!st.videoRecording) return
        if (st.videoPaused) {
            if (camera.resumeVideo()) _ui.update { it.copy(videoPaused = false) }
        } else {
            if (camera.pauseVideo()) _ui.update { it.copy(videoPaused = true) }
        }
    }

    private fun stopVideo() {
        camera.stopVideo { file ->
            if (file == null) {
                _ui.update { it.copy(videoRecording = false, videoPaused = false) }
                postMessage("錄影未完成或發生錯誤")
                return@stopVideo
            }
            val s = settingsRepo.value
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val name = "LV_$stamp.mp4"
                    val folder = if (s.groupFolders) settingsRepo.groups.claim(today()) else null
                    val saved = c.saver.saveFile(file, name, s.saveTreeUri, folder)
                    settingsRepo.lastPhotoUri = saved.uri.toString()
                    loadThumb(saved.uri)
                    invalidateGalleryCache()
                    postMessage(if (saved.usedFallback) "影片已改存至 DCIM/LiteCam" else "影片已儲存")
                } catch (e: Exception) {
                    Log.e(TAG, "video save failed", e)
                    postMessage("影片存檔失敗")
                } finally {
                    file.delete()
                    _ui.update { it.copy(videoRecording = false, videoPaused = false) }
                }
            }
        }
    }

    private fun captureAspectRatio(s: CameraSettings): Float? = when (s.aspect) {
        AspectMode.R4_3 -> null
        AspectMode.R16_9 -> 9f / 16f
        AspectMode.R1_1 -> 1f
        AspectMode.FULL -> fullAspectRatio
    }

    /** 拍照請求不排隊；相機忙碌或存檔積壓時忽略快門，避免延遲補拍。 */
    private fun requestCapture() {
        if (singleCaptureJob?.isActive == true || captureMutex.isLocked || burstJob?.isActive == true) {
            postMessage("相機正在拍攝，已忽略重複快門")
            return
        }
        if (_ui.value.pendingSaves >= MAX_PENDING_SAVES) {
            postMessage("照片仍在處理，請稍候再拍")
            return
        }
        singleCaptureJob = viewModelScope.launch {
            try {
                captureMutex.withLock {
                    if (_ui.value.mode == CameraMode.PHOTO) captureOnce(refocus = settingsRepo.value.focusBeforeShot)
                }
            } finally {
                singleCaptureJob = null
            }
        }
    }

    fun startBurst() {
        if (_ui.value.busyRecording || _ui.value.mode != CameraMode.PHOTO || settingsRepo.value.timerSec > 0) return
        if (burstJob?.isActive == true) return
        burstJob = viewModelScope.launch {
            var n = 0
            while (isActive && n < MAX_BURST) {
                // 存檔處理跟不上時稍等，避免暫存檔與記憶體堆積
                while (isActive && _ui.value.pendingSaves >= MAX_PENDING_SAVES) delay(40)
                if (!isActive) break
                // 等待拍攝鎖時可取消；只有已開始的曝光會完成，不會在放開後再啟動新一張。
                captureMutex.withLock {
                    if (isActive) withContext(NonCancellable) { captureOnce() }
                }
                if (!isActive) break
                n++
            }
        }
    }

    fun stopBurst() { burstJob?.cancel() }

    /** 拍一張並丟進存檔佇列。回傳是否成功。name 不為 null 時使用該檔名（縮時用）；silent = 不播快門聲。 */
    private suspend fun captureOnce(
        name: String? = null,
        silent: Boolean = false,
        refocus: Boolean = false,
        folder: String? = null,
    ): Boolean {
        val s = effectiveSettings()
        if (refocus) {
            try {
                camera.focusBeforeCapture()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "focus before capture failed", e)
            }
        }
        if (!silent) c.sound.playShutter(s.shutterSound, s.shutterVolume)
        try {
            val tmp = withTimeout(CAPTURE_TIMEOUT_MS) { camera.capture() }
            consecutiveFailures = 0
            // 拍成功才配置組別，失敗的快門不會佔用這組的張數
            val target = folder ?: if (s.groupFolders) settingsRepo.groups.claim(today()) else null
            enqueueSave(tmp, s, name, captureAspectRatio(s), target, System.currentTimeMillis())
            return true
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "capture timeout", e)
            postMessage("拍攝逾時，已重新啟動相機")
            recoverCamera()
            return false
        } catch (e: CancellationException) {
            throw e                                   // 取消不是失敗，不要顯示「拍攝失敗」
        } catch (e: Exception) {
            Log.e(TAG, "capture failed", e)
            val code = (e as? ImageCaptureException)?.imageCaptureError
            postMessage("拍攝失敗" + (code?.let { "（代碼 $it）" } ?: ""))
            if (++consecutiveFailures >= 2) { consecutiveFailures = 0; recoverCamera() }
            return false
        }
    }

    private fun enqueueSave(
        file: File,
        settings: CameraSettings,
        name: String?,
        aspectRatio: Float?,
        folder: String?,
        takenAt: Long,
    ) {
        _ui.update { it.copy(pendingSaves = it.pendingSaves + 1) }
        val result = saveQueue.trySend(SaveJob(file, settings, name, aspectRatio, folder, takenAt))
        if (result.isFailure) {
            file.delete()
            _ui.update { it.copy(pendingSaves = (it.pendingSaves - 1).coerceAtLeast(0)) }
            throw result.exceptionOrNull() ?: IllegalStateException("存檔佇列已關閉")
        }
    }

    // ---------- 間隔攝影（縮時）----------
    fun startTimelapse() {
        if (tlJob?.isActive == true) return
        countdownJob?.cancel(); burstJob?.cancel()
        val s = effectiveSettings()
        val intervalMs = s.tlIntervalSec.coerceAtLeast(1) * 1000L
        val maxDurationMs = if (s.tlLimit == TimelapseLimit.DURATION) s.tlDurationMin * 60_000L else 0L
        val maxCount = when (s.tlLimit) {
            TimelapseLimit.COUNT -> s.tlCount
            TimelapseLimit.DURATION -> (maxDurationMs / intervalMs).toInt() + 1
            TimelapseLimit.NONE -> 0
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

        tlJob = viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            _ui.update { it.copy(tl = TimelapseState(running = true, total = maxCount)) }
            camera.setFlash(FlashSetting.OFF)                 // 閃光燈會讓每張亮度不一致
            if (s.tlLockParams) camera.setCaptureLock(true)

            var n = 0
            var fails = 0
            var reason = ""
            try {
                while (isActive) {
                    if (maxCount > 0 && n >= maxCount) { reason = "已達張數上限"; break }
                    // 以開始時間為基準排程（不會因為單張耗時而越拍越慢）
                    val due = t0 + n * intervalMs
                    while (isActive) {
                        val now = SystemClock.elapsedRealtime()
                        val remaining = due - now
                        _ui.update { it.copy(tl = it.tl.copy(elapsedMs = now - t0, nextInMs = remaining.coerceAtLeast(0))) }
                        if (remaining <= 0) break
                        delay(minOf(remaining, 500L))
                    }
                    if (!isActive) break
                    if (maxDurationMs > 0 && SystemClock.elapsedRealtime() - t0 > maxDurationMs) { reason = "已達時間上限"; break }
                    // 存檔處理跟不上時稍等
                    while (isActive && _ui.value.pendingSaves >= MAX_PENDING_SAVES) delay(100)
                    if (!isActive) break

                    val ok = withContext(NonCancellable) {
                        captureMutex.withLock {
                            captureOnce(name = "TL_${stamp}_${"%04d".format(n + 1)}", silent = true, folder = "TL_$stamp")
                        }
                    }
                    if (ok) {
                        n++; fails = 0
                        _ui.update { it.copy(tl = it.tl.copy(taken = n)) }
                    } else if (++fails >= 5) {
                        reason = "連續拍攝失敗"; break
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    camera.setCaptureLock(false)
                    camera.setFlash(FlashSetting.OFF)      // 縮時模式不使用閃光燈
                    _ui.update { it.copy(tl = TimelapseState()) }
                }
                val appStopped = tlStopReason != null
                val why = tlStopReason ?: reason
                tlStopReason = null
                postMessage("縮時結束：共 $n 張" + if (why.isNotEmpty()) "（$why）" else "")
                // 縮時拍攝中不出聲，結束時才播一次快門聲（靜音／震動／勿擾時無聲；App 被切到背景結束時不播）
                if (n > 0 && !appStopped) {
                    val st = settingsRepo.value
                    c.sound.playShutter(st.shutterSound, st.shutterVolume)
                }
            }
        }
    }

    fun stopTimelapse() { tlJob?.cancel() }

    // ---------- 長曝光（星軌／消除移動物）----------
    fun startLongExposure() {
        if (leJob?.isActive == true || _ui.value.le.processing || _ui.value.tl.running) return
        countdownJob?.cancel(); burstJob?.cancel()
        val s = effectiveSettings()
        val aspectRatio = captureAspectRatio(s)
        val totalCount = if (s.leMode == LongExposureMode.STATIC_ONLY) s.leStaticCount else 0
        val maxDurationMs = if (s.leMode == LongExposureMode.LIGHT_TRAILS && s.leTrailDurationMin > 0) {
            s.leTrailDurationMin * 60_000L
        } else 0L
        val intervalMs = if (s.leMode == LongExposureMode.LIGHT_TRAILS) {
            s.leTrailIntervalSec * 1000L
        } else {
            s.leStaticIntervalMs.toLong()
        }
        val takenAt = System.currentTimeMillis()

        leJob = viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            _ui.update {
                it.copy(le = LongExposureState(running = true, mode = s.leMode, total = totalCount))
            }
            camera.setFlash(FlashSetting.OFF)
            if (s.leLockParams) camera.setCaptureLock(true)

            val clockJob = launch {
                while (isActive) {
                    val elapsed = SystemClock.elapsedRealtime() - t0
                    _ui.update { it.copy(le = it.le.copy(elapsedMs = elapsed)) }
                    delay(250)
                }
            }

            var accPixels: IntArray? = null
            var baseW = 0
            var baseH = 0
            val frameFiles = mutableListOf<File>()
            var taken = 0
            var fails = 0
            var reason = ""

            try {
                while (isActive) {
                    if (totalCount > 0 && taken >= totalCount) { reason = "已完成"; break }
                    if (maxDurationMs > 0 && SystemClock.elapsedRealtime() - t0 >= maxDurationMs) {
                        reason = "已達時間上限"; break
                    }

                    val frameFile = withContext(NonCancellable) {
                        captureMutex.withLock {
                            try {
                                val f = withTimeout(CAPTURE_TIMEOUT_MS) { camera.capture() }
                                consecutiveFailures = 0
                                f
                            } catch (e: TimeoutCancellationException) {
                                Log.e(TAG, "long exposure capture timeout", e)
                                postMessage("拍攝逾時，已重新啟動相機")
                                recoverCamera()
                                null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.e(TAG, "long exposure capture failed", e)
                                null
                            }
                        }
                    }

                    if (frameFile == null) {
                        if (++fails >= 5) { reason = "連續拍攝失敗"; break }
                        delay(200)
                        continue
                    }

                    withContext(Dispatchers.Default + NonCancellable) {
                        // 原生解析度時加上安全上限，避免高畫素感光元件造成 OOM 或暫存爆量
                        val safeEdge = if (s.maxLongEdge > 0) minOf(s.maxLongEdge, MAX_LONG_EXPOSURE_EDGE) else MAX_LONG_EXPOSURE_EDGE
                        var bmp = SizeReducer.decodeOriented(frameFile, safeEdge)
                        try {
                            for (p in preCropProcessors(s, aspectRatio)) {
                                val next = p.process(bmp)
                                if (next !== bmp) bmp.recycle()
                                bmp = next
                            }
                            if (baseW == 0) {
                                baseW = bmp.width
                                baseH = bmp.height
                            } else if (bmp.width != baseW || bmp.height != baseH) {
                                val aligned = Bitmap.createScaledBitmap(bmp, baseW, baseH, true)
                                if (aligned !== bmp) bmp.recycle()
                                bmp = aligned
                            }

                            if (s.leMode == LongExposureMode.LIGHT_TRAILS) {
                                val px = IntArray(baseW * baseH)
                                bmp.getPixels(px, 0, baseW, 0, 0, baseW, baseH)
                                val acc = accPixels
                                if (acc == null) accPixels = px
                                else LongExposureCombiner.lightenInPlace(acc, px)
                            } else {
                                val cachedFrame = File.createTempFile("le_frame_", ".raw", app.cacheDir)
                                LongExposureCombiner.writeRawFrame(cachedFrame, bmp)
                                frameFiles += cachedFrame
                            }
                        } finally {
                            bmp.recycle()
                            frameFile.delete()
                        }
                    }

                    taken++
                    fails = 0
                    _ui.update { it.copy(le = it.le.copy(taken = taken)) }

                    if (totalCount > 0 && taken >= totalCount) { reason = "已完成"; break }
                    if (intervalMs > 0) {
                        val waitEnd = SystemClock.elapsedRealtime() + intervalMs
                        while (isActive) {
                            val rem = waitEnd - SystemClock.elapsedRealtime()
                            if (rem <= 0) break
                            if (maxDurationMs > 0 && SystemClock.elapsedRealtime() - t0 >= maxDurationMs) break
                            delay(minOf(rem, 250L))
                        }
                    }
                }
            } finally {
                clockJob.cancel()
                withContext(NonCancellable) {
                    camera.setCaptureLock(false)
                    camera.setFlash(FlashSetting.OFF)      // 長曝光模式不使用閃光燈
                    if (taken > 0) {
                        _ui.update { it.copy(le = it.le.copy(running = false, processing = true)) }
                        try {
                            val combined = withContext(Dispatchers.Default) {
                                if (s.leMode == LongExposureMode.LIGHT_TRAILS) {
                                    Bitmap.createBitmap(baseW, baseH, Bitmap.Config.ARGB_8888).apply {
                                        setPixels(accPixels!!, 0, baseW, 0, 0, baseW, baseH)
                                    }
                                } else {
                                    LongExposureCombiner.medianRawFiles(frameFiles, baseW, baseH)
                                }
                            }
                            accPixels = null
                            val outFormat = s.photoFormat.toOutputFormat()
                            val bytes = withContext(Dispatchers.Default) {
                                c.pipeline.processBitmap(
                                    combined,
                                    OutputOptions(
                                        targetBytes = if (s.targetSizeKb > 0) s.targetSizeKb * 1024L else 0L,
                                        maxLongEdge = 0,
                                        // 「消除移動物」（中位數合成後很乾淨）套用輸出銳化；
                                        // 「星軌／光軌」不銳化（會放大雜訊）；螢幕模式一律不銳化
                                        sharpen = if (s.leMode == LongExposureMode.STATIC_ONLY && !s.screenMode) s.sharpenAmount else 0f,
                                        alwaysSharpen = true,
                                        format = outFormat,
                                        stripExif = s.stripExif,
                                    ),
                                    finishProcessors(s, takenAt),
                                )
                            }
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(takenAt))
                            val folder = if (s.groupFolders) settingsRepo.groups.claim(today()) else null
                            val outName = "LE_${stamp}.${s.photoFormat.ext}"
                            val saved = withContext(Dispatchers.IO) {
                                c.saver.save(bytes, outName, s.saveTreeUri, folder)
                            }
                            onPhotoSaved(saved, outName, bytes.size.toLong(), folder, s)
                            settingsRepo.lastPhotoUri = saved.uri.toString()
                            loadThumb(saved.uri)
                            // 長曝光拍攝中不出聲，合成存檔完成時才播一次快門聲（靜音／震動／勿擾時無聲）
                            if (leStopReason == null) {
                                val st = settingsRepo.value
                                c.sound.playShutter(st.shutterSound, st.shutterVolume)
                            }
                            val label = if (s.leMode == LongExposureMode.LIGHT_TRAILS) "星軌／光軌" else "消除移動物"
                            val extra = if (saved.usedFallback) "（已改存至 DCIM/LiteCam）" else ""
                            postMessage("長曝光完成（$label・共 $taken 張）$extra")
                        } catch (e: Exception) {
                            Log.e(TAG, "long exposure save failed", e)
                            postMessage("長曝光存檔失敗：${e.message}")
                        } finally {
                            frameFiles.forEach { it.delete() }
                        }
                    } else {
                        frameFiles.forEach { it.delete() }
                        val why = leStopReason ?: reason
                        postMessage("長曝光取消：尚未拍到畫面" + if (why.isNotEmpty()) "（$why）" else "")
                    }
                    leStopReason = null
                    _ui.update { it.copy(le = LongExposureState()) }
                }
            }
        }
    }

    fun stopLongExposure() { leJob?.cancel() }

    /** App 離開前景（相機會被系統停掉）：停止縮時與長曝光（已拍到的長曝光畫面仍會合成存檔）。 */
    fun stopVideoIfRecording() {
        if (_ui.value.videoRecording) stopVideo()
    }

    fun onAppStopped() {
        // 倒數與連拍：相機即將被系統停掉，倒數結束後拍照只會失敗
        countdownJob?.cancel()
        burstJob?.cancel()
        _ui.update { it.copy(countdown = 0) }
        if (_ui.value.tl.running) {
            tlStopReason = "App 離開前景"
            tlJob?.cancel()
        }
        if (_ui.value.le.running) {
            leStopReason = "App 離開前景"
            leJob?.cancel()
        }
    }

    /** 相機卡住時的自救：通知 UI 重新綁定相機（等同重新開啟相機）。 */
    private fun recoverCamera() {
        _ui.update { it.copy(rebindTick = it.rebindTick + 1) }
    }

    // ---------- 音量鍵 ----------
    /** 回傳 true 表示已處理（Activity 要吃掉按鍵，避免系統音量條跳出）。 */
    fun onVolumeKeyDown(up: Boolean, repeat: Int): Boolean {
        if (inSettings) return false
        if (_ui.value.videoRecording && settingsRepo.value.volumeKey == VolumeKeyAction.SHUTTER) {
            if (repeat == 0) stopVideo()
            return true
        }
        if (_ui.value.busyRecording) return true     // 縮時／長曝光中吃掉音量鍵，避免誤觸
        val s = settingsRepo.value
        return when (s.volumeKey) {
            VolumeKeyAction.OFF -> false
            VolumeKeyAction.ZOOM -> { zoomBy(if (up) 1.08f else 0.93f); true }
            VolumeKeyAction.SHUTTER -> {
                if (repeat == 0) {
                    if (s.burst && s.timerSec == 0 && _ui.value.mode == CameraMode.PHOTO) startBurst() else onShutter()
                }
                true
            }
        }
    }

    fun onVolumeKeyUp(): Boolean {
        if (inSettings) return false
        val s = settingsRepo.value
        if (s.volumeKey == VolumeKeyAction.OFF) return false
        if (s.volumeKey == VolumeKeyAction.SHUTTER && s.burst && s.timerSec == 0 &&
            _ui.value.mode == CameraMode.PHOTO
        ) stopBurst()
        return true
    }

    // ---------- 存檔 ----------
    private suspend fun saveOne(job: SaveJob) {
        val tmp = job.file
        val s = job.settings
        val name = job.name ?: run {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(job.takenAt))
            "LC_${stamp}_${"%03d".format(counter.incrementAndGet() % 1000)}"
        }
        try {
            val notices = mutableListOf<String>()
            if (s.alsoSaveOriginal) {
                try {
                    val original = c.saver.saveFile(tmp, "${name}_orig.jpg", s.saveTreeUri, job.folder)
                    if (original.usedFallback) notices += "原圖已改存至 DCIM/LiteCam"
                } catch (e: Exception) {
                    Log.e(TAG, "original photo save failed", e)
                    notices += "原圖存檔失敗"
                }
            }
            // 套用「拍攝當下」的濾鏡設定（存檔排隊期間改設定也不會影響這張）
            val perShot = preCropProcessors(s, job.aspectRatio) + finishProcessors(s, job.takenAt)
            val bytes = c.pipeline.process(
                tmp,
                OutputOptions(
                    targetBytes = if (s.targetSizeKb > 0) s.targetSizeKb * 1024L else 0L,
                    maxLongEdge = s.maxLongEdge,
                    // 螢幕模式不銳化：銳化會把螢幕格線和摩爾紋一起放大
                    sharpen = if (s.screenMode) 0f else s.sharpenAmount,
                    // 相機端已縮到目標解析度時 PhotoPipeline 不會判定「有縮圖」，所以拍照一律銳化
                    alwaysSharpen = true,
                    format = s.photoFormat.toOutputFormat(),
                    stripExif = s.stripExif,
                ),
                perShot
            )
            val outName = "$name.${s.photoFormat.ext}"
            val saved = c.saver.save(bytes, outName, s.saveTreeUri, job.folder)
            onPhotoSaved(saved, outName, bytes.size.toLong(), job.folder, s)
            settingsRepo.lastPhotoUri = saved.uri.toString()
            loadThumb(saved.uri)
            if (saved.usedFallback) notices += "照片已改存至 DCIM/LiteCam"
            if (notices.isNotEmpty()) postMessage(notices.distinct().joinToString("；"))
        } finally {
            tmp.delete()
        }
    }

    private fun preCropProcessors(s: CameraSettings, aspectRatio: Float?): List<PhotoProcessor> = buildList {
        aspectRatio?.let { add(AspectCropProcessor(it, matchOrientation = true)) }
        if (s.useFrontCamera && s.frontMirror) add(MirrorProcessor())
    }

    private fun finishProcessors(s: CameraSettings, takenAt: Long): List<PhotoProcessor> = buildList {
        if (s.lutId != null && s.lutStrength > 0f) {
            c.luts.load(s.lutId)?.let { add(LutProcessor(it, s.lutStrength)) }
        }
        if (s.filterId != null && s.filterStrength > 0f) add(FilterProcessor(s.filterId, s.filterStrength))
        // 螢幕模式：濾掉螢幕像素格線（在浮水印之前，浮水印文字才不會被濾掉）
        if (s.screenMode) add(ScreenModeProcessor())
        // 浮水印放最後：在最終尺寸上繪製，不會被鏡像、裁切或濾鏡影響
        if (s.watermarkEnabled) {
            val templateText = when (s.watermarkTemplate) {
                com.litecam.app.settings.WatermarkTemplate.NONE -> s.watermarkText
                com.litecam.app.settings.WatermarkTemplate.BRAND -> "LiteCam"
                com.litecam.app.settings.WatermarkTemplate.LOCATION -> s.watermarkText.trim()
                com.litecam.app.settings.WatermarkTemplate.CAMERA -> "LiteCam Camera"
            }
            val lines = WatermarkText.lines(s.watermarkTime, templateText, takenAt)
            if (lines.isNotEmpty()) add(WatermarkProcessor(lines, s.watermarkPos))
        }
    }

    // ---------- 縮圖 / 相簿 ----------
    fun lastPhotoUri(): Uri? = settingsRepo.lastPhotoUri?.let(Uri::parse)

    /** 回到前景時呼叫：縮圖指向的照片若已被刪除（例如在系統相簿），改成最新的一張或清空。 */
    /** 最後一張照片（還存在才回傳），給系統相簿開啟用。 */
    fun lastPhoto(): Uri? = settingsRepo.lastPhotoUri?.let(Uri::parse)?.takeIf { uriExists(it) }

    fun refreshThumb() { viewModelScope.launch { refreshThumbSuspend() } }

    private suspend fun refreshThumbSuspend() = withContext(Dispatchers.IO) {
        val last = settingsRepo.lastPhotoUri?.let(Uri::parse)
        if (last != null && uriExists(last)) {
            if (_ui.value.thumb == null) loadThumb(last)
            return@withContext
        }
        val next = c.gallery.list(settingsRepo.value.saveTreeUri).firstOrNull()
        settingsRepo.lastPhotoUri = next?.uri?.toString()
        if (next != null) loadThumb(next.uri) else _ui.update { it.copy(thumb = null) }
    }

    private fun uriExists(uri: Uri): Boolean = runCatching {
        app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    private suspend fun loadThumb(uri: Uri) = withContext(Dispatchers.IO) {
        // 依 EXIF 轉正：未經處理的原檔（沒濾鏡／LUT／鏡像）靠 EXIF 記錄方向，直接解碼會轉 90 度或左右相反
        val bitmap = if (app.contentResolver.getType(uri)?.startsWith("video/") == true) {
            runCatching { app.contentResolver.loadThumbnail(uri, android.util.Size(256, 256), null) }.getOrNull()
        } else ImageLoader.loadOriented(app, uri, 256)?.bitmap
        if (bitmap != null) _ui.update { it.copy(thumb = bitmap) }
    }

    // ---------- 相簿 ----------
    fun cachedGallery(): List<GalleryItem>? = synchronized(galleryLock) {
        if (galleryCacheTreeUri == settingsRepo.value.saveTreeUri) galleryCache else null
    }

    fun invalidateGalleryCache() = synchronized(galleryLock) { galleryCache = null }

    /** 存檔後把新照片直接插進相簿快取最前面，開啟相簿時不會先看到空白／轉圈。 */
    private fun onPhotoSaved(saved: com.litecam.app.capture.SaveResult, name: String, bytes: Long, folder: String?, s: CameraSettings) {
        val sub = folder?.takeIf { it.isNotEmpty() }
        val inCustomFolder = s.saveTreeUri != null && !saved.usedFallback
        val label = if (inCustomFolder) {
            if (sub == null) "自訂資料夾" else "自訂資料夾/$sub"
        } else {
            "DCIM/LiteCam/" + (sub?.plus("/") ?: "")
        }
        synchronized(galleryLock) {
            val cache = galleryCache
            if (cache == null || galleryCacheTreeUri != s.saveTreeUri) return
            galleryCache = listOf(GalleryItem(saved.uri, name, System.currentTimeMillis(), bytes, label)) + cache
        }
    }

    suspend fun loadGallery(): List<GalleryItem> = withContext(Dispatchers.IO) {
        val tree = settingsRepo.value.saveTreeUri
        c.gallery.list(tree).also { items ->
            synchronized(galleryLock) {
                galleryCacheTreeUri = tree
                galleryCache = items
            }
        }
    }

    /** 刪除一張；若刪的是最新一張，縮圖改成下一張。 */
    suspend fun deletePhoto(item: GalleryItem): Boolean = withContext(Dispatchers.IO) {
        val ok = c.gallery.delete(item)
        if (ok) {
            val nextList = synchronized(galleryLock) {
                galleryCache = galleryCache?.filterNot { it.uri == item.uri }
                galleryCache
            }
            if (settingsRepo.lastPhotoUri == item.uri.toString()) {
                val next = (nextList ?: c.gallery.list(settingsRepo.value.saveTreeUri)).firstOrNull()
                settingsRepo.lastPhotoUri = next?.uri?.toString()
                if (next != null) loadThumb(next.uri) else _ui.update { it.copy(thumb = null) }
            }
        }
        ok
    }

    /** 設定頁選音效時試聽（用目前的音量）。 */
    fun previewShutterSound(type: ShutterSoundType) {
        c.sound.playShutter(type, settingsRepo.value.shutterVolume)
    }

    // ---------- 分組資料夾 ----------
    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    /** 回到前景／跨日時校正「這是今天第幾組」。 */
    fun refreshGroup() = settingsRepo.groups.refresh(today())

    /** 按「下一組」：這組有拍過照片才會換；下一張照片才會建立新資料夾。 */
    fun nextGroup() {
        if (settingsRepo.groups.next(today())) {
            postMessage("已換組，下一張存到 ${settingsRepo.groups.state.value.folder}")
        } else {
            postMessage("這一組還沒有照片")
        }
    }

    // ---------- 疊圖對位 ----------
    /** 關 → 30% → 50% → 70% → 關。從關到開時，把「目前最後一張照片」固定成參考圖。 */
    fun cycleGhost() {
        val next = (_ui.value.ghostLevel + 1) % 4
        if (next == 0) {
            _ui.update { it.copy(ghostLevel = 0, ghost = null) }
            return
        }
        if (_ui.value.ghost != null) {
            _ui.update { it.copy(ghostLevel = next) }
            return
        }
        val uri = settingsRepo.lastPhotoUri?.let(Uri::parse)
        if (uri == null) { postMessage("還沒有照片可以疊圖"); return }
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) { ImageLoader.loadOriented(app, uri, 1280)?.bitmap }
            if (bmp == null) postMessage("無法載入上一張照片")
            else _ui.update { it.copy(ghost = bmp, ghostLevel = next) }
        }
    }

    private fun postMessage(msg: String) {
        _ui.update { it.copy(message = msg) }
    }

    fun clearMessage() { _ui.update { it.copy(message = null) } }

    override fun onCleared() {
        saveQueue.close()
        camera.unbind()
    }

    private fun PhotoFormat.toOutputFormat(): OutputFormat = when (this) {
        PhotoFormat.JPEG -> OutputFormat.JPEG
        PhotoFormat.WEBP -> OutputFormat.WEBP
    }

    companion object {
        private const val TAG = "LiteCam"
        private const val MAX_BURST = 30
        private const val MAX_PENDING_SAVES = 6
        private const val SAVE_WORKERS = 2
        private const val CAPTURE_TIMEOUT_MS = 10_000L
        private const val MAX_LONG_EXPOSURE_EDGE = 2560

        val Factory = viewModelFactory {
            initializer { CameraViewModel(this[APPLICATION_KEY] as App) }
        }
    }
}
