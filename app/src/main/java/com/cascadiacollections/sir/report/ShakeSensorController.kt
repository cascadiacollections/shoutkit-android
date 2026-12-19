package com.cascadiacollections.sir.report

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Registers the accelerometer only while the caller asks it to, typically between
 * `onResume` and `onPause`, so a backgrounded app uses no sensor battery.
 */
class ShakeSensorController(
    private val sensorManager: SensorManager,
    private val onShake: () -> Unit,
    private val detector: ShakeDetector = ShakeDetector()
) : SensorEventListener {

    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    val isAvailable: Boolean
        get() = accelerometer != null

    fun start() {
        val sensor = accelerometer ?: return
        if (registered) return
        detector.reset()
        registered = sensorManager.registerListener(
            this,
            sensor,
            SensorManager.SENSOR_DELAY_GAME,
            mainHandler
        )
    }

    fun stop() {
        if (!registered) return
        sensorManager.unregisterListener(this)
        registered = false
        detector.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val triggered = detector.onSample(
            x = event.values[0],
            y = event.values[1],
            z = event.values[2],
            timestampMs = SystemClock.elapsedRealtime()
        )
        if (triggered) onShake()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
