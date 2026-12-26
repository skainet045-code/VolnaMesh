package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

sealed interface VoiceNoteSignal {
    val sessionId: Long

    data class Started(
        override val sessionId: Long,
        val sampleRateHz: Int,
        val startedAtEpochMillis: Long
    ) : VoiceNoteSignal

    data class Finished(
        override val sessionId: Long,
        val totalFrames: Int,
        val durationMillis: Long
    ) : VoiceNoteSignal

    data class Aborted(
        override val sessionId: Long,
        val reasonCode: Int
    ) : VoiceNoteSignal
}

/** Versioned control envelope carried inside an authenticated VOICE_NOTE MeshPacket. */
object VoiceNoteSignalCodec {
    private const val MAGIC = 0x564d4e31 // VMN1
    private const val VERSION: Byte = 1
    private const val STARTED: Byte = 1
    private const val FINISHED: Byte = 2
    private const val ABORTED: Byte = 3
    private const val HEADER_BYTES = 6

    fun encode(signal: VoiceNoteSignal): ByteArray = when (signal) {
        is VoiceNoteSignal.Started -> {
            require(signal.sessionId >= 0)
            require(signal.sampleRateHz == 8_000 || signal.sampleRateHz == 16_000)
            require(signal.startedAtEpochMillis >= 0)
            ByteBuffer.allocate(HEADER_BYTES + 8 + 4 + 8).order(ByteOrder.BIG_ENDIAN)
                .putInt(MAGIC).put(VERSION).put(STARTED).putLong(signal.sessionId)
                .putInt(signal.sampleRateHz).putLong(signal.startedAtEpochMillis).array()
        }
        is VoiceNoteSignal.Finished -> {
            require(signal.sessionId >= 0)
            require(signal.totalFrames in 1..VoiceNoteAssembler.MAX_FRAMES_PER_NOTE)
            require(signal.durationMillis in 1..VoiceNoteAssembler.MAX_DURATION_MILLIS)
            ByteBuffer.allocate(HEADER_BYTES + 8 + 4 + 8).order(ByteOrder.BIG_ENDIAN)
                .putInt(MAGIC).put(VERSION).put(FINISHED).putLong(signal.sessionId)
                .putInt(signal.totalFrames).putLong(signal.durationMillis).array()
        }
        is VoiceNoteSignal.Aborted -> {
            require(signal.sessionId >= 0)
            require(signal.reasonCode in 0..255)
            ByteBuffer.allocate(HEADER_BYTES + 8 + 4 + 8).order(ByteOrder.BIG_ENDIAN)
                .putInt(MAGIC).put(VERSION).put(ABORTED).putLong(signal.sessionId)
                .putInt(signal.reasonCode).putLong(0L).array()
        }
    }

    fun decode(bytes: ByteArray): VoiceNoteSignal {
        require(bytes.size == HEADER_BYTES + 20) { "Invalid voice-note signal length" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "Invalid voice-note signal magic" }
        require(buffer.get() == VERSION) { "Unsupported voice-note signal version" }
        val type = buffer.get()
        val sessionId = buffer.long
        val first = buffer.int
        val second = buffer.long
        require(sessionId >= 0)
        return when (type) {
            STARTED -> VoiceNoteSignal.Started(sessionId, first, second).also {
                require(it.sampleRateHz == 8_000 || it.sampleRateHz == 16_000)
                require(it.startedAtEpochMillis >= 0)
            }
            FINISHED -> VoiceNoteSignal.Finished(sessionId, first, second).also {
                require(it.totalFrames in 1..VoiceNoteAssembler.MAX_FRAMES_PER_NOTE)
                require(it.durationMillis in 1..VoiceNoteAssembler.MAX_DURATION_MILLIS)
            }
            ABORTED -> VoiceNoteSignal.Aborted(sessionId, first).also {
                require(it.reasonCode in 0..255 && second == 0L)
            }
            else -> throw IllegalArgumentException("Unknown voice-note signal type")
        }
    }
}

data class VoiceNoteSessionKey(val senderId: String, val channelId: Int, val sessionId: Long)

data class VoiceNoteAssemblySnapshot(
    val key: VoiceNoteSessionKey,
    val sampleRateHz: Int?,
    val startedAtEpochMillis: Long?,
    val totalFrames: Int?,
    val durationMillis: Long?,
    val frames: List<VoiceFrame>,
    val missingSequences: List<Long>,
    val isComplete: Boolean
)

/**
 * Bounded, order-independent assembler. It accepts start/end controls and frames in any
 * arrival order, but never allocates based on untrusted frame counts.
 */
class VoiceNoteAssembler(
    private val maxSessions: Int = DEFAULT_MAX_SESSIONS,
    private val expiryMillis: Long = DEFAULT_EXPIRY_MILLIS
) {
    private data class Pending(
        var started: VoiceNoteSignal.Started? = null,
        var finished: VoiceNoteSignal.Finished? = null,
        val frames: MutableMap<Long, VoiceFrame> = sortedMapOf(),
        var encodedBytes: Int = 0,
        var lastUpdatedAt: Long
    )

    private val sessions = LinkedHashMap<VoiceNoteSessionKey, Pending>(16, 0.75f, true)

    init {
        require(maxSessions in 1..MAX_MAX_SESSIONS)
        require(expiryMillis in 1..MAX_EXPIRY_MILLIS)
    }

    @Synchronized
    fun acceptSignal(
        senderId: String,
        channelId: Int,
        signal: VoiceNoteSignal,
        nowMillis: Long
    ): VoiceNoteAssemblySnapshot? {
        validateKey(senderId, channelId, signal.sessionId)
        require(nowMillis >= 0)
        pruneExpired(nowMillis)
        val key = VoiceNoteSessionKey(senderId, channelId, signal.sessionId)
        if (signal is VoiceNoteSignal.Aborted) {
            sessions.remove(key)
            return null
        }
        val pending = getOrCreate(key, nowMillis) ?: return null
        when (signal) {
            is VoiceNoteSignal.Started -> {
                val previous = pending.started
                if (previous != null && previous != signal) return snapshot(
                    VoiceNoteSessionKey(senderId, channelId, signal.sessionId), pending
                )
                if (pending.frames.values.any { it.sampleRateHz != signal.sampleRateHz }) return snapshot(
                    VoiceNoteSessionKey(senderId, channelId, signal.sessionId), pending
                )
                pending.started = signal
            }
            is VoiceNoteSignal.Finished -> {
                val previous = pending.finished
                if (previous != null && previous != signal) return snapshot(
                    VoiceNoteSessionKey(senderId, channelId, signal.sessionId), pending
                )
                if (pending.frames.keys.any { it >= signal.totalFrames }) return snapshot(
                    VoiceNoteSessionKey(senderId, channelId, signal.sessionId), pending
                )
                pending.finished = signal
            }
            is VoiceNoteSignal.Aborted -> return null
        }
        pending.lastUpdatedAt = nowMillis
        return snapshot(VoiceNoteSessionKey(senderId, channelId, signal.sessionId), pending)
    }

    @Synchronized
    fun acceptFrame(
        senderId: String,
        channelId: Int,
        frame: VoiceFrame,
        nowMillis: Long
    ): VoiceNoteAssemblySnapshot? {
        validateKey(senderId, channelId, frame.sessionId)
        require(nowMillis >= 0)
        pruneExpired(nowMillis)
        val key = VoiceNoteSessionKey(senderId, channelId, frame.sessionId)
        val pending = getOrCreate(key, nowMillis) ?: return null
        val finished = pending.finished
        if (frame.sequenceNumber >= MAX_FRAMES_PER_NOTE ||
            (finished != null && frame.sequenceNumber >= finished.totalFrames)
        ) return snapshot(key, pending)
        if (frame.sampleRateHz !in listOf(8_000, 16_000) ||
            (pending.started != null && pending.started?.sampleRateHz != frame.sampleRateHz)
        ) return snapshot(key, pending)
        if (pending.frames.containsKey(frame.sequenceNumber)) return snapshot(key, pending)
        val nextSize = pending.encodedBytes + frame.encodedAudio.size
        if (nextSize > MAX_ENCODED_BYTES_PER_NOTE) return snapshot(key, pending)
        pending.frames[frame.sequenceNumber] = frame
        pending.encodedBytes = nextSize
        pending.lastUpdatedAt = nowMillis
        return snapshot(key, pending)
    }

    @Synchronized
    fun pruneExpired(nowMillis: Long): Int {
        require(nowMillis >= 0)
        val expired = sessions.filterValues { nowMillis - it.lastUpdatedAt >= expiryMillis }.keys
        expired.forEach(sessions::remove)
        return expired.size
    }

    @Synchronized
    fun remove(key: VoiceNoteSessionKey): Boolean = sessions.remove(key) != null

    @Synchronized
    fun sessionCount(): Int = sessions.size

    private fun getOrCreate(key: VoiceNoteSessionKey, nowMillis: Long): Pending? {
        sessions[key]?.let { return it }
        if (sessions.size >= maxSessions) return null
        return Pending(lastUpdatedAt = nowMillis).also { sessions[key] = it }
    }

    private fun snapshot(key: VoiceNoteSessionKey, pending: Pending): VoiceNoteAssemblySnapshot {
        val total = pending.finished?.totalFrames
        val missing = if (total == null) emptyList() else
            (0 until total).map(Int::toLong).filterNot(pending.frames::containsKey)
        val complete = pending.started != null && total != null &&
            pending.frames.size == total && missing.isEmpty()
        return VoiceNoteAssemblySnapshot(
            key = key,
            sampleRateHz = pending.started?.sampleRateHz,
            startedAtEpochMillis = pending.started?.startedAtEpochMillis,
            totalFrames = total,
            durationMillis = pending.finished?.durationMillis,
            frames = pending.frames.values.toList(),
            missingSequences = missing,
            isComplete = complete
        )
    }

    private fun validateKey(senderId: String, channelId: Int, sessionId: Long) {
        require(senderId.isNotBlank() && senderId.toByteArray(Charsets.UTF_8).size <= 64)
        require(channelId in 1..99)
        require(sessionId >= 0)
    }

    companion object {
        const val MAX_FRAMES_PER_NOTE = 900
        const val MAX_DURATION_MILLIS = 180_000L
        const val MAX_ENCODED_BYTES_PER_NOTE = 1_048_576
        const val DEFAULT_MAX_SESSIONS = 8
        const val MAX_MAX_SESSIONS = 32
        const val DEFAULT_EXPIRY_MILLIS = 120_000L
        const val MAX_EXPIRY_MILLIS = 600_000L
    }
}
