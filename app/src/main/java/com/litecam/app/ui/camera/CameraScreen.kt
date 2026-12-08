package com.litecam.app.ui.camera

import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Rational
import android.view.View
import androidx.activity.ComponentActivity
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.LensManager
import com.litecam.app.filter.Filters
import com.litecam.app.filter.ScenePresets
import com.litecam.app.settings.CameraSettings
import com.litecam.app.settings.SceneMode
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    vm: CameraViewModel,
    onOpenSettings: () -> Unit,
    onOpenGallery: (android.net.Uri) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val s by vm.settings.collectAsStateWithLifecycle()
    val info by vm.camInfo.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val level by vm.level.collectAsStateWithLifecycle()

    // 開啟濾鏡時改用 TextureView（COMPATIBLE），才能對預覽即時套色；沒濾鏡時維持較快的 SurfaceView。
    val needsTexture = s.filterId != null
    val previewView = remember(needsTexture) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = if (needsTexture) PreviewView.ImplementationMode.COMPATIBLE
            else PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    // 預覽即時濾鏡（與成品照片使用同一組 ColorMatrix）
    LaunchedEffect(previewView, s.filterId, s.filterStrength) {
        val cm = s.filterId?.let { Filters.colorMatrix(it, s.filterStrength) }
        if (cm != null) {
            previewView.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        } else {
            previewView.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }
    var showFilters by remember { mutableStateOf(false) }
    LaunchedEffect(info.lockFailed) {
        if (info.lockFailed) vm.showMessage("此裝置不允許鎖定該鏡頭，已改回自動鏡頭")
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
        val fullRatio = remember(constraints.maxWidth, constraints.maxHeight) {
            Rational(constraints.maxWidth.coerceAtLeast(1), constraints.maxHeight.coerceAtLeast(1))
        }

        // 這些設定改變就重新綁定（閃光燈不需要，直接即時套用）
        LaunchedEffect(
            s.useFrontCamera, s.aspect, s.autoLensSwitch, s.selectedLensId,
            s.maxLongEdge, s.alsoSaveOriginal, fullRatio, previewView
        ) { vm.bind(activity, previewView, fullRatio) }

        // ---------- 預覽區 ----------
        val previewModifier = if (s.aspect == AspectMode.FULL) Modifier.fillMaxSize()
        else Modifier.statusBarsPadding().fillMaxWidth()
            .aspectRatio(s.aspect.num.toFloat() / s.aspect.den)

        Box(previewModifier.clipToBounds().background(Color.Black)) {
            key(previewView) { AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize()) }

            GridOverlay(s.grid, Modifier.fillMaxSize())
            if (s.levelEnabled) LevelOverlay(level, Modifier.fillMaxSize())

            // 手勢：點擊對焦、雙指縮放
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { off ->
                            focusPoint = off; focusTick++
                            vm.focusAt(off.x, off.y)
                        })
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
        }

        // ---------- 頂部列 ----------
        Row(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val sizeLabel = buildString {
                if (s.alsoSaveOriginal) append("原圖+") 
                append(if (s.targetSizeKb > 0) "≤${s.targetSizeKb}KB" else "不限大小")
                if (s.maxLongEdge > 0) append(" · ${s.maxLongEdge}px")
                if (ui.pendingSaves > 0) append(" · 處理中 ${ui.pendingSaves}")
            }
            Text(
                sizeLabel, color = Color.White, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            )
            Chip("⚙ 設定", onClick = onOpenSettings)
        }

        ui.message?.let {
            Text(
                it, color = Color.White, fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xCC000000)).padding(16.dp)
            )
        }

        // ---------- 底部控制區（單手可及）----------
        val gradient = if (s.aspect == AspectMode.FULL)
            Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000))))
        else Modifier
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(gradient)
                .navigationBarsPadding().padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 曝光滑桿（點擊對焦後短暫出現）
            if (ui.showExposure && info.evMax > info.evMin) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("EV", color = Accent, fontSize = 12.sp)
                    Slider(
                        value = info.evIndex.toFloat(),
                        onValueChange = { vm.setExposure(it.roundToInt()) },
                        valueRange = info.evMin.toFloat()..info.evMax.toFloat(),
                        steps = (info.evMax - info.evMin - 1).coerceAtLeast(0),
                        colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Text("%+.1f".format(info.evIndex * info.evStep), color = Color.White, fontSize = 12.sp)
                }
            }

            // 濾鏡 / 場景面板
            if (showFilters) {
                FilterPanel(
                    s = s,
                    onScene = { vm.setScene(it) },
                    onFilter = { vm.setFilter(it) },
                    onStrength = { vm.setFilterStrength(it) },
                )
            }

            // 縮放／鏡頭按鈕
            ZoomRow(vm = vm, autoSwitch = s.autoLensSwitch, front = s.useFrontCamera)

            // 快速設定列
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (info.hasFlash && !s.useFrontCamera) Chip(s.flash.label, s.flash != com.litecam.app.camera.FlashSetting.OFF) { vm.cycleFlash() }
                Chip(if (s.timerSec == 0) "⏱關" else "⏱${s.timerSec}秒", s.timerSec > 0) { vm.cycleTimer() }
                Chip(s.aspect.label) { vm.cycleAspect() }
                Chip("連拍", s.burst) { vm.toggleBurst() }
                Chip(
                    if (s.filterId == null) "🎨濾鏡" else "🎨${Filters.label(s.filterId)}",
                    s.filterId != null || showFilters
                ) { showFilters = !showFilters }
                if (info.lenses.size >= 2 && !s.useFrontCamera) {
                    Chip(if (s.autoLensSwitch) "自動鏡頭" else "鎖定鏡頭", !s.autoLensSwitch) {
                        vm.update { it.copy(autoLensSwitch = !it.autoLensSwitch) }
                    }
                }
            }

            // 主要操作列：縮圖／快門／翻轉（左手模式會左右鏡射）
            CompositionLocalProvider(
                LocalLayoutDirection provides if (s.leftHanded) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Thumbnail(ui.thumb) { vm.lastPhotoUri()?.let(onOpenGallery) }
                    ShutterButton(
                        burst = s.burst,
                        onTap = { vm.onShutter() },
                        onBurstStart = { vm.startBurst() },
                        onBurstStop = { vm.stopBurst() },
                    )
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(50)).background(Color(0x66FFFFFF))
                            .clickable { vm.toggleCamera() },
                        contentAlignment = Alignment.Center,
                    ) { Text("🔄", fontSize = 22.sp) }
                }
            }
        }
    }
}

@Composable
private fun ZoomRow(vm: CameraViewModel, autoSwitch: Boolean, front: Boolean) {
    val info by vm.camInfo.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    if (front) return

    val lockMode = !autoSwitch && info.lenses.size >= 2
    val presets: List<Pair<String, Float>> = if (info.lenses.isNotEmpty()) {
        info.lenses.map { it.label to it.zoomHint }
    } else {
        listOf(0.5f, 1f, 2f, 5f).filter { it >= info.minZoom - 0.05f && it <= info.maxZoom }
            .map { LensManager.formatZoom(it) to it }
    }
    if (presets.isEmpty()) return
    // 鎖定鏡頭時，ZoomState 是「該鏡頭自己的」倍率；乘上鏡頭倍率才是相對主鏡頭的實際倍率
    val shownScale = if (lockMode) info.lenses.firstOrNull { it.id == info.boundLensId }?.zoomHint ?: 1f else 1f

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        presets.forEach { (label, zoom) ->
            val active = if (lockMode) {
                val id = info.lenses.firstOrNull { it.zoomHint == zoom }?.id
                id != null && id == info.boundLensId
            } else abs(info.zoomRatio - zoom) < 0.08f
            Chip(label, active) {
                if (lockMode) info.lenses.firstOrNull { it.zoomHint == zoom }?.let { vm.selectLens(it.id) }
                else vm.setZoom(zoom)
            }
        }
        Text(
            "%.1f×".format(info.zoomRatio * shownScale), color = Color.White, fontSize = 12.sp,
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

@Composable
private fun Thumbnail(bitmap: android.graphics.Bitmap?, onClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x44FFFFFF)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(), contentDescription = "最近一張",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun ShutterButton(
    burst: Boolean,
    onTap: () -> Unit,
    onBurstStart: () -> Unit,
    onBurstStop: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Canvas(
        Modifier.size(84.dp).pointerInput(burst) {
            detectTapGestures(onPress = {
                pressed = true
                if (burst) {
                    onBurstStart(); tryAwaitRelease(); onBurstStop()
                } else {
                    val released = tryAwaitRelease()
                    if (released) onTap()
                }
                pressed = false
            })
        }
    ) {
        val r = size.minDimension / 2
        drawCircle(Color.White, radius = r - 2.dp.toPx(), style = Stroke(width = 4.dp.toPx()))
        drawCircle(
            if (burst) Accent else Color.White,
            radius = (r - 10.dp.toPx()) * if (pressed) 0.86f else 1f
        )
    }
}

@Composable
private fun FilterPanel(
    s: CameraSettings,
    onScene: (SceneMode) -> Unit,
    onFilter: (String?) -> Unit,
    onStrength: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 場景（預設濾鏡組合）
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SceneMode.values().forEach { m -> Chip(ScenePresets.label(m), s.sceneMode == m && (m == SceneMode.AUTO || s.filterId != null)) { onScene(m) } }
        }
        // 濾鏡
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("原色", s.filterId == null) { onFilter(null) }
            Filters.all.filter { !it.isScene }.forEach { f -> Chip(f.label, s.filterId == f.id) { onFilter(f.id) } }
        }
        // 強度
        if (s.filterId != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("強度", color = Accent, fontSize = 12.sp)
                Slider(
                    value = s.filterStrength,
                    onValueChange = onStrength,
                    colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text("${(s.filterStrength * 100).roundToInt()}%", color = Color.White, fontSize = 12.sp)
            }
        }
    }
}
