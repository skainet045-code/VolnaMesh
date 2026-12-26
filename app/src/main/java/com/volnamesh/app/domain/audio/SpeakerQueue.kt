package com.volnamesh.app.domain.audio

import java.util.ArrayDeque
import java.util.LinkedHashMap

data class QueuedSpeakerFrame<T>(
    val speakerId: String,
    val value: T
)

/**
 * Bounded single-speaker-at-a-time FIFO.
 *
 * The active speaker retains the channel until releaseActive() is called by the
 * playback idle-timeout policy. Other speakers are queued in insertion order.
 */
class SpeakerQueue<T>(
    private val maxFramesPerSpeaker: Int = DEFAULT_MAX_FRAMES_PER_SPEAKER,
    private val maxSpeakers: Int = DEFAULT_MAX_SPEAKERS
) {
    private val queues = LinkedHashMap<String, ArrayDeque<T>>()
    private var activeSpeakerId: String? = null

    init {
        require(maxFramesPerSpeaker > 0)
        require(maxSpeakers > 0)
    }

    @Synchronized
    fun offer(speakerId: String, value: T): Boolean {
        require(speakerId.isNotBlank() && speakerId.toByteArray(Charsets.UTF_8).size <= MAX_SPEAKER_ID_BYTES) {
            "Invalid speaker ID"
        }

        var queue = queues[speakerId]
        if (queue == null) {
            if (queues.size >= maxSpeakers) return false
            queue = ArrayDeque()
            queues[speakerId] = queue
        }

        if (queue.size >= maxFramesPerSpeaker) return false
        queue.addLast(value)
        if (activeSpeakerId == null) activeSpeakerId = speakerId
        return true
    }

    @Synchronized
    fun poll(): QueuedSpeakerFrame<T>? {
        val active = activeSpeakerId ?: return null
        val queue = queues[active] ?: return null
        val value = queue.pollFirst() ?: return null
        return QueuedSpeakerFrame(active, value)
    }

    /**
     * Releases the active speaker. When expectedSpeakerId is supplied, a stale
     * timeout cannot release a newer speaker that has already acquired the air.
     * Returns the newly active speaker, or null if the channel becomes idle.
     */
    @Synchronized
    fun releaseActive(expectedSpeakerId: String? = null): String? {
        val active = activeSpeakerId ?: return null
        if (expectedSpeakerId != null && active != expectedSpeakerId) return null

        queues.remove(active)
        activeSpeakerId = queues.keys.firstOrNull()
        return activeSpeakerId
    }

    @get:Synchronized
    val activeSpeaker: String?
        get() = activeSpeakerId

    @Synchronized
    fun hasPendingSpeakers(): Boolean =
        queues.keys.any { it != activeSpeakerId }

    @Synchronized
    fun queuedFrameCount(speakerId: String): Int = queues[speakerId]?.size ?: 0

    @Synchronized
    fun clear() {
        queues.clear()
        activeSpeakerId = null
    }

    companion object {
        private const val DEFAULT_MAX_FRAMES_PER_SPEAKER = 12
        private const val DEFAULT_MAX_SPEAKERS = 4
        private const val MAX_SPEAKER_ID_BYTES = 64
    }
}
