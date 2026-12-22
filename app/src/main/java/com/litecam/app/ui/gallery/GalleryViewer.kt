package com.litecam.app.ui.gallery

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.util.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GalleryViewer(
    list: List<GalleryItem>,
    startIndex: Int,
    canOpenGrid: Boolean,
    onClose: () -> Unit,
    onOpenGrid: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onDelete: (GalleryItem) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(0, list.lastIndex)) { list.size }
    var zoomed by remember { mutableStateOf(false) }
    var showBars by remember { mutableStateOf(true) }
    var showDetails by remember { mutableStateOf(false) }

    val page = pagerState.currentPage.coerceIn(0, list.lastIndex)
    val current = list[page]
    LaunchedEffect(page) { onPageChanged(page) }
    BackHandler(enabled = showDetails) { showDetails = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !zoomed,
            beyondViewportPageCount = 1,
            key = { index -> list.getOrNull(index)?.uri?.toString() ?: index },
            modifier = Modifier.fillMaxSize(),
        ) { p ->
            ZoomableImage(
                uri = list[p].uri,
                isCurrent = (p == page),
                onZoomChanged = { zoomed = it },
                onTap = { showBars = !showBars },
                onSwipeUp = { showDetails = true },
                onSwipeDown = onClose,
            )
        }

        // ---- 上方：返回｜日期時間｜（縮圖總覽）----
        if (showBars) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent)))
                    .statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(formatDateTime(current.dateMs), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("${page + 1} / ${list.size}", color = Color(0xB3FFFFFF), fontSize = 12.sp)
                }
                if (canOpenGrid) {
                    IconButton(onClick = onOpenGrid) { Icon(Icons.Rounded.GridView, contentDescription = "縮圖總覽", tint = Color.White) }
                }
            }
        }

        // ---- 下方：縮圖列＋操作列（仿三星相簿）----
        if (showBars) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .navigationBarsPadding()
            ) {
                Filmstrip(list, page) { i -> scope.launch { pagerState.scrollToPage(i) } }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ViewerAction(Icons.Rounded.Edit, "編輯") { edit(context, current.uri) }
                    ViewerAction(Icons.Rounded.Share, "分享") { shareMany(context, listOf(current.uri)) }
                    ViewerAction(Icons.Rounded.Delete, "刪除") { onDelete(current) }
                    ViewerAction(Icons.Rounded.Info, "詳細資料") { showDetails = true }
                }
            }
        }

        if (showDetails) DetailsPanel(current) { showDetails = false }
    }
}

@Composable
private fun ViewerAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White)
        Text(label, color = Color.White, fontSize = 11.sp)
    }
}

@Composable
private fun Filmstrip(list: List<GalleryItem>, current: Int, onSelect: (Int) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(current) { listState.animateScrollToItem((current - 3).coerceAtLeast(0)) }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(60.dp),
    ) {
        items(list.size, key = { list[it].uri.toString() }) { i ->
            FilmThumb(list[i], selected = i == current) { onSelect(i) }
        }
    }
}

@Composable
@SuppressLint("ProduceStateDoesNotAssignValue")
private fun FilmThumb(item: GalleryItem, selected: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.uri) {
        this.value = withContext(Dispatchers.IO) { ImageLoader.loadCached(context, item.uri, 160)?.bitmap }
    }
    Box(
        Modifier.width(if (selected) 52.dp else 40.dp).height(if (selected) 60.dp else 52.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0x33FFFFFF))
            .then(if (selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
            .clickable(onClick = onClick),
    ) {
        bmp?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
@SuppressLint("ProduceStateDoesNotAssignValue")
private fun DetailsPanel(item: GalleryItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val dims by produceState<Pair<Int, Int>?>(null, item.uri) {
        this.value = withContext(Dispatchers.IO) { ImageLoader.readDimensions(context, item.uri) }
    }
    Box(
        Modifier.fillMaxSize().background(Color(0x66000000)).clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(Color(0xFF202124)).clickable(enabled = false) {}
                .navigationBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("詳細資料", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            DetailRow("檔名", item.name)
            DetailRow("日期", formatDateTime(item.dateMs))
            dims?.let { (w, h) -> DetailRow("解析度", "$w × $h（%.1f MP）".format(w * h / 1_000_000f)) }
            DetailRow("大小", formatSize(item.sizeBytes))
            if (item.folder.isNotEmpty()) DetailRow("位置", item.folder)
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("關閉") }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row {
        Text(label, color = Color(0xB3FFFFFF), fontSize = 13.sp, modifier = Modifier.width(64.dp))
        Text(value, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/**
 * 單張照片：雙指縮放、雙擊放大／還原、放大後單指拖曳平移、單擊切換介面；
 * 未放大時：單指橫向滑動交給 Pager 換頁，上滑 = 詳細資料，下滑 = 返回。
 */
@Composable
@SuppressLint("ProduceStateDoesNotAssignValue")
private fun ZoomableImage(
    uri: Uri,
    isCurrent: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onTap: () -> Unit,
    onSwipeUp: () -> Unit,
    onSwipeDown: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) {
        this.value = withContext(Dispatchers.IO) { ImageLoader.loadCached(context, uri, 2048)?.bitmap }
    }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragY by remember { mutableStateOf(0f) }
    var box by remember { mutableStateOf(IntSize.Zero) }

    val latestIsCurrent by rememberUpdatedState(isCurrent)
    LaunchedEffect(isCurrent, scale) { if (isCurrent) onZoomChanged(scale > 1f) }
    DisposableEffect(Unit) { onDispose { if (latestIsCurrent) onZoomChanged(false) } }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        // 兩指（縮放）或已放大（平移）才攔截；未放大的單指滑動不攔截，讓 Pager 換頁
                        if (pressed >= 2 || scale > 1f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            if (newScale > 1f) {
                                val maxX = box.width * (newScale - 1f) / 2f
                                val maxY = box.height * (newScale - 1f) / 2f
                                offset = Offset(
                                    (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            } else {
                                offset = Offset.Zero
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            // 未放大時的垂直滑動：下滑返回、上滑詳細資料
            .pointerInput(scale > 1f) {
                if (scale <= 1f) {
                    val threshold = 110.dp.toPx()
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onVerticalDrag = { change, dy -> total += dy; dragY = total; change.consume() },
                        onDragEnd = {
                            val t = total
                            total = 0f; dragY = 0f
                            if (t > threshold) onSwipeDown() else if (t < -threshold) onSwipeUp()
                        },
                        onDragCancel = { total = 0f; dragY = 0f },
                    )
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp == null) {
            CircularProgressIndicator(color = Color.White)
        } else {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y + dragY * 0.6f
                },
            )
        }
    }
}

private fun edit(context: Context, uri: Uri) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_EDIT).setDataAndType(uri, "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        )
    } catch (e: Exception) {
        Toast.makeText(context, "找不到可用的編輯程式", Toast.LENGTH_SHORT).show()
    }
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1024 * 1024) "%.2f MB".format(bytes / 1024f / 1024f) else "${bytes / 1024} KB"

private fun formatDateTime(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("M月d日 EEEE a h:mm", Locale.TRADITIONAL_CHINESE))
