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
    ): Boolean = restorer.restore(senderId, channelId, authenticatedPayloads, nowMillis) == null
}
