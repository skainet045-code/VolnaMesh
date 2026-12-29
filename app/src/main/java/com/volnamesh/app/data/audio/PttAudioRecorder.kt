package com.volnamesh.app.data.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.data.chat.VoiceNotePacketStore
import com.volnamesh.app.domain.audio.VoiceCodec
import com.volnamesh.app.domain.audio.AdaptiveVoiceController
import com.volnamesh.app.domain.audio.OpusVoiceCodec
import com.volnamesh.app.domain.audio.VoiceCodecId
import com.volnamesh.app.domain.audio.VoiceFrameV3
import com.volnamesh.app.domain.audio.VoiceFrameV3Codec
import com.volnamesh.app.domain.audio.VoiceFrame
import com.volnamesh.app.domain.audio.VoiceFrameCodec
import com.volnamesh.app.domain.audio.VoiceNoteAssembler
import com.volnamesh.app.domain.audio.VoiceNoteSignal
import com.volnamesh.app.domain.audio.VoiceNoteSignalCodec
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.service.MeshForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.log10
import kotlin.math.sqrt
import javax.crypto.SecretKey

/**
 * Captures mono PCM16 through VOICE_COMMUNICATION and sends IMA ADPCM Mesh frames.
 * Start capture from an explicit screen action, or from hardware PTT while a microphone FGS
 * was already started in an eligible foreground state with RECORD_AUDIO granted.
 */
class PttAudioRecorder(
    context: Context,
    private val nodeId: String,
    private val channelKeys: ChannelKeyProvider,
    private val packetEncryption: MeshPacketEncryption,
    private val transportManager: HybridTransportManager,
    private val voiceNotePacketStore: VoiceNotePacketStore,
    private val rogerBeep: RogerBeep = RogerBeep(context),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val sampleRateHz: Int = SAMPLE_RATE_HZ,
    /** True only after the selected PTT recipient acknowledged Opus for this session. */
    private val isHdVoiceNegotiated: suspend (Int) -> Boolean = { false },
    /** Session ID shared with the peer during encrypted capability negotiation. */
    private val negotiatedVoiceSessionId: suspend (Int) -> Long? = { null },
    /** Null means broadcast; a negotiated private session returns its peer node ID. */
    private val pttRecipientIdProvider: suspend (Int) -> String? = { null }
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lifecycleMutex = Mutex()
    private val sessionRandom = java.security.SecureRandom()

    private val mutableLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = mutableLevel.asStateFlow()
    private val mutableLevelDb = MutableStateFlow(MIN_LEVEL_DB)
    val audioLevelDb: StateFlow<Float> = mutableLevelDb.asStateFlow()

    private val mutableRecording = MutableStateFlow(false)
    private val mutableCaptureError = MutableStateFlow<String?>(null)
    val captureError: StateFlow<String?> = mutableCaptureError.asStateFlow()
    private val mutableDroppedFrameCount = MutableStateFlow(0L)
    val droppedFrameCount: StateFlow<Long> = mutableDroppedFrameCount.asStateFlow()
    val isRecording: StateFlow<Boolean> = mutableRecording.asStateFlow()

    private val mutableVoiceNoteMode = MutableStateFlow(false)
    val isVoiceNoteMode: StateFlow<Boolean> = mutableVoiceNoteMode.asStateFlow()
    @Volatile
    private var activeRecorder: AudioRecord? = null

    @Volatile
    private var activeMode: CaptureMode? = null

    @Volatile
    private var downgradeForegroundServiceOnStop = true

    private var captureJob: Job? = null
    private var sendJob: Job? = null
    private var frameChannel: Channel<CapturedAudioFrame>? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var activeSessionId = 0L
    @Volatile private var activeAdaptiveVoiceController: AdaptiveVoiceController? = null
    @Volatile private var activeAdaptiveSessionId = 0L

    init {
        require(nodeId.matches(Regex("[a-fA-F0-9]{16}"))) {
            "nodeId must be an 8-byte hexadecimal identifier"
        }
        require(sampleRateHz == 8_000 || sampleRateHz == 16_000)
    }

    fun supportsHdCapture(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED &&
            AudioRecord.getMinBufferSize(
                OpusVoiceCodec.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ) > 0

    fun applyRemoteVoiceQuality(
        sessionId: Long,
        lossPercent: Int,
        jitterMillis: Int,
        plcFrames: Int = 0,
        decodeErrors: Int = 0
    ): Boolean {
        if (sessionId == 0L || activeAdaptiveSessionId != sessionId) return false
        val controller = activeAdaptiveVoiceController ?: return false
        controller.observeRemoteQuality(lossPercent, jitterMillis, plcFrames, decodeErrors)
        return true
    }

    suspend fun startPushToTalk(channelId: Int): Boolean =
        startCapture(channelId, CaptureMode.PUSH_TO_TALK)

    suspend fun startVoiceNote(channelId: Int): Boolean =
        startCapture(channelId, CaptureMode.VOICE_NOTE)

    private suspend fun startCapture(channelId: Int, mode: CaptureMode): Boolean =
        lifecycleMutex.withLock {
            if (mutableRecording.value) return@withLock false
            require(channelId in MeshPacket.MIN_CHANNEL_ID..MeshPacket.MAX_CHANNEL_ID)
            val key = channelKeys.keyFor(channelId)
                ?: throw IllegalStateException("No key is configured for channel $channelId")
            check(
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            ) { "Microphone permission is required for Push-to-Talk" }

            // HD is opt-in and fail-safe: only a selected private peer's fresh ACK
            // can enable Opus. Broadcast and legacy peers stay on ADPCM.
            val negotiatedSessionId = if (mode == CaptureMode.PUSH_TO_TALK) {
                negotiatedVoiceSessionId(channelId)
            } else null
            val pttRecipientId = if (mode == CaptureMode.PUSH_TO_TALK) {
                pttRecipientIdProvider(channelId)
            } else null
            val useHdOpus = mode == CaptureMode.PUSH_TO_TALK &&
                negotiatedSessionId != null && isHdVoiceNegotiated(channelId)
            val captureRateHz = if (useHdOpus) OpusVoiceCodec.SAMPLE_RATE_HZ else sampleRateHz
            val frameSamples = when {
                useHdOpus -> OpusVoiceCodec.SAMPLES_PER_FRAME
                mode == CaptureMode.PUSH_TO_TALK ->
                    PTT_FRAME_SAMPLES * sampleRateHz / SAMPLE_RATE_HZ
                else -> VOICE_NOTE_FRAME_SAMPLES * sampleRateHz / SAMPLE_RATE_HZ
            }
            val minimumBuffer = AudioRecord.getMinBufferSize(
                captureRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            check(minimumBuffer > 0) { "AudioRecord does not support $captureRateHz Hz mono PCM16" }

            val recorder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(captureRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minimumBuffer * 2, frameSamples * 4))
                .build()

            check(recorder.state == AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                "AudioRecord initialization failed"
            }

            // Start the microphone FGS from a visible user action when needed. If the
            // service already owns the microphone FGS type, do not re-start it from a
            // screen-off headset callback (Android 12+/14+ background-start restrictions).
            try {
                if (!MeshForegroundService.isMicrophoneForegroundEnabled) {
                    ContextCompat.startForegroundService(
                        appContext,
                        MeshForegroundService.createStartIntent(appContext, includeMicrophone = true)
                    )
                }
                check(transportManager.awaitStarted()) {
                    "Mesh-служба запущена, но транспорт ещё не готов. Повторите запись через секунду."
                }
                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "AudioRecord did not enter recording state"
                }
            } catch (exception: Exception) {
                runCatching { recorder.release() }
                runCatching {
                    ContextCompat.startForegroundService(
                        appContext,
                        MeshForegroundService.createStartIntent(appContext, includeMicrophone = false)
                    )
                }
                throw exception
            }

            activeRecorder = recorder
            activeMode = mode
            mutableCaptureError.value = null
            mutableDroppedFrameCount.value = 0L
            activeSessionId = negotiatedSessionId ?: (sessionRandom.nextLong() and Long.MAX_VALUE).let {
                if (it == 0L) 1L else it
            }
            mutableVoiceNoteMode.value = mode == CaptureMode.VOICE_NOTE
            mutableRecording.value = true
            transportManager.setPttActive(true)

            attachAudioEffects(recorder)
            val sessionId = activeSessionId
            val startedAtElapsed = SystemClock.elapsedRealtime()
            val startedAtEpoch = System.currentTimeMillis()
            // Voice notes are buffered in memory until capture is fully stopped.
            // MAX_FRAMES_PER_NOTE bounds this queue; PTT remains a small live queue.
            val queue = Channel<CapturedAudioFrame>(
                capacity = if (mode == CaptureMode.VOICE_NOTE) Channel.UNLIMITED else SEND_QUEUE_CAPACITY,
                onBufferOverflow = if (mode == CaptureMode.VOICE_NOTE) {
                    BufferOverflow.SUSPEND
                } else {
                    BufferOverflow.DROP_OLDEST
                },
                onUndeliveredElement = { mutableDroppedFrameCount.update { count -> count + 1L } }
            )
            val captureCompleted = CompletableDeferred<Unit>()
            frameChannel = queue

            sendJob = scope.launch(dispatcher) {
                val opusEncoder = if (useHdOpus) OpusVoiceCodec.createEncoder() else null
                val adaptiveVoice = if (useHdOpus) AdaptiveVoiceController() else null
                activeAdaptiveVoiceController = adaptiveVoice
                activeAdaptiveSessionId = if (useHdOpus) sessionId else 0L
                var lastObservedDroppedFrames = mutableDroppedFrameCount.value
                var startDelivered = false
                var sentFrames = 0
                try {
                    if (mode == CaptureMode.VOICE_NOTE) {
                        // Do not announce or transmit a note until the user releases PTT
                        // and the complete recording has been captured successfully.
                        captureCompleted.await()
                        if (mutableCaptureError.value != null) return@launch
                        val started = VoiceNoteSignal.Started(sessionId, sampleRateHz, startedAtEpoch)
                        sendVoiceNoteSignal(started, key, channelId)
                        startDelivered = true
                    }

                    for (capturedFrame in queue) {
                        val samples = capturedFrame.samples
                        val frameSequence = capturedFrame.sequenceNumber
                        val payloadType = if (mode == CaptureMode.PUSH_TO_TALK) {
                            MeshPayloadType.PTT_AUDIO
                        } else {
                            MeshPayloadType.VOICE_NOTE
                        }
                        if (useHdOpus) {
                            checkNotNull(opusEncoder).configure(checkNotNull(adaptiveVoice).currentProfile())
                        }
                        val plaintext = if (useHdOpus) {
                            val encodedAudio = checkNotNull(opusEncoder).encode(samples)
                            VoiceFrameV3Codec.encode(
                                VoiceFrameV3(
                                    sessionId = sessionId,
                                    sequenceNumber = frameSequence,
                                    codec = VoiceCodecId.OPUS,
                                    sampleRateHz = OpusVoiceCodec.SAMPLE_RATE_HZ,
                                    sampleCount = samples.size,
                                    encodedAudio = encodedAudio
                                )
                            )
                        } else {
                            val voiceFrame = VoiceFrame(
                                sessionId = sessionId,
                                sequenceNumber = frameSequence,
                                sampleRateHz = sampleRateHz,
                                sampleCount = samples.size,
                                encodedAudio = VoiceCodec.encode(samples)
                            )
                            VoiceFrameCodec.encode(voiceFrame)
                        }
                        val packet = packetEncryption.seal(
                            plaintext = plaintext,
                            key = key,
                            senderId = nodeId,
                            recipientId = pttRecipientId ?: MeshPacket.BROADCAST_RECIPIENT,
                            channelId = channelId,
                            payloadType = payloadType
                        )
                        if (mode == CaptureMode.VOICE_NOTE) {
                            // Commit the encrypted archive packet before attempting network delivery.
                            voiceNotePacketStore.persist(packet, sessionId)
                        }
                        val sendStartedAt = SystemClock.elapsedRealtime()
                        val delivered = transportManager.send(packet)
                        if (mode == CaptureMode.VOICE_NOTE && delivered) {
                            // If this status write fails, the durable outbox safely retries the packet.
                            runCatching { voiceNotePacketStore.markTransportAccepted(packet.packetId) }
                        }
                        if (mode == CaptureMode.PUSH_TO_TALK && !delivered) {
                            // Live PTT must not terminate the whole capture session because
                            // one radio write failed. Keep the original sequence number gap,
                            // count the lost frame for adaptive bitrate/quality feedback, and
                            // immediately try the next fresh frame. This avoids replaying stale
                            // speech after a reconnect and lets the receiver apply FEC/PLC.
                            mutableDroppedFrameCount.update { count -> count + 1L }
                        }
                        if (useHdOpus) {
                            val sendLatency = SystemClock.elapsedRealtime() - sendStartedAt
                            val droppedNow = mutableDroppedFrameCount.value
                            val newlyDropped = (droppedNow - lastObservedDroppedFrames).coerceAtLeast(0L)
                            lastObservedDroppedFrames = droppedNow
                            val profile = checkNotNull(adaptiveVoice).observe(sendLatency, newlyDropped)
                            checkNotNull(opusEncoder).configure(profile)
                        }
                        sentFrames++
                    }

                    if (mode == CaptureMode.VOICE_NOTE) {
                        val captureError = mutableCaptureError.value
                        if (captureError != null || sentFrames == 0) {
                            if (startDelivered) {
                                sendVoiceNoteSignal(
                                    VoiceNoteSignal.Aborted(sessionId, if (sentFrames == 0) 1 else 2),
                                    key,
                                    channelId
                                )
                            }
                        } else {
                            val duration = (sentFrames.toLong() * frameSamples * 1_000L / sampleRateHz)
                                .coerceIn(1L, VoiceNoteAssembler.MAX_DURATION_MILLIS)
                            sendVoiceNoteSignal(
                                VoiceNoteSignal.Finished(sessionId, sentFrames, duration),
                                key,
                                channelId
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    mutableCaptureError.value = exception.message
                        ?: "Ошибка отправки аудиокадра"
                    mutableRecording.value = false
                    runCatching { activeRecorder?.stop() }
                    queue.close()
                    if (mode == CaptureMode.VOICE_NOTE && startDelivered) {
                        withTimeoutOrNull(2_000L) {
                            runCatching {
                                sendVoiceNoteSignal(VoiceNoteSignal.Aborted(sessionId, 3), key, channelId)
                            }
                        }
                    }
                } finally {
                    activeAdaptiveVoiceController = null
                    activeAdaptiveSessionId = 0L
                }
            }

            captureJob = scope.launch(dispatcher) {
                val frame = ShortArray(frameSamples)
                var capturedFrames = 0
                try {
                    while (mutableRecording.value) {
                        var filled = 0
                        while (filled < frame.size && mutableRecording.value) {
                            val read = recorder.read(
                                frame,
                                filled,
                                frame.size - filled,
                                AudioRecord.READ_BLOCKING
                            )
                            if (read < 0) {
                                // stop() can unblock a blocking read with an error code.
                                // Once the user has requested shutdown, that is not a capture failure.
                                if (!mutableRecording.value) break
                                if (read == AudioRecord.ERROR_DEAD_OBJECT) {
                                    throw IllegalStateException("Audio input device was disconnected")
                                }
                                throw IllegalStateException("AudioRecord read failed: $read")
                            }
                            filled += read
                        }
                        if (filled != frame.size || !mutableRecording.value) break
                        if (mode == CaptureMode.VOICE_NOTE &&
                            (capturedFrames >= VoiceNoteAssembler.MAX_FRAMES_PER_NOTE ||
                                SystemClock.elapsedRealtime() - startedAtElapsed >=
                                VoiceNoteAssembler.MAX_DURATION_MILLIS)
                        ) {
                            throw IllegalStateException("Максимальная длительность голосовой заметки — 3 минуты")
                        }

                        val rms = calculateRms(frame)
                        mutableLevel.value = rms
                        mutableLevelDb.value = if (rms <= 0f) MIN_LEVEL_DB else
                            (20f * log10(rms)).coerceAtLeast(MIN_LEVEL_DB)
                        // For voice notes this frame remains buffered until capture completes;
                        // the sender coroutine starts consuming only after captureCompleted.
                        // Assign the sequence before the bounded PTT queue can drop this frame.
                        // The receiver can then detect real gaps and apply jitter/PLC recovery.
                        queue.send(
                            CapturedAudioFrame(
                                sequenceNumber = capturedFrames.toLong(),
                                samples = frame.copyOf()
                            )
                        )
                        capturedFrames++
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    mutableCaptureError.value = exception.message
                        ?: "Ошибка захвата аудио"
                    mutableRecording.value = false
                } finally {
                    if (mode == CaptureMode.VOICE_NOTE && mutableCaptureError.value == null) {
                        val capturedPcmBytes = capturedFrames.toLong() * frameSamples * 2L
                        if (capturedPcmBytes < sampleRateHz.toLong()) {
                            mutableCaptureError.value = "Голосовое сообщение должно длиться не менее 0,5 секунды"
                        }
                    }
                    queue.close()
                    captureCompleted.complete(Unit)
                    releaseAudioEffects()
                    if (activeRecorder === recorder) activeRecorder = null
                    runCatching {
                        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                    }
                    runCatching { recorder.release() }
                    if (downgradeForegroundServiceOnStop) {
                        runCatching {
                            ContextCompat.startForegroundService(
                                appContext,
                                MeshForegroundService.createStartIntent(appContext, includeMicrophone = false)
                            )
                        }
                    }
                    downgradeForegroundServiceOnStop = true
                    mutableRecording.value = false
                    transportManager.setPttActive(false)
                    mutableLevel.value = 0f
                }
            }
            true
        }

    suspend fun stop(downgradeForegroundService: Boolean = true) = lifecycleMutex.withLock {
        if (!mutableRecording.value && activeRecorder == null && sendJob?.isActive != true &&
            activeMode == null
        ) return@withLock
        val completedMode = activeMode
        downgradeForegroundServiceOnStop = downgradeForegroundService
        mutableRecording.value = false
        transportManager.setPttActive(false)
        runCatching { activeRecorder?.stop() }
        val capture = captureJob
        val captureStopped = withTimeoutOrNull(CAPTURE_STOP_TIMEOUT_MILLIS) {
            capture?.join()
            true
        } ?: false
        if (!captureStopped) {
            mutableCaptureError.value = "Захват аудио не завершился вовремя; голосовая заметка отменена"
            capture?.cancelAndJoin()
        }
        captureJob = null
        frameChannel?.close()
        val sender = sendJob
        val sendStopped = withTimeoutOrNull(SEND_STOP_TIMEOUT_MILLIS) {
            sender?.join()
            true
        } ?: false
        if (!sendStopped) {
            mutableCaptureError.value = "Передача аудио не завершилась вовремя; голосовая заметка не подтверждена"
            sender?.cancelAndJoin()
        }
        sendJob = null
        frameChannel = null
        activeMode = null
        mutableLevel.value = 0f
        mutableLevelDb.value = MIN_LEVEL_DB
        mutableVoiceNoteMode.value = false

        if (downgradeForegroundService) {
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    MeshForegroundService.createStartIntent(appContext, includeMicrophone = false)
                )
            }
        }

        if (completedMode == CaptureMode.PUSH_TO_TALK) {
            runCatching { rogerBeep.playAndVibrate() }
        }
    }

    private suspend fun sendVoiceNoteSignal(
        signal: VoiceNoteSignal,
        key: SecretKey,
        channelId: Int
    ): Boolean {
        val packet = packetEncryption.seal(
            plaintext = VoiceNoteSignalCodec.encode(signal),
            key = key,
            senderId = nodeId,
            channelId = channelId,
            payloadType = MeshPayloadType.VOICE_NOTE
        )
        // Persist STARTED / FINISHED / ABORTED before any transport attempt.
        voiceNotePacketStore.persist(packet, signal.sessionId)
        val accepted = transportManager.send(packet)
        if (accepted) {
            runCatching { voiceNotePacketStore.markTransportAccepted(packet.packetId) }
        }
        return accepted
    }

    private fun attachAudioEffects(recorder: AudioRecord) {
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = runCatching {
                AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        // AGC availability is device/firmware dependent, just like NS and AEC.
        // Do not fail microphone capture if the platform effect cannot be created.
        if (AutomaticGainControl.isAvailable()) {
            automaticGainControl = runCatching {
                AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        }
    }

    private fun releaseAudioEffects() {
        runCatching { noiseSuppressor?.enabled = false }
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { echoCanceler?.enabled = false }
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { automaticGainControl?.enabled = false }
        runCatching { automaticGainControl?.release() }
        automaticGainControl = null
    }

    private fun calculateRms(samples: ShortArray): Float {
        var sum = 0.0
        samples.forEach { sample ->
            val normalized = sample.toDouble() / Short.MAX_VALUE
            sum += normalized * normalized
        }
        return (sqrt(sum / samples.size).toFloat()).coerceIn(0f, 1f)
    }

    private data class CapturedAudioFrame(
        val sequenceNumber: Long,
        val samples: ShortArray
    )

    private enum class CaptureMode { PUSH_TO_TALK, VOICE_NOTE }

    companion object {
        private const val SAMPLE_RATE_HZ = 8_000
        private const val PTT_FRAME_SAMPLES = 320 // 40 ms at 8 kHz
        private const val VOICE_NOTE_FRAME_SAMPLES = 1_600 // 200 ms at 8 kHz
        private const val SEND_QUEUE_CAPACITY = 8
        private const val CAPTURE_STOP_TIMEOUT_MILLIS = 3_000L
        private const val SEND_STOP_TIMEOUT_MILLIS = 10_000L
        private const val MIN_LEVEL_DB = -60f
    }
}
