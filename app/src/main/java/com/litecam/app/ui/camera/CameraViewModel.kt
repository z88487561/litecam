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
import com.litecam.app.capture.AspectCropProcessor
import com.litecam.app.capture.FilterProcessor
import com.litecam.app.capture.LutProcessor
import com.litecam.app.capture.MirrorProcessor
import com.litecam.app.capture.NightStackMerger
import com.litecam.app.filter.LutRepository
import com.litecam.app.capture.OutputOptions
import com.litecam.app.capture.PhotoProcessor
import com.litecam.app.filter.Filters
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.util.ImageLoader
import com.litecam.app.filter.ScenePresets
import com.litecam.app.settings.SceneMode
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
    NIGHT("夜景"),
    LONG_EXPOSURE("長曝光"),
}

/** 間隔攝影狀態。total=0 表示不限張數。 */
data class TimelapseState(
    val running: Boolean = false,
    val taken: Int = 0,
    val total: Int = 0,
    val elapsedMs: Long = 0,
    val nextInMs: Long = 0,
)

data class CameraUiState(
    val previewReady: Boolean = false,
    val countdown: Int = 0,
    val showExposure: Boolean = false,
    val thumb: Bitmap? = null,
    val message: String? = null,
    val pendingSaves: Int = 0,
    val nightFramesRemaining: Int = 0,
    val longExposureRemainingSeconds: Int = 0,
    val lutNames: List<String> = emptyList(),
    /** 相機卡住／連續失敗時 +1，UI 會據此重新綁定相機。 */
    val rebindTick: Int = 0,
    /** 本次使用期間用過 LUT：GPU 管線保持掛著，之後在 LUT／無 LUT 間切換就不必重新綁定（避免閃一下）。 */
    val lutEffectAttached: Boolean = false,
    val tl: TimelapseState = TimelapseState(),
    val mode: CameraMode = CameraMode.PHOTO,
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

    private class SaveJob(
        val file: File,
        val settings: CameraSettings,
        val name: String?,
        val aspectRatio: Float?,
        val originalFile: File? = null,
    )
    private val saveQueue = Channel<SaveJob>(Channel.UNLIMITED)
    private var tlJob: Job? = null
    @Volatile private var tlStopReason: String? = null
    private val counter = AtomicInteger(0)
    private var countdownJob: Job? = null
    private val captureMutex = Mutex()          // 一次只讓一張照片在拍攝中，其餘排隊
    private var consecutiveFailures = 0
    private var burstJob: Job? = null
    private var exposureHideJob: Job? = null
    @Volatile private var inSettings = false
    @Volatile private var fullAspectRatio = 9f / 16f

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
            for (job in saveQueue) {
                runCatching { saveOne(job) }.onFailure {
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
            refreshThumbSuspend()
        }
    }

    suspend fun bind(owner: LifecycleOwner, pv: PreviewView, fullRatio: Rational) {
        setFullAspectRatio(fullRatio)
        val s = settingsRepo.value
        try {
            camera.bind(
                owner, pv,
                CameraConfig(
                    front = s.useFrontCamera,
                    aspect = AspectMode.R4_3,
                    fullRatio = Rational(3, 4),
                    // 鎖定鏡頭在 S25U 上無法可靠運作（實體鏡頭資料不正確），先一律使用自動切換
                    autoLensSwitch = true,
                    lensId = s.selectedLensId,
                    targetLongEdge = if (s.alsoSaveOriginal) 0 else s.maxLongEdge,
                    flash = if (s.useFrontCamera && s.flash == FlashSetting.TORCH) FlashSetting.OFF else s.flash,
                    useLutEffect = s.lutId != null || _ui.value.lutEffectAttached,
                )
            )
            // 縮時中若相機被重新綁定（例如自救），重新套用鎖定
            if (_ui.value.tl.running && s.tlLockParams) camera.setCaptureLock(true)
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            postMessage("相機啟動失敗")
        }
    }

    fun setFullAspectRatio(ratio: Rational) {
        val value = ratio.numerator.toFloat() / ratio.denominator.toFloat()
        if (value.isFinite() && value > 0f) fullAspectRatio = value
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
        val next = steps[(steps.indexOf(cur).coerceAtLeast(0) + 1) % steps.size]
        update { it.copy(timerSec = next) }
        postMessage(if (next == 0) "倒數已關閉" else "已設定 $next 秒倒數")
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
    fun setMode(m: CameraMode) {
        if (_ui.value.tl.running) return
        if (m != _ui.value.mode) stopBurst()
        if (m == CameraMode.LONG_EXPOSURE &&
            (!camInfo.value.manualSensorSupported ||
                camInfo.value.minExposureTimeNs > 1_000_000_000L ||
                camInfo.value.maxExposureTimeNs < 1_000_000_000L)
        ) {
            postMessage("此鏡頭不支援 1 秒以上的手動曝光")
            return
        }
        _ui.update { it.copy(mode = m) }
    }

    fun onShutter() {
        // 縮時模式：快門鍵 = 開始／停止
        if (_ui.value.mode == CameraMode.TIMELAPSE) {
            if (_ui.value.tl.running) stopTimelapse() else startTimelapse()
            return
        }
        if (_ui.value.tl.running) return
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

    private fun captureAspectRatio(s: CameraSettings): Float? = when (s.aspect) {
        AspectMode.R4_3 -> null
        AspectMode.R16_9 -> 9f / 16f
        AspectMode.R1_1 -> 1f
        AspectMode.FULL -> fullAspectRatio
    }

    /** 拍照請求獨立成自己的協程：不會被倒數取消牽連；多個請求依序排隊。 */
    private fun requestCapture() {
        viewModelScope.launch {
            captureMutex.withLock {
                when (_ui.value.mode) {
                    CameraMode.PHOTO -> captureOnce()
                    CameraMode.NIGHT -> captureNightSequence()
                    CameraMode.LONG_EXPOSURE -> captureManualExposure()
                    CameraMode.TIMELAPSE -> Unit
                }
            }
        }
    }

    fun startBurst() {
        if (_ui.value.tl.running || _ui.value.mode != CameraMode.PHOTO) return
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
    private suspend fun captureOnce(name: String? = null, silent: Boolean = false): Boolean {
        val s = settingsRepo.value
        if (!silent) c.sound.playShutter(s.shutterSound, s.shutterVolume)
        try {
            val tmp = withTimeout(CAPTURE_TIMEOUT_MS) { camera.capture() }
            consecutiveFailures = 0
            enqueueSave(tmp, s, name, captureAspectRatio(s))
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
        originalFile: File? = null,
    ) {
        _ui.update { it.copy(pendingSaves = it.pendingSaves + 1) }
        val result = saveQueue.trySend(SaveJob(file, settings, name, aspectRatio, originalFile))
        if (result.isFailure) {
            file.delete()
            if (originalFile != null && originalFile != file) originalFile.delete()
            _ui.update { it.copy(pendingSaves = (it.pendingSaves - 1).coerceAtLeast(0)) }
            throw result.exceptionOrNull() ?: IllegalStateException("存檔佇列已關閉")
        }
    }

    private suspend fun captureNightSequence() {
        val s = settingsRepo.value
        val frames = mutableListOf<File>()
        var mergedFile: File? = null
        var retainedOriginal: File? = null
        try {
            camera.setFlash(FlashSetting.OFF)
            camera.setCaptureLock(true)
            delay(300)
            c.sound.playShutter(s.shutterSound, s.shutterVolume)
            repeat(NIGHT_FRAME_COUNT) { index ->
                _ui.update { it.copy(nightFramesRemaining = NIGHT_FRAME_COUNT - index) }
                if (index > 0) c.sound.playTick(s.shutterVolume)
                frames += withTimeout(CAPTURE_TIMEOUT_MS) { camera.capture() }
            }
            val mergeLongEdge = if (s.maxLongEdge > 0) minOf(s.maxLongEdge, NIGHT_MAX_LONG_EDGE)
            else NIGHT_MAX_LONG_EDGE
            val output = withContext(Dispatchers.Default) {
                NightStackMerger.merge(frames, mergeLongEdge, app.cacheDir)
            }
            mergedFile = output
            retainedOriginal = if (s.alsoSaveOriginal) frames.firstOrNull() else null
            enqueueSave(output, s, null, captureAspectRatio(s), retainedOriginal)
            mergedFile = null
            postMessage("夜景完成：已合成 $NIGHT_FRAME_COUNT 張，請保持手機穩定")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "night capture failed", e)
            postMessage("夜景拍攝失敗：${e.message}")
        } finally {
            withContext(NonCancellable) {
                camera.setCaptureLock(false)
                camera.setFlash(settingsRepo.value.flash)
                _ui.update { it.copy(nightFramesRemaining = 0) }
            }
            mergedFile?.delete()
            frames.filterNot { it == retainedOriginal }.forEach { it.delete() }
        }
    }

    private suspend fun captureManualExposure() {
        val s = settingsRepo.value
        val info = camInfo.value
        if (!info.manualSensorSupported) {
            postMessage("此鏡頭不支援手動曝光")
            return
        }
        if (info.minExposureTimeNs > 1_000_000_000L || info.maxExposureTimeNs < 1_000_000_000L) {
            postMessage("此鏡頭不支援 1 秒以上的手動曝光")
            return
        }
        val requestedNs = s.longExposureSec.coerceIn(1, 30) * 1_000_000_000L
        val exposureNs = requestedNs.coerceIn(info.minExposureTimeNs, info.maxExposureTimeNs)
        val exposureMs = (exposureNs + 999_999L) / 1_000_000L
        var progressJob: Job? = null
        try {
            camera.setFlash(FlashSetting.OFF)
            camera.setManualExposure(exposureNs, s.longExposureIso)
            c.sound.playShutter(s.shutterSound, s.shutterVolume)
            val deadline = SystemClock.elapsedRealtime() + exposureMs
            progressJob = viewModelScope.launch {
                while (isActive) {
                    val remaining = ((deadline - SystemClock.elapsedRealtime() + 999L) / 1000L)
                        .coerceAtLeast(0L).toInt()
                    _ui.update { it.copy(longExposureRemainingSeconds = remaining) }
                    if (remaining == 0) break
                    delay(200)
                }
            }
            val tmp = withTimeout(exposureMs + LONG_EXPOSURE_TIMEOUT_MARGIN_MS) { camera.capture() }
            enqueueSave(tmp, s, null, captureAspectRatio(s))
            postMessage("長曝光完成")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "long exposure failed", e)
            postMessage("長曝光失敗：${e.message}")
        } finally {
            progressJob?.cancel()
            withContext(NonCancellable) {
                try {
                    camera.clearManualExposure()
                } catch (e: Exception) {
                    Log.e(TAG, "failed to restore auto exposure", e)
                    postMessage("無法恢復自動曝光")
                }
                camera.setFlash(settingsRepo.value.flash)
                _ui.update { it.copy(longExposureRemainingSeconds = 0) }
            }
        }
    }

    // ---------- 間隔攝影（縮時）----------
    fun startTimelapse() {
        if (tlJob?.isActive == true) return
        countdownJob?.cancel(); burstJob?.cancel()
        val s = settingsRepo.value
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
                            captureOnce(name = "TL_${stamp}_${"%04d".format(n + 1)}", silent = true)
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
                    camera.setFlash(settingsRepo.value.flash)
                    _ui.update { it.copy(tl = TimelapseState()) }
                }
                val why = tlStopReason ?: reason
                tlStopReason = null
                postMessage("縮時結束：共 $n 張" + if (why.isNotEmpty()) "（$why）" else "")
            }
        }
    }

    fun stopTimelapse() { tlJob?.cancel() }

    /** App 離開前景（相機會被系統停掉）：停止縮時。 */
    fun onAppStopped() {
        if (_ui.value.tl.running) {
            tlStopReason = "App 離開前景"
            tlJob?.cancel()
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
        if (_ui.value.tl.running) return true     // 縮時中吃掉音量鍵，避免誤觸（要停止請按畫面上的停止）
        val s = settingsRepo.value
        return when (s.volumeKey) {
            VolumeKeyAction.OFF -> false
            VolumeKeyAction.ZOOM -> { zoomBy(if (up) 1.08f else 0.93f); true }
            VolumeKeyAction.SHUTTER -> {
                if (repeat == 0) {
                    if (s.burst && _ui.value.mode == CameraMode.PHOTO) startBurst() else onShutter()
                }
                true
            }
        }
    }

    fun onVolumeKeyUp(): Boolean {
        if (inSettings) return false
        val s = settingsRepo.value
        if (s.volumeKey == VolumeKeyAction.OFF) return false
        if (s.volumeKey == VolumeKeyAction.SHUTTER && s.burst && _ui.value.mode == CameraMode.PHOTO) stopBurst()
        return true
    }

    // ---------- 存檔 ----------
    private suspend fun saveOne(job: SaveJob) {
        val tmp = job.file
        val s = job.settings
        val name = job.name ?: run {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            "LC_${stamp}_${"%03d".format(counter.incrementAndGet() % 1000)}"
        }
        try {
            val notices = mutableListOf<String>()
            if (s.alsoSaveOriginal) {
                try {
                    val originalFile = job.originalFile ?: tmp
                    val original = c.saver.save(originalFile.readBytes(), "${name}_orig.jpg", s.saveTreeUri)
                    if (original.usedFallback) notices += "原圖已改存至 Pictures/LiteCam"
                } catch (e: Exception) {
                    Log.e(TAG, "original photo save failed", e)
                    notices += "原圖存檔失敗"
                }
            }
            // 套用「拍攝當下」的濾鏡設定（存檔排隊期間改設定也不會影響這張）
            val perShot: List<PhotoProcessor> = buildList {
                job.aspectRatio?.let { add(AspectCropProcessor(it)) }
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
            val saved = c.saver.save(bytes, "$name.jpg", s.saveTreeUri)
            settingsRepo.lastPhotoUri = saved.uri.toString()
            loadThumb(saved.uri)
            if (saved.usedFallback) notices += "照片已改存至 Pictures/LiteCam"
            if (notices.isNotEmpty()) postMessage(notices.distinct().joinToString("；"))
        } finally {
            tmp.delete()
            job.originalFile?.takeIf { it != tmp }?.delete()
        }
    }

    // ---------- 縮圖 / 相簿 ----------
    fun lastPhotoUri(): Uri? = settingsRepo.lastPhotoUri?.let(Uri::parse)

    /** 回到前景時呼叫：縮圖指向的照片若已被刪除（例如在系統相簿），改成最新的一張或清空。 */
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
        private const val LONG_EXPOSURE_TIMEOUT_MARGIN_MS = 15_000L
        private const val NIGHT_FRAME_COUNT = 3
        private const val NIGHT_MAX_LONG_EDGE = 1280

        val Factory = viewModelFactory {
            initializer { CameraViewModel(this[APPLICATION_KEY] as App) }
        }
    }
}
