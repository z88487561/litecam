package com.litecam.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.litecam.app.capture.OutputFormat
import com.litecam.app.capture.OutputOptions
import com.litecam.app.capture.SizeReducer
import com.litecam.app.ui.theme.LiteCamTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 相簿「分享」→ 隨手拍：把選取的照片依「檔案大小上限／長邊像素」壓小，存到 DCIM/LiteCam/壓縮，
 * 完成後可以直接再分享出去。大小預設取自 App 設定，這裡可以針對這一次臨時改。
 */
class ShareCompressActivity : ComponentActivity() {

    private class Item(val name: String, val before: Long, val after: Long, val saved: Uri?, val error: String?)

    private val container get() = (application as App).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val uris = collectUris(intent)
        setContent {
            val settings by container.settings.flow.collectAsStateWithLifecycle()
            LiteCamTheme(settings.themeMode) {
                Surface(Modifier.fillMaxSize()) {
                    Screen(uris, settings.targetSizeKb, settings.maxLongEdge)
                }
            }
        }
    }

    private fun collectUris(i: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { out += it }
        IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { out += it }
        i.clipData?.let { clip -> for (n in 0 until clip.itemCount) clip.getItemAt(n).uri?.let { out += it } }
        return out.toList()
    }

    @Composable
    private fun Screen(uris: List<Uri>, settingKb: Int, maxEdge: Int) {
        val sizes = listOf(100, 200, 300, 400, 500, 800, 1000, 2000)
        var targetKb by remember { mutableIntStateOf(if (settingKb in sizes) settingKb else 300) }
        var outputFormat by remember { mutableStateOf(OutputFormat.JPEG) }
        var stripExif by remember { mutableStateOf(true) }
        var running by remember { mutableStateOf(false) }
        var done by remember { mutableIntStateOf(0) }
        var finished by remember { mutableStateOf(false) }
        var rows by remember { mutableStateOf(listOf<Item>()) }

        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("壓縮照片", fontSize = 22.sp)
            if (uris.isEmpty()) {
                Text("沒有收到照片。請從相簿選取照片後，用「分享」傳給隨手拍。")
                OutlinedButton(onClick = { finish() }) { Text("關閉") }
                return@Column
            }
            Text("已選 ${uris.size} 張" + if (maxEdge > 0) "・長邊最多 ${maxEdge}px" else "")

            if (!running && !finished) {
                if (outputFormat != OutputFormat.PNG) {
                    Text("目標檔案大小（容許 +50 KB）", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        sizes.forEach { kb ->
                            FilterChip(
                                selected = targetKb == kb, onClick = { targetKb = kb },
                                label = { Text(if (kb >= 1000) "${kb / 1000} MB" else "$kb KB") },
                            )
                        }
                    }
                } else {
                    Text("PNG 為無損格式，將依長邊上限縮放並無損儲存", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        OutputFormat.JPEG to "JPEG",
                        OutputFormat.WEBP to "WebP",
                        OutputFormat.PNG to "PNG",
                    ).forEach { (fmt, label) ->
                        FilterChip(selected = outputFormat == fmt, onClick = { outputFormat = fmt }, label = { Text(label) })
                    }
                }
                FilterChip(
                    selected = stripExif,
                    onClick = { stripExif = !stripExif },
                    label = { Text("移除 EXIF 隱私資訊（GPS／機型）") },
                )
                Button(
                    onClick = {
                        running = true
                        lifecycleScope.launch {
                            val acc = mutableListOf<Item>()
                            for (u in uris) {
                                acc += compressOne(u, targetKb, maxEdge, outputFormat, stripExif)
                                done = acc.size
                            }
                            rows = acc
                            running = false
                            finished = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (outputFormat == OutputFormat.PNG) "無損轉存為 PNG"
                        else "壓縮為 ${if (outputFormat == OutputFormat.WEBP) "WebP" else "JPEG"}（約 ${if (targetKb >= 1000) "${targetKb / 1000} MB" else "$targetKb KB"}）"
                    )
                }
            }

            if (running) {
                Text("壓縮中 $done / ${uris.size}")
                LinearProgressIndicator(progress = { done.toFloat() / uris.size }, modifier = Modifier.fillMaxWidth())
            }

            if (finished) {
                val ok = rows.filter { it.saved != null }
                Text("完成：${ok.size} 張已存到 DCIM/LiteCam/壓縮" + if (ok.size < rows.size) "（${rows.size - ok.size} 張失敗）" else "")
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rows) { r ->
                        Column {
                            Text(r.name, fontSize = 13.sp, maxLines = 1)
                            Text(
                                r.error ?: "${fmt(r.before)} → ${fmt(r.after)}",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Button(
                    onClick = { share(ok.mapNotNull { it.saved }) },
                    enabled = ok.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                ) { Text("分享壓縮後的照片") }
                OutlinedButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text("完成") }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    /** 單張：複製到暫存 → 縮圖＋銳化＋壓到上限 → 存檔。一張失敗不影響其他張。 */
    private suspend fun compressOne(
        uri: Uri,
        targetKb: Int,
        maxEdge: Int,
        format: OutputFormat,
        stripExif: Boolean,
    ): Item = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        val tmp = File(cacheDir, "share_${System.nanoTime()}.tmp")
        try {
            contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                ?: return@withContext Item(name, 0, 0, null, "無法讀取檔案")
            val before = tmp.length()
            val mime = SizeReducer.readMime(tmp)
                ?: return@withContext Item(name, before, 0, null, "不是可辨識的圖片")
            val expectedMime = when (format) {
                OutputFormat.JPEG -> "image/jpeg"
                OutputFormat.WEBP -> "image/webp"
                OutputFormat.PNG -> "image/png"
            }
            val bytes = container.pipeline.process(
                tmp,
                OutputOptions(
                    targetBytes = if (format == OutputFormat.PNG) 0L else targetKb * 1024L,
                    maxLongEdge = maxEdge,
                    sharpen = container.settings.value.sharpenAmount,   // 只有真的縮小時才銳化
                    forceEncode = mime != expectedMime,
                    format = format,
                    stripExif = stripExif,
                ),
            )
            val base = name.substringBeforeLast('.', name)
            val outName = when (format) {
                OutputFormat.PNG -> "${base}_compressed.png"
                OutputFormat.WEBP -> "${base}_${targetKb}KB.webp"
                OutputFormat.JPEG -> "${base}_${targetKb}KB.jpg"
            }
            val saved = container.saver.save(bytes, outName, container.settings.value.saveTreeUri, "壓縮")
            Item(name, before, bytes.size.toLong(), saved.uri, null)
        } catch (e: Exception) {
            Item(name, 0, 0, null, "失敗：${e.message ?: e.javaClass.simpleName}")
        } finally {
            tmp.delete()
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "photo_${System.currentTimeMillis()}"

    private fun share(uris: List<Uri>) {
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        val mimes = uris.mapNotNull { contentResolver.getType(it) }.distinct()
        send.type = if (mimes.size == 1) mimes[0] else "image/*"
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "分享壓縮後的照片"))
    }

    private fun fmt(b: Long): String = when {
        b >= 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
        else -> "${(b / 1024.0).toInt().coerceAtLeast(1)} KB"
    }
}
