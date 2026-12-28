package com.volnamesh.app.domain.mesh

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.LinkedHashMap
import com.volnamesh.app.domain.transport.MeshTransportId

/**
 * Storage contract for replay protection. Implementations must make markIfNew atomic
 * across concurrent callers and retain observations across the required lifetime.
 */
interface PacketReplayStore {
    suspend fun markIfNew(
        packet: MeshPacket,
        observedAtEpochMillis: Long = System.currentTimeMillis()
    ): Boolean
}

/** Deterministic packet-ID/content conflict; callers should reject rather than retry it. */
class IncomingPacketConflictException(message: String) : IllegalStateException(message)

/**
 * Atomically persists an incoming packet and its replay fingerprint before the
 * transport coordinator exposes it to application consumers.
 */
interface IncomingPacketReplayStore {
    suspend fun persistIfNew(
        packet: MeshPacket,
        ingress: MeshTransportId,
        receivedAtEpochMillis: Long = System.currentTimeMillis()
    ): Boolean
}

/**
 * Bounded in-memory fallback used by isolated tests. Production injects the Room-backed
 * implementation so packet observations survive process death and device restarts.
 */
class PacketDeduplicator(
    private val capacity: Int = DEFAULT_CAPACITY
) : PacketReplayStore {
    init { require(capacity > 0) }

    private val lock = Any()
    private val seen = object : LinkedHashMap<String, Long>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > capacity
    }

    override suspend fun markIfNew(
        packet: MeshPacket,
        observedAtEpochMillis: Long
    ): Boolean {
        require(observedAtEpochMillis >= 0L)
        val fingerprint = MeshPacketFingerprint.compute(packet)
        return synchronized(lock) {
            if (seen.containsKey(fingerprint)) {
                seen[fingerprint] = observedAtEpochMillis
                false
            } else {
                seen[fingerprint] = observedAtEpochMillis
                true
            }
        }
    }

    fun clear() = synchronized(lock) { seen.clear() }

    companion object { const val DEFAULT_CAPACITY = 2_048 }
}

/** Stable fingerprint of a packet's immutable authenticated content; TTL is excluded. */
object MeshPacketFingerprint {
    fun compute(packet: MeshPacket): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { data ->
            data.writeLong(packet.packetId.mostSignificantBits)
            data.writeLong(packet.packetId.leastSignificantBits)
            data.writeUTF(packet.senderId)
            data.writeUTF(packet.recipientId)
            data.writeInt(packet.channelId)
            data.writeInt(packet.payloadType.wireValue)
            data.writeLong(packet.timestampEpochMillis)
            data.writeInt(packet.nonce.size)
            data.write(packet.nonce)
            data.writeInt(packet.encryptedPayload.size)
            data.write(packet.encryptedPayload)
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
