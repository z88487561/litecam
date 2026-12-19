package com.litecam.app.sound

import android.content.Context
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.SoundPool
import com.litecam.app.R
import com.litecam.app.settings.ShutterSoundType

/**
 * 快門聲。自訂音效與倒數音一律跟隨手機的靜音／震動模式（以及勿擾模式）：不是「響鈴」狀態就不播。
 * 「系統快門聲」交給系統 MediaActionSound 處理，強制快門聲的地區仍以系統規則為準。
 */
class ShutterSound(private val context: Context) {

    private val audio by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val notifications by lazy { context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager }

    /** 手機是否在靜音／震動／勿擾。讀不到狀態時視為可以發聲。 */
    private fun isSilenced(): Boolean = runCatching {
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return@runCatching true
        val filter = notifications.currentInterruptionFilter
        filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }.getOrDefault(false)

    private class Loaded(
        val pool: SoundPool,
        val sounds: Map<ShutterSoundType, Int>,
        val tick: Int,
        val sys: MediaActionSound,
    )

    private val loaded by lazy {
        val pool = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        Loaded(
            pool,
            mapOf(
                ShutterSoundType.CLICK to pool.load(context, R.raw.shutter_click, 1),
                ShutterSoundType.SOFT to pool.load(context, R.raw.shutter_soft, 1),
                ShutterSoundType.SLR to pool.load(context, R.raw.shutter_slr, 1),
                ShutterSoundType.RANGEFINDER to pool.load(context, R.raw.shutter_rangefinder, 1),
                ShutterSoundType.FILM to pool.load(context, R.raw.shutter_film, 1),
                ShutterSoundType.INSTANT to pool.load(context, R.raw.shutter_instant, 1),
                ShutterSoundType.COMPACT to pool.load(context, R.raw.shutter_compact, 1),
            ),
            pool.load(context, R.raw.timer_tick, 1),
            MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) },
        )
    }

    /** 第一幀之後在背景呼叫，避免拖慢冷啟動。 */
    fun warmUp() { loaded }

    fun playShutter(type: ShutterSoundType, volume: Float) {
        if (type == ShutterSoundType.OFF) return
        if (type != ShutterSoundType.SYSTEM && isSilenced()) return
        val l = loaded
        val v = volume.coerceIn(0f, 1f)
        when (type) {
            ShutterSoundType.OFF -> Unit
            ShutterSoundType.SYSTEM -> l.sys.play(MediaActionSound.SHUTTER_CLICK)
            else -> l.sounds[type]?.let { l.pool.play(it, v, v, 1, 0, 1f) }
        }
    }

    fun playTick(volume: Float) {
        if (isSilenced()) return
        val v = volume.coerceIn(0f, 1f)
        loaded.let { it.pool.play(it.tick, v, v, 1, 0, 1f) }
    }
}
