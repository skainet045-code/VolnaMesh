package com.volnamesh.app.domain.mesh

import com.volnamesh.app.domain.mesh.transport.TransportId
import org.junit.Assert.*
import org.junit.Test

class MeshRouterTest {

    private fun packet(
        recipient: String = MeshPacket.BROADCAST_RECIPIENT,
        ttl: Int = 5
    ) = MeshPacket(
        senderId = "node-a",
        recipientId = recipient,
        channelId = 7,
        ttl = ttl,
        payloadType = MeshPayloadType.TEXT,
        nonce = ByteArray(MeshPacket.NONCE_BYTES),
        encryptedPayload = ByteArray(16)
    )

    @Test
    fun legacyPayloadWireValuesRemainStable() {
        assertEquals(1, MeshPayloadType.TEXT.wireValue)
        assertEquals(2, MeshPayloadType.CONTROL.wireValue)
        assertEquals(3, MeshPayloadType.VOICE.wireValue)
        assertEquals(4, MeshPayloadType.SOS.wireValue)
        assertEquals(5, MeshPayloadType.FILE.wireValue)
    }

    @Test
    fun audioPayloadTypesUseNewWireValues() {
        assertEquals(6, MeshPayloadType.PTT_AUDIO.wireValue)
        assertEquals(7, MeshPayloadType.VOICE_NOTE.wireValue)
        assertEquals(MeshPayloadType.PTT_AUDIO, MeshPayloadType.fromWireValue(6))
        assertEquals(MeshPayloadType.VOICE_NOTE, MeshPayloadType.fromWireValue(7))
    }

    @Test
    fun locallyOriginatedPacketIsMarkedBeforeItCanReturnFromAnyTransport() {
        val router = MeshRouter(localNodeId = "node-local")
        val original = packet()

        assertTrue(router.markOrigin(original))
        assertFalse(router.markOrigin(original))
        val echoed = router.accept(
            original,
            sourceTransport = TransportId.MQTT,
            availableTransports = setOf(TransportId.BLE, TransportId.WIFI_DIRECT)
        )
        assertTrue(echoed.duplicate)
    }

    @Test
    fun broadcastIsDeliveredAndRelayedToEveryTransportExceptSource() {
        val router = MeshRouter(localNodeId = "node-local")
        val decision = router.accept(
            packet = packet(ttl = 3),
            sourceTransport = TransportId.BLE,
            availableTransports = setOf(
                TransportId.BLE,
                TransportId.WIFI_DIRECT,
                TransportId.BLUETOOTH_CLASSIC,
                TransportId.MQTT
            )
        )

        assertTrue(decision.deliverLocally)
        assertEquals(2, decision.relayPacket?.ttl)
        assertEquals(
            setOf(TransportId.WIFI_DIRECT, TransportId.BLUETOOTH_CLASSIC, TransportId.MQTT),
            decision.relayTargets
        )
        assertFalse(decision.duplicate)
    }

    @Test
    fun duplicatePacketArrivingFromAnotherTransportIsNotDeliveredOrRelayedAgain() {
        val router = MeshRouter(localNodeId = "node-local")
        val original = packet()
        router.accept(original, TransportId.BLE, setOf(TransportId.WIFI_DIRECT, TransportId.MQTT))

        val duplicate = router.accept(
            original,
            TransportId.MQTT,
            setOf(TransportId.BLE, TransportId.WIFI_DIRECT)
        )

        assertTrue(duplicate.duplicate)
        assertFalse(duplicate.deliverLocally)
        assertNull(duplicate.relayPacket)
        assertTrue(duplicate.relayTargets.isEmpty())
    }

    @Test
    fun packetAddressedToThisNodeIsDeliveredButNotRelayed() {
        val router = MeshRouter(localNodeId = "node-local")
        val decision = router.accept(
            packet(recipient = "node-local", ttl = 5),
            sourceTransport = TransportId.WIFI_DIRECT,
            availableTransports = setOf(TransportId.BLE, TransportId.MQTT)
        )

        assertTrue(decision.deliverLocally)
        assertNull(decision.relayPacket)
        assertTrue(decision.relayTargets.isEmpty())
    }

    @Test
    fun broadcastWithTtlOneIsDeliveredButNotRelayed() {
        val router = MeshRouter(localNodeId = "node-local")
        val decision = router.accept(
            packet(ttl = 1),
            sourceTransport = TransportId.BLE,
            availableTransports = setOf(TransportId.WIFI_DIRECT, TransportId.MQTT)
        )

        assertTrue(decision.deliverLocally)
        assertNull(decision.relayPacket)
        assertTrue(decision.relayTargets.isEmpty())
    }
}
