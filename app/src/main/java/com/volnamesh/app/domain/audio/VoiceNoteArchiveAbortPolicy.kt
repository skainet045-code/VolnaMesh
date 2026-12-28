package com.volnamesh.app.domain.audio

/**
 * Decides whether an incoming ABORTED signal may delete an archived session.
 *
 * A fully reconstructable recording is immutable from the archive-cleanup path:
 * delayed aborts must not delete completed notes, regardless of their age.
 * Incomplete, malformed, or explicitly aborted sessions remain eligible for cleanup.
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
