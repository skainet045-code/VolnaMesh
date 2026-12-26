package com.volnamesh.app.domain.audio

/**
 * Decides whether an incoming ABORTED signal may delete an archived session.
 *
 * Only a fully reconstructable archive is retained. Incomplete, expired, malformed,
 * or explicitly aborted sessions remain eligible for cleanup.
 */
class VoiceNoteArchiveAbortPolicy(
    private val restorer: VoiceNoteArchiveRestorer = VoiceNoteArchiveRestorer()
) {
    fun shouldDeleteArchive(
        senderId: String,
        channelId: Int,
        authenticatedPayloads: Iterable<ByteArray>,
        nowMillis: Long
    ): Boolean {
        val payloads = authenticatedPayloads.toList()
        val startedAt = payloads.asSequence().mapNotNull { payload ->
            try {
                if (payload.size >= 4 &&
                    java.nio.ByteBuffer.wrap(payload, 0, 4).int == 0x564d4e31
                ) {
                    VoiceNoteSignalCodec.decode(payload)
                        .let { it as? VoiceNoteSignal.Started }
                        ?.startedAtEpochMillis
                } else null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IndexOutOfBoundsException) {
                null
            }
        }.firstOrNull()

        if (startedAt != null && startedAt <= nowMillis &&
            nowMillis - startedAt >= VoiceNoteAssembler.DEFAULT_EXPIRY_MILLIS
        ) return true

        return restorer.restore(senderId, channelId, payloads, nowMillis) == null
    }
}
