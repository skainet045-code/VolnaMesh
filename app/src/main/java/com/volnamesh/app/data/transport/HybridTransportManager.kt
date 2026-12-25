package com.volnamesh.app.data.transport

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.core.content.ContextCompat
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.data.transport.ble.BlePowerMode
import com.volnamesh.app.data.transport.ble.BlePowerProfile
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshRouter
import com.volnamesh.app.domain.mesh.transport.MeshTransport
import com.volnamesh.app.domain.mesh.transport.TransportConnectionState
import com.volnamesh.app.domain.mesh.transport.TransportId
import com.volnamesh.app.domain.mesh.transport.TransportStatus
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates the BLE, Wi-Fi Direct, RFCOMM and optional MQTT adapters.
 * One MeshRouter instance is shared by every ingress path to prevent cross-transport loops.
 */
class HybridTransportManager(
    context: Context,
    transports: List<MeshTransport>,
    private val router: MeshRouter,
    bridgeEnabledInitially: Boolean = true
) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val adapters = transports.associateBy { it.id }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private var collectorsJob: Job? = null
    private val _bridgeEnabled = MutableStateFlow(bridgeEnabledInitially)
    val bridgeEnabled = _bridgeEnabled.asStateFlow()
    private val _batteryPercent = MutableStateFlow(100)
    private val _screenInteractive = MutableStateFlow(true)
    private val _pttActive = MutableStateFlow(false)
    private val _networkState = MutableStateFlow(HybridNetworkState.OFFLINE_MESH)
    val networkState = _networkState.asStateFlow()
    private val _transportStatuses = MutableStateFlow<Map<TransportId, TransportStatus>>(emptyMap())
    val transportStatuses = _transportStatuses.asStateFlow()
    private val _localPackets = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 128)
    val localPackets: Flow<MeshPacket> = _localPackets.asSharedFlow()
    private var hasInternet = false
    private val mqttLifecycleMutex = Mutex()
    private var mqttStarted = false
    private var batteryReceiverRegistered = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_LOW -> updateBatteryPercent(15)
                Intent.ACTION_SCREEN_ON -> {
                    _screenInteractive.value = true
                    syncBlePowerMode()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    _screenInteractive.value = false
                    syncBlePowerMode()
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                    if (level >= 0 && scale > 0) {
                        updateBatteryPercent((level * 100 / scale).coerceIn(0, 100))
                    }
                }
            }
        }
    }

    init {
        require(adapters.size == transports.size) { "Transport IDs must be unique" }
        require(adapters.containsKey(TransportId.BLE)) { "BLE transport is required for local discovery" }
    }

    fun setBridgeEnabled(enabled: Boolean) {
        _bridgeEnabled.value = enabled
        updateNetworkState()
        syncMqttAvailability()
        syncBlePowerMode()
    }

    fun setScreenInteractive(interactive: Boolean) {
        _screenInteractive.value = interactive
        syncBlePowerMode()
    }

    fun setPttActive(active: Boolean) {
        _pttActive.value = active
        syncBlePowerMode()
    }

    /** ACTION_BATTERY_CHANGED / ACTION_BATTERY_LOW receiver should update this value. */
    fun updateBatteryPercent(percent: Int) {
        require(percent in 0..100)
        _batteryPercent.value = percent
        updateNetworkState()
        syncMqttAvailability()
        syncBlePowerMode()
    }

    suspend fun start() {
        if (!started.compareAndSet(false, true)) return
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        _screenInteractive.value = powerManager?.isInteractive == true
        syncBlePowerMode()
        registerNetworkCallback()
        collectorsJob = scope.launch {
            adapters.values.forEach { transport ->
                launch {
                    transport.status.collect { status ->
                        _transportStatuses.value = _transportStatuses.value + (transport.id to status)
                        updateNetworkState()
                    }
                }
                launch {
                    transport.incoming.collect { packet -> handleIncoming(transport.id, packet) }
                }
            }
        }
        adapters.values.filter { it.id != TransportId.MQTT }.forEach { transport ->
            runCatching { transport.start() }.onFailure { error ->
                _transportStatuses.value = _transportStatuses.value + (
                    transport.id to TransportStatus(
                        TransportConnectionState.FAILED,
                        lastError = error.message ?: "Transport start failed"
                    )
                )
            }
        }
        updateNetworkState()
        syncMqttAvailability()
    }

    suspend fun stop() {
        if (!started.compareAndSet(true, false)) return
        collectorsJob?.cancel()
        collectorsJob = null
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        if (batteryReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(batteryReceiver) }
            batteryReceiverRegistered = false
        }
        mqttLifecycleMutex.withLock {
            if (mqttStarted) runCatching { adapters[TransportId.MQTT]?.stop() }
            mqttStarted = false
        }
        adapters.values.filter { it.id != TransportId.MQTT }.toList().asReversed()
            .forEach { runCatching { it.stop() } }
        _transportStatuses.value = adapters.keys.associateWith { TransportStatus() }
        _networkState.value = HybridNetworkState.OFFLINE_MESH
    }

    /** Sends a locally-created packet over every currently usable transport. */
    suspend fun send(packet: MeshPacket): Result<Unit> {
        if (!started.get()) return Result.failure(IllegalStateException("Hybrid transport is stopped"))
        if (!router.markOrigin(packet)) {
            return Result.failure(IllegalArgumentException("Packet ID was already used by this node"))
        }
        val targets = availableTransportIds()
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No usable Mesh transport"))
        val failures = mutableListOf<Throwable>()
        var sent = 0
        targets.forEach { id ->
            val transport = adapters[id] ?: return@forEach
            transport.send(packet).onSuccess { sent++ }.onFailure { failures += it }
        }
        return if (sent > 0) Result.success(Unit) else Result.failure(
            failures.firstOrNull() ?: IllegalStateException("Packet could not be sent")
        )
    }

    private suspend fun handleIncoming(source: TransportId, packet: MeshPacket) {
        if (!started.get()) return
        val available = availableTransportIds()
        val decision = router.accept(packet, source, available)
        if (decision.duplicate) return
        if (decision.deliverLocally) _localPackets.emit(packet)
        val relay = decision.relayPacket ?: return
        decision.relayTargets.forEach { target ->
            if (target == TransportId.MQTT || source == TransportId.MQTT) {
                if (!BridgePolicy.shouldBridge(
                        enabled = _bridgeEnabled.value,
                        batteryPercent = _batteryPercent.value,
                        ttl = packet.ttl,
                        source = source,
                        target = target
                    )
                ) return@forEach
            }
            adapters[target]?.send(relay)
        }
    }

    private fun availableTransportIds(): Set<TransportId> =
        adapters.filterValues { it.status.value.isUsable }.keys

    private fun registerNetworkCallback() {
        if (!batteryReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(
                appContext,
                batteryReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            batteryReceiverRegistered = true
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { connectivity.registerNetworkCallback(request, networkCallback) }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            hasInternet = true
            updateNetworkState()
            syncMqttAvailability()
        }

        override fun onLost(network: Network) {
            hasInternet = connectivity.activeNetwork?.let { active ->
                connectivity.getNetworkCapabilities(active)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            } ?: false
            updateNetworkState()
            syncMqttAvailability()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            updateNetworkState()
            syncMqttAvailability()
        }
    }

    /** MQTT is stopped entirely without internet, when the bridge is disabled, or at <=15% battery. */
    private fun syncMqttAvailability() {
        if (!started.get()) return
        val mqtt = adapters[TransportId.MQTT] ?: return
        val shouldRun = hasInternet &&
            BridgePolicy.effectiveBridgeEnabled(_bridgeEnabled.value, _batteryPercent.value)
        scope.launch {
            mqttLifecycleMutex.withLock {
                if (!started.get()) return@withLock
                if (shouldRun && !mqttStarted) {
                    runCatching { mqtt.start() }
                        .onSuccess { mqttStarted = true }
                        .onFailure { error ->
                            _transportStatuses.value = _transportStatuses.value + (
                                TransportId.MQTT to TransportStatus(
                                    TransportConnectionState.FAILED,
                                    lastError = error.message ?: "MQTT start failed"
                                )
                            )
                        }
                } else if (!shouldRun && mqttStarted) {
                    runCatching { mqtt.stop() }
                    mqttStarted = false
                }
            }
        }
    }

    private fun updateNetworkState() {
        val localAvailable = adapters
            .filterKeys { it != TransportId.MQTT }
            .values.any { it.status.value.isUsable }
        val mqttConnected = adapters[TransportId.MQTT]?.status?.value?.state ==
            TransportConnectionState.CONNECTED && hasInternet &&
            BridgePolicy.effectiveBridgeEnabled(_bridgeEnabled.value, _batteryPercent.value)
        _networkState.value = BridgePolicy.networkState(localAvailable, mqttConnected)
    }
}
