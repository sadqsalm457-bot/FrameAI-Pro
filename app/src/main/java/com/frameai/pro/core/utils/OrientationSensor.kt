package com.frameai.pro.core.utils

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Tracks device roll angle using gravity (or low-pass filtered accelerometer)
 * for accurate digital horizon leveling and HorizonDetector fusion.
 */
class OrientationSensor(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravitySensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    @Volatile
    var rollDegrees: Float = 0f
        private set

    @Volatile
    var pitchDegrees: Float = 0f
        private set

    private var smoothedX = 0f
    private var smoothedY = 9.81f
    private var smoothedZ = 0f
    private val alpha = 0.85f

    fun start() {
        gravitySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        smoothedX = alpha * smoothedX + (1f - alpha) * x
        smoothedY = alpha * smoothedY + (1f - alpha) * y
        smoothedZ = alpha * smoothedZ + (1f - alpha) * z

        val xyNorm = sqrt(smoothedX * smoothedX + smoothedY * smoothedY)
        if (xyNorm > 1.5f) {
            // 0° means upright portrait level
            val rawRoll = Math.toDegrees(atan2(smoothedX.toDouble(), smoothedY.toDouble())).toFloat()
            rollDegrees = when {
                abs(rawRoll) <= 45f -> rawRoll
                rawRoll > 45f && rawRoll < 135f -> rawRoll - 90f
                rawRoll < -45f && rawRoll > -135f -> rawRoll + 90f
                rawRoll >= 135f -> rawRoll - 180f
                else -> rawRoll + 180f
            }
        }
        pitchDegrees = Math.toDegrees(atan2(smoothedZ.toDouble(), xyNorm.toDouble())).toFloat()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
