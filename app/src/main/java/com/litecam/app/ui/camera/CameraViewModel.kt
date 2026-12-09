package com.litecam.app.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Process
import android.os.SystemClock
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
import com.litecam.app.capture.FilterProcessor
import com.litecam.app.capture.LutProcessor
import com.litecam.app.capture.MirrorProcessor
import com.litecam.app.filter.LutRepository
import com.litecam.app.capture.OutputOptions
import com.litecam.app.capture.PhotoProcessor
import com.litecam.app.filter.Filters
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.util.ImageLoader
import com.litecam.app.filter.ScenePresets
import com.litecam.app.settings.SceneMode
import com.litecam.app.settings.CameraSettings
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
)

class CameraViewModel(private val app: App) : ViewModel() {
    private val c = app.container
    private val settingsRepo = c.settings
    private val camera = c.camera

    val settings: StateFlow<CameraSettings> = settingsRepo.flow
    val camInfo = camera.info

    private val _ui = MutableStateFlow(CameraUiState())
    val ui: StateFlow<CameraUiState> = _ui.asStateFlow()

    val level: StateFlow<LevelState> = c.level.flow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(2000), LevelState())

    private val saveQueue = Channel<Pair<File, CameraSettings>>(Channel.UNLIMITED)
    private val counter = AtomicInteger(0)
    private var countdownJob: Job? = null
    private val captureMutex = Mutex()          // 一次只讓一張照片在拍攝中，其餘排隊
    private var consecutiveFailures = 0
    private var burstJob: Job? = null
    private var exposureHideJob: Job? = null
    @Volatile private var inSettings = false

    init {
        // 匯入過的 LUT 清單
        viewModelScope.launch(Dispatchers.IO) { refreshLuts() }

        // 清掉上次殘留的拍照暫存檔
        viewModelScope.launch(Dispatchers.IO) {
            app.cacheDir.listFiles { f -> f.name.startsWith("cap_") }?.forEach { it.delete() }
        }

        // LUT 設定變更 → 更新 GPU 預覽用的 LUT
        viewModelScope.launch {
            settings.map { it.lutId to it.lutStrength }.distinctUntilChanged().collect { (id, st) ->
                if (id != null) _ui.update { it.copy(lutEffectAttached = true) }
                val lut = if (id != null) withContext(Dispatchers.IO) { c.luts.load(id) } else null
                camera.setLut(lut, st)
            }
        }

        // 存檔 worker：拍照與壓縮/寫檔分開，連拍時不會被存檔卡住
        viewModelScope.launch(Dispatchers.IO) {
            for ((tmp, snap) in saveQueue) {
                runCatching { saveOne(tmp, snap) }.onFailure {
                    Log.e(TAG, "save failed", it)
                    postMessage("存檔失敗：${it.message}")
                }
                _ui.update { it.copy(pendingSaves = (it.pendingSaves - 1).coerceAtLeast(0)) }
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
            settingsRepo.lastPhotoUri?.let { loadThumb(Uri.parse(it)) }
        }
    }

    suspend fun bind(owner: LifecycleOwner, pv: PreviewView, fullRatio: Rational) {
        val s = settingsRepo.value
        try {
            camera.bind(
                owner, pv,
                CameraConfig(
                    front = s.useFrontCamera,
                    aspect = s.aspect,
                    fullRatio = fullRatio,
                    // 鎖定鏡頭在 S25U 上無法可靠運作（實體鏡頭資料不正確），先一律使用自動切換
                    autoLensSwitch = true,
                    lensId = s.selectedLensId,
                    targetLongEdge = if (s.alsoSaveOriginal) 0 else s.maxLongEdge,
                    flash = if (s.useFrontCamera && s.flash == FlashSetting.TORCH) FlashSetting.OFF else s.flash,
                    useLutEffect = s.lutId != null || _ui.value.lutEffectAttached,
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            postMessage("相機啟動失敗")
        }
    }

    fun setInSettings(v: Boolean) { inSettings = v }

    // ---------- 相機控制 ----------
    fun focusAt(x: Float, y: Float) {
        camera.focusAt(x, y)
        _ui.update { it.copy(showExposure = true) }
        exposureHideJob?.cancel()
        exposureHideJob = viewModelScope.launch { delay(3500); _ui.update { it.copy(showExposure = false) } }
    }

    fun setExposure(index: Int) {
        camera.setExposureIndex(index)
        exposureHideJob?.cancel()
        exposureHideJob = viewModelScope.launch { delay(3500); _ui.update { it.copy(showExposure = false) } }
    }

    fun zoomBy(f: Float) = camera.zoomBy(f)
    fun setZoom(r: Float) = camera.setZoomRatio(r)

    fun selectLens(id: String) = update { it.copy(selectedLensId = id) }
    fun toggleCamera() = update { it.copy(useFrontCamera = !it.useFrontCamera) }

    fun cycleFlash() {
        val order = FlashSetting.values()
        val next = order[(settingsRepo.value.flash.ordinal + 1) % order.size]
        update { it.copy(flash = next) }
        camera.setFlash(next)
    }

    fun cycleTimer() {
        val steps = listOf(0, 3, 5, 10)
        val cur = settingsRepo.value.timerSec
        update { it.copy(timerSec = steps[(steps.indexOf(cur) + 1) % steps.size]) }
    }

    fun cycleAspect() {
        val order = AspectMode.values()
        update { it.copy(aspect = order[(it.aspect.ordinal + 1) % order.size]) }
    }

    fun toggleBurst() = update { it.copy(burst = !it.burst) }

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
                refreshLuts()
                withContext(Dispatchers.Main) {
                    _ui.update { it.copy(lutEffectAttached = true) }
                    update { it.copy(lutId = id, lutStrength = 1f) }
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
    fun onShutter() {
        // 只有「倒數中」再按一次才是取消；拍攝中的照片不會被取消
        if (countdownJob?.isActive == true) {
            countdownJob?.cancel()
            _ui.update { it.copy(countdown = 0) }
            return
        }
        val t = settingsRepo.value.timerSec
        if (t <= 0) { requestCapture(); return }
        countdownJob = viewModelScope.launch {
            for (i in t downTo 1) {
                _ui.update { it.copy(countdown = i) }
                c.sound.playTick(settingsRepo.value.shutterVolume)
                delay(1000)
            }
            _ui.update { it.copy(countdown = 0) }
            requestCapture()
        }
    }

    /** 拍照請求獨立成自己的協程：不會被倒數／連拍的取消牽連；多個請求依序排隊。 */
    private fun requestCapture() {
        viewModelScope.launch { captureMutex.withLock { captureOnce() } }
    }

    fun startBurst() {
        if (burstJob?.isActive == true) return
        burstJob = viewModelScope.launch {
            var n = 0
            while (isActive && n < MAX_BURST) {
                // 存檔處理跟不上時稍等，避免暫存檔與記憶體堆積
                while (isActive && _ui.value.pendingSaves >= MAX_PENDING_SAVES) delay(40)
                if (!isActive) break
                // 已經開始的這一張要拍完，不因放開手指而中斷
                withContext(NonCancellable) { captureMutex.withLock { captureOnce() } }
                n++
            }
        }
    }

    fun stopBurst() { burstJob?.cancel() }

    private suspend fun captureOnce() {
        val s = settingsRepo.value
        c.sound.playShutter(s.shutterSound, s.shutterVolume)
        try {
            val tmp = withTimeout(CAPTURE_TIMEOUT_MS) { camera.capture() }
            consecutiveFailures = 0
            _ui.update { it.copy(pendingSaves = it.pendingSaves + 1) }
            saveQueue.trySend(tmp to s)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "capture timeout", e)
            postMessage("拍攝逾時，已重新啟動相機")
            recoverCamera()
        } catch (e: CancellationException) {
            throw e                                   // 取消不是失敗，不要顯示「拍攝失敗」
        } catch (e: Exception) {
            Log.e(TAG, "capture failed", e)
            val code = (e as? ImageCaptureException)?.imageCaptureError
            postMessage("拍攝失敗" + (code?.let { "（代碼 $it）" } ?: ""))
            if (++consecutiveFailures >= 2) { consecutiveFailures = 0; recoverCamera() }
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
        val s = settingsRepo.value
        return when (s.volumeKey) {
            VolumeKeyAction.OFF -> false
            VolumeKeyAction.ZOOM -> { zoomBy(if (up) 1.08f else 0.93f); true }
            VolumeKeyAction.SHUTTER -> {
                if (repeat == 0) { if (s.burst) startBurst() else onShutter() }
                true
            }
        }
    }

    fun onVolumeKeyUp(): Boolean {
        if (inSettings) return false
        val s = settingsRepo.value
        if (s.volumeKey == VolumeKeyAction.OFF) return false
        if (s.volumeKey == VolumeKeyAction.SHUTTER && s.burst) stopBurst()
        return true
    }

    // ---------- 存檔 ----------
    private suspend fun saveOne(tmp: File, s: CameraSettings) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "LC_${stamp}_${"%03d".format(counter.incrementAndGet() % 1000)}"
        try {
            if (s.alsoSaveOriginal) {
                c.saver.save(tmp.readBytes(), "${name}_orig.jpg", s.saveTreeUri)
            }
            // 套用「拍攝當下」的濾鏡設定（存檔排隊期間改設定也不會影響這張）
            val perShot: List<PhotoProcessor> = buildList {
                if (s.useFrontCamera && s.frontMirror) add(MirrorProcessor())
                if (s.lutId != null && s.lutStrength > 0f) {
                    c.luts.load(s.lutId)?.let { add(LutProcessor(it, s.lutStrength)) }
                }
                if (s.filterId != null && s.filterStrength > 0f) add(FilterProcessor(s.filterId, s.filterStrength))
            }
            val bytes = c.pipeline.process(
                tmp,
                OutputOptions(
                    targetBytes = if (s.targetSizeKb > 0) s.targetSizeKb * 1024L else 0L,
                    maxLongEdge = s.maxLongEdge,
                ),
                perShot
            )
            val uri = c.saver.save(bytes, "$name.jpg", s.saveTreeUri)
            settingsRepo.lastPhotoUri = uri.toString()
            loadThumb(uri)
        } finally {
            tmp.delete()
        }
    }

    // ---------- 縮圖 / 相簿 ----------
    fun lastPhotoUri(): Uri? = settingsRepo.lastPhotoUri?.let(Uri::parse)

    private suspend fun loadThumb(uri: Uri) = withContext(Dispatchers.IO) {
        // 依 EXIF 轉正：未經處理的原檔（沒濾鏡／LUT／鏡像）靠 EXIF 記錄方向，直接解碼會轉 90 度或左右相反
        val loaded = ImageLoader.loadOriented(app, uri, 256)
        if (loaded != null) _ui.update { it.copy(thumb = loaded.bitmap) }
    }

    // ---------- 相簿 ----------
    suspend fun loadGallery(): List<GalleryItem> = withContext(Dispatchers.IO) {
        c.gallery.list(settingsRepo.value.saveTreeUri)
    }

    /** 刪除一張；若刪的是最新一張，縮圖改成下一張。 */
    suspend fun deletePhoto(item: GalleryItem): Boolean = withContext(Dispatchers.IO) {
        val ok = c.gallery.delete(item)
        if (ok && settingsRepo.lastPhotoUri == item.uri.toString()) {
            val next = c.gallery.list(settingsRepo.value.saveTreeUri).firstOrNull()
            settingsRepo.lastPhotoUri = next?.uri?.toString()
            if (next != null) loadThumb(next.uri) else _ui.update { it.copy(thumb = null) }
        }
        ok
    }

    private fun postMessage(msg: String) {
        _ui.update { it.copy(message = msg) }
    }

    fun clearMessage() { _ui.update { it.copy(message = null) } }

    override fun onCleared() {
        saveQueue.close()
        camera.unbind()
    }

    companion object {
        private const val TAG = "LiteCam"
        private const val MAX_BURST = 30
        private const val MAX_PENDING_SAVES = 4
        private const val CAPTURE_TIMEOUT_MS = 10_000L

        val Factory = viewModelFactory {
            initializer { CameraViewModel(this[APPLICATION_KEY] as App) }
        }
    }
}
