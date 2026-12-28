package com.volnamesh.app.ui.screens.radar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Device-only compass and one-shot location provider.
 *
 * The heading is magnetic north, not a map bearing. Location is requested only
 * after an explicit SOS-related action or while resolving an incoming SOS.
 */
class CompassSensorManager(context: Context) : SensorEventListener {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val accelerometer = FloatArray(3)
    private val magnetometer = FloatArray(3)
    private var hasAccelerometer = false
    private var hasMagnetometer = false
    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private val mutableHeading = MutableStateFlow<Float?>(null)
    val headingDegrees: StateFlow<Float?> = mutableHeading.asStateFlow()

    private val mutableLocation = MutableStateFlow<Location?>(null)
    val currentLocation: StateFlow<Location?> = mutableLocation.asStateFlow()

    @Volatile
    private var listening = false

    @Synchronized
    fun start() {
        if (listening) return
        listening = true
        hasAccelerometer = false
        hasMagnetometer = false

        val gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magneticSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (gravitySensor != null) {
            sensorManager.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_UI)
        }
        if (magneticSensor != null) {
            sensorManager.registerListener(this, magneticSensor, SensorManager.SENSOR_DELAY_UI)
        }
        if (gravitySensor == null || magneticSensor == null) {
            mutableHeading.value = null
        }
    }

    @Synchronized
    fun stop() {
        if (!listening) return
        listening = false
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        synchronized(this) {
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    event.values.copyInto(accelerometer, endIndex = minOf(event.values.size, accelerometer.size))
                    hasAccelerometer = true
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    event.values.copyInto(magnetometer, endIndex = minOf(event.values.size, magnetometer.size))
                    hasMagnetometer = true
                }
            }

            if (!hasAccelerometer || !hasMagnetometer) return
            if (!SensorManager.getRotationMatrix(rotationMatrix, null, accelerometer, magnetometer)) return
            SensorManager.getOrientation(rotationMatrix, orientationAngles)
            val degrees = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
            mutableHeading.value = (degrees + 360f) % 360f
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    suspend fun refreshCurrentLocation(): Location {
        val hasFine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        check(hasFine || hasCoarse) {
            "Для определения координат SOS разрешите геолокацию в разрешениях приложения."
        }

        val provider = when {
            hasFine && runCatching {
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            }.getOrDefault(false) -> LocationManager.GPS_PROVIDER
            hasCoarse && runCatching {
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false) -> LocationManager.NETWORK_PROVIDER
            else -> throw IllegalStateException("Нет доступного провайдера геолокации. Включите GPS.")
        }

        val location = try {
            withTimeout(12_000L) {
                suspendCancellableCoroutine<Location> { continuation ->
                    val cancellation = CancellationSignal()
                    continuation.invokeOnCancellation { cancellation.cancel() }
                    val executor: Executor = ContextCompat.getMainExecutor(appContext)
                    try {
                        LocationManagerCompat.getCurrentLocation(
                            locationManager,
                            provider,
                            cancellation,
                            executor
                        ) { result ->
                            if (!continuation.isActive) return@getCurrentLocation
                            if (result != null) {
                                continuation.resume(result)
                            } else {
                                continuation.resumeWithException(
                                    IllegalStateException("Не удалось получить координаты. Попробуйте выйти на открытое место.")
                                )
                            }
                        }
                    } catch (exception: SecurityException) {
                        continuation.resumeWithException(
                            IllegalStateException("Нет разрешения на геолокацию.", exception)
                        )
                    } catch (exception: RuntimeException) {
                        continuation.resumeWithException(exception)
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            throw IllegalStateException("GPS не ответил за 12 секунд. Попробуйте ещё раз.")
        }

        mutableLocation.value = location
        return location
    }
}
