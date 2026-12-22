package com.litecam.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.LensManager
import com.litecam.app.settings.GridMode
import com.litecam.app.settings.PhotoFormat
import com.litecam.app.settings.ShutterSoundType
import com.litecam.app.settings.ThemeMode
import com.litecam.app.settings.VolumeKeyAction
import com.litecam.app.settings.WatermarkPosition
import com.litecam.app.settings.WatermarkTemplate
import com.litecam.app.settings.VideoSizePreset
import com.litecam.app.ui.camera.CameraViewModel

@Composable
fun SettingsScreen(vm: CameraViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                true
            }.getOrDefault(false)
            val persisted = context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
            if (granted && persisted) {
                vm.update { it.copy(saveTreeUri = uri.toString()) }
            } else {
                Toast.makeText(context, "無法取得資料夾永久存取權限，請重新選擇", Toast.LENGTH_LONG).show()
            }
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
                ChoiceRow("目標檔案大小", s.targetSizeKb,
                    listOf(0 to "不限制", 100 to "100 KB", 200 to "200 KB", 300 to "300 KB", 400 to "400 KB",
                        500 to "500 KB", 800 to "800 KB", 1000 to "1 MB", 2000 to "2 MB")
                ) { v -> vm.update { it.copy(targetSizeKb = v) } }
                ChoiceRow("長邊像素上限", s.maxLongEdge,
                    listOf(720 to "720", 1080 to "1080", 1280 to "1280", 1600 to "1600",
                        1920 to "1920", 2560 to "2560", 3200 to "3200", 0 to "原生解析度")
                ) { v -> vm.update { it.copy(maxLongEdge = v) } }
                SwitchRow("同時保留原圖", "原圖以最大解析度另存（檔名結尾 _orig）；僅相機模式有作用，縮時與長曝光不套用", s.alsoSaveOriginal) { v ->
                    vm.update { it.copy(alsoSaveOriginal = v) }
                }
                Hint("維持所選畫素不縮小解析度；先以 Quality 75 壓縮，若檔案落在 0～目標值 +50 KB 內直接輸出，超過時才動態調降品質；品質降到下限 40 仍超過時不再限制檔案大小。")
                ChoiceRow("輸出銳化", s.sharpenAmount,
                    listOf(0f to "關閉", 0.2f to "弱", 0.4f to "中", 0.6f to "強")
                ) { v -> vm.update { it.copy(sharpenAmount = v) } }
                Hint("拍照輸出一律套用（不論是否縮圖），長曝光的「消除移動物」也會套用（「星軌」不套用）；「螢幕模式」開啟時不銳化。若覺得文字邊緣出現白邊，請調弱或關閉。")
                ChoiceRow("輸出格式", s.photoFormat, PhotoFormat.values().map { it to it.label }) { v ->
                    vm.update { it.copy(photoFormat = v) }
                }
                SwitchRow("移除 EXIF 隱私資訊", "移除 GPS 座標、相機型號與拍攝時間等中繼資料（僅保留方向）", s.stripExif) { v ->
                    vm.update { it.copy(stripExif = v) }
                }
                SwitchRow(
                    "畫質優先（較慢）",
                    "拍照改用高品質處理並要求高品質降噪／邊緣強化，拍靜止畫面（如螢幕）可試試；快門後等待時間會變長。僅相機模式有作用，縮時與長曝光不套用",
                    s.qualityFirst
                ) { v -> vm.update { it.copy(qualityFirst = v) } }

                Header("拍攝")
                ChoiceRow("預設比例", s.aspect, AspectMode.values().map { it to it.label }) { v ->
                    vm.update { it.copy(aspect = v) }
                }
                ChoiceRow("輔助線", s.grid, GridMode.values().map { it to it.label }) { v ->
                    vm.update { it.copy(grid = v) }
                }
                SwitchRow("水平儀", null, s.levelEnabled) { v -> vm.update { it.copy(levelEnabled = v) } }
                SwitchRow(
                    "拍照前重新對焦",
                    "按快門時先對畫面中心對焦再拍（快門會稍慢，最多等 1.5 秒）；已點擊對焦、連拍、縮時不套用",
                    s.focusBeforeShot
                ) { v -> vm.update { it.copy(focusBeforeShot = v) } }
                SwitchRow(
                    "前鏡頭：儲存與預覽相同（鏡像）",
                    "開啟＝照片和預覽畫面一樣（左右鏡像）；關閉＝儲存實際方向（與預覽左右相反）",
                    s.frontMirror
                ) { v -> vm.update { it.copy(frontMirror = v) } }
                ChoiceRow("音量鍵", s.volumeKey, VolumeKeyAction.values().map { it to it.label }) { v ->
                    vm.update { it.copy(volumeKey = v) }
                }

                SwitchRow(
                    "螢幕模式",
                    "拍電腦螢幕用：濾掉螢幕像素格線並關閉銳化，同樣大小下文字更乾淨；拍一般照片請關閉",
                    s.screenMode
                ) { v -> vm.update { it.copy(screenMode = v) } }

                Header("快門聲")
                ChoiceRow("音效", s.shutterSound, ShutterSoundType.values().map { it to it.label }) { v ->
                    vm.update { it.copy(shutterSound = v) }
                    vm.previewShutterSound(v)   // 選到就先聽一次
                }
                Text("音量 ${(s.shutterVolume * 100).toInt()}%", modifier = Modifier.padding(top = 8.dp))
                Slider(value = s.shutterVolume, onValueChange = { v -> vm.update { it.copy(shutterVolume = v) } })
                Hint("自訂快門聲與倒數音會跟隨手機的靜音／震動（含勿擾）模式，靜音時不發聲；「系統」音效交給系統處理，強制快門聲的地區以裝置規定為準。")

                Header("儲存位置")
                val folderName = s.saveTreeUri?.let {
                    runCatching { DocumentFile.fromTreeUri(context, Uri.parse(it))?.name }.getOrNull()
                }
                Text(folderName?.let { "自訂資料夾：$it" } ?: "預設：DCIM/LiteCam")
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

                Header("分組資料夾")
                SwitchRow(
                    "依日期分組存放",
                    "拍第一張時建立「年月日-序號」資料夾（序號每天從 1 開始）；按快門旁的「下一組」，下一張就存進新的資料夾",
                    s.groupFolders
                ) { v -> vm.update { it.copy(groupFolders = v) } }

                Header("浮水印")
                SwitchRow("啟用浮水印", "畫在成品照片上；取景畫面不會顯示", s.watermarkEnabled) { v ->
                    vm.update { it.copy(watermarkEnabled = v) }
                }
                SwitchRow("顯示拍攝時間", "例如 2026-12-11 14:30", s.watermarkTime) { v ->
                    vm.update { it.copy(watermarkTime = v) }
                }
                OutlinedTextField(
                    value = s.watermarkText,
                    onValueChange = { v -> vm.update { it.copy(watermarkText = v.take(60)) } },
                    label = { Text("自訂文字（可空白）") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
                ChoiceRow("位置", s.watermarkPos, WatermarkPosition.values().map { it to it.label }) { v ->
                    vm.update { it.copy(watermarkPos = v) }
                }
                ChoiceRow("浮水印模板", s.watermarkTemplate, WatermarkTemplate.values().map { it to it.label }) { v ->
                    vm.update { it.copy(watermarkTemplate = v) }
                }
                WatermarkPreview(s)

                Header("影片")
                ChoiceRow("碼率（檔案大小）", s.videoSizePreset, VideoSizePreset.values().map { it to it.label }) { v ->
                    vm.update { it.copy(videoSizePreset = v) }
                }
                val cam by vm.camInfo.collectAsStateWithLifecycle()
                ChoiceRow("解析度", s.videoMaxLongEdge,
                    listOf(720 to "720p", 1080 to "1080p", 2160 to "4K")
                        .filter { cam.videoHeights.isEmpty() || it.first in cam.videoHeights }
                ) { v -> vm.update { it.copy(videoMaxLongEdge = v) } }
                ChoiceRow("幀率", s.videoFps,
                    if (cam.has60Fps) listOf(30 to "30 fps", 60 to "60 fps") else listOf(30 to "30 fps")
                ) { v -> vm.update { it.copy(videoFps = v) } }
                SwitchRow(
                    "H.265 (HEVC) 高效率錄影",
                    "直接以硬體 H.265 編碼錄製並自動將目標碼率折半，在維持畫質下大幅縮小檔案（不支援的裝置會自動退回 H.264）",
                    s.videoHevc
                ) { v -> vm.update { it.copy(videoHevc = v) } }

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

@Composable
private fun WatermarkPreview(s: com.litecam.app.settings.CameraSettings) {
    val template = when (s.watermarkTemplate) {
        WatermarkTemplate.NONE -> s.watermarkText
        WatermarkTemplate.BRAND -> "LiteCam"
        WatermarkTemplate.LOCATION -> s.watermarkText.trim()
        WatermarkTemplate.CAMERA -> "LiteCam Camera"
    }
    val time = if (s.watermarkTime) "2026-12-22 12:08" else null
    val text = listOf(template, time).filter { !it.isNullOrBlank() }.joinToString("\n")
    if (!s.watermarkEnabled || text.isEmpty()) return
    Box(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).height(180.dp)
            .background(Color(0xFF343434)).border(1.dp, Color(0x66FFFFFF)),
    ) {
        val alignment = when (s.watermarkPos) {
            WatermarkPosition.TOP_LEFT -> Alignment.TopStart
            WatermarkPosition.TOP_RIGHT -> Alignment.TopEnd
            WatermarkPosition.BOTTOM_LEFT -> Alignment.BottomStart
            WatermarkPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
        }
        Text(
            text,
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier.align(alignment).padding(12.dp).background(Color(0x99000000).copy(alpha = 0.65f)).padding(6.dp),
        )
    }
}
