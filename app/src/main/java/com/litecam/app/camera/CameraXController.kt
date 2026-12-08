package com.litecam.app.camera

import android.content.Context
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.litecam.app.util.awaitOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(ExperimentalCamera2Interop::class)
class CameraXController(
    private val app: Context,
    private val liveEffects: LiveEffectProvider = NoLiveEffect,
) : CameraController {

    private val mainExecutor = ContextCompat.getMainExecutor(app)
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var previewRef: WeakReference<PreviewView>? = null

    private var zoomLive: LiveData<ZoomState>? = null
    private var zoomObserver: Observer<ZoomState>? = null

    private val _info = MutableStateFlow(CameraInfoState())
    override val info: StateFlow<CameraInfoState> = _info.asStateFlow()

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
        }
    }

    override fun prewarm() {
        ProcessCameraProvider.getInstance(app)   // 觸發 CameraX 背景初始化
    }

    private suspend fun provider(): ProcessCameraProvider =
        provider ?: ProcessCameraProvider.getInstance(app).awaitOn(app).also { provider = it }

    private class UseCases(val preview: Preview, val capture: ImageCapture, val group: UseCaseGroup)

    private fun buildUseCases(previewView: PreviewView, config: CameraConfig): UseCases {
        // 取像比例：4:3 或 16:9；1:1、全螢幕由 ViewPort 裁切
        val ratioStrategy = if (config.aspect.use169)
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        else
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

        val captureSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(ratioStrategy)
            .apply {
                if (config.targetLongEdge > 0) {
                    val l = config.targetLongEdge
                    val s = if (config.aspect.use169) l * 9 / 16 else l * 3 / 4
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

        val capture = ImageCapture.Builder()
            .setResolutionSelector(captureSelector)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(config.flash.toCaptureMode())
            .setJpegQuality(92)
            .build()

        val ratio = if (config.aspect == AspectMode.FULL) config.fullRatio
        else Rational(config.aspect.num, config.aspect.den)
        val viewPort = ViewPort.Builder(ratio, Surface.ROTATION_0)
            .setScaleType(ViewPort.FILL_CENTER)
            .build()

        val group = UseCaseGroup.Builder()
            .setViewPort(viewPort)
            .addUseCase(preview)
            .addUseCase(capture)
            .apply {
                if (config.useLutEffect) liveEffects.createEffect()?.let { addEffect(it) }
            }
            .build()
        return UseCases(preview, capture, group)
    }

    override suspend fun bind(owner: LifecycleOwner, previewView: PreviewView, config: CameraConfig) {
        val p = provider()
        previewRef = WeakReference(previewView)

        val backLenses = LensManager.listBackLenses(app, p.availableCameraInfos)
        val canPickLens = !config.front && !config.autoLensSwitch && backLenses.size >= 2
        val lens: LensOption? = if (canPickLens) {
            val wanted = config.lensId ?: LensManager.mainLensId(backLenses)
            backLenses.firstOrNull { it.id == wanted } ?: backLenses.firstOrNull()
        } else null

        // 依序嘗試：鎖定鏡頭的各種 selector，最後退回預設後鏡頭
        val selectors: List<CameraSelector> = when {
            config.front -> listOf(CameraSelector.DEFAULT_FRONT_CAMERA)
            lens != null -> LensManager.selectorsFor(lens) + CameraSelector.DEFAULT_BACK_CAMERA
            else -> listOf(CameraSelector.DEFAULT_BACK_CAMERA)
        }

        clearZoomObserver()
        var cam: Camera? = null
        var capture: ImageCapture? = null
        var usedIndex = -1
        for ((i, sel) in selectors.withIndex()) {
            val uc = buildUseCases(previewView, config)
            try {
                p.unbindAll()
                cam = p.bindToLifecycle(owner, sel, uc.group)
                capture = uc.capture
                usedIndex = i
                break
            } catch (e: Exception) {
                Log.w("LiteCam", "bind with selector #$i failed", e)
            }
        }
        val boundCam = cam ?: error("無法綁定相機")
        val lockFailed = lens != null && usedIndex == selectors.lastIndex

        this.camera = boundCam
        imageCapture = capture
        orientationListener.enable()

        boundCam.cameraControl.enableTorch(config.flash == FlashSetting.TORCH)

        val ev = boundCam.cameraInfo.exposureState
        _info.update {
            it.copy(
                evIndex = 0,
                evMin = if (ev.isExposureCompensationSupported) ev.exposureCompensationRange.lower else 0,
                evMax = if (ev.isExposureCompensationSupported) ev.exposureCompensationRange.upper else 0,
                evStep = ev.exposureCompensationStep.toFloat(),
                hasFlash = boundCam.cameraInfo.hasFlashUnit(),
                lenses = backLenses,
                boundLensId = if (lens != null && !lockFailed) lens.id else null,
                lockFailed = lockFailed,
            )
        }

        val live = boundCam.cameraInfo.zoomState
        val obs = Observer<ZoomState> { z ->
            _info.update { it.copy(zoomRatio = z.zoomRatio, minZoom = z.minZoomRatio, maxZoom = z.maxZoomRatio) }
        }
        zoomLive = live
        zoomObserver = obs
        live.observe(owner, obs)
    }

    private fun clearZoomObserver() {
        zoomObserver?.let { zoomLive?.removeObserver(it) }
        zoomLive = null
        zoomObserver = null
    }

    override fun unbind() {
        clearZoomObserver()
        orientationListener.disable()
        provider?.unbindAll()
        camera = null
        imageCapture = null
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

    override fun setExposureIndex(index: Int) {
        val i = _info.value
        val idx = index.coerceIn(i.evMin, i.evMax)
        camera?.cameraControl?.setExposureCompensationIndex(idx)
        _info.update { it.copy(evIndex = idx) }
    }

    override fun focusAt(x: Float, y: Float) {
        val pv = previewRef?.get() ?: return
        val cam = camera ?: return
        val point = pv.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    override suspend fun capture(): File {
        val ic = imageCapture ?: error("相機尚未就緒")
        val file = File.createTempFile("cap_", ".jpg", app.cacheDir)
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        return suspendCancellableCoroutine { cont ->
            ic.takePicture(options, mainExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    cont.resume(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    cont.resumeWithException(exception)
                }
            })
        }
    }

    private fun FlashSetting.toCaptureMode(): Int = when (this) {
        FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
        else -> ImageCapture.FLASH_MODE_OFF
    }
}
