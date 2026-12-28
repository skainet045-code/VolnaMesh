package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RoomPacketReplayStoreTest {
    private class FakePacketReplayDao : PacketReplayDao() {
        private val rows = linkedMapOf<String, PacketReplayEntity>()

        override suspend fun insert(entry: PacketReplayEntity): Long {
            if (rows.containsKey(entry.fingerprint)) return -1L
            rows[entry.fingerprint] = entry
            return rows.size.toLong()
        }

        override suspend fun touch(
            fingerprint: String,
            observedAtEpochMillis: Long
        ): Int {
            val current = rows[fingerprint] ?: return 0
            rows[fingerprint] = current.copy(lastSeenEpochMillis = observedAtEpochMillis)
            return 1
        }

        override suspend fun deleteOlderThan(cutoffEpochMillis: Long): Int {
            val expired = rows.filterValues {
                it.lastSeenEpochMillis < cutoffEpochMillis
            }.keys
            expired.forEach(rows::remove)
            return expired.size
        }

        override suspend fun trimTo(maxEntries: Int): Int {
            val keep = rows.values
                .sortedWith(compareByDescending<PacketReplayEntity> { it.lastSeenEpochMillis }
                    .thenBy { it.fingerprint })
                .take(maxEntries)
                .mapTo(hashSetOf()) { it.fingerprint }
            val evicted = rows.keys.filterNot(keep::contains)
            evicted.forEach(rows::remove)
            return evicted.size
        }
    }

    private fun packet(
        id: UUID = UUID.randomUUID(),
        ttl: Int = 5,
        payload: ByteArray = byteArrayOf(1, 2, 3)
    ) = MeshPacket(
        packetId = id,
        senderId = "0123456789abcdef",
        channelId = 7,
        ttl = ttl,
        payloadType = MeshPayloadType.TEXT,
        timestampEpochMillis = 1_000L,
        nonce = ByteArray(12) { 5 },
        encryptedPayload = payload
    )

    @Test
    fun observedPacketRemainsDuplicateAcrossStoreRecreation() = runBlocking {
        val databaseDao = FakePacketReplayDao()
        val firstProcessStore = RoomPacketReplayStore(databaseDao)
        val original = packet()

        assertTrue(firstProcessStore.markIfNew(original, 10_000L))

        // A newly constructed adapter simulates a process restart over the same Room data.
        val afterRestart = RoomPacketReplayStore(databaseDao)
        assertFalse(afterRestart.markIfNew(original, 10_001L))
    }

    @Test
    fun relayedPacketWithChangedTtlRemainsDuplicateAfterRestart() = runBlocking {
        val dao = FakePacketReplayDao()
        val original = packet()
        assertTrue(RoomPacketReplayStore(dao).markIfNew(original, 10_000L))

        val afterRestart = RoomPacketReplayStore(dao)
        assertFalse(afterRestart.markIfNew(original.copy(ttl = 4), 10_010L))
    }

    @Test
    fun differentCiphertextWithSameUuidIsNotSuppressed() = runBlocking {
        val dao = FakePacketReplayDao()
        val first = packet()
        assertTrue(RoomPacketReplayStore(dao).markIfNew(first, 10_000L))

        assertTrue(
            RoomPacketReplayStore(dao).markIfNew(
                first.copy(encryptedPayload = byteArrayOf(9, 8, 7)),
                10_001L
            )
        )
    }

    @Test
    fun expiredReplayObservationCanBePrunedByRetentionWindow() = runBlocking {
        val dao = FakePacketReplayDao()
        val store = RoomPacketReplayStore(dao, retentionMillis = 100L, maxEntries = 10)
        val packet = packet()

        assertTrue(store.markIfNew(packet, 1_000L))
        assertTrue(store.markIfNew(packet, 1_101L))
    }

    @Test
    fun replayCacheRemainsBoundedByEntryLimit() = runBlocking {
        val dao = FakePacketReplayDao()
        val store = RoomPacketReplayStore(dao, retentionMillis = 1_000L, maxEntries = 2)
        val first = packet()
        val second = packet()
        val third = packet()

        assertTrue(store.markIfNew(first, 1L))
        assertTrue(store.markIfNew(second, 2L))
        assertTrue(store.markIfNew(third, 3L))
        // Inserting a third record evicts the least recently seen (first) record.
        assertTrue(store.markIfNew(first, 4L))
    }
}
