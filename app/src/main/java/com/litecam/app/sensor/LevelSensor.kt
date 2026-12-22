package com.litecam.app.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.abs
import kotlin.math.atan2

data class LevelState(
    val active: Boolean = false,
    /** 保留給既有 UI 相容：左右傾斜角。 */
    val angleDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val isLevel: Boolean = false,
)

class LevelSensor(context: Context) {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    fun flow(): Flow<LevelState> = callbackFlow {
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor == null) {
            trySend(LevelState())
            awaitClose { }
            return@callbackFlow
        }
        var gx = 0f; var gy = 9.8f; var gz = 0f
        var last = Float.NaN
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val a = 0.15f   // 低通濾波
                gx += a * (e.values[0] - gx)
                gy += a * (e.values[1] - gy)
                gz += a * (e.values[2] - gz)

                val flat = abs(gz) > 0.85f * 9.81f   // 手機平放：不顯示
                var d = Math.toDegrees(atan2(gx.toDouble(), gy.toDouble())).toFloat() % 90f
                if (d > 45f) d -= 90f
                if (d < -45f) d += 90f
                val p = Math.toDegrees(atan2(gz.toDouble(), kotlin.math.hypot(gx.toDouble(), gy.toDouble()))).toFloat()

                if (!last.isNaN() && abs(d - last) < 0.2f && !flat) return
                last = d
                trySend(LevelState(
                    active = !flat,
                    angleDeg = d,
                    rollDeg = d,
                    pitchDeg = p.coerceIn(-45f, 45f),
                    isLevel = abs(d) < 1.2f && abs(p) < 3f,
                ))
            }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        awaitClose { sm.unregisterListener(listener) }
    }
}
