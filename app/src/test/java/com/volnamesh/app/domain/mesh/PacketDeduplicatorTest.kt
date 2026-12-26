package com.volnamesh.app.domain.mesh

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PacketDeduplicatorTest {
    private fun packet(
        id: UUID = UUID.randomUUID(),
        ttl: Int = 5,
        ciphertext: ByteArray = byteArrayOf(1, 2, 3)
    ) = MeshPacket(
        packetId = id,
        senderId = "0123456789abcdef",
        channelId = 7,
        ttl = ttl,
        payloadType = MeshPayloadType.TEXT,
        timestampEpochMillis = 1_000L,
        nonce = ByteArray(12) { 4 },
        encryptedPayload = ciphertext
    )

    @Test
    fun relayedPacketWithDecrementedTtlIsStillDuplicate() = runBlocking {
        val deduplicator = PacketDeduplicator()
        val original = packet()

        assertTrue(deduplicator.markIfNew(original, 10_000L))
        assertFalse(deduplicator.markIfNew(original.copy(ttl = 4), 10_001L))
    }

    @Test
    fun differentCiphertextWithSameUuidIsNotTreatedAsDuplicate() = runBlocking {
        val deduplicator = PacketDeduplicator()
        val id = UUID.randomUUID()

        assertTrue(deduplicator.markIfNew(packet(id = id), 10_000L))
        assertTrue(
            deduplicator.markIfNew(
                packet(id = id, ciphertext = byteArrayOf(9, 8, 7)),
                10_001L
            )
        )
    }

    @Test
    fun fingerprintExcludesMutableTtlButBindsAllImmutablePacketFields() {
        val original = packet()
        val fingerprint = MeshPacketFingerprint.compute(original)

        assertTrue(fingerprint == MeshPacketFingerprint.compute(original.copy(ttl = 4)))
        assertTrue(fingerprint != MeshPacketFingerprint.compute(original.copy(senderId = "fedcba9876543210")))
        assertTrue(fingerprint != MeshPacketFingerprint.compute(original.copy(recipientId = "fedcba9876543210")))
        assertTrue(fingerprint != MeshPacketFingerprint.compute(original.copy(channelId = 8)))
        assertTrue(fingerprint != MeshPacketFingerprint.compute(original.copy(timestampEpochMillis = 1_001L)))
        assertTrue(fingerprint != MeshPacketFingerprint.compute(original.copy(nonce = ByteArray(12) { 6 })))
        assertTrue(fingerprint != MeshPacketFingerprint.compute(original.copy(encryptedPayload = byteArrayOf(3, 2, 1))))
    }

    @Test
    fun lruEvictionAllowsOldestFingerprintAfterCapacityIsExceeded() = runBlocking {
        val deduplicator = PacketDeduplicator(capacity = 2)
        val first = packet()
        val second = packet()
        val third = packet()

        assertTrue(deduplicator.markIfNew(first, 1L))
        assertTrue(deduplicator.markIfNew(second, 2L))
        assertFalse(deduplicator.markIfNew(first, 3L)) // Refresh first's LRU position.
        assertTrue(deduplicator.markIfNew(third, 4L)) // Evicts second.
        assertTrue(deduplicator.markIfNew(second, 5L))
    }

    @Test
    fun clearRemovesOnlyInMemoryReplayHistory() = runBlocking {
        val deduplicator = PacketDeduplicator()
        val packet = packet()

        assertTrue(deduplicator.markIfNew(packet, 1L))
        deduplicator.clear()
        assertTrue(deduplicator.markIfNew(packet, 2L))
    }
}
