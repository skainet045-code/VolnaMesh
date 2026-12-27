package com.volnamesh.app.data.chat

import androidx.room.withTransaction
import com.volnamesh.app.domain.mesh.IncomingPacketReplayStore
import com.volnamesh.app.domain.mesh.IncomingPacketConflictException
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
        val fingerprint = MeshPacketFingerprint.compute(packet)
        val encodedPacket = MeshPacketCodec.encode(packet)
        return database.withTransaction {
            val inboxDao = database.chatMessageDao()
            val replayDao = database.packetReplayDao()
            val existing = inboxDao.getIncomingPacket(packet.packetId.toString())
            if (existing != null) {
                val existingFingerprint = runCatching {
                    MeshPacketFingerprint.compute(MeshPacketCodec.decode(existing.encodedPacket))
                }.getOrNull()
                if (existingFingerprint != fingerprint) {
                    throw IncomingPacketConflictException(
                        "Incoming packet ID already exists with different authenticated content"
                    )
                }
                // The durable inbox item already exists; refresh/restore its replay marker
                // without creating a second queue row.
                replayDao.markIfNewInCurrentTransaction(
                    fingerprint, receivedAtEpochMillis, retentionMillis, maxEntries
                )
                return@withTransaction false
            }

            val isNew = replayDao.markIfNewInCurrentTransaction(
                fingerprint, receivedAtEpochMillis, retentionMillis, maxEntries
            )
            if (!isNew) return@withTransaction false

            val inserted = inboxDao.insertIncomingPacket(
                IncomingPacketEntity(
                    packetId = packet.packetId.toString(),
                    ingress = ingress.name,
                    receivedAtEpochMillis = receivedAtEpochMillis,
                    payloadType = packet.payloadType.wireValue,
                    encodedPacket = encodedPacket
                )
            )
            if (inserted == -1L) {
                throw IncomingPacketConflictException(
                    "Incoming packet ID already exists with a different replay fingerprint"
                )
            }
            true
        }
    }
}
