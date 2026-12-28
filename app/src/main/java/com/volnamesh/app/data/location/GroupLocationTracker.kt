package com.volnamesh.app.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.BatteryManager
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.domain.mesh.GroupLocationPayload
import com.volnamesh.app.domain.mesh.GroupLocationPayloadCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.transport.HybridTransportManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Explicit opt-in group location broadcaster. Android throttling may delay updates
 * in background; 20 seconds is a requested interval, not a hard real-time guarantee.
 */
@Singleton
class GroupLocationTracker @Inject constructor(
    @ApplicationContext context: Context,
    private val channelKeys: ChannelKeyProvider,
    private val encryption: MeshPacketEncryption,
    private val identity: NodeIdentityStore,
    private val transport: HybridTransportManager
) {
    private val appContext = context.applicationContext
    private val fusedClient = LocationServices.getFusedLocationProviderClient(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = AtomicBoolean(false)
    private val mutableSharing = MutableStateFlow(false)
    val sharing: StateFlow<Boolean> = mutableSharing.asStateFlow()
    private val publishMutex = Mutex()
    @Volatile private var activeChannelId: Int? = null
    @Volatile private var lastSentLocation: Location? = null
    @Volatile private var lastSentAtMillis: Long = 0L

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            scope.launch { publish(location) }
        }
    }

    @Synchronized
    fun start(channelId: Int) {
        require(channelId in 2..99) { "Групповая геопозиция доступна только в закрытых каналах 02–99." }
        if (activeChannelId == channelId) return
        // Never keep broadcasting to the previous channel if a new channel cannot start.
        stop()
        check(hasLocationPermission()) {
            "Для группового трекинга разрешите доступ к геопозиции."
        }
        check(channelKeys.keyFor(channelId) != null) {
            "Сначала разблокируй закрытый канал для обмена геопозицией."
        }
        activeChannelId = channelId
        val request = LocationRequest.Builder(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            LOCATION_POLL_INTERVAL_MILLIS
        )
            .setMinUpdateIntervalMillis(LOCATION_POLL_INTERVAL_MILLIS)
            .setMinUpdateDistanceMeters(0f)
            .build()
        try {
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
                .addOnSuccessListener {
                    active.set(true)
                    mutableSharing.value = true
                }
                .addOnFailureListener {
                    active.set(false)
                    mutableSharing.value = false
                    activeChannelId = null
                }
        } catch (security: SecurityException) {
            active.set(false)
            mutableSharing.value = false
            activeChannelId = null
            throw IllegalStateException("Нет разрешения на геолокацию.", security)
        }
    }

    @Synchronized
    fun stop() {
        active.set(false)
        mutableSharing.value = false
        activeChannelId = null
        lastSentLocation = null
        lastSentAtMillis = 0L
        fusedClient.removeLocationUpdates(callback)
    }

    fun isActive(): Boolean = activeChannelId != null

    private suspend fun publish(location: Location) = publishMutex.withLock {
        if (!active.get()) return@withLock
        val channelId = activeChannelId ?: return@withLock
        val now = System.currentTimeMillis()
        val previous = lastSentLocation
        val movedEnough = previous == null || previous.distanceTo(location) >= MIN_DISTANCE_METERS
        val intervalElapsed = now - lastSentAtMillis >= UPDATE_INTERVAL_MILLIS
        if (!movedEnough && !intervalElapsed) return@withLock
        val key = channelKeys.keyFor(channelId) ?: return@withLock
        val batteryManager = appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val battery = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 } ?: 0
        val payload = GroupLocationPayload(
            latitude = location.latitude,
            longitude = location.longitude,
            speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).coerceAtLeast(0f) else 0f,
            batteryPercent = battery.toByte(),
            timestampEpochMillis = location.time.takeIf { it > 0L } ?: now
        )
        val packet = encryption.seal(
            plaintext = GroupLocationPayloadCodec.encode(payload),
            key = key,
            senderId = identity.getOrCreateNodeId(),
            channelId = channelId,
            payloadType = MeshPayloadType.GROUP_LOCATION
        )
        if (transport.send(packet)) {
            lastSentLocation = Location(location)
            lastSentAtMillis = now
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        const val UPDATE_INTERVAL_MILLIS = 20_000L
        private const val LOCATION_POLL_INTERVAL_MILLIS = 5_000L
        const val MIN_DISTANCE_METERS = 15f
    }
}
