package com.volnamesh.app.domain.mesh

import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Locks the legacy V1 wire bytes so the isolated V2 work cannot silently alter them. */
class MeshPacketV1CodecCompatibilityTest {
    @Test
    fun legacyV1PacketMatchesGoldenWireVector() {
        val packet = MeshPacket(
            packetId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"),
            senderId = "legacy-node",
            recipientId = MeshPacket.BROADCAST_RECIPIENT,
            channelId = 7,
            ttl = 5,
            payloadType = MeshPayloadType.TEXT,
            timestampEpochMillis = 1_700_000_000_000L,
            nonce = ByteArray(12) { it.toByte() },
            encryptedPayload = byteArrayOf(0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte())
        )
        val expected = (
            "564d53480100112233445566778899aabbccddeeff" +
                "0b6c65676163792d6e6f6465" +
                "012a0705010000018bcfe56800" +
                "000102030405060708090a0b" +
                "00000003aabbcc"
            ).hexToBytes()

        assertArrayEquals(expected, MeshPacketCodec.encode(packet))
        val decoded = MeshPacketCodec.decode(expected)
        assertEquals(packet.packetId, decoded.packetId)
        assertEquals(packet.senderId, decoded.senderId)
        assertEquals(packet.recipientId, decoded.recipientId)
        assertEquals(packet.channelId, decoded.channelId)
        assertEquals(packet.ttl, decoded.ttl)
        assertEquals(packet.payloadType, decoded.payloadType)
        assertEquals(packet.timestampEpochMillis, decoded.timestampEpochMillis)
        assertArrayEquals(packet.nonce, decoded.nonce)
        assertArrayEquals(packet.encryptedPayload, decoded.encryptedPayload)
    }

    @Test
    fun v1RejectsV2VersionAndTrailingBytes() {
        val packet = MeshPacket(
            senderId = "legacy-node",
            channelId = 1,
            payloadType = MeshPayloadType.TEXT,
            nonce = ByteArray(12),
            encryptedPayload = byteArrayOf(1)
        )
        val encoded = MeshPacketCodec.encode(packet)
        val unsupported = encoded.copyOf().also { it[4] = 2 }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPacketCodec.decode(unsupported)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPacketCodec.decode(encoded + byteArrayOf(0))
        }
    }

    private fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
