package com.volnamesh.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.AudioTrack.WRITE_BLOCKING
import android.os.SystemClock
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.domain.audio.QueuedSpeakerFrame
import com.volnamesh.app.domain.audio.SpeakerQueue
import com.volnamesh.app.domain.audio.VoiceCodec
import com.volnamesh.app.domain.audio.VoiceFrameCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.transport.HybridTransportManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Decrypts and plays incoming PTT frames. SpeakerQueue prevents overlapping speakers;
 * a two-frame prebuffer (with a short startup timeout) smooths packet jitter.
 */
class PttAudioPlayer(
    context: Context,
    private val localNodeId: String,
    private val channelKeys: ChannelKeyProvider,
    private val packetEncryption: MeshPacketEncryption,
    private val transportManager: HybridTransportManager,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val speakerQueue = SpeakerQueue<PlayableFrame>(
        maxFramesPerSpeaker = MAX_FRAMES_PER_SPEAKER,
        maxSpeakers = MAX_SPEAKERS
    )
    private val lastSequences = ConcurrentHashMap<String, Long>()
    private val seenSequences = ConcurrentHashMap<String, MutableSet<Long>>()
    private val firstFrameAt = ConcurrentHashMap<String, Long>()

    private val mutableActiveSpeaker = MutableStateFlow<String?>(null)
    val activeSpeaker: StateFlow<String?> = mutableActiveSpeaker.asStateFlow()

    private val mutableIsPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = mutableIsPlaying.asStateFlow()

    private var receiveJob: Job? = null
    private var playbackJob: Job? = null
    @Volatile private var running = false

    suspend fun start() {
        if (running) return
        running = true
        receiveJob = scope.launch(dispatcher) {
            transportManager.incomingPackets.collect { packet ->
                if (!running || packet.senderId == localNodeId) return@collect
                if (packet.payloadType != MeshPayloadType.PTT_AUDIO &&
                    packet.payloadType != MeshPayloadType.VOICE_NOTE
                ) return@collect

                val key = channelKeys.keyFor(packet.channelId) ?: return@collect
                val decoded = runCatching {
                    VoiceFrameCodec.decode(packetEncryption.open(packet, key))
                }.getOrNull() ?: return@collect
                val seen = seenSequences.getOrPut(packet.senderId) {
                    ConcurrentHashMap.newKeySet()
                }
                if (!seen.add(decoded.sequenceNumber)) return@collect
                if (seen.size > MAX_SEEN_SEQUENCE_IDS) {
                    seen.clear()
                    seen.add(decoded.sequenceNumber)
                }
                lastSequences.compute(packet.senderId) { _, previous ->
                    if (previous == null) decoded.sequenceNumber else maxOf(previous, decoded.sequenceNumber)
                }

                val pcm = runCatching { VoiceCodec.decode(decoded.encodedAudio) }.getOrNull()
                    ?: return@collect
                val accepted = speakerQueue.offer(
                    packet.senderId,
                    PlayableFrame(decoded.sequenceNumber, decoded.sampleRateHz, pcm)
                )
                if (accepted) firstFrameAt.putIfAbsent(packet.senderId, SystemClock.elapsedRealtime())
            }
        }
        playbackJob = scope.launch(dispatcher) { playbackLoop() }
    }

    suspend fun stop() {
        if (!running) return
        running = false
        receiveJob?.cancelAndJoin()
        playbackJob?.cancelAndJoin()
        receiveJob = null
        playbackJob = null
        speakerQueue.clear()
        lastSequences.clear()
        seenSequences.clear()
        firstFrameAt.clear()
        mutableActiveSpeaker.value = null
        mutableIsPlaying.value = false
    }

    private suspend fun playbackLoop() = withContext(dispatcher) {
        var track: AudioTrack? = null
        var trackRate = 0

        try {
            while (running && kotlinx.coroutines.currentCoroutineContext().isActive) {
                val speaker = speakerQueue.activeSpeaker
                mutableActiveSpeaker.value = speaker

                if (speaker == null) {
                    mutableIsPlaying.value = false
                    delay(10)
                    continue
                }

                val queuedFrames = speakerQueue.queuedFrameCount(speaker)
                val waitedMs = SystemClock.elapsedRealtime() -
                    (firstFrameAt[speaker] ?: SystemClock.elapsedRealtime())

                if (queuedFrames == 0) {
                    if (speakerQueue.hasPendingSpeakers()) {
                        firstFrameAt.remove(speaker)
                        speakerQueue.releaseActive(speaker)
                        continue
                    }
                    if (waitedMs >= SPEAKER_IDLE_TIMEOUT_MS) {
                        firstFrameAt.remove(speaker)
                        speakerQueue.releaseActive(speaker)
                        continue
                    }
                    delay(10)
                    continue
                }

                // Wait for 2 frames unless the sender pauses; don't add unbounded latency.
                if (queuedFrames < JITTER_BUFFER_FRAMES && waitedMs < JITTER_START_TIMEOUT_MS) {
                    delay(8)
                    continue
                }

                val queued: QueuedSpeakerFrame<PlayableFrame> =
                    speakerQueue.poll() ?: run {
                        delay(5)
                        continue
                    }
                val frame = queued.value

                if (track == null || trackRate != frame.sampleRateHz) {
                    runCatching { track?.pause() }
                    runCatching { track?.flush() }
                    runCatching { track?.release() }
                    track = createTrack(frame.sampleRateHz)
                    trackRate = frame.sampleRateHz
                    track?.play()
                }

                val currentTrack = track ?: continue
                var offset = 0
                while (offset < frame.pcm.size) {
                    val written = currentTrack.write(
                        frame.pcm,
                        offset,
                        frame.pcm.size - offset,
                        WRITE_BLOCKING
                    )
                    if (written < 0) break
                    if (written == 0) break
                    offset += written
                }
                mutableIsPlaying.value = offset > 0

                if (speakerQueue.queuedFrameCount(speaker) == 0 && !speakerQueue.hasPendingSpeakers()) {
                    // Keep active speaker for a short gap; following frame may arrive on the next packet.
                    delay(5)
                }
            }
        } finally {
            mutableIsPlaying.value = false
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.release() }
        }
    }

    private fun createTrack(sampleRateHz: Int): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null

        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer * 2, sampleRateHz / 5 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
                ?: return@runCatching null
        }.getOrNull()
    }

    private data class PlayableFrame(
        val sequenceNumber: Long,
        val sampleRateHz: Int,
        val pcm: ShortArray
    )

    companion object {
        private const val JITTER_BUFFER_FRAMES = 2
        private const val JITTER_START_TIMEOUT_MS = 120L
        private const val SPEAKER_IDLE_TIMEOUT_MS = 350L
        private const val MAX_FRAMES_PER_SPEAKER = 12
        private const val MAX_SPEAKERS = 4
        private const val MAX_SEEN_SEQUENCE_IDS = 256
    }
}
