package com.volnamesh.app.domain.mesh

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.LinkedHashMap

/**
 * Thread-safe bounded LRU for immutable packet content.
 *
 * TTL is intentionally excluded because relays decrement it. The packet UUID alone
 * is not a safe deduplication key: an unauthenticated forged packet could otherwise
 * reserve a legitimate UUID and suppress the later, correctly encrypted packet.
 */
class PacketDeduplicator(private val capacity: Int = DEFAULT_CAPACITY) {
    init { require(capacity > 0) }

    private val seen = object : LinkedHashMap<String, Unit>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean =
            size > capacity
    }

    @Synchronized
    fun markIfNew(packet: MeshPacket): Boolean {
        val fingerprint = fingerprint(packet)
        if (seen[fingerprint] != null) return false
        seen[fingerprint] = Unit
        return true
    }

    @Synchronized
    fun clear() = seen.clear()

    private fun fingerprint(packet: MeshPacket): String {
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

    companion object { const val DEFAULT_CAPACITY = 2_048 }
}
