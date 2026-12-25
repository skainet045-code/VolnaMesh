package com.volnamesh.app.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Explicitly started GPS location source for SOS and offline compass.
 * It does not request or retain location updates when the feature is not in use.
 */
class DeviceLocationSource(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val mutableLocation = MutableStateFlow<Location?>(null)
    val location: StateFlow<Location?> = mutableLocation.asStateFlow()

    @Volatile
    private var started = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (isUsable(location)) mutableLocation.value = Location(location)
        }

        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) {
            if (provider == LocationManager.GPS_PROVIDER) mutableLocation.value = null
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(): Boolean {
        if (started) return true
        if (!hasFineLocationPermission()) return false

        val providerEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        if (!providerEnabled) return false

        val lastKnown = runCatching {
            locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        }.getOrNull()
        mutableLocation.value = lastKnown?.takeIf(::isUsable)?.let { Location(it) }

        return try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                MIN_UPDATE_INTERVAL_MS,
                MIN_UPDATE_DISTANCE_METERS,
                listener,
                Looper.getMainLooper()
            )
            started = true
            true
        } catch (_: SecurityException) {
            mutableLocation.value = null
            false
        } catch (_: IllegalArgumentException) {
            mutableLocation.value = null
            false
        }
    }

    @Synchronized
    fun stop() {
        if (started) {
            runCatching { locationManager.removeUpdates(listener) }
        }
        started = false
        mutableLocation.value = null
    }

    fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    private fun isUsable(location: Location): Boolean {
        if (!location.latitude.isFinite() || location.latitude !in -90.0..90.0) return false
        if (!location.longitude.isFinite() || location.longitude !in -180.0..180.0) return false
        val ageNanos = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        return ageNanos in 0..MAX_FIX_AGE_NANOS
    }

    companion object {
        private const val MIN_UPDATE_INTERVAL_MS = 1_000L
        private const val MIN_UPDATE_DISTANCE_METERS = 1f
        private const val MAX_FIX_AGE_NANOS = 120_000_000_000L
    }
}
