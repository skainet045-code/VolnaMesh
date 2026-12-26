package com.volnamesh.app.domain.audio

import java.util.TreeMap

/**
 * Bounded per-stream packet reorder buffer for real-time voice.
 *
 * Frames are emitted in sequence order. A missing sequence is tolerated for
 * [maxGapWaitMillis]; after that the buffer reports the gap and advances to the
 * earliest queued frame. The caller decides whether to invoke codec PLC.
 */
class VoiceJitterBuffer<T>(
    private val maxPendingFrames: Int = DEFAULT_MAX_PENDING_FRAMES,
    private val maxGapWaitMillis: Long = DEFAULT_MAX_GAP_WAIT_MILLIS
) {
    sealed interface PollResult<out T> {
        data class Frame<T>(val sequenceNumber: Long, val value: T) : PollResult<T>
        data class Gap(val missingFrames: Int) : PollResult<Nothing>
    }

    private val pending = TreeMap<Long, T>()
    private var nextSequence = 0L
    private var gapStartedAtMillis: Long? = null

    init {
        require(maxPendingFrames > 0)
        require(maxGapWaitMillis >= 0)
    }

    @Synchronized
    fun offer(sequenceNumber: Long, value: T): Boolean {
        require(sequenceNumber >= 0)
        if (sequenceNumber < nextSequence || pending.containsKey(sequenceNumber)) return false
        if (pending.size >= maxPendingFrames) {
            // Keep the closest future frames; a far-future packet must not evict
            // data that can be played with lower latency.
            if (sequenceNumber >= pending.lastKey()) return false
            pending.pollLastEntry()
        }
        pending[sequenceNumber] = value
        return true
    }

    @Synchronized
    fun poll(nowMillis: Long): PollResult<T>? {
        require(nowMillis >= 0)
        val ready = pending.remove(nextSequence)
        if (ready != null) {
            val emitted = nextSequence
            nextSequence++
            gapStartedAtMillis = null
            return PollResult.Frame(emitted, ready)
        }

        if (pending.isEmpty()) {
            gapStartedAtMillis = null
            return null
        }

        val firstAvailable = pending.firstKey()
        if (firstAvailable < nextSequence) {
            pending.pollFirstEntry()
            return poll(nowMillis)
        }

        val gapStarted = gapStartedAtMillis ?: nowMillis.also { gapStartedAtMillis = it }
        if (nowMillis - gapStarted < maxGapWaitMillis) return null

        val missing = (firstAvailable - nextSequence).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        nextSequence = firstAvailable
        gapStartedAtMillis = null
        return PollResult.Gap(missing)
    }

    @Synchronized
    fun clear() {
        pending.clear()
        nextSequence = 0L
        gapStartedAtMillis = null
    }

    @Synchronized
    fun pendingCount(): Int = pending.size

    @Synchronized
    fun expectedSequence(): Long = nextSequence

    companion object {
        const val DEFAULT_MAX_PENDING_FRAMES = 12
        const val DEFAULT_MAX_GAP_WAIT_MILLIS = 60L
    }
}
