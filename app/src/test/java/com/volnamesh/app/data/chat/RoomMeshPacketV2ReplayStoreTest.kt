package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacketV2
import com.volnamesh.app.domain.mesh.MeshPayloadType
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomMeshPacketV2ReplayStoreTest {
    private class FakeDao : PacketReplayDao() {
        private val rows = linkedMapOf<String, PacketReplayEntity>()

        override suspend fun insert(entry: PacketReplayEntity): Long {
            if (rows.containsKey(entry.fingerprint)) return -1L
            rows[entry.fingerprint] = entry
            return rows.size.toLong()
        }

        override suspend fun touch(fingerprint: String, observedAtEpochMillis: Long): Int {
            val current = rows[fingerprint] ?: return 0
            rows[fingerprint] = current.copy(lastSeenEpochMillis = observedAtEpochMillis)
            return 1
        }

        override suspend fun deleteOlderThan(cutoffEpochMillis: Long): Int {
            val expired = rows.filterValues { it.lastSeenEpochMillis < cutoffEpochMillis }.keys
            expired.forEach(rows::remove)
            return expired.size
        }

        override suspend fun trimTo(maxEntries: Int): Int {
            val keep = rows.values
                .sortedByDescending { it.lastSeenEpochMillis }
                .take(maxEntries)
                .mapTo(hashSetOf()) { it.fingerprint }
            val evicted = rows.keys.filterNot(keep::contains)
            evicted.forEach(rows::remove)
            return evicted.size
        }
    }

    private fun packet() = MeshPacketV2(
        packetId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"),
        senderId = "00112233445566778899aabbccddeeff",
        recipientId = "ffeeddccbbaa99887766554433221100",
        channelId = 7,
        ttl = 5,
        payloadType = MeshPayloadType.TEXT,
        timestampEpochMillis = 1_700_000_000_000L,
        nonce = ByteArray(12) { it.toByte() },
        encryptedPayload = byteArrayOf(1, 2, 3)
    )

    @Test
    fun duplicateV2PacketIsRejectedAcrossStoreRecreationAndTtlChanges() = runBlocking {
        val dao = FakeDao()
        val firstStore = RoomMeshPacketV2ReplayStore(dao)
        val original = packet()

        assertTrue(firstStore.markIfNew(original, 10_000L))

        val recreatedStore = RoomMeshPacketV2ReplayStore(dao)
        assertFalse(recreatedStore.markIfNew(original.copy(ttl = 4), 10_001L))
    }

    @Test
    fun changedAuthenticatedContentIsNotMistakenForDuplicate() = runBlocking {
        val dao = FakeDao()
        val store = RoomMeshPacketV2ReplayStore(dao)
        val original = packet()

        assertTrue(store.markIfNew(original, 10_000L))
        assertTrue(
            store.markIfNew(
                original.copy(encryptedPayload = byteArrayOf(9, 8, 7)),
                10_001L
            )
        )
    }
}
