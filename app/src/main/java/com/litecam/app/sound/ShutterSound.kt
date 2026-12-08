package com.litecam.app.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaActionSound
import android.media.SoundPool
import com.litecam.app.R
import com.litecam.app.settings.ShutterSoundType

class ShutterSound(private val context: Context) {

    private class Loaded(val pool: SoundPool, val click: Int, val soft: Int, val tick: Int, val sys: MediaActionSound)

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
            pool.load(context, R.raw.shutter_click, 1),
            pool.load(context, R.raw.shutter_soft, 1),
            pool.load(context, R.raw.timer_tick, 1),
            MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) },
        )
    }

    /** 第一幀之後在背景呼叫，避免拖慢冷啟動。 */
    fun warmUp() { loaded }

    fun playShutter(type: ShutterSoundType, volume: Float) {
        val l = loaded
        val v = volume.coerceIn(0f, 1f)
        when (type) {
            ShutterSoundType.OFF -> Unit
            ShutterSoundType.SYSTEM -> l.sys.play(MediaActionSound.SHUTTER_CLICK)
            ShutterSoundType.CLICK -> l.pool.play(l.click, v, v, 1, 0, 1f)
            ShutterSoundType.SOFT -> l.pool.play(l.soft, v, v, 1, 0, 1f)
        }
    }

    fun playTick(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        loaded.let { it.pool.play(it.tick, v, v, 1, 0, 1f) }
    }
}
