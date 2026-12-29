package com.volnamesh.app.domain.transport

import com.volnamesh.app.core.power.BatteryStatus
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.mesh.MeshRouter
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
    fun managerStartsOnlyLocalRadiosEvenWhenMqttIsProvided() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = manager(listOf(ble, wifi, mqtt))

        manager.start()
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }

        assertEquals(TransportStatus.STOPPED, mqtt.state.value)
        assertEquals(0, mqtt.startCount)
        assertTrue(manager.awaitStarted(100))
        manager.stop()
    }

    @Test
    fun sendWithoutConnectedMeshPeersReturnsFalseWithActionableDiagnostic() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val manager = manager(listOf(ble, wifi))

        manager.start()
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }
        ble.disconnect()
        wifi.disconnect()

        assertFalse(manager.send(packet()))
        assertTrue(manager.sendDiagnostic.value?.contains("Нет подключённых Mesh-пиров") == true)
        manager.stop()
    }

    @Test
    fun packetsReceivedOverBleAreRelayedOnlyOverWifiDirect() = runBlocking {
        val ble = FakeTransport(MeshTransportId.BLE)
        val wifi = FakeTransport(MeshTransportId.WIFI_DIRECT)
        val mqtt = FakeTransport(MeshTransportId.INTERNET_MQTT)
        val manager = manager(listOf(ble, wifi, mqtt))

        manager.start()
        waitUntil { ble.state.value == TransportStatus.CONNECTED && wifi.state.value == TransportStatus.CONNECTED }
        val incoming = packet()
        val delivery = async(start = CoroutineStart.UNDISPATCHED) { manager.incomingPackets.first() }
        ble.emit(incoming)
        assertEquals(incoming.packetId, withTimeout(2_000) { delivery.await() }.packetId)
        waitUntil { wifi.sentPackets.size == 1 }
        assertTrue(mqtt.sentPackets.isEmpty())
        assertEquals(0, mqtt.startCount)
        manager.stop()
    }

    private fun manager(transports: List<MeshTransport>) = HybridTransportManager(
        transports = transports,
        router = MeshRouter(),
        batteryStatus = MutableStateFlow(BatteryStatus(90, false))
    )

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
        withTimeout(3_000) { while (!predicate()) delay(10) }
    }

    private class FakeTransport(override val id: MeshTransportId) : MeshTransport {
        private val mutableState = MutableStateFlow(TransportStatus.STOPPED)
        override val state = mutableState
        private val mutableIncoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
        override val incomingPackets: Flow<ByteArray> = mutableIncoming
        val sentPackets = CopyOnWriteArrayList<ByteArray>()
        var startCount = 0
        override suspend fun start() {
            startCount++
            mutableState.value = TransportStatus.CONNECTED
        }
        override suspend fun stop() { mutableState.value = TransportStatus.STOPPED }
        fun disconnect() { mutableState.value = TransportStatus.DEGRADED }
        override suspend fun send(encodedPacket: ByteArray): Boolean {
            sentPackets += encodedPacket.copyOf()
            return true
        }
        suspend fun emit(packet: MeshPacket) { mutableIncoming.emit(MeshPacketCodec.encode(packet)) }
    }
}
