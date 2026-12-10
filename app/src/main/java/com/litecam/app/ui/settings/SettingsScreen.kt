package com.litecam.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.LensManager
import com.litecam.app.settings.GridMode
import com.litecam.app.settings.ShutterSoundType
import com.litecam.app.settings.ThemeMode
import com.litecam.app.settings.VolumeKeyAction
import com.litecam.app.ui.camera.CameraViewModel

@Composable
fun SettingsScreen(vm: CameraViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val info by vm.camInfo.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            vm.update { it.copy(saveTreeUri = uri.toString()) }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回") }
                Text("設定", fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {

                Header("輸出（小檔）")
                ChoiceRow("檔案大小上限", s.targetSizeKb,
                    listOf(0 to "不限制", 100 to "100 KB", 200 to "200 KB", 300 to "300 KB", 400 to "400 KB",
                        500 to "500 KB", 800 to "800 KB", 1000 to "1 MB", 2000 to "2 MB")
                ) { v -> vm.update { it.copy(targetSizeKb = v) } }
                ChoiceRow("長邊像素上限", s.maxLongEdge,
                    listOf(0 to "不限制", 1024 to "1024", 1280 to "1280", 1600 to "1600",
                        1920 to "1920（1920×1440）", 2560 to "2560", 3200 to "3200")
                ) { v -> vm.update { it.copy(maxLongEdge = v) } }
                SwitchRow("同時保留原圖", "原圖以最大解析度另存（檔名結尾 _orig）", s.alsoSaveOriginal) { v ->
                    vm.update { it.copy(alsoSaveOriginal = v) }
                }
                Hint("檔案大小為「上限」：先調整 JPEG 品質，品質到底仍超過才會縮小解析度。")

                Header("拍攝")
                ChoiceRow("預設比例", s.aspect, AspectMode.values().map { it to it.label }) { v ->
                    vm.update { it.copy(aspect = v) }
                }
                ChoiceRow("輔助線", s.grid, GridMode.values().map { it to it.label }) { v ->
                    vm.update { it.copy(grid = v) }
                }
                SwitchRow("水平儀", null, s.levelEnabled) { v -> vm.update { it.copy(levelEnabled = v) } }
                SwitchRow(
                    "前鏡頭：儲存與預覽相同（鏡像）",
                    "開啟＝照片和預覽畫面一樣（左右鏡像）；關閉＝儲存實際方向（與預覽左右相反）",
                    s.frontMirror
                ) { v -> vm.update { it.copy(frontMirror = v) } }
                ChoiceRow("音量鍵", s.volumeKey, VolumeKeyAction.values().map { it to it.label }) { v ->
                    vm.update { it.copy(volumeKey = v) }
                }

                Header("長曝光")
                if (!info.manualSensorSupported ||
                    info.minExposureTimeNs > 1_000_000_000L ||
                    info.maxExposureTimeNs < 1_000_000_000L
                ) {
                    Hint("目前鏡頭不支援 1 秒以上的 Camera2 手動曝光。")
                } else {
                    val exposureOptions = listOf(1, 2, 4, 8, 15, 30)
                        .filter {
                            val exposure = it * 1_000_000_000L
                            exposure in info.minExposureTimeNs..info.maxExposureTimeNs
                        }
                    val isoOptions = (
                        listOf(info.minSensitivityIso, 50, 100, 200, 400, 800, 1600, 3200, info.maxSensitivityIso)
                            .filter { it in info.minSensitivityIso..info.maxSensitivityIso }
                            .distinct()
                            .sorted()
                        )
                    ChoiceRow("曝光時間", s.longExposureSec, exposureOptions.map { it to "$it 秒" }) { v ->
                        vm.update { it.copy(longExposureSec = v) }
                    }
                    ChoiceRow("ISO", s.longExposureIso, isoOptions.map { it to it.toString() }) { v ->
                        vm.update { it.copy(longExposureIso = v) }
                    }
                    Hint(
                        "支援範圍：%.2f–%.1f 秒，ISO %d–%d".format(
                            info.minExposureTimeNs / 1_000_000_000f,
                            info.maxExposureTimeNs / 1_000_000_000f,
                            info.minSensitivityIso,
                            info.maxSensitivityIso,
                        )
                    )
                }

                Header("快門聲")
                ChoiceRow("音效", s.shutterSound, ShutterSoundType.values().map { it to it.label }) { v ->
                    vm.update { it.copy(shutterSound = v) }
                }
                Text("音量 ${(s.shutterVolume * 100).toInt()}%", modifier = Modifier.padding(top = 8.dp))
                Slider(value = s.shutterVolume, onValueChange = { v -> vm.update { it.copy(shutterVolume = v) } })
                Hint("部分地區法規要求強制快門聲，系統音效以裝置為準。")

                Header("儲存位置")
                val folderName = s.saveTreeUri?.let {
                    runCatching { DocumentFile.fromTreeUri(context, Uri.parse(it))?.name }.getOrNull()
                }
                Text(folderName?.let { "自訂資料夾：$it" } ?: "預設：Pictures/LiteCam")
                Row {
                    TextButton(onClick = { folderPicker.launch(null) }) { Text("選擇資料夾") }
                    if (s.saveTreeUri != null) {
                        TextButton(onClick = { vm.update { it.copy(saveTreeUri = null) } }) { Text("還原預設") }
                    }
                }

                Header("介面")
                ChoiceRow("外觀", s.themeMode, ThemeMode.values().map { it to it.label }) { v ->
                    vm.update { it.copy(themeMode = v) }
                }
                SwitchRow("左手模式", "主要按鈕左右鏡射", s.leftHanded) { v -> vm.update { it.copy(leftHanded = v) } }

                Header("進階")
                var showDiag by remember { mutableStateOf(false) }
                TextButton(onClick = { showDiag = true }) { Text("鏡頭資訊（除錯用）") }
                if (showDiag) {
                    val info by vm.camInfo.collectAsStateWithLifecycle()
                    val text = remember(info) {
                        LensManager.diagnostics(context) +
                            "\n預覽變焦範圍：%.2f – %.2f".format(info.minZoom, info.maxZoom) +
                            "\n倍率按鈕來源：" + info.lenses.joinToString { it.label }
                    }
                    AlertDialog(
                        onDismissRequest = { showDiag = false },
                        confirmButton = { TextButton(onClick = { showDiag = false }) { Text("關閉") } },
                        title = { Text("鏡頭資訊") },
                        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(text, fontSize = 11.sp) } },
                    )
                }

                Box(Modifier.padding(24.dp))
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp,
        modifier = Modifier.padding(top = 20.dp, bottom = 6.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChoiceRow(title: String, selected: T, options: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title)
        Box {
            Text(
                options.firstOrNull { it.first == selected }?.second ?: "—",
                color = MaterialTheme.colorScheme.primary
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { onSelect(value); open = false })
                }
            }
        }
    }
}
