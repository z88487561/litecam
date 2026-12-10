package com.litecam.app.ui.gallery

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.ui.camera.CameraViewModel
import com.litecam.app.util.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GalleryScreen(vm: CameraViewModel, onBack: () -> Unit) {
    var items by remember { mutableStateOf<List<GalleryItem>?>(null) }
    LaunchedEffect(Unit) { items = vm.loadGallery() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val list = items
        when {
            list == null -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            list.isEmpty() -> Text("還沒有照片", color = Color.White, modifier = Modifier.align(Alignment.Center))
            else -> GalleryPager(
                vm = vm,
                list = list,
                onBack = onBack,
                onDeleted = { gone -> items = list.filterNot { it.uri == gone.uri } },
            )
        }
        if (list.isNullOrEmpty()) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp),
            ) { Text("← 返回", color = Color.White) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryPager(
    vm: CameraViewModel,
    list: List<GalleryItem>,
    onBack: () -> Unit,
    onDeleted: (GalleryItem) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 一開始停在最新拍的那張（縮圖對應的照片），之後可左右滑動看其他張
    val start = remember {
        val last = vm.lastPhotoUri()
        list.indexOfFirst { it.uri == last }.takeIf { it >= 0 } ?: 0
    }
    val pagerState = rememberPagerState(initialPage = start) { list.size }
    var zoomed by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showBars by remember { mutableStateOf(true) }   // 點一下照片：隱藏／顯示上下列

    val current = list[pagerState.currentPage.coerceIn(0, list.lastIndex)]
    val dims by produceState<Pair<Int, Int>?>(null, current.uri) {
        value = withContext(Dispatchers.IO) {
            ImageLoader.loadOriented(context, current.uri, 64)?.let { it.width to it.height }
        }
    }

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !zoomed,
            beyondViewportPageCount = 1,                 // 預先載入前後各一張，滑動時不用等
            key = { index -> list.getOrNull(index)?.uri?.toString() ?: index },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            ZoomableImage(list[page].uri, onZoomChanged = { zoomed = it }, onTap = { showBars = !showBars })
        }

        // 上方資訊列
        if (showBars) Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0x66000000))
                .statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回", color = Color.White) }
                Text(
                    "${pagerState.currentPage.coerceIn(0, list.lastIndex) + 1} / ${list.size}",
                    color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
            }
            Text(
                buildString {
                    append(current.name)
                    dims?.let { append("　${it.first}×${it.second}") }
                    append("　${formatSize(current.sizeBytes)}")
                },
                color = Color(0xCCFFFFFF), fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, bottom = 2.dp)
            )
        }

        // 下方操作列
        if (showBars) Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x66000000))
                .navigationBarsPadding().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TextButton(onClick = { share(context, current.uri) }) { Text("分享", color = Color.White) }
            TextButton(onClick = { openExternal(context, current.uri) }) { Text("用其他 App 開啟", color = Color.White) }
            TextButton(onClick = { confirmDelete = true }) { Text("刪除", color = Color(0xFFFF8A80)) }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("刪除照片") },
            text = { Text("要刪除「${current.name}」嗎？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        if (vm.deletePhoto(current)) onDeleted(current)
                        else Toast.makeText(context, "無法刪除這張照片", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("刪除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

/** 單張照片：雙指縮放、雙擊放大／還原、放大後單指拖曳平移；單擊切換上下列。未放大時單指滑動交給換頁。 */
@Composable
private fun ZoomableImage(uri: Uri, onZoomChanged: (Boolean) -> Unit, onTap: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { ImageLoader.loadCached(context, uri, 2048)?.bitmap }
    }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(scale) { onZoomChanged(scale > 1f) }
    DisposableEffect(Unit) { onDispose { onZoomChanged(false) } }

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
                    translationX = offset.x; translationY = offset.y
                },
            )
        }
    }
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1024 * 1024) "%.2f MB".format(bytes / 1024f / 1024f) else "${bytes / 1024} KB"

private fun share(context: android.content.Context, uri: Uri) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null))
    }
}

private fun openExternal(context: android.content.Context, uri: Uri) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }
}
