package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacketV2
import com.volnamesh.app.domain.mesh.MeshPacketV2Fingerprint
import com.volnamesh.app.domain.mesh.MeshPacketV2ReplayStore

/** Durable replay protection for experimental V2 packets, sharing only the fingerprint table. */
class RoomMeshPacketV2ReplayStore(
    private val dao: PacketReplayDao,
    private val retentionMillis: Long = RoomPacketReplayStore.RETENTION_MILLIS,
    private val maxEntries: Int = RoomPacketReplayStore.MAX_ENTRIES
) : MeshPacketV2ReplayStore {
    init {
        require(retentionMillis > 0L)
        require(maxEntries > 0)
    }

    override suspend fun markIfNew(
        packet: MeshPacketV2,
        observedAtEpochMillis: Long
    ): Boolean = dao.markIfNew(
        fingerprint = MeshPacketV2Fingerprint.compute(packet),
        observedAtEpochMillis = observedAtEpochMillis,
        retentionMillis = retentionMillis,
        maxEntries = maxEntries
    )
}
