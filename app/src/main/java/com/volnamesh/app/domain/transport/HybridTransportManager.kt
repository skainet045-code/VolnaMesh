package com.volnamesh.app.domain.transport

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.IncomingPacketConflictException
import com.volnamesh.app.core.settings.MqttIdentityStore
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.mesh.MeshRouter
import com.volnamesh.app.domain.mesh.MeshRoutingDecision
import com.volnamesh.app.core.power.BatteryStatus
import com.volnamesh.app.core.power.EffectivePowerProfile
import com.volnamesh.app.core.power.PowerProfile
import com.volnamesh.app.core.power.PowerProfilePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Offline-first coordinator for BLE, Wi-Fi Direct and optional MQTT.
 *
 * Network validation and battery events are supplied by platform monitors;
 * transport orchestration and packet routing remain independently testable.
 */
data class MeshPacketDelivery(val packet: MeshPacket, val ingress: MeshTransportId)

private data class ScanPolicySnapshot(
    val screenInteractive: Boolean,
    val battery: BatteryStatus,
    val pttActive: Boolean,
    val powerProfile: PowerProfile
)

class HybridTransportManager(
    transports: List<MeshTransport>,
    private val router: MeshRouter,
    private val internetValidated: StateFlow<Boolean>,
    private val batteryStatus: StateFlow<BatteryStatus>,
    private val screenInteractive: StateFlow<Boolean> = MutableStateFlow(true),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    bridgeEnabledByDefault: Boolean = true,
    private val selectedPowerProfile: StateFlow<PowerProfile> = MutableStateFlow(PowerProfile.BALANCED),
    private val settingsStore: MqttIdentityStore? = null
) {
    private val transportList = transports.toList()
    private val transportsById = transportList.associateBy { it.id }
    private val bleTransport = requireTransport(MeshTransportId.BLE)
    private val wifiTransport = requireTransport(MeshTransportId.WIFI_DIRECT)
    private val mqttTransport = requireTransport(MeshTransportId.INTERNET_MQTT)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lifecycleMutex = Mutex()
    private val mutableRequestedBridge = MutableStateFlow(bridgeEnabledByDefault)
    private val mutablePttActive = MutableStateFlow(false)
    private val mutableEffectiveBridge = MutableStateFlow(false)
    private val mutableNetworkMode = MutableStateFlow(NetworkMode.OFFLINE_MESH)
    private val mutableInternetAvailable = MutableStateFlow(internetValidated.value)
    private val mutableEffectivePowerProfile = MutableStateFlow(
        PowerProfilePolicy.resolve(
            selectedPowerProfile.value,
            batteryStatus.value.percent,
            batteryStatus.value.systemLow
        )
    )
    // Keep a bounded in-process inbox for temporary UI subscriber gaps.
    // Process-death durability still requires the Room inbox.
    private val mutableIncoming = MutableSharedFlow<MeshPacket>(
        replay = INCOMING_PACKET_REPLAY_CAPACITY,
        extraBufferCapacity = INCOMING_PACKET_CAPACITY
    )

    val bleDiagnostic: StateFlow<String?> =
        (bleTransport as? MeshTransportDiagnostics)?.diagnosticMessage ?: MutableStateFlow(null)
    val wifiDiagnostic: StateFlow<String?> =
        (wifiTransport as? MeshTransportDiagnostics)?.diagnosticMessage ?: MutableStateFlow(null)
    val internetBridgeStatus: StateFlow<TransportStatus> = mqttTransport.state
    val internetBridgeDiagnostic: StateFlow<String?> =
        (mqttTransport as? MeshTransportDiagnostics)?.diagnosticMessage ?: MutableStateFlow(null)

    val bridgeEnabledByUser: StateFlow<Boolean> = mutableRequestedBridge
    val effectiveBridgeEnabled: StateFlow<Boolean> = mutableEffectiveBridge
    val networkMode: StateFlow<NetworkMode> = mutableNetworkMode
    val effectivePowerProfile: StateFlow<EffectivePowerProfile> = mutableEffectivePowerProfile
    val incomingPackets: SharedFlow<MeshPacket> = mutableIncoming.asSharedFlow()
    private val mutableIncomingDeliveries = MutableSharedFlow<MeshPacketDelivery>(
        replay = INCOMING_PACKET_REPLAY_CAPACITY,
        extraBufferCapacity = INCOMING_PACKET_CAPACITY
    )
    val incomingDeliveries: SharedFlow<MeshPacketDelivery> = mutableIncomingDeliveries.asSharedFlow()

    private val jobs = mutableListOf<Job>()
    @Volatile
    private var started = false
    @Volatile
    private var activeChannelTopics: Map<Int, String> = emptyMap()

    init {
        require(transportList.size == transportsById.size) {
            "Only one instance of each Mesh transport may be registered"
        }
        require(transportList.size == REQUIRED_TRANSPORTS.size &&
            transportsById.keys.containsAll(REQUIRED_TRANSPORTS)
        ) {
            "Hybrid manager requires BLE, Wi-Fi Direct and MQTT transports"
        }
        settingsStore?.let { store ->
            scope.launch(dispatcher) {
                store.bridgeEnabled.collect { mutableRequestedBridge.value = it }
            }
        }
        scope.launch(dispatcher) {
            internetValidated.collect { available ->
                if (available) {
                    mutableInternetAvailable.value = true
                } else {
                    delay(INTERNET_DISCONNECT_DEBOUNCE_MILLIS)
                    if (!internetValidated.value) mutableInternetAvailable.value = false
                }
            }
        }
        scope.launch(dispatcher) {
            combine(selectedPowerProfile, batteryStatus) { selected, battery ->
                PowerProfilePolicy.resolve(selected, battery.percent, battery.systemLow)
            }.distinctUntilChanged().collect { state ->
                transportList.forEach { transport -> transport.updatePowerProfile(state.effective) }
                mutableEffectivePowerProfile.value = state
            }
        }
    }

    suspend fun start(
        channelTopics: Map<Int, String> = activeChannelTopics.ifEmpty {
            mapOf(DEFAULT_CHANNEL_ID to PUBLIC_CHANNEL_TOPIC)
        }
    ) = lifecycleMutex.withLock {
        if (started) return@withLock
        // Read the persisted opt-out before any transport can start; otherwise a
        // cold launch could briefly enable MQTT using the in-memory default.
        settingsStore?.let { store ->
            // Fail closed if settings cannot be read: never enable Internet relay
            // on an uncertain persisted preference.
            mutableRequestedBridge.value = runCatching { store.bridgeEnabled.first() }
                .getOrDefault(false)
        }
        require(channelTopics.isNotEmpty() && channelTopics.keys.all { it in 1..99 }) {
            "Channel topic map must contain valid Mesh channel IDs"
        }

        transportList.forEach { it.configureChannelTopics(channelTopics) }
        activeChannelTopics = channelTopics.toMap()
        val startedLocalTransports = mutableListOf<MeshTransport>()

        try {
            // Attach ingress collectors before opening radios. Several transports can emit
            // immediately after start(); subscribing afterwards silently loses first packets.
            // Mark the coordinator active first so routeIncoming accepts those early frames.
            started = true
            transportList.forEach { transport ->
                jobs += scope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
                    transport.incomingPackets.collect { bytes ->
                        routeIncoming(transport.id, bytes)
                    }
                }
            }

            // BLE and Wi-Fi Direct are independent radios. A missing permission,
            // disabled adapter, or unsupported radio must not tear down the other path.
            listOf(bleTransport, wifiTransport).forEach { transport ->
                try {
                    transport.start()
                    startedLocalTransports += transport
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The transport exposes FAILED/STOPPED state; keep the other radio alive.
                }
            }
            // The coordinator remains active even if neither radio is available; outgoing
            // durable work can wait while the UI reports unavailable links.

            jobs += scope.launch(dispatcher) {
                combine(
                    mutableInternetAvailable,
                    batteryStatus,
                    mutableRequestedBridge,
                    mutableEffectivePowerProfile
                ) { internet, battery, requested, effectiveProfile ->
                    effectiveProfile.effective != PowerProfile.SURVIVAL &&
                        HybridTransportPolicy.shouldRunInternetBridge(
                            userEnabled = requested,
                            internetValidated = internet,
                            batteryPercent = battery.percent,
                            systemLow = battery.systemLow
                        )
                }.distinctUntilChanged().collect { shouldRunBridge ->
                    mutableEffectiveBridge.value = shouldRunBridge
                    if (shouldRunBridge) {
                        if (mqttTransport.state.value == TransportStatus.STOPPED ||
                            mqttTransport.state.value == TransportStatus.FAILED
                        ) {
                            runCatching { mqttTransport.start() }
                        }
                    } else if (mqttTransport.state.value != TransportStatus.STOPPED) {
                        runCatching { mqttTransport.stop() }
                    }
                }
            }

            jobs += scope.launch(dispatcher) {
                combine(
                    screenInteractive,
                    batteryStatus,
                    mutablePttActive,
                    mutableEffectivePowerProfile
                ) { screenOn, battery, pttActive, profile ->
                    ScanPolicySnapshot(screenOn, battery, pttActive, profile.effective)
                }.distinctUntilChanged().collect { snapshot ->
                    bleTransport.updateActivityContext(
                        screenInteractive = snapshot.screenInteractive,
                        pttActive = snapshot.pttActive,
                        batteryPercent = snapshot.battery.percent,
                        batteryLow = snapshot.battery.systemLow
                    )
                    bleTransport.updatePowerProfile(snapshot.powerProfile)
                }
            }

            jobs += scope.launch(dispatcher) {
                combine(
                    bleTransport.state,
                    wifiTransport.state,
                    mqttTransport.state,
                    mutableEffectiveBridge
                ) { bleState, wifiState, mqttState, bridgeEnabled ->
                    HybridTransportPolicy.resolveNetworkMode(
                        mqttConnected = bridgeEnabled && mqttState == TransportStatus.CONNECTED,
                        localMeshConnected = bleState == TransportStatus.CONNECTED ||
                            wifiState == TransportStatus.CONNECTED
                    )
                }.distinctUntilChanged().collect { mutableNetworkMode.value = it }
            }
        } catch (exception: Exception) {
            started = false
            jobs.forEach { it.cancel() }
            jobs.clear()
            startedLocalTransports.asReversed().forEach { transport ->
                runCatching { transport.stop() }
            }
            mutableEffectiveBridge.value = false
            mutableNetworkMode.value = NetworkMode.OFFLINE_MESH
            throw exception
        }
    }

    /** Waits for the foreground service's transport startup before audio/text sends. */
    suspend fun awaitStarted(timeoutMillis: Long = 8_000L): Boolean {
        if (started) return true
        return withTimeoutOrNull(timeoutMillis) {
            while (!started) delay(25L)
            true
        } ?: false
    }

    fun setBridgeEnabled(enabled: Boolean) {
        mutableRequestedBridge.value = enabled
        settingsStore?.let { store -> scope.launch(dispatcher) { store.setBridgeEnabled(enabled) } }
    }

    fun setPttActive(active: Boolean) {
        mutablePttActive.value = active
    }

    /**
     * Re-subscribes MQTT to the selected channel set without restarting local BLE/Wi-Fi.
     * Used by the channel selector when a user changes channels after Mesh startup.
     */
    suspend fun updateChannelTopics(channelTopics: Map<Int, String>) = lifecycleMutex.withLock {
        require(channelTopics.isNotEmpty() && channelTopics.keys.all { it in 1..99 }) {
            "Channel topic map must contain valid Mesh channel IDs"
        }
        require(channelTopics.values.all(::isValidChannelTopic)) {
            "Channel topics must be valid VolnaMesh v1 topics"
        }

        val previousTopics = activeChannelTopics
        val bridgeShouldRun = mutableEffectiveBridge.value
        mqttTransport.stop()

        try {
            mqttTransport.configureChannelTopics(channelTopics)
            activeChannelTopics = channelTopics.toMap()
            if (started && bridgeShouldRun) mqttTransport.start()
        } catch (exception: Exception) {
            runCatching { mqttTransport.stop() }
            runCatching { mqttTransport.configureChannelTopics(previousTopics) }
            activeChannelTopics = previousTopics
            if (started && bridgeShouldRun) {
                runCatching { mqttTransport.start() }
            }
            throw exception
        }
    }

    /** Routes a locally originated packet through every currently connected transport. */
    suspend fun send(packet: MeshPacket, retryPreviouslyAcceptedPacket: Boolean = false): Boolean {
        if (!started) return false
        // Survival permits only locally originated SOS; incoming packets are still received
        // and relayed by routeIncoming so the rest of the mesh remains useful.
        if (mutableEffectivePowerProfile.value.effective == PowerProfile.SURVIVAL &&
            packet.payloadType !in setOf(MeshPayloadType.SOS, MeshPayloadType.SOS_BEACON, MeshPayloadType.SOS_BEACON_TEXT)
        ) return false
        val decision = try {
            router.accept(
                packet = packet,
                ingress = null,
                availableTransports = availableTransportIds(),
                bridgeEnabled = mutableEffectiveBridge.value,
                retryPreviouslyAcceptedLocalPacket = retryPreviouslyAcceptedPacket
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Fail closed: never send when durable replay state cannot be checked.
            return false
        } ?: return false

        val relayPacket = decision.forwardedPacket ?: return false
        if (decision.targetTransports.isEmpty()) return false
        val encoded = MeshPacketCodec.encode(relayPacket)
        var delivered = false

        decision.targetTransports.forEach { transportId ->
            val transport = transportsById[transportId] ?: return@forEach
            val success = runCatching { transport.send(encoded) }.getOrDefault(false)
            delivered = delivered || success
        }
        return delivered
    }

    suspend fun stop() = lifecycleMutex.withLock {
        if (!started) return@withLock
        started = false
        jobs.toList().forEach { it.cancelAndJoin() }
        jobs.clear()

        transportList.asReversed().forEach { transport ->
            runCatching { transport.stop() }
        }
        mutableEffectiveBridge.value = false
        mutableNetworkMode.value = NetworkMode.OFFLINE_MESH
    }

    private suspend fun routeIncoming(ingress: MeshTransportId, encodedPacket: ByteArray) {
        if (!started || encodedPacket.isEmpty() ||
            encodedPacket.size > MAX_ENCODED_PACKET_BYTES
        ) return

        val packet = runCatching { MeshPacketCodec.decode(encodedPacket) }.getOrNull() ?: return
        // PTT audio is real-time local traffic. Never accept delayed broker copies:
        // MQTT is deliberately excluded from the PTT route in both directions.
        if (ingress == MeshTransportId.INTERNET_MQTT &&
            packet.payloadType == MeshPayloadType.PTT_AUDIO
        ) {
            runCatching {
                (mqttTransport as? MeshTransportIncomingAcknowledger)
                    ?.acknowledgeIncoming(packet.packetId)
            }
            return
        }
        var decision: MeshRoutingDecision? = null
        var acceptedByRouter = false
        var retryDelayMillis = INITIAL_INGRESS_RETRY_DELAY_MILLIS

        // Room failures must not kill this transport's only collector or discard a frame.
        // Suspending here backpressures Wi-Fi; BLE can reject new GATT writes when its
        // bounded flow fills; MQTT keeps the QoS 1 delivery unacknowledged.
        while (started && !acceptedByRouter) {
            try {
                decision = router.accept(
                    packet = packet,
                    ingress = ingress,
                    availableTransports = availableTransportIds(),
                    bridgeEnabled = mutableEffectiveBridge.value
                )
                acceptedByRouter = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IncomingPacketConflictException) {
                // A packet ID reused for different authenticated content is a
                // deterministic invalid frame, not a transient Room outage.
                if (ingress == MeshTransportId.INTERNET_MQTT) {
                    runCatching {
                        (mqttTransport as? MeshTransportIncomingAcknowledger)
                            ?.acknowledgeIncoming(packet.packetId)
                    }
                }
                return
            } catch (_: Exception) {
                delay(retryDelayMillis)
                retryDelayMillis =
                    (retryDelayMillis * 2L).coerceAtMost(MAX_INGRESS_RETRY_DELAY_MILLIS)
            }
        }
        if (!acceptedByRouter || !started) return

        // The router's Room transaction has committed (or confirmed an already durable
        // duplicate) before the broker is told that its QoS 1 delivery is complete.
        if (ingress == MeshTransportId.INTERNET_MQTT) {
            runCatching {
                (mqttTransport as? MeshTransportIncomingAcknowledger)
                    ?.acknowledgeIncoming(packet.packetId)
            }
        }

        val accepted = decision ?: return
        mutableIncoming.emit(accepted.packetForLocalDelivery)
        mutableIncomingDeliveries.emit(MeshPacketDelivery(accepted.packetForLocalDelivery, ingress))

        val relayPacket = accepted.forwardedPacket ?: return
        if (accepted.targetTransports.isEmpty()) return
        val relayBytes = MeshPacketCodec.encode(relayPacket)
        accepted.targetTransports.forEach { transportId ->
            val transport = transportsById[transportId] ?: return@forEach
            runCatching { transport.send(relayBytes) }
        }
    }

    private fun availableTransportIds(): Set<MeshTransportId> =
        transportList.asSequence()
            .filter { it.state.value == TransportStatus.CONNECTED }
            .filter { it.id != MeshTransportId.INTERNET_MQTT || mutableEffectiveBridge.value }
            .map { it.id }
            .toSet()

    private fun isValidChannelTopic(topic: String): Boolean =
        topic.startsWith("volnamesh/v1/ch/") &&
            topic.length <= 128 &&
            !topic.contains("//") &&
            topic.none { it.isWhitespace() || it == '#' || it == '+' }

    private fun requireTransport(id: MeshTransportId): MeshTransport =
        requireNotNull(transportsById[id]) { "Missing required transport: $id" }

    companion object {
        private const val INCOMING_PACKET_CAPACITY = 64
        private const val INCOMING_PACKET_REPLAY_CAPACITY = 64
        private const val INTERNET_DISCONNECT_DEBOUNCE_MILLIS = 5_000L
        private const val MAX_ENCODED_PACKET_BYTES = 300 * 1024
        private const val INITIAL_INGRESS_RETRY_DELAY_MILLIS = 250L
        private const val MAX_INGRESS_RETRY_DELAY_MILLIS = 5_000L
        private const val DEFAULT_CHANNEL_ID = 1
        private const val PUBLIC_CHANNEL_TOPIC = "volnamesh/v1/ch/public"
        private val REQUIRED_TRANSPORTS = setOf(
            MeshTransportId.BLE,
            MeshTransportId.WIFI_DIRECT,
            MeshTransportId.INTERNET_MQTT
        )
    }
}
