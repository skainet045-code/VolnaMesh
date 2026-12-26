package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer

/**
 * Decodes authenticated VOICE_NOTE plaintext and assembles one sender/channel session.
 *
 * The caller must authenticate/decrypt the MeshPacket before passing its plaintext here.
 * Malformed payloads are ignored so one bad packet cannot terminate the receive loop.
 */
class VoiceNoteReceiver(
    private val assembler: VoiceNoteAssembler = VoiceNoteAssembler(),
    private val maxRememberedCompletions: Int = DEFAULT_MAX_REMEMBERED_COMPLETIONS
) {
    private val completed = LinkedHashMap<VoiceNoteSessionKey, Unit>(16, 0.75f, true)

    init {
        require(maxRememberedCompletions in 1..MAX_MAX_REMEMBERED_COMPLETIONS)
    }

    @Synchronized
    fun accept(
        senderId: String,
        channelId: Int,
        plaintext: ByteArray,
        nowMillis: Long
    ): VoiceNoteAssemblySnapshot? {
        if (plaintext.size < MAGIC_BYTES || nowMillis < 0) return null
        return try {
            when (readMagic(plaintext)) {
                SIGNAL_MAGIC -> {
                    val signal = VoiceNoteSignalCodec.decode(plaintext)
                    val key = VoiceNoteSessionKey(senderId, channelId, signal.sessionId)
                    if (signal !is VoiceNoteSignal.Aborted && completed.containsKey(key)) return null
                    if (signal is VoiceNoteSignal.Aborted) {
                        // Abort may clear an incomplete assembly, but must never erase
                        // the replay guard for a session that was already completed.
                        assembler.acceptSignal(senderId, channelId, signal, nowMillis)
                        null
                    } else {
                        completeOnce(
                            assembler.acceptSignal(senderId, channelId, signal, nowMillis)
                        )
                    }
                }
                FRAME_MAGIC -> {
                    val frame = VoiceFrameCodec.decode(plaintext)
                    val key = VoiceNoteSessionKey(senderId, channelId, frame.sessionId)
                    if (completed.containsKey(key)) null else completeOnce(
                        assembler.acceptFrame(senderId, channelId, frame, nowMillis)
                    )
                }
                else -> null
            }
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    @Synchronized
    fun pruneExpired(nowMillis: Long): Int = assembler.pruneExpired(nowMillis)

    @Synchronized
    fun pendingSessionCount(): Int = assembler.sessionCount()

    private fun completeOnce(snapshot: VoiceNoteAssemblySnapshot?): VoiceNoteAssemblySnapshot? {
        if (snapshot?.isComplete != true || completed.containsKey(snapshot.key)) return null
        completed[snapshot.key] = Unit
        while (completed.size > maxRememberedCompletions) {
            val oldest = completed.entries.iterator()
            if (!oldest.hasNext()) break
            oldest.next()
            oldest.remove()
        }
        assembler.remove(snapshot.key)
        return snapshot
    }

    private fun readMagic(bytes: ByteArray): Int = ByteBuffer.wrap(bytes, 0, MAGIC_BYTES).int

    companion object {
        private const val MAGIC_BYTES = 4
        private const val SIGNAL_MAGIC = 0x564d4e31 // VMN1
        private const val FRAME_MAGIC = 0x564d5632 // VMV2
        const val DEFAULT_MAX_REMEMBERED_COMPLETIONS = 128
        const val MAX_MAX_REMEMBERED_COMPLETIONS = 1_024
    }
}
