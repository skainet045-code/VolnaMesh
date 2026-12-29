package com.volnamesh.app.domain.audio

/**
 * Bounded, process-local replay filter for audio frames.
 * A sender may restart its sequence counter for every capture session, and the same
 * sender may transmit on multiple channels, so channelId is part of the identity.
 * Access is synchronized because BLE/Wi-Fi transports may
 * deliver packets concurrently.
 */
class VoiceFrameDeduplicator(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val entries = object : LinkedHashMap<FrameIdentity, Unit>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FrameIdentity, Unit>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun accept(senderId: String, channelId: Int, sessionId: Long, sequenceNumber: Long): Boolean {
        require(senderId.isNotBlank())
        require(channelId in 1..99)
        require(sessionId >= 0)
        require(sequenceNumber >= 0)
        val identity = FrameIdentity(senderId, channelId, sessionId, sequenceNumber)
        if (entries[identity] != null) return false // get() refreshes access order in this access-ordered map
        entries[identity] = Unit
        return true
    }

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun size(): Int = entries.size

    private data class FrameIdentity(
        val senderId: String,
        val channelId: Int,
        val sessionId: Long,
        val sequenceNumber: Long
    )

    companion object {
        const val DEFAULT_MAX_ENTRIES = 2_048
    }
}
