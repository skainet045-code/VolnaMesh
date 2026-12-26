package com.volnamesh.app.domain.mesh

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshPacketV2FingerprintTest {
    private val sender = "00112233445566778899aabbccddeeff"
    private val recipient = "ffeeddccbbaa99887766554433221100"

    private fun packet() = MeshPacketV2(
        packetId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"),
        senderId = sender,
        recipientId = recipient,
        channelId = 7,
        ttl = 5,
        payloadType = MeshPayloadType.TEXT,
        timestampEpochMillis = 1_700_000_000_000L,
        nonce = ByteArray(12) { it.toByte() },
        encryptedPayload = byteArrayOf(1, 2, 3)
    )

    @Test
    fun fingerprintIsStableAndExcludesMutableTtl() {
        val original = packet()
        assertEquals(
            MeshPacketV2Fingerprint.compute(original),
            MeshPacketV2Fingerprint.compute(original.copy(ttl = 4))
        )
    }

    @Test
    fun fingerprintIncludesFullIdentityAndAuthenticatedContent() {
        val original = packet()
        val variants = listOf(
            original.copy(senderId = "10112233445566778899aabbccddeeff"),
            original.copy(recipientId = "10eeddccbbaa99887766554433221100"),
            original.copy(packetId = UUID.randomUUID()),
            original.copy(channelId = 8),
            original.copy(payloadType = MeshPayloadType.FILE),
            original.copy(timestampEpochMillis = original.timestampEpochMillis + 1),
            original.copy(nonce = ByteArray(12) { 9 }),
            original.copy(encryptedPayload = byteArrayOf(9, 8, 7))
        )
        val expected = MeshPacketV2Fingerprint.compute(original)
        variants.forEach { assertNotEquals(expected, MeshPacketV2Fingerprint.compute(it)) }
    }

    @Test
    fun fingerprintIsAFullSha256HexDigestAndNotV1Fingerprint() {
        val v2 = packet()
        val v1 = MeshPacket(
            packetId = v2.packetId,
            senderId = "legacy-node",
            recipientId = "legacy-peer",
            channelId = v2.channelId,
            ttl = v2.ttl,
            payloadType = v2.payloadType,
            timestampEpochMillis = v2.timestampEpochMillis,
            nonce = v2.nonce,
            encryptedPayload = v2.encryptedPayload
        )
        val fingerprint = MeshPacketV2Fingerprint.compute(v2)
        assertTrue(fingerprint.matches(Regex("[a-f0-9]{64}")))
        assertNotEquals(MeshPacketFingerprint.compute(v1), fingerprint)
    }
}
