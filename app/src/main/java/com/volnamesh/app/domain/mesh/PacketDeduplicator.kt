package com.volnamesh.app.domain.mesh

import java.util.LinkedHashMap
import java.util.UUID

/** Thread-safe bounded LRU. Returns true only for the first observation of an id. */
class PacketDeduplicator(private val capacity: Int = DEFAULT_CAPACITY) {
    init { require(capacity > 0) }

    private val seen = object : LinkedHashMap<UUID, Unit>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, Unit>?): Boolean =
            size > capacity
    }

    @Synchronized
    fun markIfNew(packetId: UUID): Boolean {
        if (seen.containsKey(packetId)) return false
        seen[packetId] = Unit
        return true
    }

    @Synchronized
    fun clear() = seen.clear()

    companion object { const val DEFAULT_CAPACITY = 2_048 }
}
