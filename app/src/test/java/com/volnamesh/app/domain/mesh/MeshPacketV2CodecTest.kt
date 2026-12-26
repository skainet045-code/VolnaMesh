package com.volnamesh.app.domain.mesh

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class MeshPacketV2CodecTest {
    private val sender = "00112233445566778899aabbccddeeff"
    private val recipient = "ffeeddccbbaa99887766554433221100"

    private fun packet(recipientId: String = recipient) = MeshPacketV2(
        packetId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"),
        senderId = sender,
        recipientId = recipientId,
        channelId = 7,
        ttl = 5,
        payloadType = MeshPayloadType.TEXT,
        timestampEpochMillis = 1_700_000_000_000L,
        nonce = ByteArray(12) { it.toByte() },
        encryptedPayload = byteArrayOf(0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte())
    )

    @Test fun v2UnicastMatchesGoldenWireVector() {
        val expected = "564d53480200112233445566778899aabbccddeeff" +
            "00112233445566778899aabbccddeeff01" +
            "ffeeddccbbaa99887766554433221100070501" +
            "0000018bcfe56800000102030405060708090a0b" +
            "00000003aabbcc"
        assertEquals(expected, MeshPacketV2Codec.encode(packet()).toHex())
        val decoded = MeshPacketV2Codec.decode(expected.hexToBytes())
        assertEquals(packet().packetId, decoded.packetId)
        assertEquals(sender, decoded.senderId)
        assertEquals(recipient, decoded.recipientId)
        assertEquals(7, decoded.channelId)
        assertEquals(5, decoded.ttl)
        assertEquals(MeshPayloadType.TEXT, decoded.payloadType)
        assertEquals(1_700_000_000_000L, decoded.timestampEpochMillis)
        assertArrayEquals(packet().nonce, decoded.nonce)
        assertArrayEquals(packet().encryptedPayload, decoded.encryptedPayload)
    }

    @Test fun broadcastUsesExplicitRecipientKindAndRoundTrips() {
        val original = packet(MeshPacketV2.BROADCAST_RECIPIENT)
        val encoded = MeshPacketV2Codec.encode(original)
        assertEquals(0, encoded[37].toInt() and 0xff)
        val decoded = MeshPacketV2Codec.decode(encoded)
        assertEquals(MeshPacketV2.BROADCAST_RECIPIENT, decoded.recipientId)
    }

    @Test fun v2RejectsMalformedIdentityAndRecipientKind() {
        assertThrows(IllegalArgumentException::class.java) {
            packet().copy(senderId = "0011")
        }
        val encoded = MeshPacketV2Codec.encode(packet())
        encoded[37] = 2
        assertThrows(IllegalArgumentException::class.java) { MeshPacketV2Codec.decode(encoded) }
    }

    @Test fun v2RejectsWrongVersionTruncationAndTrailingBytes() {
        val encoded = MeshPacketV2Codec.encode(packet())
        val wrongVersion = encoded.copyOf().also { it[4] = 1 }
        assertThrows(IllegalArgumentException::class.java) { MeshPacketV2Codec.decode(wrongVersion) }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPacketV2Codec.decode(encoded.copyOf(encoded.size - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPacketV2Codec.decode(encoded + byteArrayOf(0))
        }
    }

    @Test fun v1CodecDoesNotAcceptV2AndV2DoesNotAcceptV1() {
        val v2 = MeshPacketV2Codec.encode(packet())
        assertThrows(IllegalArgumentException::class.java) { MeshPacketCodec.decode(v2) }

        val legacy = MeshPacket(
            senderId = "legacy-node",
            channelId = 7,
            payloadType = MeshPayloadType.TEXT,
            nonce = ByteArray(12),
            encryptedPayload = byteArrayOf(1)
        )
        assertThrows(IllegalArgumentException::class.java) {
            MeshPacketV2Codec.decode(MeshPacketCodec.encode(legacy))
        }
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun String.hexToBytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
