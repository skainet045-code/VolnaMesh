package com.volnamesh.app.domain.audio

/**
 * Fully validated, decoded audio for one archived voice note.
 * The plan is bounded by the voice-note protocol limits and is safe to hand to
 * the audio output layer without further packet parsing.
 */
data class VoiceNotePlaybackPlan(
    val sampleRateHz: Int,
    val frames: List<ShortArray>,
    val durationMillis: Long
) {
    val totalSamples: Long
        get() = frames.sumOf { it.size.toLong() }
}

object VoiceNotePlaybackPlanner {
    private const val MAX_DURATION_TOLERANCE_MILLIS = 100L

    fun create(snapshot: VoiceNoteAssemblySnapshot): VoiceNotePlaybackPlan? {
        if (!snapshot.isComplete) return null
        val sampleRate = snapshot.sampleRateHz ?: return null
        if (sampleRate != 8_000 && sampleRate != 16_000) return null
        val totalFrames = snapshot.totalFrames ?: return null
        if (totalFrames !in 1..VoiceNoteAssembler.MAX_FRAMES_PER_NOTE) return null
        val duration = snapshot.durationMillis ?: return null
        if (duration !in 1..VoiceNoteAssembler.MAX_DURATION_MILLIS) return null
        if (snapshot.frames.size != totalFrames || snapshot.missingSequences.isNotEmpty()) return null

        val ordered = snapshot.frames.sortedBy { it.sequenceNumber }
        if (ordered.indices.any { ordered[it].sequenceNumber != it.toLong() }) return null

        val decoded = ArrayList<ShortArray>(ordered.size)
        var sampleTotal = 0L
        for (frame in ordered) {
            if (frame.sessionId != snapshot.key.sessionId || frame.sampleRateHz != sampleRate) return null
            val pcm = try {
                VoiceCodec.decode(frame.encodedAudio)
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (pcm.size != frame.sampleCount) return null
            sampleTotal += pcm.size
            if (sampleTotal > sampleRate.toLong() * (VoiceNoteAssembler.MAX_DURATION_MILLIS / 1_000L) + sampleRate) {
                return null
            }
            decoded += pcm
        }
        if (sampleTotal == 0L) return null
        val decodedDuration = sampleTotal * 1_000L / sampleRate
        if (kotlin.math.abs(decodedDuration - duration) > MAX_DURATION_TOLERANCE_MILLIS) return null

        return VoiceNotePlaybackPlan(
            sampleRateHz = sampleRate,
            frames = decoded,
            durationMillis = duration
        )
    }
}
