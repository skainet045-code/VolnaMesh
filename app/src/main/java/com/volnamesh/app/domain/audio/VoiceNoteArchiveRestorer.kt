package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer

/**
 * Rebuilds one archived voice-note session from authenticated plaintext payloads.
 *
 * The caller is responsible for loading only packets belonging to one session and
 * decrypting/authenticating each MeshPacket before passing its payload here.
 * Payload order is irrelevant; VoiceNoteAssembler restores frames by sequence number.
 */
class VoiceNoteArchiveRestorer {
    fun restore(
        senderId: String,
        channelId: Int,
        payloads: Iterable<ByteArray>,
        nowMillis: Long
    ): VoiceNoteAssemblySnapshot? {
        if (senderId.isBlank() || channelId !in 1..99 || nowMillis < 0) return null

        val assembler = VoiceNoteAssembler(maxSessions = 1)
        var sessionId: Long? = null
        var latest: VoiceNoteAssemblySnapshot? = null

        for (payload in payloads) {
            if (payload.size < MAGIC_BYTES) continue
            try {
                when (ByteBuffer.wrap(payload, 0, MAGIC_BYTES).int) {
                    SIGNAL_MAGIC -> {
                        val signal = VoiceNoteSignalCodec.decode(payload)
                        if (sessionId != null && sessionId != signal.sessionId) return null
                        sessionId = signal.sessionId
                        if (signal is VoiceNoteSignal.Aborted) {
                            assembler.acceptSignal(senderId, channelId, signal, nowMillis)
                            return null
                        }
                        latest = assembler.acceptSignal(senderId, channelId, signal, nowMillis)
                    }
                    FRAME_MAGIC -> {
                        val frame = VoiceFrameCodec.decode(payload)
                        if (sessionId != null && sessionId != frame.sessionId) return null
                        sessionId = frame.sessionId
                        latest = assembler.acceptFrame(senderId, channelId, frame, nowMillis)
                    }
                }
            } catch (_: IllegalArgumentException) {
                // Ignore a malformed archived payload; remaining authenticated packets may recover it.
            } catch (_: IndexOutOfBoundsException) {
                // Treat truncated archived payloads as unavailable rather than crashing chat restore.
            }
        }

        val snapshot = latest ?: return null
        if (snapshot.isComplete) return snapshot

        // During archive replay every packet is processed at the same "now" instant.
        // Use the authenticated STARTED timestamp to expire old incomplete sessions.
        val startedAt = snapshot.startedAtEpochMillis
        if (startedAt != null && startedAt <= nowMillis &&
            nowMillis - startedAt >= VoiceNoteAssembler.DEFAULT_EXPIRY_MILLIS
        ) return null

        return null
    }

    private companion object {
        const val MAGIC_BYTES = 4
        const val SIGNAL_MAGIC = 0x564d4e31 // VMN1
        const val FRAME_MAGIC = 0x564d5632 // VMV2
    }
}
