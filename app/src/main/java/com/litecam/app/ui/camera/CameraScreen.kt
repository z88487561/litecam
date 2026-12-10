package com.litecam.app.ui.camera

import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Rational
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
import com.litecam.app.filter.LutRepository
import com.litecam.app.filter.ScenePresets
import com.litecam.app.settings.CameraSettings
import com.litecam.app.settings.SceneMode
import com.litecam.app.settings.TimelapseLimit
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    vm: CameraViewModel,
    onOpenSettings: () -> Unit,
    onOpenGallery: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val s by vm.settings.collectAsStateWithLifecycle()
    val info by vm.camInfo.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val level by vm.level.collectAsStateWithLifecycle()

    // 預覽一律用 TextureView（COMPATIBLE）：開關濾鏡只是改色彩參數，
    // 不必重建預覽、也不必重新綁定相機，所以切換時不會閃一下。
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
    var showFilters by remember { mutableStateOf(false) }
    var showLut by remember { mutableStateOf(false) }
    var showLutManager by remember { mutableStateOf(false) }
    var showTl by remember { mutableStateOf(false) }
    var blackout by remember { mutableStateOf(false) }

    // 縮時進行中：保持螢幕開啟
    val hostView = LocalView.current
    DisposableEffect(ui.tl.running) {
        hostView.keepScreenOn = ui.tl.running
        onDispose { hostView.keepScreenOn = false }
    }
    LaunchedEffect(ui.tl.running) { if (!ui.tl.running) blackout = false }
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
        val fullRatio = remember(constraints.maxWidth, constraints.maxHeight) {
            Rational(constraints.maxWidth.coerceAtLeast(1), constraints.maxHeight.coerceAtLeast(1))
        }

        // 這些設定改變就重新綁定（閃光燈不需要，直接即時套用）
        LaunchedEffect(
            s.useFrontCamera, s.aspect,
            s.maxLongEdge, s.alsoSaveOriginal, fullRatio, previewView, useLutKey, ui.rebindTick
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

        if (showLutManager) {
            LutManagerDialog(
                luts = ui.lutNames,
                onRename = { id, name -> vm.renameLut(id, name) },
                onDelete = { vm.deleteLut(it) },
                onDismiss = { showLutManager = false },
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
            // LUT 面板（獨立於濾鏡，可同時使用）
            if (showLut) {
                LutPanel(
                    s = s,
                    luts = ui.lutNames,
                    onSelect = { vm.setLut(it) },
                    onStrength = { vm.setLutStrength(it) },
                    onImport = { lutPicker.launch(arrayOf("*/*")) },
                    onManage = { showLutManager = true },
                )
            }

            // 縮時：設定面板／進行中狀態列
            if (showTl && !ui.tl.running) {
                TimelapsePanel(
                    s = s,
                    onUpdate = { vm.update(it) },
                    onStart = { showTl = false; vm.startTimelapse() },
                )
            }
            if (ui.tl.running) {
                TimelapseStatus(ui.tl, onStop = { vm.stopTimelapse() }, onBlack = { blackout = true })
            }

            // 縮放／鏡頭按鈕
            ZoomRow(vm = vm, front = s.useFrontCamera)

            // 快速設定列
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (info.hasFlash && !s.useFrontCamera) Chip(s.flash.label, s.flash != com.litecam.app.camera.FlashSetting.OFF) { vm.cycleFlash() }
                Chip(if (s.timerSec == 0) "⏱關" else "⏱${s.timerSec}秒", s.timerSec > 0) { vm.cycleTimer() }
                Chip(s.aspect.label) { vm.cycleAspect() }
                Chip("連拍", s.burst) { vm.toggleBurst() }
                Chip(
                    if (s.filterId == null) "🎨濾鏡" else "🎨${Filters.label(s.filterId)}",
                    s.filterId != null || showFilters
                ) { showFilters = !showFilters; if (showFilters) { showLut = false; showTl = false } }
                Chip(
                    if (s.lutId == null) "🎞LUT" else "🎞${Filters.label(s.lutId)}",
                    s.lutId != null || showLut
                ) { showLut = !showLut; if (showLut) { showFilters = false; showTl = false } }
                Chip(
                    if (ui.tl.running) "⏲縮時中" else "⏲縮時",
                    ui.tl.running || showTl
                ) { showTl = !showTl; if (showTl) { showFilters = false; showLut = false } }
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
                    Thumbnail(ui.thumb) { onOpenGallery() }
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

        // 黑屏省電（縮時中）：點一下喚醒
        if (blackout && ui.tl.running) {
            Box(
                Modifier.fillMaxSize().background(Color.Black)
                    .pointerInput(Unit) { detectTapGestures { blackout = false } },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "縮時中  ${ui.tl.taken}" + (if (ui.tl.total > 0) " / ${ui.tl.total}" else "") + " 張\n點一下螢幕喚醒",
                    color = Color(0x55FFFFFF), fontSize = 12.sp, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ZoomRow(vm: CameraViewModel, front: Boolean) {
    val info by vm.camInfo.collectAsStateWithLifecycle()
    if (front) return

    // 倍率按鈕 = 邏輯鏡頭的縮放倍率。把倍率拉到對應值，系統會自己切到該顆實體鏡頭（和原廠相機相同）。
    val presets: List<Float> = run {
        val optical = info.lenses.map { it.zoomHint }
        val base = if (optical.size >= 2) optical else listOf(1f, 2f, 5f)
        base.map { if (it < 1f) info.minZoom.coerceAtMost(1f) else it }   // 超廣角 = 裝置實際最小倍率（例如 0.6×）
            .filter { it >= info.minZoom - 0.01f && it <= info.maxZoom + 0.01f }
            .distinct()
    }
    if (presets.isEmpty()) return

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        presets.forEach { z ->
            Chip(LensManager.formatZoom(z), abs(info.zoomRatio - z) < 0.08f) { vm.setZoom(z) }
        }
        Text(
            "%.1f×".format(info.zoomRatio), color = Color.White, fontSize = 12.sp,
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
            SceneMode.values().forEach { m ->
                Chip(ScenePresets.label(m), s.sceneMode == m && (m == SceneMode.AUTO || s.filterId != null)) { onScene(m) }
            }
        }
        // 濾鏡
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("原色", s.filterId == null) { onFilter(null) }
            Filters.all.filter { !it.isScene }.forEach { f -> Chip(f.label, s.filterId == f.id) { onFilter(f.id) } }
        }
        if (s.filterId != null) StrengthRow(s.filterStrength, onStrength)
    }
}

@Composable
private fun LutPanel(
    s: CameraSettings,
    luts: List<String>,
    onSelect: (String?) -> Unit,
    onStrength: (Float) -> Unit,
    onImport: () -> Unit,
    onManage: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("無", s.lutId == null) { onSelect(null) }
            luts.forEach { name ->
                val id = LutRepository.PREFIX + name
                Chip(name, s.lutId == id) { onSelect(id) }
            }
            Chip("＋匯入") { onImport() }
            if (luts.isNotEmpty()) Chip("⚙管理") { onManage() }
        }
        if (s.lutId != null) StrengthRow(s.lutStrength, onStrength)
    }
}

@Composable
private fun StrengthRow(value: Float, onChange: (Float) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("強度", color = Accent, fontSize = 12.sp)
        Slider(
            value = value,
            onValueChange = onChange,
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text("${(value * 100).roundToInt()}%", color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun LutManagerDialog(
    luts: List<String>,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理 LUT") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (luts.isEmpty()) Text("尚未匯入任何 LUT")
                luts.forEach { name ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, modifier = Modifier.weight(1f))
                        TextButton(onClick = { renaming = name; newName = name }) { Text("改名") }
                        TextButton(onClick = { deleting = name }) { Text("刪除") }
                    }
                }
            }
        },
    )

    renaming?.let { old ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("重新命名") },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { onRename(LutRepository.PREFIX + old, newName); renaming = null }) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("刪除 LUT") },
            text = { Text("要刪除「$name」嗎？") },
            confirmButton = {
                TextButton(onClick = { onDelete(LutRepository.PREFIX + name); deleting = null }) { Text("刪除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

// ======================= 縮時（間隔攝影）=======================

private val INTERVAL_PRESETS = listOf(1, 2, 3, 5, 10, 15, 30, 60, 120, 300, 600, 1800)
private val COUNT_PRESETS = listOf(30, 60, 100, 200, 300, 500, 1000)
private val DURATION_PRESETS_MIN = listOf(5, 10, 30, 60, 120, 240, 480)

@Composable
private fun ScrollRow(label: String, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Accent, fontSize = 12.sp)
        content()
    }
}

@Composable
private fun TimelapsePanel(
    s: CameraSettings,
    onUpdate: ((CameraSettings) -> CameraSettings) -> Unit,
    onStart: () -> Unit,
) {
    var input by remember { mutableStateOf<String?>(null) }   // "interval" | "count" | "duration"
    val interval = s.tlIntervalSec.coerceAtLeast(1)

    val frames = when (s.tlLimit) {
        TimelapseLimit.COUNT -> s.tlCount
        TimelapseLimit.DURATION -> s.tlDurationMin * 60 / interval + 1
        TimelapseLimit.NONE -> 0
    }
    val totalSec = when (s.tlLimit) {
        TimelapseLimit.COUNT -> (s.tlCount - 1).coerceAtLeast(0).toLong() * interval
        TimelapseLimit.DURATION -> s.tlDurationMin * 60L
        TimelapseLimit.NONE -> 0L
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScrollRow("間隔") {
            INTERVAL_PRESETS.forEach { sec ->
                Chip(formatDuration(sec), interval == sec) { onUpdate { it.copy(tlIntervalSec = sec) } }
            }
            val custom = interval !in INTERVAL_PRESETS
            Chip(if (custom) "自訂：${formatDuration(interval)}" else "自訂…", custom) { input = "interval" }
        }
        ScrollRow("上限") {
            TimelapseLimit.values().forEach { l ->
                Chip(l.label, s.tlLimit == l) { onUpdate { it.copy(tlLimit = l) } }
            }
        }
        when (s.tlLimit) {
            TimelapseLimit.COUNT -> ScrollRow("張數") {
                COUNT_PRESETS.forEach { n -> Chip("$n", s.tlCount == n) { onUpdate { it.copy(tlCount = n) } } }
                val custom = s.tlCount !in COUNT_PRESETS
                Chip(if (custom) "自訂：${s.tlCount}" else "自訂…", custom) { input = "count" }
            }
            TimelapseLimit.DURATION -> ScrollRow("時間") {
                DURATION_PRESETS_MIN.forEach { m ->
                    Chip(formatDuration(m * 60), s.tlDurationMin == m) { onUpdate { it.copy(tlDurationMin = m) } }
                }
                val custom = s.tlDurationMin !in DURATION_PRESETS_MIN
                Chip(if (custom) "自訂：${formatDuration(s.tlDurationMin * 60)}" else "自訂…", custom) { input = "duration" }
            }
            TimelapseLimit.NONE -> Unit
        }

        Text(
            if (s.tlLimit == TimelapseLimit.NONE) "持續拍攝，直到手動停止"
            else "預計 $frames 張・約 ${formatDuration(totalSec)}" +
                (if (s.targetSizeKb > 0) "・約 ${frames.toLong() * s.targetSizeKb / 1024} MB" else ""),
            color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp)
        )
        if (s.tlLockParams) {
            Text(
                "開始後會鎖定曝光、白平衡與對焦，並關閉閃光燈；請保持螢幕開啟（建議接上電源）",
                color = Color(0xAAFFFFFF), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (s.tlLockParams) "🔒固定參數" else "🔓固定參數", s.tlLockParams) {
                onUpdate { it.copy(tlLockParams = !it.tlLockParams) }
            }
            Chip("▶ 開始縮時", true) { onStart() }
        }
    }

    when (input) {
        "interval" -> NumberInputDialog("拍攝間隔", "秒", interval, { v ->
            onUpdate { it.copy(tlIntervalSec = v.coerceIn(1, 86400)) }; input = null
        }) { input = null }
        "count" -> NumberInputDialog("拍攝張數", "張", s.tlCount, { v ->
            onUpdate { it.copy(tlCount = v.coerceIn(1, 100000)) }; input = null
        }) { input = null }
        "duration" -> NumberInputDialog("拍攝時間", "分鐘", s.tlDurationMin, { v ->
            onUpdate { it.copy(tlDurationMin = v.coerceIn(1, 14400)) }; input = null
        }) { input = null }
    }
}

@Composable
private fun NumberInputDialog(
    title: String,
    unit: String,
    initial: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(6) },
                singleLine = true,
                suffix = { Text(unit) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { text.toIntOrNull()?.takeIf { it > 0 }?.let(onConfirm) }) { Text("確定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun TimelapseStatus(tl: TimelapseState, onStop: () -> Unit, onBlack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp)).background(Color(0xCC000000)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "● 縮時拍攝中　${tl.taken}" + (if (tl.total > 0) " / ${tl.total}" else "") + " 張",
                color = Accent, fontSize = 14.sp
            )
            Text(
                "已過 ${formatClock(tl.elapsedMs)}　下一張 ${(tl.nextInMs + 999) / 1000} 秒後",
                color = Color(0xCCFFFFFF), fontSize = 12.sp
            )
        }
        Chip("黑屏省電") { onBlack() }
        Chip("■ 停止", true) { onStop() }
    }
}

private fun formatDuration(sec: Int): String = formatDuration(sec.toLong())

private fun formatDuration(sec: Long): String = when {
    sec < 60 -> "${sec}秒"
    sec < 3600 -> if (sec % 60 == 0L) "${sec / 60}分" else "${sec / 60}分${sec % 60}秒"
    else -> {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        if (m == 0L) "${h}小時" else "${h}小時${m}分"
    }
}

private fun formatClock(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
