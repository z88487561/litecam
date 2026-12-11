package com.litecam.app.settings

import android.content.Context
import android.content.SharedPreferences
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.FlashSetting
import com.litecam.app.capture.GroupTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 以 SharedPreferences 保存（同步讀取，啟動時馬上拿到上次的鏡頭／比例，不必等 DataStore 非同步載入）。
 * 只在主執行緒呼叫 update()。
 */
class SettingsRepository(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("litecam_settings", Context.MODE_PRIVATE)

    /** 分組資料夾的進度（日期、序號、這組張數），存在同一份 SharedPreferences。 */
    val groups = GroupTracker(object : GroupTracker.Store {
        override var day: String
            get() = sp.getString("groupDay", "") ?: ""
            set(v) { sp.edit().putString("groupDay", v).apply() }
        override var seq: Int
            get() = sp.getInt("groupSeq", 1)
            set(v) { sp.edit().putInt("groupSeq", v).apply() }
        override var shots: Int
            get() = sp.getInt("groupShots", 0)
            set(v) { sp.edit().putInt("groupShots", v).apply() }
    })

    private val _flow = MutableStateFlow(read())
    val flow: StateFlow<CameraSettings> = _flow.asStateFlow()
    val value: CameraSettings get() = _flow.value

    var lastPhotoUri: String?
        get() = sp.getString("lastPhotoUri", null)
        set(v) { sp.edit().putString("lastPhotoUri", v).apply() }

    fun update(block: (CameraSettings) -> CameraSettings) {
        val n = block(_flow.value)
        _flow.value = n
        write(n)
    }

    private inline fun <reified E : Enum<E>> enumOf(key: String, def: E): E {
        val s = sp.getString(key, null) ?: return def
        return E::class.java.enumConstants?.firstOrNull { it.name == s } ?: def
    }

    private fun read(): CameraSettings {
        val d = CameraSettings()
        return CameraSettings(
            useFrontCamera = sp.getBoolean("useFront", d.useFrontCamera),
            aspect = enumOf("aspect", d.aspect),
            flash = enumOf("flash", d.flash),
            timerSec = sp.getInt("timerSec", d.timerSec),
            burst = sp.getBoolean("burst", d.burst),
            grid = enumOf("grid", d.grid),
            levelEnabled = sp.getBoolean("level", d.levelEnabled),
            focusBeforeShot = sp.getBoolean("focusBeforeShot", d.focusBeforeShot),
            autoLensSwitch = sp.getBoolean("autoLens", d.autoLensSwitch),
            selectedLensId = sp.getString("lensId", null),
            volumeKey = enumOf("volumeKey", d.volumeKey),
            shutterSound = enumOf("shutterSound", d.shutterSound),
            shutterVolume = sp.getFloat("shutterVolume", d.shutterVolume),
            targetSizeKb = sp.getInt("targetSizeKb", d.targetSizeKb),
            maxLongEdge = sp.getInt("maxLongEdge", d.maxLongEdge),
            alsoSaveOriginal = sp.getBoolean("alsoOriginal", d.alsoSaveOriginal),
            saveTreeUri = sp.getString("treeUri", null),
            themeMode = enumOf("theme", d.themeMode),
            leftHanded = sp.getBoolean("leftHanded", d.leftHanded),
            filterId = sp.getString("filterId", null),
            filterStrength = sp.getFloat("filterStrength", d.filterStrength),
            lutId = sp.getString("lutId", null),
            lutStrength = sp.getFloat("lutStrength", d.lutStrength),
            frontMirror = sp.getBoolean("frontMirror", d.frontMirror),
            tlIntervalSec = sp.getInt("tlIntervalSec", d.tlIntervalSec),
            tlLimit = enumOf("tlLimit", d.tlLimit),
            tlCount = sp.getInt("tlCount", d.tlCount),
            tlDurationMin = sp.getInt("tlDurationMin", d.tlDurationMin),
            tlLockParams = sp.getBoolean("tlLockParams", d.tlLockParams),
            sceneMode = enumOf("sceneMode", d.sceneMode),
            groupFolders = sp.getBoolean("groupFolders", d.groupFolders),
            screenMode = sp.getBoolean("screenMode", d.screenMode),
            watermarkEnabled = sp.getBoolean("wmEnabled", d.watermarkEnabled),
            watermarkTime = sp.getBoolean("wmTime", d.watermarkTime),
            watermarkText = sp.getString("wmText", d.watermarkText) ?: d.watermarkText,
            watermarkPos = enumOf("wmPos", d.watermarkPos),
        )
    }

    private fun write(s: CameraSettings) {
        sp.edit()
            .putBoolean("useFront", s.useFrontCamera)
            .putString("aspect", s.aspect.name)
            .putString("flash", s.flash.name)
            .putInt("timerSec", s.timerSec)
            .putBoolean("burst", s.burst)
            .putString("grid", s.grid.name)
            .putBoolean("level", s.levelEnabled)
            .putBoolean("focusBeforeShot", s.focusBeforeShot)
            .putBoolean("autoLens", s.autoLensSwitch)
            .putString("lensId", s.selectedLensId)
            .putString("volumeKey", s.volumeKey.name)
            .putString("shutterSound", s.shutterSound.name)
            .putFloat("shutterVolume", s.shutterVolume)
            .putInt("targetSizeKb", s.targetSizeKb)
            .putInt("maxLongEdge", s.maxLongEdge)
            .putBoolean("alsoOriginal", s.alsoSaveOriginal)
            .putString("treeUri", s.saveTreeUri)
            .putString("theme", s.themeMode.name)
            .putBoolean("leftHanded", s.leftHanded)
            .putString("filterId", s.filterId)
            .putFloat("filterStrength", s.filterStrength)
            .putString("lutId", s.lutId)
            .putFloat("lutStrength", s.lutStrength)
            .putBoolean("frontMirror", s.frontMirror)
            .putInt("tlIntervalSec", s.tlIntervalSec)
            .putString("tlLimit", s.tlLimit.name)
            .putInt("tlCount", s.tlCount)
            .putInt("tlDurationMin", s.tlDurationMin)
            .putBoolean("tlLockParams", s.tlLockParams)
            .putString("sceneMode", s.sceneMode.name)
            .putBoolean("groupFolders", s.groupFolders)
            .putBoolean("screenMode", s.screenMode)
            .putBoolean("wmEnabled", s.watermarkEnabled)
            .putBoolean("wmTime", s.watermarkTime)
            .putString("wmText", s.watermarkText)
            .putString("wmPos", s.watermarkPos.name)
            .apply()
    }
}
