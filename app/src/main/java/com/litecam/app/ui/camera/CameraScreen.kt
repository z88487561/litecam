package com.litecam.app.ui.camera

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Rational
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.automirrored.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.FlashSetting
import com.litecam.app.camera.LensManager
import com.litecam.app.filter.Filters
import com.litecam.app.settings.CameraSettings
import com.litecam.app.settings.GridMode
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private val RecordRed = Color(0xFFEA4335)

private val LandscapePanelWidth = 300.dp

@Composable
fun CameraScreen(
    vm: CameraViewModel,
    onOpenSettings: () -> Unit,
    onOpenGallery: () -> Unit,
    onLongPressGallery: () -> Unit,
    onRequestVideo: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val s by vm.settings.collectAsStateWithLifecycle()
    val info by vm.camInfo.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val level by vm.level.collectAsStateWithLifecycle()
    val group by vm.group.collectAsStateWithLifecycle()

    // 預覽一律用 TextureView（COMPATIBLE）：開關濾鏡只是改色彩參數，不必重建預覽或重新綁定相機。
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    // GPU（LUT）管線：用過一次後保持掛著，之後在 LUT／無 LUT 間切換不必重新綁定
    val useLutKey = s.lutId != null || ui.lutEffectAttached

    // 內建濾鏡（ColorMatrix）：用過一次後圖層保持掛著，只換顏色參數
    var layerReady by remember { mutableStateOf(false) }
    LaunchedEffect(previewView, s.filterId, s.filterStrength) {
        val cm = s.filterId?.let { Filters.colorMatrix(it, s.filterStrength) }
        if (cm != null) {
            layerReady = true
            previewView.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        } else if (layerReady) {
            previewView.setLayerType(View.LAYER_TYPE_HARDWARE, Paint())
        } else {
            previewView.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    var showQuick by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var showLut by remember { mutableStateOf(false) }
    var showLutManager by remember { mutableStateOf(false) }
    var showTlPanel by remember { mutableStateOf(true) }
    var showLePanel by remember { mutableStateOf(true) }
    var blackout by remember { mutableStateOf(false) }

    // 縮時／長曝光進行中：保持螢幕開啟
    val keepAwake = ui.tl.running || ui.le.running
    val screenOn = keepAwake || ui.videoRecording
    val hostView = LocalView.current
    DisposableEffect(screenOn) {
        hostView.keepScreenOn = screenOn
        onDispose { hostView.keepScreenOn = false }
    }
    LaunchedEffect(keepAwake) { if (!keepAwake) blackout = false }
    // 「黑屏省電」：OLED 顯示黑色並把亮度壓到最低
    DisposableEffect(blackout) {
        val lp = activity.window.attributes
        lp.screenBrightness = if (blackout) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        activity.window.attributes = lp
        onDispose {
            val l2 = activity.window.attributes
            l2.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            activity.window.attributes = l2
        }
    }
    val lutPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importLut(uri)
    }

    // 第一幀出現 → 通知 ViewModel（收起 splash、背景暖機）
    DisposableEffect(previewView) {
        val obs = Observer<PreviewView.StreamState> { st ->
            if (st == PreviewView.StreamState.STREAMING) vm.onPreviewStreaming()
        }
        previewView.previewStreamState.observe(activity, obs)
        onDispose { previewView.previewStreamState.removeObserver(obs) }
    }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusTick by remember { mutableStateOf(0) }
    LaunchedEffect(focusTick) { if (focusTick > 0) { delay(1200); focusPoint = null } }
    LaunchedEffect(ui.message) { if (ui.message != null) { delay(2200); vm.clearMessage() } }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val isLandscape = constraints.maxWidth > constraints.maxHeight
        val fullRatio = remember(constraints.maxWidth, constraints.maxHeight) {
            Rational(constraints.maxWidth.coerceAtLeast(1), constraints.maxHeight.coerceAtLeast(1))
        }

        LaunchedEffect(fullRatio) { vm.setFullAspectRatio(fullRatio) }

        val videoMode = ui.mode == CameraMode.VIDEO
        // 比例改變只裁切預覽與成品，不重新綁定相機。
        // 「同時保留原圖」「畫質優先」只在相機模式有作用：進出相機模式時要重新綁定相機套用（只在這兩項有開時才會觸發）
        val photoExtras = ui.mode == CameraMode.PHOTO && (s.alsoSaveOriginal || s.qualityFirst)
        LaunchedEffect(
            s.useFrontCamera, s.maxLongEdge, s.alsoSaveOriginal, s.qualityFirst, s.videoSizePreset,
            s.videoMaxLongEdge, photoExtras, previewView,
            s.videoFps, videoMode, s.videoAspect, s.videoHevc, useLutKey, ui.rebindTick
        ) { vm.bind(activity, previewView, fullRatio) }

        val aspect = if (videoMode) s.videoAspect else s.aspect
        val full = aspect == AspectMode.FULL

        // ---------- 預覽 ----------
        // 橫式：右側保留控制欄寬度，預覽以「高度」為準置中，避免撐出螢幕
        val previewArea = if (isLandscape && !full) {
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(end = LandscapePanelWidth)
        } else Modifier.fillMaxSize()
        val previewModifier = if (full) Modifier.fillMaxSize()
        else if (isLandscape) {
            Modifier.aspectRatio(aspect.den.toFloat() / aspect.num, matchHeightConstraintsFirst = true)
        } else {
            val widthToHeight = aspect.num.toFloat() / aspect.den
            Modifier.statusBarsPadding().padding(top = 56.dp, start = 8.dp, end = 8.dp).fillMaxWidth()
                .aspectRatio(widthToHeight)
        }

        Box(previewArea, contentAlignment = if (isLandscape) Alignment.Center else Alignment.TopCenter) {
            Box(previewModifier.clip(RectangleShape).background(Color.Black)) {
                key(previewView) { AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize()) }

                // 疊圖對位：固定的參考照片半透明疊在取景畫面上。
                // 前鏡頭預覽是鏡像的；若成品不鏡像，參考圖要翻轉才會和預覽對齊。
                ui.ghost?.let { g ->
                    val flip = s.useFrontCamera && !s.frontMirror
                    Image(
                        bitmap = g.asImageBitmap(), contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alpha = when (ui.ghostLevel) { 1 -> 0.3f; 2 -> 0.5f; else -> 0.7f },
                        modifier = Modifier.fillMaxSize().scale(scaleX = if (flip) -1f else 1f, scaleY = 1f),
                    )
                }

                GridOverlay(s.grid, Modifier.fillMaxSize())
                if (s.levelEnabled) LevelOverlay(level, Modifier.fillMaxSize())

                // 手勢：點擊對焦、長按鎖定 AE/AF、雙指縮放
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { off ->
                                    showQuick = false
                                    focusPoint = off; focusTick++
                                    vm.focusAt(off.x, off.y)
                                },
                                onLongPress = { off ->
                                    showQuick = false
                                    focusPoint = off; focusTick++
                                    vm.lockAeAfAt(off.x, off.y)
                                },
                            )
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) vm.zoomBy(zoom) }
                        }
                )

                focusPoint?.let { FocusRing(it) }

                if (ui.countdown > 0) {
                    Text(
                        "${ui.countdown}", color = Color.White, fontSize = 96.sp,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                // 輸出設定（左上角小標籤）：影片模式顯示錄影設定
                val sizeLabel = if (videoMode) buildString {
                    // 鏡頭不支援所選解析度時，顯示實際退回的解析度
                    val want = s.videoMaxLongEdge
                    val heights = info.videoHeights
                    val h = if (heights.isEmpty() || want in heights) want
                    else heights.filter { it < want }.maxOrNull() ?: heights.minOrNull() ?: want
                    append(if (h == 2160) "4K" else "${h}p")
                    if (h == 2160 && s.videoAspect != AspectMode.R16_9) append("(2880×2160)")
                    append("・${s.videoAspect.label}・${info.videoFpsActive}fps")
                    append(if (info.videoHevcActive) "・H.265" else "・H.264")
                    append("・碼率${s.videoSizePreset.label}")
                    if (ui.pendingSaves > 0) append("・處理中 ${ui.pendingSaves}")
                } else buildString {
                    if (s.alsoSaveOriginal) append("原圖+")
                    append(if (s.targetSizeKb > 0) "~${s.targetSizeKb}KB" else "不限大小")
                    if (s.maxLongEdge > 0) append("・${s.maxLongEdge}px")
                    if (s.photoFormat != com.litecam.app.settings.PhotoFormat.JPEG) append("・${s.photoFormat.label}")
                    if (ui.pendingSaves > 0) append("・處理中 ${ui.pendingSaves}")
                }
                Column(
                    Modifier.align(Alignment.TopStart)
                        .then(if (full) Modifier.statusBarsPadding().padding(top = 60.dp, start = 10.dp) else Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp, top = if (isLandscape) 56.dp else 10.dp)),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    InfoChip(sizeLabel)
                    if (ui.aeAfLocked) {
                        Text(
                            "AE/AF 已鎖定 ✕", color = OnAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Accent)
                                .clickable { vm.unlockAeAf() }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    if (s.groupFolders && ui.mode == CameraMode.PHOTO) {
                        val label = group.folder.ifEmpty { "今日第 1 組" }
                        InfoChip("$label・${group.shots} 張")
                    }
                    if (ui.ghostLevel > 0) InfoChip("疊圖 ${listOf(0, 30, 50, 70)[ui.ghostLevel]}%")
                    if (s.watermarkEnabled) InfoChip("浮水印")
                    if (s.screenMode) InfoChip("螢幕模式")
                }
            }
        }

        // ---------- 頂部列：閃光燈｜快速設定｜設定 ----------
        Row(
            Modifier.align(Alignment.TopCenter).statusBarsPadding()
                .then(if (isLandscape) Modifier.navigationBarsPadding().padding(end = LandscapePanelWidth) else Modifier)
                .fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (info.hasFlash && !s.useFrontCamera) {
                CircleIconButton(flashIcon(s.flash), "閃光燈", active = s.flash != FlashSetting.OFF) { vm.cycleFlash() }
            } else {
                Spacer(Modifier.size(44.dp))
            }
            CircleIconButton(
                if (showQuick) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                "快速設定", active = showQuick,
            ) { showQuick = !showQuick }
            CircleIconButton(Icons.Rounded.Settings, "設定") { onOpenSettings() }
        }

        // ---------- 錄影時間 ----------
        if (ui.videoRecording) {
            var elapsedMs by remember { mutableStateOf(0L) }
            LaunchedEffect(ui.videoPaused) {
                if (ui.videoPaused) return@LaunchedEffect
                var last = android.os.SystemClock.elapsedRealtime()
                while (true) {
                    delay(250)
                    val now = android.os.SystemClock.elapsedRealtime()
                    elapsedMs += now - last
                    last = now
                }
            }
            val seconds = elapsedMs / 1000
            val h = seconds / 3600
            val mmss = "%02d:%02d".format(seconds / 60 % 60, seconds % 60)
            Text(
                (if (ui.videoPaused) "⏸ " else "● ") + (if (h > 0) "$h:$mmss" else mmss),
                color = Color.White, fontSize = 16.sp,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .then(if (isLandscape) Modifier.navigationBarsPadding().padding(end = LandscapePanelWidth) else Modifier)
                    .padding(top = 62.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (ui.videoPaused) Color(0xCC616161) else Color(0xCCD32F2F))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        // ---------- 快速設定面板 ----------
        AnimatedVisibility(
            visible = showQuick,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                .then(if (isLandscape) Modifier.navigationBarsPadding().padding(end = LandscapePanelWidth) else Modifier)
                .padding(top = 60.dp, start = 12.dp, end = 12.dp),
        ) {
            QuickPanel(
                s = if (videoMode) s.copy(aspect = s.videoAspect) else s,
                hasFlash = info.hasFlash && !s.useFrontCamera,
                photoMode = ui.mode == CameraMode.PHOTO,
                vm = vm,
                ghostLevel = ui.ghostLevel,
                onFilters = { showFilters = !showFilters; showLut = false; showQuick = false },
                onLut = { showLut = !showLut; showFilters = false; showQuick = false },
            )
        }

        ui.message?.let {
            Text(
                it, color = Color.White, fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xCC000000)).padding(16.dp)
            )
        }

        if (showLutManager) {
            LutManagerDialog(
                luts = ui.lutNames,
                onRename = { id, name -> vm.renameLut(id, name) },
                onDelete = { vm.deleteLut(it) },
                onDismiss = { showLutManager = false },
            )
        }

        // ---------- 底部：曝光／面板／模式列／快門列 ----------
        // 9:16 或全螢幕時，取景框會延伸到底部控制欄後面，所以一律加一層漸層讓文字和按鈕看得清楚
        // （4:3、1:1 時底下本來就是黑色，漸層看不出來）
        val gradient = Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000))))
        val controlsModifier = if (isLandscape) {
            Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                .background(Color(0xAA000000)).navigationBarsPadding().width(LandscapePanelWidth)
                .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 8.dp)
        } else {
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(gradient)
                .navigationBarsPadding().padding(bottom = 8.dp)
        }
        Column(
            controlsModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, if (isLandscape) Alignment.CenterVertically else Alignment.Top),
        ) {
            // 縮放按鈕固定放在底部控制欄最上面（模式列正上方）：
            // 不論哪種比例都和模式列、快門列在同一個 Column 裡依序排列，不會互相重疊
            ZoomPill(vm, Modifier)
            // 曝光滑桿（點擊對焦後短暫出現）
            if (ui.showExposure && info.evMax > info.evMin) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.WbSunny, contentDescription = "曝光", tint = Color.White, modifier = Modifier.size(20.dp))
                    Slider(
                        value = info.evIndex.toFloat(),
                        onValueChange = { vm.setExposure(it.roundToInt()) },
                        valueRange = info.evMin.toFloat()..info.evMax.toFloat(),
                        steps = (info.evMax - info.evMin - 1).coerceAtLeast(0),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Text("%+.1f".format(info.evIndex * info.evStep), color = Color.White, fontSize = 12.sp)
                }
            }

            if (showFilters) {
                PanelCard {
                    FilterPanel(
                        s = s,
                        onScene = { vm.setScene(it) },
                        onFilter = { vm.setFilter(it) },
                        onStrength = { vm.setFilterStrength(it) },
                    )
                }
            }
            if (showLut) {
                PanelCard {
                    LutPanel(
                        s = s,
                        luts = ui.lutNames,
                        onSelect = { vm.setLut(it) },
                        onStrength = { vm.setLutStrength(it) },
                        onImport = { lutPicker.launch(arrayOf("*/*")) },
                        onManage = { showLutManager = true },
                    )
                }
            }

            // 縮時模式：設定摘要（點開展開）／進行中狀態列
            if (ui.mode == CameraMode.TIMELAPSE) {
                if (ui.tl.running) {
                    TimelapseStatus(ui.tl, onStop = { vm.stopTimelapse() }, onBlack = { blackout = true })
                } else {
                    TimelapseSummary(s, showTlPanel) { showTlPanel = !showTlPanel }
                    if (showTlPanel) {
                        PanelCard { TimelapsePanel(s = s, onUpdate = { vm.update(it) }) }
                    }
                }
            }

            // 長曝光模式：星軌／消除移動物
            if (ui.mode == CameraMode.LONG_EXPOSURE) {
                if (ui.le.running || ui.le.processing) {
                    LongExposureStatus(ui.le, onStop = { vm.stopLongExposure() }, onBlack = { blackout = true })
                } else {
                    LongExposureSummary(s, showLePanel) { showLePanel = !showLePanel }
                    if (showLePanel) {
                        PanelCard { LongExposurePanel(s = s, onUpdate = { vm.update(it) }) }
                    }
                }
            }

            ModeCarousel(ui.mode, enabled = !ui.busyRecording) { vm.setMode(it) }

            // 縮圖｜快門｜翻轉（左手模式會左右鏡射）
            CompositionLocalProvider(
                LocalLayoutDirection provides if (s.leftHanded) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (isLandscape) 4.dp else 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        Thumbnail(ui.thumb, onClick = onOpenGallery, onLongClick = onLongPressGallery)
                    }
                    ShutterButton(
                        mode = ui.mode,
                        running = ui.tl.running || ui.le.running || ui.videoRecording,
                        burst = s.burst && s.timerSec == 0 && ui.mode == CameraMode.PHOTO,
                        timerSec = s.timerSec,
                        countdown = ui.countdown,
                        onTap = {
                            if (ui.mode == CameraMode.VIDEO && !ui.videoRecording) onRequestVideo()
                            else vm.onShutter()
                        },
                        onBurstStart = { vm.startBurst() },
                        onBurstStop = { vm.stopBurst() },
                    )
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(if (isLandscape) 4.dp else 8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.groupFolders && ui.mode == CameraMode.PHOTO) {
                            NextGroupButton(group.shots) { vm.nextGroup() }
                        }
                        if (ui.videoRecording) {
                            CircleIconButton(
                                if (ui.videoPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                if (ui.videoPaused) "繼續錄影" else "暫停錄影",
                                size = 48.dp,
                                active = ui.videoPaused,
                            ) { vm.toggleVideoPause() }
                        } else {
                            CircleIconButton(Icons.Rounded.Cameraswitch, "切換鏡頭", size = 48.dp) { vm.toggleCamera() }
                        }
                    }
                }
            }
        }

        // 黑屏省電（縮時／長曝光中）：點一下喚醒
        if (blackout && keepAwake) {
            val statusText = if (ui.tl.running) {
                "縮時中  ${ui.tl.taken}" + (if (ui.tl.total > 0) " / ${ui.tl.total}" else "") + " 張"
            } else {
                "${ui.le.mode.label}  ${ui.le.taken}" + (if (ui.le.total > 0) " / ${ui.le.total}" else "") + " 張"
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black)
                    .pointerInput(Unit) { detectTapGestures { blackout = false } },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "$statusText\n點一下螢幕喚醒",
                    color = Color(0x55FFFFFF), fontSize = 12.sp, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

// ======================= 元件 =======================

private fun flashIcon(f: FlashSetting) = when (f) {
    FlashSetting.OFF -> Icons.Rounded.FlashOff
    FlashSetting.AUTO -> Icons.Rounded.FlashAuto
    FlashSetting.ON -> Icons.Rounded.FlashOn
    FlashSetting.TORCH -> Icons.Rounded.FlashlightOn
}

private fun flashText(f: FlashSetting) = when (f) {
    FlashSetting.OFF -> "閃光燈關"
    FlashSetting.AUTO -> "自動"
    FlashSetting.ON -> "閃光燈開"
    FlashSetting.TORCH -> "常亮"
}

@Composable
private fun QuickPanel(
    s: CameraSettings,
    hasFlash: Boolean,
    photoMode: Boolean,
    vm: CameraViewModel,
    ghostLevel: Int,
    onFilters: () -> Unit,
    onLut: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Scrim).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            val m = Modifier.weight(1f)
            if (hasFlash) QuickTile(flashIcon(s.flash), flashText(s.flash), s.flash != FlashSetting.OFF, m, dimmed = !photoMode) { vm.cycleFlash() }
            else Spacer(m)
            QuickTile(
                if (s.timerSec == 0) Icons.Rounded.TimerOff else Icons.Rounded.Timer,
                if (s.timerSec == 0) "倒數關" else "${s.timerSec} 秒倒數", s.timerSec > 0, m
            ) { vm.cycleTimer() }
            QuickTile(Icons.Rounded.AspectRatio, s.aspect.label, false, m) { vm.cycleAspect() }
            QuickTile(Icons.Rounded.BurstMode, "連拍", s.burst, m, dimmed = !photoMode) { vm.toggleBurst() }
        }
        Row(Modifier.fillMaxWidth()) {
            val m = Modifier.weight(1f)
            QuickTile(
                if (s.grid == GridMode.OFF) Icons.Rounded.GridOff else Icons.Rounded.GridOn,
                if (s.grid == GridMode.OFF) "輔助線" else s.grid.label, s.grid != GridMode.OFF, m
            ) {
                val all = GridMode.values()
                vm.update { it.copy(grid = all[(it.grid.ordinal + 1) % all.size]) }
            }
            QuickTile(Icons.Rounded.Straighten, "水平儀", s.levelEnabled, m) {
                vm.update { it.copy(levelEnabled = !it.levelEnabled) }
            }
            QuickTile(Icons.Rounded.Palette, if (s.filterId == null) "濾鏡" else Filters.label(s.filterId), s.filterId != null, m) { onFilters() }
            QuickTile(Icons.Rounded.Tune, if (s.lutId == null) "LUT" else Filters.label(s.lutId), s.lutId != null, m) { onLut() }
        }
        Row(Modifier.fillMaxWidth()) {
            val m = Modifier.weight(1f)
            QuickTile(
                Icons.Rounded.Layers,
                if (ghostLevel == 0) "疊圖" else "疊圖 ${listOf(0, 30, 50, 70)[ghostLevel]}%",
                ghostLevel > 0, m
            ) { vm.cycleGhost() }
            QuickTile(Icons.AutoMirrored.Rounded.BrandingWatermark, "浮水印", s.watermarkEnabled, m) {
                vm.update { it.copy(watermarkEnabled = !it.watermarkEnabled) }
            }
            QuickTile(Icons.Rounded.Folder, "分組", s.groupFolders, m) {
                vm.update { it.copy(groupFolders = !it.groupFolders) }
            }
            QuickTile(Icons.Rounded.DesktopWindows, "螢幕", s.screenMode, m) {
                vm.update { it.copy(screenMode = !it.screenMode) }
            }
        }
    }
}

@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(20.dp)).background(Scrim).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** 取景框下方的縮放按鈕：目前倍率那顆放大並顯示「×」，其餘只顯示數字（仿 Google 相機）。 */
@Composable
private fun ZoomPill(vm: CameraViewModel, modifier: Modifier) {
    val info by vm.camInfo.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    if (s.useFrontCamera) return

    // 倍率按鈕 = 邏輯鏡頭的縮放倍率；拉到對應值，系統會自己切到該顆實體鏡頭
    val presets: List<Float> = run {
        val optical = info.lenses.map { it.zoomHint }
        val base = if (optical.size >= 2) optical else listOf(1f, 2f, 5f)
        base.map { if (it < 1f) info.minZoom.coerceAtMost(1f) else it }
            .filter { it >= info.minZoom - 0.01f && it <= info.maxZoom + 0.01f }
            .distinct()
    }
    if (presets.isEmpty()) return
    val anyActive = presets.any { abs(info.zoomRatio - it) < 0.08f }

    Row(
        modifier.clip(RoundedCornerShape(50)).background(Scrim).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        presets.forEach { z ->
            val active = abs(info.zoomRatio - z) < 0.08f
            Box(
                Modifier.size(if (active) 42.dp else 36.dp).clip(CircleShape)
                    .background(if (active) Accent else Color.Transparent)
                    .clickable { vm.setZoom(z) },
                contentAlignment = Alignment.Center,
            ) {
                val label = LensManager.formatZoom(z)
                Text(
                    if (active) label else label.removeSuffix("×"),
                    color = if (active) OnAccent else Color.White,
                    fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
        if (!anyActive) {
            Box(
                Modifier.height(42.dp).clip(RoundedCornerShape(50)).background(Accent).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("%.1f×".format(info.zoomRatio), color = OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** 模式列：目前的模式以淡藍色膠囊標示（之後可加入人像、文件、證件照…）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModeCarousel(mode: CameraMode, enabled: Boolean, onSelect: (CameraMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CameraMode.values().forEach { m ->
            val sel = m == mode
            val intoView = remember { BringIntoViewRequester() }
            LaunchedEffect(sel) { if (sel) intoView.bringIntoView() }
            Text(
                m.label,
                maxLines = 1,
                softWrap = false,
                color = if (sel) OnAccent else Color(0xCCFFFFFF),
                fontSize = 14.sp,
                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.bringIntoViewRequester(intoView).padding(horizontal = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (sel) Accent else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(m) }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun InfoChip(text: String) {
    Text(
        text, color = Color.White, fontSize = 11.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Scrim).padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/** 快門旁的「下一組」：這組有照片時亮起並顯示張數；點下去後，下一張照片會存進新的資料夾。 */
@Composable
private fun NextGroupButton(shots: Int, onClick: () -> Unit) {
    val active = shots > 0
    Column(
        Modifier.size(48.dp).clip(CircleShape).background(if (active) Accent else Scrim).clickable(onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("下一組", color = if (active) OnAccent else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        if (active) Text("$shots 張", color = OnAccent, fontSize = 9.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(bitmap: Bitmap?, onClick: () -> Unit, onLongClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(Color(0x44FFFFFF))
            .border(2.dp, Color.White, CircleShape).combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(), contentDescription = "相簿",
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(Icons.Rounded.PhotoLibrary, contentDescription = "相簿", tint = Color.White, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun ShutterButton(
    mode: CameraMode,
    running: Boolean,
    burst: Boolean,
    timerSec: Int,
    countdown: Int,
    onTap: () -> Unit,
    onBurstStart: () -> Unit,
    onBurstStop: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.size(84.dp).pointerInput(burst, mode) {
            detectTapGestures(
                onTap = {
                    if (!burst) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTap()
                    }
                },
                onPress = {
                    try {
                        pressed = true
                        if (burst) {
                            onBurstStart()
                            try {
                                tryAwaitRelease()
                            } finally {
                                onBurstStop()
                            }
                        } else {
                            tryAwaitRelease()
                        }
                    } finally {
                        pressed = false
                    }
                }
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(Color.White, radius = r - 2.dp.toPx(), style = Stroke(width = 4.dp.toPx()))
            if ((mode == CameraMode.TIMELAPSE || mode == CameraMode.LONG_EXPOSURE || mode == CameraMode.VIDEO) && running) {
                val side = r * 0.9f
                drawRoundRect(
                    RecordRed,
                    topLeft = Offset(center.x - side / 2, center.y - side / 2),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                )
            } else {
                val inner = (r - 10.dp.toPx()) * if (pressed) 0.86f else 1f
                drawCircle(
                    when {
                        burst -> Accent
                        mode == CameraMode.TIMELAPSE || mode == CameraMode.LONG_EXPOSURE || mode == CameraMode.VIDEO -> RecordRed
                        else -> Color.White
                    },
                    radius = inner,
                )
            }
        }
        // 倒數設定與倒數數字：三種模式都顯示（縮時／長曝光進行中不顯示，因為停止時不倒數）
        val showTimerBadge = if (mode == CameraMode.PHOTO) !burst else (mode != CameraMode.VIDEO && !running)
        if (showTimerBadge && (countdown > 0 || timerSec > 0)) {
            Text(
                text = if (countdown > 0) countdown.toString() else "${timerSec}s",
                color = if (mode == CameraMode.PHOTO) Color.Black else Color.White,
                fontSize = if (countdown > 0) 20.sp else 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
