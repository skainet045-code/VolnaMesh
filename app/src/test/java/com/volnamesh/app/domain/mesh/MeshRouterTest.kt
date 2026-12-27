package com.volnamesh.app.domain.mesh

import com.volnamesh.app.domain.transport.MeshTransportId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MeshRouterTest {
    private val transports = setOf(
        MeshTransportId.BLE,
        MeshTransportId.WIFI_DIRECT,
        MeshTransportId.INTERNET_MQTT
    )

    private fun packet(ttl: Int = 5) = MeshPacket(
        packetId = UUID.randomUUID(),
        senderId = "0123456789abcdef",
        channelId = 7,
        ttl = ttl,
        payloadType = MeshPayloadType.TEXT,
        nonce = ByteArray(12),
        encryptedPayload = byteArrayOf(1, 2, 3)
    )

    @Test
    fun newPacketsFromInternetMqttAreRejectedAtMeshIngress() = runBlocking {
        val packet = packet()
        val decision = MeshRouter().accept(
            packet = packet,
            ingress = MeshTransportId.INTERNET_MQTT,
            availableTransports = transports
        )
        assertNull(decision)
    }

    @Test
    fun incomingPacketsUseDurableAcceptanceStoreBeforeRouting() = runBlocking {
        val acceptedIds = mutableSetOf<UUID>()
        val incomingStore = object : IncomingPacketReplayStore {
            override suspend fun persistIfNew(
                packet: MeshPacket,
                ingress: MeshTransportId,
                receivedAtEpochMillis: Long
            ): Boolean = acceptedIds.add(packet.packetId)
        }
        val router = MeshRouter(PacketDeduplicator(), incomingStore)
        val original = packet()

        assertNotNull(
            router.accept(original, MeshTransportId.BLE, transports, bridgeEnabled = true)
        )
        assertNull(
            router.accept(original, MeshTransportId.WIFI_DIRECT, transports, bridgeEnabled = true)
        )
        assertEquals(setOf(original.packetId), acceptedIds)
    }

    @Test
    fun duplicatePacketFromDifferentTransportsIsIgnored() = runBlocking {
        val router = MeshRouter()
        val original = packet()

        val first = router.accept(original, MeshTransportId.BLE, transports, bridgeEnabled = true)
        assertNotNull(first)
        assertEquals(
            setOf(MeshTransportId.WIFI_DIRECT),
            first!!.targetTransports
        )
        assertEquals(4, first.forwardedPacket!!.ttl)

        val duplicate = router.accept(
            first.forwardedPacket!!,
            MeshTransportId.INTERNET_MQTT,
            transports,
            bridgeEnabled = true
        )
        assertNull(duplicate)
    }

    @Test
    fun forgedPacketWithReusedUuidCannotPoisonLegitimatePacket() = runBlocking {
        val router = MeshRouter()
        val legitimate = packet()
        val forged = legitimate.copy(encryptedPayload = byteArrayOf(9, 8, 7))

        // A different ciphertext cannot reserve the legitimate packet's UUID.
        assertNotNull(
            router.accept(forged, MeshTransportId.BLE, transports, bridgeEnabled = true)
        )
        assertNotNull(
            router.accept(legitimate, MeshTransportId.WIFI_DIRECT, transports, bridgeEnabled = true)
        )
        assertNull(
            router.accept(legitimate, MeshTransportId.INTERNET_MQTT, transports, bridgeEnabled = true)
        )
    }


    @Test
    fun localPacketWithoutAvailableRouteDoesNotConsumeReplayId() = runBlocking {
        val router = MeshRouter()
        val original = packet()

        assertNull(
            router.accept(
                original,
                ingress = null,
                availableTransports = emptySet(),
                bridgeEnabled = true
            )
        )
        val retryWhenRouteAppears = router.accept(
            original,
            ingress = null,
            availableTransports = transports,
            bridgeEnabled = true
        )
        assertNotNull(retryWhenRouteAppears)
        assertTrue(retryWhenRouteAppears!!.targetTransports.isNotEmpty())
    }

    @Test
    fun explicitLocalRetryCanReusePacketButIncomingDuplicatesRemainBlocked() = runBlocking {
        val router = MeshRouter()
        val original = packet()

        assertNotNull(
            router.accept(original, null, transports, bridgeEnabled = true)
        )
        // A second ordinary local send is still treated as a duplicate.
        assertNull(
            router.accept(original, null, transports, bridgeEnabled = true)
        )
        // The outbox may explicitly retry the exact persisted ciphertext and packet ID.
        val retry = router.accept(
            original,
            ingress = null,
            availableTransports = transports,
            bridgeEnabled = true,
            retryPreviouslyAcceptedLocalPacket = true
        )
        assertNotNull(retry)
        assertEquals(4, retry!!.forwardedPacket!!.ttl)

        // The bypass never applies to packets received from another node/transport.
        assertNull(
            router.accept(
                original,
                ingress = MeshTransportId.BLE,
                availableTransports = transports,
                bridgeEnabled = true,
                retryPreviouslyAcceptedLocalPacket = true
            )
        )
    }


    @Test
    fun meshRouterNeverSelectsInternetMqttForAnyPayload() = runBlocking {
        val audioPacket = packet().copy(payloadType = MeshPayloadType.PTT_AUDIO)
        val decision = MeshRouter().accept(
            audioPacket,
            ingress = null,
            availableTransports = transports,
            bridgeEnabled = true
        )

        assertNotNull(decision)
        assertTrue(decision!!.targetTransports.contains(MeshTransportId.BLE))
        assertTrue(decision.targetTransports.contains(MeshTransportId.WIFI_DIRECT))
        assertFalse(decision.targetTransports.contains(MeshTransportId.INTERNET_MQTT))
    }

    @Test
    fun ttlOneIsDeliveredLocallyButNotForwarded() = runBlocking {
        val decision = MeshRouter().accept(
            packet(ttl = 1),
            MeshTransportId.WIFI_DIRECT,
            transports,
            bridgeEnabled = true
        )

        assertNotNull(decision)
        assertNull(decision!!.forwardedPacket)
        assertTrue(decision.targetTransports.isEmpty())
    }

    @Test
    fun ttlZeroIsAlsoNeverForwarded() = runBlocking {
        val decision = MeshRouter().accept(
            packet(ttl = 0),
            MeshTransportId.BLE,
            transports,
            bridgeEnabled = true
        )

        assertNotNull(decision)
        assertNull(decision!!.forwardedPacket)
        assertTrue(decision.targetTransports.isEmpty())
    }

    @Test
    fun bridgeDisabledNeverSelectsMqttAsOutboundTransport() = runBlocking {
        val decision = MeshRouter().accept(
            packet(),
            ingress = null,
            availableTransports = transports,
            bridgeEnabled = false
        )

        assertNotNull(decision)
        assertFalse(decision!!.targetTransports.contains(MeshTransportId.INTERNET_MQTT))
        assertTrue(decision.targetTransports.contains(MeshTransportId.BLE))
        assertTrue(decision.targetTransports.contains(MeshTransportId.WIFI_DIRECT))
    }
}
