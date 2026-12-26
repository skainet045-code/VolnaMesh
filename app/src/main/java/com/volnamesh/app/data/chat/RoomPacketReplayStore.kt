package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketFingerprint
import com.volnamesh.app.domain.mesh.PacketReplayStore

/**
 * Durable replay protection. The cache is deliberately bounded by both age and count.
 * It stores only the fingerprint of an already-encrypted packet, never message plaintext.
 */
class RoomPacketReplayStore(
    private val dao: PacketReplayDao,
    private val retentionMillis: Long = RETENTION_MILLIS,
    private val maxEntries: Int = MAX_ENTRIES
) : PacketReplayStore {
    init {
        require(retentionMillis > 0L)
        require(maxEntries > 0)
    }

    override suspend fun markIfNew(
        packet: MeshPacket,
        observedAtEpochMillis: Long
    ): Boolean = dao.markIfNew(
        fingerprint = MeshPacketFingerprint.compute(packet),
        observedAtEpochMillis = observedAtEpochMillis,
        retentionMillis = retentionMillis,
        maxEntries = maxEntries
    )

    companion object {
        const val MAX_ENTRIES = 10_000
        const val RETENTION_MILLIS = 30L * 24L * 60L * 60L * 1_000L
    }
}
