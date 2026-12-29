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
import com.volnamesh.app.domain.audio.OpusVoiceCodec
import com.volnamesh.app.domain.audio.VoiceCodecId
import com.volnamesh.app.domain.audio.VoiceFrameCodec
import com.volnamesh.app.domain.audio.VoiceFrameV3Codec
import com.volnamesh.app.domain.audio.VoiceJitterBuffer
import com.volnamesh.app.domain.audio.VoiceQualityTelemetry
import com.volnamesh.app.domain.audio.VoiceQualitySnapshot
import com.volnamesh.app.domain.audio.VoiceFrameDeduplicator
import com.volnamesh.app.domain.audio.VoiceNoteAssemblySnapshot
import com.volnamesh.app.domain.audio.VoiceNoteReceiver
import com.volnamesh.app.domain.audio.VoiceNotePlaybackPlanner
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.transport.HybridTransportManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.LinkedHashMap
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
    private val voiceNoteReceiver: VoiceNoteReceiver = VoiceNoteReceiver(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val speakerQueue = SpeakerQueue<PlayableFrame>(
        maxFramesPerSpeaker = MAX_FRAMES_PER_SPEAKER,
        maxSpeakers = MAX_SPEAKERS
    )
    private val frameDeduplicator = VoiceFrameDeduplicator(MAX_SEEN_FRAME_IDENTITIES)
    // Bound decoder state: peers can disappear without a clean session-end packet.
    // Access is synchronized because receive/stop may race during service shutdown.
    private val opusDecoders = LinkedHashMap<VoiceStreamKey, OpusVoiceCodec.Decoder>(16, 0.75f, true)
    private val voiceJitterBuffers = LinkedHashMap<VoiceStreamKey, VoiceJitterBuffer<PlayableFrame>>(16, 0.75f, true)
    private val streamCodecs = LinkedHashMap<VoiceStreamKey, VoiceCodecId>(16, 0.75f, true)
    private val pendingFecRecovery = LinkedHashMap<VoiceStreamKey, Long>(16, 0.75f, true)
    private val qualityTelemetry = LinkedHashMap<VoiceStreamKey, VoiceQualityTelemetry>(16, 0.75f, true)
    private val mutableQualityReports = MutableSharedFlow<VoiceQualitySnapshot>(
        extraBufferCapacity = 16,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val qualityReports: SharedFlow<VoiceQualitySnapshot> = mutableQualityReports.asSharedFlow()
    private val firstFrameAt = ConcurrentHashMap<String, Long>()
    private val lastFrameAt = ConcurrentHashMap<String, Long>()
    private val voiceNoteRequests = Channel<VoiceNotePlaybackRequest>(capacity = 1)
    private val mutableVoiceNotePaused = MutableStateFlow(false)

    private val mutableCompletedVoiceNotes = MutableSharedFlow<VoiceNoteAssemblySnapshot>(
        replay = MAX_COMPLETED_NOTES_REPLAY,
        extraBufferCapacity = MAX_COMPLETED_NOTES_REPLAY
    )
    /** Completed, authenticated voice notes; audio is kept only in a bounded in-memory replay cache. */
    val completedVoiceNotes: SharedFlow<VoiceNoteAssemblySnapshot> =
        mutableCompletedVoiceNotes.asSharedFlow()

    private val mutableActiveSpeaker = MutableStateFlow<String?>(null)
    val activeSpeaker: StateFlow<String?> = mutableActiveSpeaker.asStateFlow()

    private val mutableIsPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = mutableIsPlaying.asStateFlow()

    private var receiveJob: Job? = null
    private var playbackJob: Job? = null
    @Volatile private var running = false
    private val lifecycleMutex = Mutex()

    suspend fun start() = lifecycleMutex.withLock {
        if (running) return@withLock
        running = true
        receiveJob = scope.launch(dispatcher) {
            transportManager.incomingPackets.collect { packet ->
                if (!running || packet.senderId == localNodeId) return@collect
                if (packet.payloadType != MeshPayloadType.PTT_AUDIO &&
                    packet.payloadType != MeshPayloadType.VOICE_NOTE
                ) return@collect

                val key = channelKeys.keyFor(packet.channelId) ?: return@collect
                val plaintext = runCatching { packetEncryption.open(packet, key) }.getOrNull()
                    ?: return@collect

                if (packet.payloadType == MeshPayloadType.VOICE_NOTE) {
                    val nowMillis = System.currentTimeMillis()
                    voiceNoteReceiver.pruneExpired(nowMillis)
                    val completed = voiceNoteReceiver.accept(
                        senderId = packet.senderId,
                        channelId = packet.channelId,
                        plaintext = plaintext,
                        nowMillis = nowMillis
                    )
                    if (completed != null) mutableCompletedVoiceNotes.emit(completed)
                    return@collect
                }

                val playable = decodePttFrame(packet.senderId, packet.channelId, plaintext) ?: return@collect
                if (!frameDeduplicator.accept(
                        packet.senderId,
                        packet.channelId,
                        playable.sessionId,
                        playable.sequenceNumber
                    )
                ) return@collect

                val streamKey = VoiceStreamKey(packet.senderId, packet.channelId, playable.sessionId)
                val accepted = synchronized(voiceJitterBuffers) {
                    val establishedCodec = streamCodecs[streamKey]
                    if (establishedCodec != null && establishedCodec != playable.codec) {
                        return@synchronized false
                    }
                    streamCodecs[streamKey] = playable.codec
                    val jitterBuffer = voiceJitterBuffers[streamKey]
                        ?: VoiceJitterBuffer<PlayableFrame>().also {
                            voiceJitterBuffers[streamKey] = it
                            while (voiceJitterBuffers.size > MAX_OPUS_DECODERS) {
                                val oldest = voiceJitterBuffers.entries.iterator()
                                if (oldest.hasNext()) {
                                    val removedKey = oldest.next().key
                                    oldest.remove()
                                    streamCodecs.remove(removedKey)
                                    pendingFecRecovery.remove(removedKey)
                                    synchronized(qualityTelemetry) { qualityTelemetry.remove(removedKey) }
                                    synchronized(opusDecoders) { opusDecoders.remove(removedKey) }
                                }
                            }
                        }
                    jitterBuffer.offer(playable.sequenceNumber, playable)
                }
                if (!accepted) return@collect
                if (playable.codec == VoiceCodecId.OPUS) {
                    val telemetry = getOrCreateQualityTelemetry(streamKey, packet.channelId)
                    telemetry.onPacketArrival(SystemClock.elapsedRealtime())
                    emitQualityReportIfReady(streamKey, telemetry)
                }
            }
        }
        playbackJob = scope.launch(dispatcher) { playbackLoop() }
    }

    /**
     * Parse the wire frame but defer stateful Opus decoding until the jitter buffer
     * emits it in sequence order. Decoding packets in network-arrival order corrupts
     * Opus predictor state when transports reorder packets.
     */
    private fun decodePttFrame(senderId: String, channelId: Int, plaintext: ByteArray): PlayableFrame? {
        if (plaintext.size >= 4 &&
            plaintext[0] == 0x56.toByte() &&
            plaintext[1] == 0x4d.toByte() &&
            plaintext[2] == 0x56.toByte() &&
            plaintext[3] == 0x33.toByte()
        ) {
            val frame = runCatching { VoiceFrameV3Codec.decode(plaintext) }.getOrNull()
                ?: return null
            return PlayableFrame(
                senderId = senderId,
                channelId = channelId,
                sessionId = frame.sessionId,
                sequenceNumber = frame.sequenceNumber,
                sampleRateHz = frame.sampleRateHz,
                codec = frame.codec,
                sampleCount = frame.sampleCount,
                encodedAudio = frame.encodedAudio,
                pcm = null
            )
        }

        val legacy = runCatching { VoiceFrameCodec.decode(plaintext) }.getOrNull()
            ?: return null
        return PlayableFrame(
            senderId = senderId,
            channelId = channelId,
            sessionId = legacy.sessionId,
            sequenceNumber = legacy.sequenceNumber,
            sampleRateHz = legacy.sampleRateHz,
            codec = VoiceCodecId.IMA_ADPCM,
            sampleCount = legacy.sampleCount,
            encodedAudio = legacy.encodedAudio,
            pcm = null
        )
    }

    private fun decodeOrderedFrame(frame: PlayableFrame): ShortArray? {
        frame.pcm?.let { return it }
        return when (frame.codec) {
            VoiceCodecId.IMA_ADPCM -> runCatching {
                VoiceCodec.decode(frame.encodedAudio)
            }.getOrNull()
            VoiceCodecId.OPUS -> {
                val key = VoiceStreamKey(frame.senderId, frame.channelId, frame.sessionId)
                val decoder = getOrCreateOpusDecoder(key)
                runCatching { decoder.decode(frame.encodedAudio) }.getOrNull()
            }
        }?.takeIf { it.size == frame.sampleCount }
    }

    /**
     * Decoder lifetime is owned by the matching jitter-buffer entry. The stream map
     * is already bounded and evicts the decoder together with its sequence/FEC state.
     * A second, independently ordered LRU here could evict an active Opus predictor
     * while its jitter buffer survives, making the next delta packet undecodable.
     */
    private fun getOrCreateOpusDecoder(key: VoiceStreamKey): OpusVoiceCodec.Decoder =
        synchronized(opusDecoders) {
            opusDecoders[key] ?: OpusVoiceCodec.createDecoder().also {
                // voiceJitterBuffers enforces MAX_OPUS_DECODERS and removes this key's
                // decoder whenever it evicts the owning stream.
                check(opusDecoders.size < MAX_OPUS_DECODERS) {
                    "Opus decoder state exceeded the bounded stream capacity"
                }
                opusDecoders[key] = it
            }
        }

    private fun drainJitterBuffers() {
        val now = SystemClock.elapsedRealtime()
        synchronized(voiceJitterBuffers) {
            voiceJitterBuffers.forEach { (streamKey, buffer) ->
                while (true) {
                    when (val result = buffer.poll(now)) {
                        is VoiceJitterBuffer.PollResult.Frame -> {
                            val frame = result.value
                            val missingSequence = pendingFecRecovery.remove(streamKey)
                            if (missingSequence != null && frame.codec == VoiceCodecId.OPUS) {
                                val decoder = getOrCreateOpusDecoder(streamKey)
                                val recovered = runCatching {
                                    decoder.decodeFec(frame.encodedAudio)
                                }.getOrNull()
                                if (recovered != null) {
                                    qualityTelemetryFor(streamKey)?.onFecRecovery()
                                    val recoveredFrame = frame.copy(
                                        sequenceNumber = missingSequence,
                                        sampleCount = recovered.size,
                                        encodedAudio = ByteArray(0),
                                        pcm = recovered
                                    )
                                    enqueueDecodedFrame(recoveredFrame, recovered, now)
                                } else {
                                    val concealed = runCatching { decoder.concealLostFrame() }.getOrNull()
                                    if (concealed != null) {
                                        qualityTelemetryFor(streamKey)?.onPlc()
                                        val recoveredFrame = frame.copy(
                                            sequenceNumber = missingSequence,
                                            sampleCount = concealed.size,
                                            encodedAudio = ByteArray(0),
                                            pcm = concealed
                                        )
                                        enqueueDecodedFrame(recoveredFrame, concealed, now)
                                    }
                                }
                            }
                            val pcm = decodeOrderedFrame(frame)
                            if (pcm != null) {
                                enqueueDecodedFrame(frame, pcm, now)
                            } else {
                                qualityTelemetryFor(streamKey)?.onDecodeError()
                            }
                            qualityTelemetryFor(streamKey)?.let { emitQualityReportIfReady(streamKey, it) }
                        }
                        is VoiceJitterBuffer.PollResult.Gap -> {
                            qualityTelemetryFor(streamKey)?.onGap(result.missingFrames)
                            if (streamCodecs[streamKey] == VoiceCodecId.OPUS) {
                                if (result.missingFrames == 1) {
                                    // The next queued Opus packet may carry FEC for this one lost frame.
                                    pendingFecRecovery[streamKey] = buffer.expectedSequence() - 1L
                                } else if (result.missingFrames > MAX_PLC_FRAMES_PER_GAP) {
                                    // A long outage is not a short concealment event.
                                    // Reset predictor state before decoding the next packet.
                                    synchronized(opusDecoders) { opusDecoders.remove(streamKey) }
                                    pendingFecRecovery.remove(streamKey)
                                } else if (result.missingFrames > 1) {
                                    val decoder = synchronized(opusDecoders) { opusDecoders[streamKey] }
                                    if (decoder != null) {
                                        val firstMissing = buffer.expectedSequence() - result.missingFrames
                                        repeat(result.missingFrames) { index ->
                                            val pcm = runCatching { decoder.concealLostFrame() }.getOrNull()
                                                ?: return@repeat
                                            qualityTelemetryFor(streamKey)?.onPlc()
                                            val concealed = PlayableFrame(
                                                senderId = streamKey.senderId,
                                                channelId = streamKey.channelId,
                                                sessionId = streamKey.sessionId,
                                                sequenceNumber = firstMissing + index,
                                                sampleRateHz = OpusVoiceCodec.SAMPLE_RATE_HZ,
                                                codec = VoiceCodecId.OPUS,
                                                sampleCount = pcm.size,
                                                encodedAudio = ByteArray(0),
                                                pcm = pcm
                                            )
                                            enqueueDecodedFrame(concealed, pcm, now)
                                        }
                                    }
                                }
                            }
                        }
                        null -> break
                    }
                }
            }
        }
    }

    private fun getOrCreateQualityTelemetry(
        key: VoiceStreamKey,
        channelId: Int
    ): VoiceQualityTelemetry = synchronized(qualityTelemetry) {
        qualityTelemetry[key] ?: VoiceQualityTelemetry(
            channelId = channelId,
            senderId = key.senderId,
            sessionId = key.sessionId
        ).also {
            qualityTelemetry[key] = it
            while (qualityTelemetry.size > MAX_OPUS_DECODERS) {
                val iterator = qualityTelemetry.entries.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
        }
    }

    private fun qualityTelemetryFor(key: VoiceStreamKey): VoiceQualityTelemetry? =
        synchronized(qualityTelemetry) { qualityTelemetry[key] }

    private fun emitQualityReportIfReady(key: VoiceStreamKey, telemetry: VoiceQualityTelemetry) {
        if (telemetry.shouldReport()) {
            mutableQualityReports.tryEmit(telemetry.snapshotAndReset())
        }
    }

    private fun enqueueDecodedFrame(frame: PlayableFrame, pcm: ShortArray, now: Long) {
        val playable = frame.copy(pcm = pcm)
        val queueWasEmpty = speakerQueue.queuedFrameCount(frame.senderId) == 0
        if (speakerQueue.offer(frame.senderId, playable)) {
            if (queueWasEmpty) firstFrameAt[frame.senderId] = now
            lastFrameAt[frame.senderId] = now
        }
    }

    fun setVoiceNotePaused(paused: Boolean) {
        mutableVoiceNotePaused.value = paused
    }

    suspend fun playVoiceNote(snapshot: VoiceNoteAssemblySnapshot): Boolean {
        mutableVoiceNotePaused.value = false
        val plan = VoiceNotePlaybackPlanner.create(snapshot) ?: return false
        val result = CompletableDeferred<Boolean>()
        val accepted = lifecycleMutex.withLock {
            if (!running || speakerQueue.activeSpeaker != null) {
                false
            } else {
                voiceNoteRequests.trySend(VoiceNotePlaybackRequest(plan, result)).isSuccess
            }
        }
        if (!accepted) return false
        return try {
            result.await()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            result.cancel()
            throw cancelled
        }
    }

    suspend fun stop() = lifecycleMutex.withLock {
        if (!running) return@withLock
        running = false
        voiceNoteRequests.tryReceive().getOrNull()?.result?.complete(false)
        receiveJob?.cancelAndJoin()
        playbackJob?.cancelAndJoin()
        receiveJob = null
        playbackJob = null
        speakerQueue.clear()
        frameDeduplicator.clear()
        synchronized(opusDecoders) { opusDecoders.clear() }
        synchronized(qualityTelemetry) { qualityTelemetry.clear() }
        synchronized(voiceJitterBuffers) {
            voiceJitterBuffers.clear()
            streamCodecs.clear()
            pendingFecRecovery.clear()
        }
        firstFrameAt.clear()
        lastFrameAt.clear()
        mutableActiveSpeaker.value = null
        mutableIsPlaying.value = false
    }

    private suspend fun playbackLoop() = withContext(dispatcher) {
        var track: AudioTrack? = null
        var trackRate = 0
        var trackUsage = AudioAttributes.USAGE_VOICE_COMMUNICATION

        try {
            while (running && kotlinx.coroutines.currentCoroutineContext().isActive) {
                drainJitterBuffers()
                val speaker = speakerQueue.activeSpeaker
                mutableActiveSpeaker.value = speaker

                if (speaker != null) {
                    // A request queued just before a PTT frame arrived must not start later.
                    voiceNoteRequests.tryReceive().getOrNull()?.result?.complete(false)
                }

                if (speaker == null) {
                    val request = voiceNoteRequests.tryReceive().getOrNull()
                    if (request != null) {
                        var completed = true
                        try {
                            for (pcm in request.plan.frames) {
                                while (running && request.result.isActive && mutableVoiceNotePaused.value) {
                                    runCatching { track?.pause() }
                                    mutableIsPlaying.value = false
                                    delay(25)
                                }
                                if (!running || !request.result.isActive || speakerQueue.activeSpeaker != null) {
                                    completed = false
                                    break
                                }
                                if (track == null || trackRate != request.plan.sampleRateHz ||
                                    trackUsage != AudioAttributes.USAGE_MEDIA
                                ) {
                                    trackUsage = AudioAttributes.USAGE_MEDIA
                                    track = replaceTrack(track, request.plan.sampleRateHz, trackUsage)
                                    trackRate = request.plan.sampleRateHz
                                    val created = track
                                    if (created == null) {
                                        completed = false
                                        break
                                    }
                                }
                                val output = track
                                if (output == null) {
                                    completed = false
                                    break
                                }
                                runCatching { output.play() }
                                var offset = 0
                                while (running && offset < pcm.size && request.result.isActive &&
                                    speakerQueue.activeSpeaker == null
                                ) {
                                    if (mutableVoiceNotePaused.value) {
                                        runCatching { output.pause() }
                                        mutableIsPlaying.value = false
                                        while (running && request.result.isActive && mutableVoiceNotePaused.value) delay(25)
                                        if (!running || !request.result.isActive) break
                                        runCatching { output.play() }
                                    }
                                    val written = runCatching {
                                        output.write(pcm, offset, pcm.size - offset, WRITE_BLOCKING)
                                    }.getOrNull()
                                    if (written == null || written <= 0) {
                                        completed = false
                                        track = replaceTrack(track, null, trackUsage)
                                        trackRate = 0
                                        break
                                    }
                                    offset += written
                                }
                                if (offset < pcm.size) {
                                    completed = false
                                    break
                                }
                                mutableIsPlaying.value = true
                            }
                        } finally {
                            request.result.complete(completed && request.result.isActive)
                            mutableIsPlaying.value = false
                        }
                        continue
                    }
                    mutableIsPlaying.value = false
                    delay(10)
                    continue
                }

                val queuedFrames = speakerQueue.queuedFrameCount(speaker)
                val waitedMs = SystemClock.elapsedRealtime() -
                    (firstFrameAt[speaker] ?: SystemClock.elapsedRealtime())

                if (queuedFrames == 0) {
                    if (speakerQueue.hasPendingSpeakers()) {
                        discardSpeakerState(speaker)
                        speakerQueue.releaseActive(speaker)
                        continue
                    }
                    val idleMs = SystemClock.elapsedRealtime() -
                        (lastFrameAt[speaker] ?: firstFrameAt[speaker] ?: SystemClock.elapsedRealtime())
                    if (idleMs >= SPEAKER_IDLE_TIMEOUT_MS) {
                        // A silent/disconnected peer must not retain stale jitter buffers,
                        // Opus decoder state, or telemetry until the LRU limit is reached.
                        discardSpeakerState(speaker)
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

                val queued: QueuedSpeakerFrame<PlayableFrame>? = speakerQueue.poll()
                if (queued == null) {
                    delay(5)
                    continue
                }
                val frame = queued.value
                val pcm = frame.pcm ?: continue

                if (track == null || trackRate != frame.sampleRateHz ||
                    trackUsage != AudioAttributes.USAGE_VOICE_COMMUNICATION
                ) {
                    trackUsage = AudioAttributes.USAGE_VOICE_COMMUNICATION
                    track = replaceTrack(track, frame.sampleRateHz, trackUsage)
                    trackRate = frame.sampleRateHz
                }

                val currentTrack = track ?: continue
                var offset = 0
                var writeFailed = false
                while (offset < pcm.size) {
                    val written = runCatching {
                        currentTrack.write(pcm, offset, pcm.size - offset, WRITE_BLOCKING)
                    }.getOrNull()
                    if (written == null || written <= 0) {
                        writeFailed = true
                        break
                    }
                    offset += written
                }
                if (writeFailed) {
                    track = replaceTrack(track, null, trackUsage)
                    trackRate = 0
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

    private fun discardSpeakerState(senderId: String) {
        firstFrameAt.remove(senderId)
        lastFrameAt.remove(senderId)
        synchronized(voiceJitterBuffers) {
            val stale = voiceJitterBuffers.keys.filter { it.senderId == senderId }
            stale.forEach { key ->
                voiceJitterBuffers.remove(key)
                streamCodecs.remove(key)
                pendingFecRecovery.remove(key)
                synchronized(opusDecoders) { opusDecoders.remove(key) }
                synchronized(qualityTelemetry) { qualityTelemetry.remove(key) }
            }
        }
    }

    /** Releases a broken/obsolete track and returns a fully initialized, already playing replacement. */
    private fun replaceTrack(current: AudioTrack?, sampleRateHz: Int?, usage: Int): AudioTrack? {
        runCatching { current?.pause() }
        runCatching { current?.flush() }
        runCatching { current?.release() }
        if (sampleRateHz == null) return null
        val replacement = createTrack(sampleRateHz, usage) ?: return null
        return if (runCatching { replacement.play() }.isSuccess) replacement else {
            runCatching { replacement.release() }
            null
        }
    }

    private fun createTrack(sampleRateHz: Int, usage: Int): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null

        return runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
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
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track
            } else {
                // Builder can return an allocated but unusable native track.
                // Do not leak its audio resources when initialization fails.
                runCatching { track.release() }
                null
            }
        }.getOrNull()
    }

    private data class VoiceNotePlaybackRequest(
        val plan: com.volnamesh.app.domain.audio.VoiceNotePlaybackPlan,
        val result: CompletableDeferred<Boolean>
    )

    private data class VoiceStreamKey(val senderId: String, val channelId: Int, val sessionId: Long)

    private data class PlayableFrame(
        val senderId: String,
        val channelId: Int,
        val sessionId: Long,
        val sequenceNumber: Long,
        val sampleRateHz: Int,
        val codec: VoiceCodecId,
        val sampleCount: Int,
        val encodedAudio: ByteArray,
        val pcm: ShortArray?
    )

    companion object {
        private const val JITTER_BUFFER_FRAMES = 2
        private const val JITTER_START_TIMEOUT_MS = 120L
        private const val SPEAKER_IDLE_TIMEOUT_MS = 350L
        private const val MAX_FRAMES_PER_SPEAKER = 12
        private const val MAX_SPEAKERS = 4
        private const val MAX_SEEN_FRAME_IDENTITIES = 2_048
        private const val MAX_OPUS_DECODERS = 32
        private const val MAX_PLC_FRAMES_PER_GAP = 3
        private const val MAX_COMPLETED_NOTES_REPLAY = 4
    }
}
