package com.litecam.app.settings

import android.content.Context
import android.content.SharedPreferences
import com.litecam.app.camera.AspectMode
import com.litecam.app.camera.FlashSetting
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
            longExposureSec = sp.getInt("longExposureSec", d.longExposureSec),
            longExposureIso = sp.getInt("longExposureIso", d.longExposureIso),
            grid = enumOf("grid", d.grid),
            levelEnabled = sp.getBoolean("level", d.levelEnabled),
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
        )
    }

    private fun write(s: CameraSettings) {
        sp.edit()
            .putBoolean("useFront", s.useFrontCamera)
            .putString("aspect", s.aspect.name)
            .putString("flash", s.flash.name)
            .putInt("timerSec", s.timerSec)
            .putBoolean("burst", s.burst)
            .putInt("longExposureSec", s.longExposureSec)
            .putInt("longExposureIso", s.longExposureIso)
            .putString("grid", s.grid.name)
            .putBoolean("level", s.levelEnabled)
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
            .apply()
    }
}
