package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketFingerprint
import com.volnamesh.app.domain.mesh.PacketReplayStore

/**
 * Durable replay protection. The cache is deliberately bounded by both age and count.
 * It stores only the fingerprint of an already-encrypted packet, never message plaintext.
 */
class RoomPacketReplayStore(
    private val dao: PacketReplayDao
) : PacketReplayStore {
    override suspend fun markIfNew(
        packet: MeshPacket,
        observedAtEpochMillis: Long
    ): Boolean = dao.markIfNew(
        fingerprint = MeshPacketFingerprint.compute(packet),
        observedAtEpochMillis = observedAtEpochMillis,
        retentionMillis = RETENTION_MILLIS,
        maxEntries = MAX_ENTRIES
    )

    companion object {
        const val MAX_ENTRIES = 10_000
        const val RETENTION_MILLIS = 30L * 24L * 60L * 60L * 1_000L
    }
}
