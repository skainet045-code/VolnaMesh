package com.volnamesh.app.data.chat

import androidx.room.withTransaction
import com.volnamesh.app.domain.mesh.IncomingPacketReplayStore
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPacketFingerprint
import com.volnamesh.app.domain.transport.MeshTransportId

/**
 * Commits the replay fingerprint and encrypted wire packet as one SQLite transaction.
 * A process crash can therefore leave either both records or neither record, never a
 * replay marker without the durable inbox item needed to recover the packet.
 */
class RoomIncomingPacketReplayStore(
    private val database: VolnaDatabase,
    private val retentionMillis: Long = RoomPacketReplayStore.RETENTION_MILLIS,
    private val maxEntries: Int = RoomPacketReplayStore.MAX_ENTRIES
) : IncomingPacketReplayStore {
    init {
        require(retentionMillis > 0L)
        require(maxEntries > 0)
    }

    override suspend fun persistIfNew(
        packet: MeshPacket,
        ingress: MeshTransportId,
        receivedAtEpochMillis: Long
    ): Boolean {
        require(receivedAtEpochMillis >= 0L)
        return database.withTransaction {
            val isNew = database.packetReplayDao().markIfNewInCurrentTransaction(
                fingerprint = MeshPacketFingerprint.compute(packet),
                observedAtEpochMillis = receivedAtEpochMillis,
                retentionMillis = retentionMillis,
                maxEntries = maxEntries
            )
            if (!isNew) return@withTransaction false

            val inserted = database.chatMessageDao().insertIncomingPacket(
                IncomingPacketEntity(
                    packetId = packet.packetId.toString(),
                    ingress = ingress.name,
                    receivedAtEpochMillis = receivedAtEpochMillis,
                    encodedPacket = MeshPacketCodec.encode(packet)
                )
            )
            check(inserted != -1L) {
                "Incoming packet ID already exists with a different replay fingerprint"
            }
            true
        }
    }
}
