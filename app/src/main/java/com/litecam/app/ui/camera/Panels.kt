package com.litecam.app.ui.camera

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litecam.app.filter.Filters
import com.litecam.app.filter.LutRepository
import com.litecam.app.filter.ScenePresets
import com.litecam.app.settings.CameraSettings
import com.litecam.app.settings.SceneMode
import kotlin.math.roundToInt

@Composable
internal fun FilterPanel(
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
internal fun LutPanel(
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
internal fun LutManagerDialog(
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

