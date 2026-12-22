@file:Suppress("OPT_IN_USAGE")

package com.litecam.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.annotation.SuppressLint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.OrientationEventListener
import android.hardware.display.DisplayManager
import android.view.Display
import android.util.Range
import android.view.Surface
import androidx.camera.core.AspectRatio
import androidx.camera.core.DynamicRange
import androidx.camera.video.FallbackStrategy
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.VideoRecordEvent
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.litecam.app.util.awaitOn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(ExperimentalCamera2Interop::class)
@SuppressLint("UnsafeOptInUsageError")
class CameraXController(
    private val app: Context,
    private val liveEffects: LiveEffectProvider = NoLiveEffect,
) : CameraController {

    private val mainExecutor = ContextCompat.getMainExecutor(app)
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var videoFile: File? = null
    private var videoStoppedCallback: ((File?) -> Unit)? = null
    private var previewRef: WeakReference<PreviewView>? = null

    private var zoomLive: LiveData<ZoomState>? = null
    private var zoomObserver: Observer<ZoomState>? = null
    private var boundOwner: LifecycleOwner? = null
    private val orientationLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            if (imageCapture != null) orientationListener.enable()
        }

        override fun onStop(owner: LifecycleOwner) {
            orientationListener.disable()
        }
    }

    @Volatile private var lastTapFocusAt = 0L
    @Volatile private var aeAfLocked = false

    private val _info = MutableStateFlow(CameraInfoState())
    override val info: StateFlow<CameraInfoState> = _info.asStateFlow()

    // 鏡頭倍率清單（0.6×/1×/3×/5×）：上次的結果存在 SharedPreferences，啟動時直接用，
    // 不在啟動路徑上列舉相機（Samsung 上列舉很慢）。
    private val lensPrefs = app.getSharedPreferences("litecam_lens", Context.MODE_PRIVATE)

    init {
        val cached = lensPrefs.getString("hints", null)
            ?.split(",")?.mapNotNull { it.toFloatOrNull() }.orEmpty()
        if (cached.size >= 2) {
            _info.value = CameraInfoState(lenses = cached.map { LensOption("", it, LensManager.formatZoom(it)) })
        }
    }

    private val orientationListener = object : OrientationEventListener(app) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            val rotation = when {
                orientation >= 315 || orientation < 45 -> Surface.ROTATION_0
                orientation < 135 -> Surface.ROTATION_270
                orientation < 225 -> Surface.ROTATION_180
                else -> Surface.ROTATION_90
            }
            imageCapture?.targetRotation = rotation   // 讓橫拍的 EXIF 方向正確（App 本身鎖直向）
            videoCapture?.targetRotation = rotation   // 橫向錄影方向
        }
    }

    override fun prewarm() {
        ProcessCameraProvider.getInstance(app)   // 觸發 CameraX 背景初始化
    }

    private suspend fun provider(): ProcessCameraProvider =
        provider ?: ProcessCameraProvider.getInstance(app).awaitOn(app).also { provider = it }

    private class UseCases(val preview: Preview, val capture: ImageCapture, val video: VideoCapture<Recorder>, val group: UseCaseGroup, val hevc: Boolean)

    /** 這顆相機有沒有「高品質」降噪／邊緣強化模式（沒有就不要設，避免拍照請求被拒絕）。 */
    private fun supportsHighQualityProcessing(p: ProcessCameraProvider, selector: CameraSelector): Pair<Boolean, Boolean> {
        val info = runCatching { selector.filter(p.availableCameraInfos).firstOrNull() }.getOrNull()
            ?: return false to false
        val c2 = Camera2CameraInfo.from(info)
        val noise = c2.getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
            ?.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true
        val edge = c2.getCameraCharacteristic(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
            ?.contains(CaptureRequest.EDGE_MODE_HIGH_QUALITY) == true
        return noise to edge
    }

    private fun buildUseCases(
        previewView: PreviewView,
        config: CameraConfig,
        highQualityNoise: Boolean,
        highQualityEdge: Boolean,
    ): UseCases {
        // 相機固定以 4:3 綁定；預覽容器和輸出照片各自裁切比例，避免切比例時重啟串流。
        val ratioStrategy = if (config.videoMode && config.video16x9) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

        val captureSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(ratioStrategy)
            .apply {
                if (config.targetLongEdge > 0) {
                    val l = config.targetLongEdge
                    val s = l * 3 / 4
                    setResolutionStrategy(
                        ResolutionStrategy(
                            Size(l, s),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                }
            }
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratioStrategy).build())
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }

        val captureBuilder = ImageCapture.Builder()
            .setResolutionSelector(captureSelector)
            .setCaptureMode(
                if (config.qualityFirst) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            )
            .setFlashMode(config.flash.toCaptureMode())
            .setJpegQuality(config.jpegQuality.coerceIn(1, 100))
        if (config.qualityFirst) {
            // 只加在「拍照」請求上（Camera2Interop.Extender 掛在 ImageCapture 上），預覽幀率不受影響；
            // 也不會被 setCaptureLock 的 clearCaptureRequestOptions() 清掉。
            val ext = Camera2Interop.Extender(captureBuilder)
            if (highQualityNoise) ext.setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
            if (highQualityEdge) ext.setCaptureRequestOption(
                CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY
            )
        }
        val capture = captureBuilder.build()
        val quality = when (config.videoMaxLongEdge) {
            720 -> Quality.HD
            2160 -> Quality.UHD
            else -> Quality.FHD
        }
        // 碼率（Mbps，30fps）決定檔案大小；60fps 乘 1.5
        val mbps = when (config.videoMaxLongEdge) {
            720 -> intArrayOf(4, 7, 10)
            2160 -> intArrayOf(25, 40, 55)
            else -> intArrayOf(8, 14, 20)
        }[config.videoSizePreset.ordinal]
        // 4K 沒有原生 4:3 錄影尺寸（要求 4:3 會被退回較低畫質）：
        // 改錄 16:9（3840x2160），再由 ViewPort 裁成 2880x2160。
        val crop4k = config.videoMaxLongEdge == 2160 && !config.video16x9
        val useHevc = config.videoHevc &&
            runCatching { Recorder.getSupportedVideoMimeTypes().contains(MediaFormat.MIMETYPE_VIDEO_HEVC) }.getOrDefault(false)
        // 裁切後畫素只剩 3/4，碼率等比例降低
        val baseBitRate = mbps * (if (crop4k) 750_000 else 1_000_000) * (if (config.videoFps == 60) 3 else 2) / 2
        val targetBitRate = if (useHevc) baseBitRate / 2 else baseBitRate
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality)))
            .setAspectRatio(if (config.video16x9 || crop4k) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3)
            .setTargetVideoEncodingBitRate(targetBitRate)
            .apply { if (useHevc) setVideoMimeType(MediaFormat.MIMETYPE_VIDEO_HEVC) }
            .build()
        val video = VideoCapture.Builder(recorder)
            .setTargetFrameRate(Range(config.videoFps, config.videoFps))
            .build()

        // ViewPort 固定 4:3（依畫面方向），不讀 previewView 寬高：
        // 旋轉後重新綁定時 View 可能還沒排版（寬高為 0），會被裁成 1:1。
        val rotation = previewView.display?.rotation
            ?: app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            ?: Surface.ROTATION_0
        val sideways = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val viewPort = ViewPort.Builder(run {
            val wide = config.videoMode && config.video16x9
            val long = if (wide) 16 else 4
            val short = if (wide) 9 else 3
            if (sideways) Rational(long, short) else Rational(short, long)
        }, rotation)
            .setScaleType(ViewPort.FILL_CENTER)
            .build()

        val group = UseCaseGroup.Builder()
            .setViewPort(viewPort)
            .addUseCase(preview)
            .addUseCase(capture)
            .apply {
                // 只在影片模式綁定錄影，避免高解析度／60fps 影響拍照模式
                if (config.videoMode) addUseCase(video)
                if (config.useLutEffect) liveEffects.createEffect()?.let { addEffect(it) }
            }
            .build()
        return UseCases(preview, capture, video, group, useHevc)
    }

    override suspend fun bind(owner: LifecycleOwner, previewView: PreviewView, config: CameraConfig) {
        val p = provider()
        previewRef = WeakReference(previewView)

        // 鎖定鏡頭已停用：一律使用預設前／後鏡頭（邏輯鏡頭，由系統依縮放倍率自動切換）
        val selector = if (config.front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val (hqNoise, hqEdge) = if (config.qualityFirst) supportsHighQualityProcessing(p, selector) else (false to false)
        val uc = buildUseCases(previewView, config, hqNoise, hqEdge)

        clearZoomObserver()
        boundOwner?.lifecycle?.removeObserver(orientationLifecycleObserver)
        p.unbindAll()
        val cam = try {
            p.bindToLifecycle(owner, selector, uc.group)
        } catch (e: Exception) {
            if (config.videoMode && config.videoHevc) {
                // 此鏡頭／組合不支援硬體 HEVC：自動退回 H.264（並恢復完整碼率）
                return bind(owner, previewView, config.copy(videoHevc = false))
            }
            if (!config.videoMode || config.videoFps == 30) throw e
            // 這顆鏡頭的組合不支援 60fps：退回 30fps
            return bind(owner, previewView, config.copy(videoFps = 30))
        }
        camera = cam
        imageCapture = uc.capture
        videoCapture = if (config.videoMode) uc.video else null
        boundOwner = owner
        // config 是退回後實際成功的組合
        _info.update { it.copy(videoFpsActive = config.videoFps, videoHevcActive = uc.hevc) }
        owner.lifecycle.addObserver(orientationLifecycleObserver)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) orientationListener.enable()

        cam.cameraControl.enableTorch(config.flash == FlashSetting.TORCH)

        val ev = cam.cameraInfo.exposureState
        _info.update {
            it.copy(
                evIndex = 0,
                evMin = if (ev.isExposureCompensationSupported) ev.exposureCompensationRange.lower else 0,
                evMax = if (ev.isExposureCompensationSupported) ev.exposureCompensationRange.upper else 0,
                evStep = ev.exposureCompensationStep.toFloat(),
                hasFlash = cam.cameraInfo.hasFlashUnit(),
                videoHeights = Recorder.getVideoCapabilities(cam.cameraInfo)
                    .getSupportedQualities(DynamicRange.SDR)
                    .mapNotNull { q -> when (q) { Quality.HD -> 720; Quality.FHD -> 1080; Quality.UHD -> 2160; else -> null } },
                has60Fps = cam.cameraInfo.supportedFrameRateRanges.any { r -> r.upper >= 60 },
            )
        }

        val live = cam.cameraInfo.zoomState
        val obs = Observer<ZoomState> { z ->
            _info.update { it.copy(zoomRatio = z.zoomRatio, minZoom = z.minZoomRatio, maxZoom = z.maxZoomRatio) }
        }
        zoomLive = live
        zoomObserver = obs
        live.observe(owner, obs)
    }

    override fun refreshLenses() {
        val lenses = runCatching { LensManager.listBackLenses(app) }.getOrDefault(emptyList())
        if (lenses.size < 2) return
        lensPrefs.edit().putString("hints", lenses.joinToString(",") { it.zoomHint.toString() }).apply()
        _info.update { it.copy(lenses = lenses) }
    }

    private fun clearZoomObserver() {
        zoomObserver?.let { zoomLive?.removeObserver(it) }
        zoomLive = null
        zoomObserver = null
    }

    override fun unbind() {
        clearZoomObserver()
        boundOwner?.lifecycle?.removeObserver(orientationLifecycleObserver)
        boundOwner = null
        orientationListener.disable()
        aeAfLocked = false
        provider?.unbindAll()
        camera = null
        imageCapture = null
        videoCapture = null
        recording?.stop()
        recording = null
        videoStoppedCallback?.let { cb ->
            videoStoppedCallback = null
            cb(null)
        }
    }

    override fun setFlash(mode: FlashSetting) {
        imageCapture?.flashMode = mode.toCaptureMode()
        camera?.cameraControl?.enableTorch(mode == FlashSetting.TORCH)
    }

    override fun setZoomRatio(ratio: Float) {
        val i = _info.value
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(i.minZoom, i.maxZoom))
    }

    override fun zoomBy(factor: Float) {
        setZoomRatio(_info.value.zoomRatio * factor)
    }

    override fun setLut(lut: com.litecam.app.filter.Lut3D?, strength: Float) {
        liveEffects.update(lut, strength)
    }

    override fun setCaptureLock(locked: Boolean) {
        val cam = camera ?: return
        val c2 = Camera2CameraControl.from(cam.cameraControl)
        if (locked) {
            c2.addCaptureRequestOptions(
                CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
                    // AUTO 模式只有被觸發才會對焦 → 等於把目前的對焦位置固定住
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    .build()
            )
        } else {
            c2.clearCaptureRequestOptions()
        }
    }

    override fun setExposureIndex(index: Int) {
        val i = _info.value
        val idx = index.coerceIn(i.evMin, i.evMax)
        camera?.cameraControl?.setExposureCompensationIndex(idx)
        _info.update { it.copy(evIndex = idx) }
    }

    override fun focusAt(x: Float, y: Float) {
        val pv = previewRef?.get() ?: return
        val cam = camera ?: return
        aeAfLocked = false
        val point = pv.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        cam.cameraControl.startFocusAndMetering(action)
        lastTapFocusAt = SystemClock.elapsedRealtime()
    }

    override fun lockAeAfAt(x: Float, y: Float) {
        val pv = previewRef?.get() ?: return
        val cam = camera ?: return
        val point = pv.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).disableAutoCancel().build()
        cam.cameraControl.startFocusAndMetering(action)
        aeAfLocked = true
        lastTapFocusAt = SystemClock.elapsedRealtime()
    }

    override fun unlockAeAf() {
        aeAfLocked = false
        lastTapFocusAt = 0L
        camera?.cameraControl?.cancelFocusAndMetering()
    }

    override suspend fun focusBeforeCapture(timeoutMs: Long) {
        val pv = previewRef?.get() ?: return
        val cam = camera ?: return
        if (aeAfLocked || SystemClock.elapsedRealtime() - lastTapFocusAt < TAP_FOCUS_HOLD_MS) return   // 保留使用者鎖定或點選的對焦點
        if (pv.width <= 0 || pv.height <= 0) return
        val point = pv.meteringPointFactory.createPoint(pv.width / 2f, pv.height / 2f)
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(2, TimeUnit.SECONDS).build()
        try {
            // 逾時就直接拍，不讓快門卡住
            withTimeoutOrNull(timeoutMs) { cam.cameraControl.startFocusAndMetering(action).awaitOn(app) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("CameraXController", "focus before capture failed", e)
        }
    }

    override suspend fun capture(): File {
        val ic = imageCapture ?: error("相機尚未就緒")
        val file = File.createTempFile("cap_", ".jpg", app.cacheDir)
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        return suspendCancellableCoroutine { cont ->
            ic.takePicture(options, mainExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    if (cont.isActive) cont.resume(file) else file.delete()   // 已逾時／取消：不要留下暫存檔
                }

                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    if (cont.isActive) cont.resumeWithException(exception)
                }
            })
        }
    }

    override fun startVideo(file: File, audioEnabled: Boolean): Boolean {
        val vc = videoCapture ?: return false
        if (recording != null) return false
        videoFile = file
        return try {
            val recorder = vc.output
            var pending = recorder.prepareRecording(app, FileOutputOptions.Builder(file).build())
            if (audioEnabled &&
                androidx.core.content.ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                pending = pending.withAudioEnabled()
            }
            recording = pending.start(mainExecutor) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    val callback = videoStoppedCallback
                    videoStoppedCallback = null
                    recording = null
                    if (event.error != VideoRecordEvent.Finalize.ERROR_NONE) {
                        file.delete()
                        callback?.invoke(null)
                    } else {
                        callback?.invoke(file)
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e("CameraXController", "video start failed", e)
            videoFile = null
            false
        }
    }

    override fun pauseVideo(): Boolean {
        val r = recording ?: return false
        r.pause()
        return true
    }

    override fun resumeVideo(): Boolean {
        val r = recording ?: return false
        r.resume()
        return true
    }

    override fun stopVideo(onStopped: (File?) -> Unit) {
        val r = recording
        if (r == null) {
            onStopped(null)
            return
        }
        videoStoppedCallback = onStopped
        r.stop()
    }

    private companion object {
        const val TAP_FOCUS_HOLD_MS = 3_000L
    }

    private fun FlashSetting.toCaptureMode(): Int = when (this) {
        FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
        else -> ImageCapture.FLASH_MODE_OFF
    }
}
