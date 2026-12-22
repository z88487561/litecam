package com.litecam.app.ui.gallery

import android.annotation.SuppressLint
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.withFrameNanos
import com.litecam.app.gallery.GalleryItem
import com.litecam.app.ui.camera.Accent
import com.litecam.app.util.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private sealed interface GridRow {
    class Header(val key: String, val label: String, val indices: List<Int>) : GridRow
    class Photo(val index: Int) : GridRow
}

private fun buildRows(list: List<GalleryItem>): List<GridRow> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    fun dayOf(i: Int) = Instant.ofEpochMilli(list[i].dateMs).atZone(zone).toLocalDate()

    val out = mutableListOf<GridRow>()
    var i = 0
    while (i < list.size) {
        val d = dayOf(i)
        val idx = mutableListOf<Int>()
        var j = i
        while (j < list.size && dayOf(j) == d) { idx += j; j++ }
        out += GridRow.Header("h$d", dayLabel(d, today), idx)
        idx.forEach { out += GridRow.Photo(it) }
        i = j
    }
    return out
}

private fun dayLabel(d: LocalDate, today: LocalDate): String = when {
    d == today -> "今天"
    d == today.minusDays(1) -> "昨天"
    d.year == today.year -> d.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.TRADITIONAL_CHINESE))
    else -> d.format(DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.TRADITIONAL_CHINESE))
}

@Composable
internal fun GalleryGridScreen(
    list: List<GalleryItem>,
    focusIndex: Int,
    selecting: Boolean,
    selected: SnapshotStateList<String>,
    onSelectingChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpen: (Int) -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        // ---- 上方列 ----
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!selecting) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "返回") }
                Column(Modifier.weight(1f)) {
                    Text("LiteCam", fontSize = 20.sp, color = MaterialTheme.colorScheme.onBackground)
                    Text("${list.size} 張", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { onSelectingChange(true) }) { Text("選取") }
            } else {
                IconButton(onClick = { onSelectingChange(false) }) { Icon(Icons.Rounded.Close, contentDescription = "結束選取") }
                Text(
                    if (selected.isEmpty()) "選取項目" else "已選取 ${selected.size} 張",
                    fontSize = 18.sp, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    if (selected.size == list.size) selected.clear()
                    else { selected.clear(); selected.addAll(list.map { it.uri.toString() }) }
                }) { Icon(Icons.Rounded.SelectAll, contentDescription = "全選") }
            }
        }

        GalleryGrid(
            list = list,
            focusIndex = focusIndex,
            selecting = selecting,
            selected = selected,
            setSelecting = { onSelectingChange(it) },
            onOpen = onOpen,
            modifier = Modifier.weight(1f),
        )

        // ---- 選取模式的底部工具列 ----
        if (selecting) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BottomAction(Icons.Rounded.Share, "分享", selected.isNotEmpty(), onShare)
                BottomAction(Icons.Rounded.Delete, "刪除", selected.isNotEmpty(), onDelete)
            }
        }
    }
}

@Composable
private fun BottomAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val c = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        Icon(icon, contentDescription = label, tint = c)
        Text(label, fontSize = 11.sp, color = c)
    }
}

@Composable
private fun GalleryGrid(
    list: List<GalleryItem>,
    focusIndex: Int,
    selecting: Boolean,
    selected: SnapshotStateList<String>,
    setSelecting: (Boolean) -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(list) { buildRows(list) }
    val state = rememberLazyGridState()
    var columns by remember { mutableStateOf(3) }
    var dragSelecting by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableStateOf<Offset?>(null) }
    var dragAnchor by remember { mutableIntStateOf(-1) }
    val edgeZonePx = with(LocalDensity.current) { 64.dp.toPx() }

    // 從檢視返回：捲動到剛看的那張
    LaunchedEffect(Unit) {
        val r = rows.indexOfFirst { it is GridRow.Photo && it.index == focusIndex }
        if (r >= 0) state.scrollToItem(r)
    }

    fun rowAt(o: Offset): Int? = state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
        o.x >= info.offset.x && o.x < info.offset.x + info.size.width &&
            o.y >= info.offset.y && o.y < info.offset.y + info.size.height
    }?.index

    fun addPhoto(i: Int) {
        val key = list[i].uri.toString()
        if (key !in selected) selected.add(key)
    }

    fun selectRange(fromRow: Int, toRow: Int) {
        for (i in minOf(fromRow, toRow)..maxOf(fromRow, toRow)) {
            (rows.getOrNull(i) as? GridRow.Photo)?.let { addPhoto(it.index) }
        }
    }

    fun toggleDay(h: GridRow.Header) {
        val keys = h.indices.map { list[it].uri.toString() }
        if (keys.all { it in selected }) selected.removeAll(keys.toSet()) else keys.forEach { if (it !in selected) selected.add(it) }
    }

    LaunchedEffect(dragSelecting, rows, edgeZonePx) {
        if (!dragSelecting) return@LaunchedEffect
        var previousFrame = 0L
        while (isActive) {
            val now = withFrameNanos { it }
            val position = dragPosition
            val layout = state.layoutInfo
            val start = layout.viewportStartOffset.toFloat()
            val end = layout.viewportEndOffset.toFloat()
            if (position != null && end > start) {
                val zone = minOf(edgeZonePx, (end - start) / 3f).coerceAtLeast(1f)
                val topIntensity = ((start + zone - position.y) / zone).coerceIn(0f, 1f)
                val bottomIntensity = ((position.y - (end - zone)) / zone).coerceIn(0f, 1f)
                val direction = when {
                    topIntensity > 0f -> -topIntensity
                    bottomIntensity > 0f -> bottomIntensity
                    else -> 0f
                }
                if (direction != 0f) {
                    val elapsed = if (previousFrame == 0L) 16_000_000L
                    else (now - previousFrame).coerceIn(0L, 50_000_000L)
                    state.scrollBy(direction * 1200f * (elapsed / 1_000_000_000f))
                    val target = position.copy(y = position.y.coerceIn(start + 1f, end - 1f))
                    rowAt(target)?.let { row ->
                        if (rows.getOrNull(row) is GridRow.Photo) selectRange(dragAnchor, row)
                    }
                }
            }
            previousFrame = now
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        userScrollEnabled = !dragSelecting,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.fillMaxSize()
            // 雙指縮放：往外撐 = 縮圖變大（欄數減少），往內捏 = 縮圖變小（欄數增加）
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var total = 1f
                    var handled = false
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } >= 2) {
                            total *= event.calculateZoom()
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                            if (!handled) {
                                if (total < 0.75f && columns < 6) { columns++; handled = true }
                                else if (total > 1.33f && columns > 2) { columns--; handled = true }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            // 點擊：選取模式 → 切換選取；一般模式 → 開啟檢視
            .pointerInput(rows, selecting) {
                detectTapGestures(onTap = { off ->
                    val r = rowAt(off) ?: return@detectTapGestures
                    when (val row = rows.getOrNull(r)) {
                        is GridRow.Photo -> {
                            if (selecting) {
                                val key = list[row.index].uri.toString()
                                if (key in selected) selected.remove(key) else selected.add(key)
                            } else onOpen(row.index)
                        }
                        is GridRow.Header -> if (selecting) toggleDay(row)
                        null -> Unit
                    }
                })
            }
            // 長按進入選取，不放手拖曳可連續選取
            .pointerInput(rows) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        val r = rowAt(off)
                        val row = r?.let { rows.getOrNull(it) }
                        if (r != null && row is GridRow.Photo) {
                            setSelecting(true)
                            dragSelecting = true
                            dragAnchor = r
                            dragPosition = off
                            addPhoto(row.index)
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        dragPosition = change.position
                        val r = rowAt(change.position)
                        if (r != null && dragAnchor >= 0 && rows.getOrNull(r) is GridRow.Photo) selectRange(dragAnchor, r)
                    },
                    onDragEnd = { dragPosition = null; dragSelecting = false; dragAnchor = -1 },
                    onDragCancel = { dragPosition = null; dragSelecting = false; dragAnchor = -1 },
                )
            },
    ) {
        items(
            count = rows.size,
            key = { i ->
                when (val r = rows[i]) {
                    is GridRow.Header -> r.key
                    is GridRow.Photo -> list[r.index].uri.toString()
                }
            },
            span = { i -> if (rows[i] is GridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
        ) { i ->
            when (val r = rows[i]) {
                is GridRow.Header -> DayHeader(r, selecting, allSelected = r.indices.all { list[it].uri.toString() in selected })
                is GridRow.Photo -> PhotoCell(list[r.index], selecting, list[r.index].uri.toString() in selected)
            }
        }
    }
}

@Composable
private fun DayHeader(h: GridRow.Header, selecting: Boolean, allSelected: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(h.label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        if (selecting) {
            Icon(
                if (allSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
@SuppressLint("ProduceStateDoesNotAssignValue")
private fun PhotoCell(item: GalleryItem, selecting: Boolean, isSelected: Boolean) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.uri) {
        this.value = withContext(Dispatchers.IO) { ImageLoader.loadCached(context, item.uri, 320)?.bitmap }
    }
    Box(Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant)) {
        bmp?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (isSelected) Box(Modifier.fillMaxSize().background(Color(0x55000000)))
        if (selecting) {
            Icon(
                if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (isSelected) Accent else Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp),
            )
        }
    }
}
