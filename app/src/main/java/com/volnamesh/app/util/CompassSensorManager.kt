package com.volnamesh.app.util

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.volnamesh.app.domain.sos.CompassMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Lifecycle-controlled magnetic compass based on the device accelerometer and magnetometer.
 * Call start while the radar screen is visible, and always call stop when it leaves.
 */
class CompassSensorManager(context: Context) : SensorEventListener {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val mutableAzimuthDegrees = MutableStateFlow<Float?>(null)
    val azimuthDegrees: StateFlow<Float?> = mutableAzimuthDegrees.asStateFlow()

    private var gravity: FloatArray? = null
    private var geomagnetic: FloatArray? = null
    private var isStarted = false

    val isAvailable: Boolean
        get() = accelerometer != null && magnetometer != null

    @Synchronized
    fun start(): Boolean {
        if (isStarted) return isAvailable
        val accelerationSensor = accelerometer ?: return false
        val magneticSensor = magnetometer ?: return false

        val accelerationRegistered = sensorManager.registerListener(
            this,
            accelerationSensor,
            SensorManager.SENSOR_DELAY_UI
        )
        val magneticRegistered = sensorManager.registerListener(
            this,
            magneticSensor,
            SensorManager.SENSOR_DELAY_UI
        )
        if (!accelerationRegistered || !magneticRegistered) {
            sensorManager.unregisterListener(this)
            mutableAzimuthDegrees.value = null
            return false
        }

        gravity = null
        geomagnetic = null
        isStarted = true
        return true
    }

    @Synchronized
    fun stop() {
        if (isStarted) sensorManager.unregisterListener(this)
        isStarted = false
        gravity = null
        geomagnetic = null
        mutableAzimuthDegrees.value = null
    }

    @Synchronized
    override fun onSensorChanged(event: SensorEvent) {
        if (!isStarted) return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> gravity = lowPass(event.values, gravity)
            Sensor.TYPE_MAGNETIC_FIELD -> geomagnetic = lowPass(event.values, geomagnetic)
            else -> return
        }

        val gravityVector = gravity ?: return
        val magneticVector = geomagnetic ?: return
        val rotation = FloatArray(9)
        val inclination = FloatArray(9)
        if (!SensorManager.getRotationMatrix(rotation, inclination, gravityVector, magneticVector)) {
            mutableAzimuthDegrees.value = null
            return
        }

        val adjusted = FloatArray(9)
        val axes = displayAxes(windowManager.defaultDisplay.rotation)
        if (!SensorManager.remapCoordinateSystem(rotation, axes.first, axes.second, adjusted)) {
            mutableAzimuthDegrees.value = null
            return
        }

        val orientation = FloatArray(3)
        SensorManager.getOrientation(adjusted, orientation)
        val degrees = Math.toDegrees(orientation[0].toDouble()).toFloat()
        mutableAzimuthDegrees.value = CompassMath.normalize(degrees)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
            mutableAzimuthDegrees.value = null
        }
    }

    private fun lowPass(input: FloatArray, previous: FloatArray?): FloatArray {
        val old = previous ?: return input.clone()
        return FloatArray(input.size) { index ->
            old[index] + FILTER_ALPHA * (input[index] - old[index])
        }
    }

    private fun displayAxes(rotation: Int): Pair<Int, Int> = when (rotation) {
        Surface.ROTATION_90 ->
            SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 ->
            SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 ->
            SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else ->
            SensorManager.AXIS_X to SensorManager.AXIS_Y
    }

    companion object {
        private const val FILTER_ALPHA = 0.18f
    }
}
