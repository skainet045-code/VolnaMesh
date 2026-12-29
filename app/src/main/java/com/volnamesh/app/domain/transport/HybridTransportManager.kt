package com.volnamesh.app.domain.transport

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.IncomingPacketConflictException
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Offline-first coordinator for local BLE and Wi-Fi Direct Mesh links.
 * Internet messaging is owned by a separate subsystem.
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
    private val batteryStatus: StateFlow<BatteryStatus>,
    private val screenInteractive: StateFlow<Boolean> = MutableStateFlow(true),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val selectedPowerProfile: StateFlow<PowerProfile> = MutableStateFlow(PowerProfile.BALANCED),
) {
    private val transportList = transports.filter { it.id == MeshTransportId.BLE || it.id == MeshTransportId.WIFI_DIRECT }
    private val transportsById = transportList.associateBy { it.id }
    private val bleTransport = requireTransport(MeshTransportId.BLE)
    private val wifiTransport = requireTransport(MeshTransportId.WIFI_DIRECT)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lifecycleMutex = Mutex()
    private val mutablePttActive = MutableStateFlow(false)
    private val mutableSendDiagnostic = MutableStateFlow<String?>(null)
    private val mutableNetworkMode = MutableStateFlow(NetworkMode.OFFLINE_MESH)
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
    val effectivePowerProfile: StateFlow<EffectivePowerProfile> = mutableEffectivePowerProfile
    /** Mesh is intentionally local-only; an Internet-connected state is never reported here. */
    val networkMode: StateFlow<NetworkMode> = mutableNetworkMode
    /** Last local Mesh send failure reason; null after a transport accepts a packet. */
    val sendDiagnostic: StateFlow<String?> = mutableSendDiagnostic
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
            "Mesh manager requires BLE and Wi-Fi Direct transports"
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


        } catch (exception: Exception) {
            started = false
            jobs.forEach { it.cancel() }
            jobs.clear()
            startedLocalTransports.asReversed().forEach { transport ->
                runCatching { transport.stop() }
            }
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

    /**
     * Update channel topic subscriptions for the local-only BLE/Wi-Fi Direct mesh.
     * This API never creates or configures an Internet transport.
     */
    suspend fun updateChannelTopics(channelTopics: Map<Int, String>) = lifecycleMutex.withLock {
        require(channelTopics.isNotEmpty() && channelTopics.keys.all { it in 1..99 }) {
            "Channel topic map must contain valid Mesh channel IDs"
        }
        require(channelTopics.values.all(::isValidChannelTopic)) {
            "Channel topics must be valid local Mesh topic identifiers"
        }
        val updated = activeChannelTopics + channelTopics
        transportList.forEach { it.configureChannelTopics(updated) }
        activeChannelTopics = updated
    }

    fun setPttActive(active: Boolean) {
        mutablePttActive.value = active
    }

    /** Routes a locally originated packet through every currently connected transport. */
    suspend fun send(packet: MeshPacket, retryPreviouslyAcceptedPacket: Boolean = false): Boolean {
        if (!started) {
            mutableSendDiagnostic.value = "Mesh-служба ещё не запущена"
            return false
        }
        // Survival permits only locally originated SOS; incoming packets are still received
        // and relayed by routeIncoming so the rest of the mesh remains useful.
        if (mutableEffectivePowerProfile.value.effective == PowerProfile.SURVIVAL &&
            packet.payloadType !in setOf(MeshPayloadType.SOS, MeshPayloadType.SOS_BEACON, MeshPayloadType.SOS_BEACON_TEXT)
        ) {
            mutableSendDiagnostic.value = "В режиме энергосбережения разрешена только отправка SOS"
            return false
        }
        val available = availableTransportIds()
        if (available.isEmpty()) {
            mutableSendDiagnostic.value = "Нет подключённых Mesh-пиров: BLE и Wi-Fi Direct пока не имеют активного соединения"
            return false
        }
        val decision = try {
            router.accept(
                packet = packet,
                ingress = null,
                availableTransports = available,
                retryPreviouslyAcceptedLocalPacket = retryPreviouslyAcceptedPacket
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Fail closed: never send when durable replay state cannot be checked.
            mutableSendDiagnostic.value = "Mesh не смог проверить пакет перед отправкой"
            return false
        } ?: run {
            mutableSendDiagnostic.value = "Mesh отклонил пакет или его повторную отправку"
            return false
        }

        val relayPacket = decision.forwardedPacket ?: run {
            mutableSendDiagnostic.value = "У пакета закончился TTL; пересылка невозможна"
            return false
        }
        if (decision.targetTransports.isEmpty()) {
            mutableSendDiagnostic.value = "Нет доступного Mesh-маршрута для передачи"
            return false
        }
        val encoded = MeshPacketCodec.encode(relayPacket)
        var delivered = false

        decision.targetTransports.forEach { transportId ->
            val transport = transportsById[transportId] ?: return@forEach
            val success = runCatching { transport.send(encoded) }.getOrDefault(false)
            delivered = delivered || success
        }
        mutableSendDiagnostic.value = if (delivered) null else {
            "Подключённый Mesh-транспорт не подтвердил запись пакета"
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
        mutableNetworkMode.value = NetworkMode.OFFLINE_MESH
    }

    private suspend fun routeIncoming(ingress: MeshTransportId, encodedPacket: ByteArray) {
        if (!started || encodedPacket.isEmpty() ||
            encodedPacket.size > MAX_ENCODED_PACKET_BYTES
        ) return

        val packet = runCatching { MeshPacketCodec.decode(encodedPacket) }.getOrNull() ?: return
        var decision: MeshRoutingDecision? = null
        var acceptedByRouter = false
        var retryDelayMillis = INITIAL_INGRESS_RETRY_DELAY_MILLIS

        // Room failures must not kill this transport's only collector or discard a frame.
        // Suspending here backpressures Wi-Fi; BLE can reject new GATT writes when its
        // bounded flow fills.
        while (started && !acceptedByRouter) {
            try {
                decision = router.accept(
                    packet = packet,
                    ingress = ingress,
                    availableTransports = availableTransportIds(),
                )
                acceptedByRouter = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IncomingPacketConflictException) {
                // A packet ID reused for different authenticated content is a
                // deterministic invalid frame, not a transient Room outage.
                return
            } catch (_: Exception) {
                delay(retryDelayMillis)
                retryDelayMillis =
                    (retryDelayMillis * 2L).coerceAtMost(MAX_INGRESS_RETRY_DELAY_MILLIS)
            }
        }
        if (!acceptedByRouter || !started) return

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
        private const val MAX_ENCODED_PACKET_BYTES = 300 * 1024
        private const val INITIAL_INGRESS_RETRY_DELAY_MILLIS = 250L
        private const val MAX_INGRESS_RETRY_DELAY_MILLIS = 5_000L
        private const val DEFAULT_CHANNEL_ID = 1
        private const val PUBLIC_CHANNEL_TOPIC = "volnamesh/v1/ch/public"
        private val REQUIRED_TRANSPORTS = setOf(
            MeshTransportId.BLE,
            MeshTransportId.WIFI_DIRECT
        )
    }
}
