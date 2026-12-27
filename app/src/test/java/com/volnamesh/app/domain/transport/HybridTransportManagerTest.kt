package com.volnamesh.app.domain.transport

import com.volnamesh.app.core.power.BatteryStatus
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.mesh.MeshRouter
import com.volnamesh.app.domain.mesh.PacketDeduplicator
import com.volnamesh.app.domain.mesh.IncomingPacketReplayStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class HybridTransportManagerTest {
    @Test
    fun wifiDirectStartupFailureDoesNotDisableBleOrBlockCoordinator() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT).apply {
            startFailure = IllegalStateException("Wi-Fi Direct permission denied")
        }
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(false),
            batteryStatus = MutableStateFlow(BatteryStatus(80, false))
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))

        assertTrue(manager.awaitStarted(100))
        assertEquals(TransportStatus.CONNECTED, ble.state.value)
        assertEquals(TransportStatus.FAILED, wifi.state.value)

        manager.stop()
    }

    @Test
    fun bridgeAttemptsConnectionWithoutWaitingForAndroidNetworkValidationAndRespectsBattery() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val internet = MutableStateFlow(false)
        val battery = MutableStateFlow(BatteryStatus(80, false))
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = internet,
            batteryStatus = battery
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }
        assertTrue(manager.effectiveBridgeEnabled.value)
        assertFalse(internet.value)

        battery.value = BatteryStatus(15, false)
        waitUntil { mqtt.state.value == TransportStatus.STOPPED }
        assertFalse(manager.effectiveBridgeEnabled.value)

        manager.stop()
    }


    @Test
    fun briefInternetValidationDropDoesNotStopMqttBridge() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val internet = MutableStateFlow(true)
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = internet,
            batteryStatus = MutableStateFlow(BatteryStatus(90, false))
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }

        internet.value = false
        delay(50)
        internet.value = true
        delay(100)

        assertEquals(0, mqtt.stopCount)
        assertEquals(TransportStatus.CONNECTED, mqtt.state.value)
        manager.stop()
    }

    @Test
    fun onlineModeRequiresAnActuallyConnectedAndEnabledMqttBridge() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(true),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false)),
            bridgeEnabledByDefault = false
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }
        assertEquals(TransportStatus.STOPPED, mqtt.state.value)
        assertEquals(NetworkMode.OFFLINE_MESH, manager.networkMode.value)

        manager.setBridgeEnabled(true)
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }
        waitUntil { manager.networkMode.value == NetworkMode.ONLINE_HYBRID }

        manager.setBridgeEnabled(false)
        waitUntil { mqtt.state.value == TransportStatus.STOPPED }
        waitUntil { manager.networkMode.value == NetworkMode.OFFLINE_MESH }

        manager.stop()
    }

    @Test
    fun failedLocalSendCanBeRetriedWithoutAllowingOrdinaryDuplicateSend() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE).apply { sendResult = false }
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT).apply { sendResult = false }
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT).apply { sendResult = false }
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(false),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false)),
            bridgeEnabledByDefault = false
        )
        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }

        val original = packet()
        assertFalse(manager.send(original))
        assertFalse(manager.send(original))

        ble.sendResult = true
        wifi.sendResult = true
        assertTrue(manager.send(original, retryPreviouslyAcceptedPacket = true))
        assertEquals(2, ble.sentPackets.size)
        assertEquals(2, wifi.sentPackets.size)
        assertEquals(original.packetId, MeshPacketCodec.decode(ble.sentPackets.last()).packetId)
        assertEquals(original.ttl - 1, MeshPacketCodec.decode(ble.sentPackets.last()).ttl)

        manager.stop()
    }

    @Test
    fun duplicatePacketFromBleAndMqttIsRelayedOnlyOnce() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(true),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false))
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }

        val localDelivery = async(start = CoroutineStart.UNDISPATCHED) { manager.incomingPackets.first() }
        val packet = packet()
        ble.emit(packet)
        val delivered = withTimeout(2_000) { localDelivery.await() }
        assertEquals(packet.packetId, delivered.packetId)
        waitUntil { wifi.sentPackets.size == 1 && mqtt.sentPackets.size == 1 }

        mqtt.emit(packet.copy(ttl = 4))
        delay(100)
        assertEquals(1, wifi.sentPackets.size)
        assertEquals(1, mqtt.sentPackets.size)

        manager.stop()
    }

    @Test
    fun mqttPushToTalkFramesAreAcknowledgedAndDropped() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val persistedIds = mutableSetOf<UUID>()
        val incomingStore = object : IncomingPacketReplayStore {
            override suspend fun persistIfNew(
                packet: MeshPacket,
                ingress: MeshTransportId,
                receivedAtEpochMillis: Long
            ): Boolean = persistedIds.add(packet.packetId)
        }
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(PacketDeduplicator(), incomingStore),
            internetValidated = MutableStateFlow(true),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false))
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }
        val audio = packet().copy(payloadType = MeshPayloadType.PTT_AUDIO)
        mqtt.emit(audio)

        waitUntil { audio.packetId in mqtt.acknowledgedPacketIds }
        assertTrue(persistedIds.isEmpty())
        assertTrue(mqtt.sentPackets.isEmpty())
        manager.stop()
    }

    @Test
    fun mqttDeliveryIsAcknowledgedOnlyAfterDurableIngressAcceptance() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val persistedIds = mutableSetOf<UUID>()
        var persistenceAttempts = 0
        val incomingStore = object : IncomingPacketReplayStore {
            override suspend fun persistIfNew(
                packet: MeshPacket,
                ingress: MeshTransportId,
                receivedAtEpochMillis: Long
            ): Boolean {
                persistenceAttempts++
                if (persistenceAttempts == 1) throw IllegalStateException("temporary Room lock")
                return persistedIds.add(packet.packetId)
            }
        }
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT).apply {
            durablePacketIds = persistedIds
        }
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(PacketDeduplicator(), incomingStore),
            internetValidated = MutableStateFlow(true),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false))
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }
        val incoming = packet()
        mqtt.emit(incoming)

        waitUntil { incoming.packetId in mqtt.acknowledgedPacketIds }
        assertTrue(incoming.packetId in persistedIds)
        assertEquals(2, persistenceAttempts)
        assertTrue(mqtt.acknowledgementWasDurable)

        manager.stop()
    }

    @Test
    fun packetEmittedSynchronouslyDuringTransportStartIsNotLost() = runBlocking {
        val earlyPacket = packet()
        val ble = FakeTransport(MeshTransportId.BLE)
        // Wi-Fi starts after BLE, so the first frame emitted during its own start
        // has an already-connected local route available for relay.
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT).apply { emitOnStart = earlyPacket }
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(false),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false)),
            bridgeEnabledByDefault = false
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        val delivered = withTimeout(5_000) { manager.incomingPackets.first() }
        assertEquals(earlyPacket.packetId, delivered.packetId)
        waitUntil { ble.sentPackets.size == 1 }
        manager.stop()
    }

    @Test
    fun incomingPacketIsReplayedWhenChatSubscriberStartsLate() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(false),
            batteryStatus = MutableStateFlow(BatteryStatus(90, false)),
            bridgeEnabledByDefault = false
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }

        val incoming = packet()
        ble.emit(incoming)
        waitUntil { wifi.sentPackets.size == 1 }

        // No incomingDeliveries collector existed when the transport received the packet.
        val delivery = withTimeout(2_000) { manager.incomingDeliveries.first() }
        assertEquals(incoming.packetId, delivery.packet.packetId)
        assertEquals(MeshTransportId.BLE, delivery.ingress)

        manager.stop()
    }

    @Test
    fun lowBatteryStopsInternetBridgeButKeepsLocalRelayAvailable() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val battery = MutableStateFlow(BatteryStatus(60, false))
        val manager = HybridTransportManager(
            transports = listOf(ble, wifi, mqtt),
            router = MeshRouter(),
            internetValidated = MutableStateFlow(true),
            batteryStatus = battery
        )

        manager.start(mapOf(1 to "volnamesh/v1/ch/public"))
        waitUntil { mqtt.state.value == TransportStatus.CONNECTED }
        battery.value = BatteryStatus(12, false)
        waitUntil { mqtt.state.value == TransportStatus.STOPPED }

        ble.emit(packet())
        waitUntil { wifi.sentPackets.size == 1 }
        assertTrue(mqtt.sentPackets.isEmpty())

        manager.stop()
    }

    private fun packet() = MeshPacket(
        packetId = UUID.randomUUID(),
        senderId = "0123456789abcdef",
        channelId = 1,
        ttl = 5,
        payloadType = MeshPayloadType.TEXT,
        nonce = ByteArray(12),
        encryptedPayload = byteArrayOf(1, 2, 3)
    )

    private suspend fun waitUntil(predicate: () -> Boolean) {
        withTimeout(3_000) {
            while (!predicate()) delay(10)
        }
    }

    private class FakeTransport(override val id: MeshTransportId) : MeshTransport, MeshTransportIncomingAcknowledger {
        private val mutableState = MutableStateFlow(TransportStatus.STOPPED)
        override val state = mutableState
        private val mutableIncoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
        override val incomingPackets: Flow<ByteArray> = mutableIncoming
        // The manager routes ingress on Dispatchers.IO while assertions run on the test
        // coroutine. A thread-safe collection avoids flaky visibility/race failures.
        val sentPackets = CopyOnWriteArrayList<ByteArray>()
        var sendResult: Boolean = true
        var stopCount: Int = 0
        var startFailure: Exception? = null
        var configuredTopics: Map<Int, String> = emptyMap()
        var emitOnStart: MeshPacket? = null
        var durablePacketIds: Set<UUID> = emptySet()
        val acknowledgedPacketIds = mutableSetOf<UUID>()
        var acknowledgementWasDurable = true

        override fun configureChannelTopics(topicsByChannelId: Map<Int, String>) {
            configuredTopics = topicsByChannelId
        }

        override suspend fun start() {
            startFailure?.let {
                mutableState.value = TransportStatus.FAILED
                throw it
            }
            mutableState.value = TransportStatus.CONNECTED
            emitOnStart?.let { mutableIncoming.emit(MeshPacketCodec.encode(it)) }
        }

        override suspend fun stop() {
            stopCount += 1
            mutableState.value = TransportStatus.STOPPED
        }

        override suspend fun send(encodedPacket: ByteArray): Boolean {
            sentPackets += encodedPacket.copyOf()
            return sendResult
        }

        override suspend fun acknowledgeIncoming(packetId: UUID): Boolean {
            if (packetId !in durablePacketIds) acknowledgementWasDurable = false
            acknowledgedPacketIds += packetId
            return true
        }

        suspend fun emit(packet: MeshPacket) {
            mutableIncoming.emit(MeshPacketCodec.encode(packet))
        }
    }
}
