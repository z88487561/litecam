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
        val old = _flow.value
        val n = block(old)
        if (n == old) return
        _flow.value = n
        write(old, n)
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
            qualityFirst = sp.getBoolean("qualityFirst", d.qualityFirst),
            volumeKey = enumOf("volumeKey", d.volumeKey),
            shutterSound = enumOf("shutterSound", d.shutterSound),
            shutterVolume = sp.getFloat("shutterVolume", d.shutterVolume),
            targetSizeKb = sp.getInt("targetSizeKb", d.targetSizeKb),
            maxLongEdge = sp.getInt("maxLongEdge", d.maxLongEdge),
            alsoSaveOriginal = sp.getBoolean("alsoOriginal", d.alsoSaveOriginal),
            sharpenAmount = sp.getFloat("sharpenAmount", d.sharpenAmount),
            photoFormat = enumOf("photoFormat", d.photoFormat),
            stripExif = sp.getBoolean("stripExif", d.stripExif),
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
            leMode = enumOf("leMode", d.leMode),
            leTrailIntervalSec = sp.getInt("leTrailIntervalSec", d.leTrailIntervalSec),
            leTrailDurationMin = sp.getInt("leTrailDurationMin", d.leTrailDurationMin),
            leStaticCount = sp.getInt("leStaticCount", d.leStaticCount),
            leStaticIntervalMs = sp.getInt("leStaticIntervalMs", d.leStaticIntervalMs),
            leLockParams = sp.getBoolean("leLockParams", d.leLockParams),
            sceneMode = enumOf("sceneMode", d.sceneMode),
            groupFolders = sp.getBoolean("groupFolders", d.groupFolders),
            screenMode = sp.getBoolean("screenMode", d.screenMode),
            watermarkEnabled = sp.getBoolean("wmEnabled", d.watermarkEnabled),
            watermarkTime = sp.getBoolean("wmTime", d.watermarkTime),
            watermarkText = sp.getString("wmText", d.watermarkText) ?: d.watermarkText,
            watermarkPos = enumOf("wmPos", d.watermarkPos),
            watermarkTemplate = enumOf("wmTemplate", d.watermarkTemplate),
            videoSizePreset = enumOf("videoSize", d.videoSizePreset),
            videoMaxLongEdge = sp.getInt("videoMaxLongEdge", d.videoMaxLongEdge).let {
                // 舊版的 1440／原生(0) 一律視為 4K
                if (it in 1..720) 720 else if (it in 721..1080) 1080 else 2160
            },
            videoFps = sp.getInt("videoFps", d.videoFps),
            videoAspect = enumOf("videoAspect", d.videoAspect),
            videoHevc = sp.getBoolean("videoHevc", d.videoHevc),
        )
    }

    /** 只寫入有變動的欄位（拖曳滑桿時不必每次重寫整份設定）。 */
    private fun write(old: CameraSettings, new: CameraSettings) {
        val before = entries(old)
        val editor = sp.edit()
        var dirty = false
        for ((key, value) in entries(new)) {
            if (before[key] == value) continue
            dirty = true
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                else -> error("unsupported setting type for $key")
            }
        }
        if (dirty) editor.apply()
    }

    private fun entries(s: CameraSettings): Map<String, Any?> = mapOf(
        "useFront" to s.useFrontCamera,
        "aspect" to s.aspect.name,
        "flash" to s.flash.name,
        "timerSec" to s.timerSec,
        "burst" to s.burst,
        "grid" to s.grid.name,
        "level" to s.levelEnabled,
        "focusBeforeShot" to s.focusBeforeShot,
        "qualityFirst" to s.qualityFirst,
        "volumeKey" to s.volumeKey.name,
        "shutterSound" to s.shutterSound.name,
        "shutterVolume" to s.shutterVolume,
        "targetSizeKb" to s.targetSizeKb,
        "maxLongEdge" to s.maxLongEdge,
        "alsoOriginal" to s.alsoSaveOriginal,
        "sharpenAmount" to s.sharpenAmount,
        "photoFormat" to s.photoFormat.name,
        "stripExif" to s.stripExif,
        "treeUri" to s.saveTreeUri,
        "theme" to s.themeMode.name,
        "leftHanded" to s.leftHanded,
        "filterId" to s.filterId,
        "filterStrength" to s.filterStrength,
        "lutId" to s.lutId,
        "lutStrength" to s.lutStrength,
        "frontMirror" to s.frontMirror,
        "tlIntervalSec" to s.tlIntervalSec,
        "tlLimit" to s.tlLimit.name,
        "tlCount" to s.tlCount,
        "tlDurationMin" to s.tlDurationMin,
        "tlLockParams" to s.tlLockParams,
        "leMode" to s.leMode.name,
        "leTrailIntervalSec" to s.leTrailIntervalSec,
        "leTrailDurationMin" to s.leTrailDurationMin,
        "leStaticCount" to s.leStaticCount,
        "leStaticIntervalMs" to s.leStaticIntervalMs,
        "leLockParams" to s.leLockParams,
        "sceneMode" to s.sceneMode.name,
        "groupFolders" to s.groupFolders,
        "screenMode" to s.screenMode,
        "wmEnabled" to s.watermarkEnabled,
        "wmTime" to s.watermarkTime,
        "wmText" to s.watermarkText,
        "wmPos" to s.watermarkPos.name,
        "wmTemplate" to s.watermarkTemplate.name,
        "videoSize" to s.videoSizePreset.name,
        "videoMaxLongEdge" to s.videoMaxLongEdge,
        "videoFps" to s.videoFps,
        "videoAspect" to s.videoAspect.name,
        "videoHevc" to s.videoHevc,
    )
}
