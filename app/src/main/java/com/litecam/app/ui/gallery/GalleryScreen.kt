package com.litecam.app.ui.gallery

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.ui.camera.CameraViewModel
import kotlinx.coroutines.launch

/**
 * 內建相簿（互動參考三星相簿）：
 *  - 縮圖總覽：依日期分組；長按進入選取（可拖曳連續選取）；雙指縮放調整欄數
 *  - 檢視：左右滑動、雙指縮放、單擊隱藏介面、下滑返回、上滑看詳細資料、底部縮圖列
 *  - 多選分享／刪除
 * 從相機點縮圖進來時直接停在最新一張；按返回回到相機，按 ▦ 看縮圖總覽。
 */
@Composable
fun GalleryScreen(vm: CameraViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val initialCached = remember { vm.cachedGallery() }
    var items by remember { mutableStateOf<List<GalleryItem>?>(initialCached) }
    var viewerIndex by remember {
        mutableStateOf<Int?>(
            if (!initialCached.isNullOrEmpty()) {
                val last = vm.lastPhotoUri()
                initialCached.indexOfFirst { it.uri == last }.takeIf { it >= 0 } ?: 0
            } else null
        )
    }
    var openedDirectly by remember { mutableStateOf(viewerIndex != null) }
    var focusIndex by remember { mutableStateOf(viewerIndex ?: 0) }          // 回到總覽時要捲動到的照片
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }  // 已選的 uri 字串
    var confirmDelete by remember { mutableStateOf<List<GalleryItem>?>(null) }

    LaunchedEffect(Unit) {
        val prev = items
        val list = vm.loadGallery()
        items = list
        if (prev == null) {
            if (list.isNotEmpty()) {
                val last = vm.lastPhotoUri()
                val idx = list.indexOfFirst { it.uri == last }.takeIf { it >= 0 } ?: 0
                viewerIndex = idx
                focusIndex = idx
                openedDirectly = true
            }
        } else if (list.isEmpty()) {
            viewerIndex = null
            selecting = false
        } else if (viewerIndex != null) {
            val currentUri = prev.getOrNull(viewerIndex!!)?.uri
            val mapped = currentUri?.let { u -> list.indexOfFirst { it.uri == u }.takeIf { it >= 0 } }
            viewerIndex = mapped ?: viewerIndex!!.coerceIn(0, list.lastIndex)
        }
    }

    BackHandler(enabled = selecting || viewerIndex != null) {
        when {
            selecting -> { selecting = false; selected.clear() }
            viewerIndex != null -> if (openedDirectly) onBack() else viewerIndex = null
        }
    }

    fun deleteNow(targets: List<GalleryItem>) {
        scope.launch {
            val gone = mutableSetOf<String>()
            targets.forEach { if (vm.deletePhoto(it)) gone += it.uri.toString() }
            if (gone.size < targets.size) {
                Toast.makeText(context, "有 ${targets.size - gone.size} 張無法刪除", Toast.LENGTH_SHORT).show()
            }
            val remaining = items?.filterNot { it.uri.toString() in gone }.orEmpty()
            items = remaining
            selected.removeAll(gone)
            if (remaining.isEmpty()) { viewerIndex = null; selecting = false }
            else if (selected.isEmpty()) selecting = false
        }
    }

    val list = items
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            list.isEmpty() -> {
                Text("還沒有照片", modifier = Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onBackground)
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(8.dp)) { Text("← 返回") }
            }
            viewerIndex != null -> GalleryViewer(
                list = list,
                startIndex = viewerIndex!!,
                canOpenGrid = openedDirectly,
                onClose = { if (openedDirectly) onBack() else viewerIndex = null },
                onOpenGrid = { viewerIndex = null; openedDirectly = false },
                onPageChanged = { focusIndex = it },
                onDelete = { confirmDelete = listOf(it) },
            )
            else -> GalleryGridScreen(
                list = list,
                focusIndex = focusIndex,
                selecting = selecting,
                selected = selected,
                onSelectingChange = { on -> selecting = on; if (!on) selected.clear() },
                onBack = onBack,
                onOpen = { viewerIndex = it; focusIndex = it },
                onShare = { shareMany(context, list.filter { it.uri.toString() in selected }.map { it.uri }) },
                onDelete = { confirmDelete = list.filter { it.uri.toString() in selected } },
            )
        }
    }

    confirmDelete?.let { targets ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("刪除照片") },
            text = {
                Text(if (targets.size == 1) "要刪除「${targets[0].name}」嗎？" else "要刪除選取的 ${targets.size} 張照片嗎？")
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; deleteNow(targets) }) { Text("刪除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } },
        )
    }
}

internal fun shareMany(context: Context, uris: List<Uri>) {
    if (uris.isEmpty()) return
    runCatching {
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uris[0])
                clipData = ClipData.newRawUri("", uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                val cd = ClipData("", arrayOf("image/jpeg"), ClipData.Item(uris[0]))
                uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) }
                clipData = cd
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, null))
    }
}
