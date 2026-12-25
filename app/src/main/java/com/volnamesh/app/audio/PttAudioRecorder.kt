package com.volnamesh.app.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground/user-initiated microphone capture for PTT.
 * Frames are IMA ADPCM encoded before being passed to the caller for MeshPacket encryption.
 */
class PttAudioRecorder(
    private val onEncodedFrame: suspend (encoded: ByteArray, sampleCount: Int, sampleRate: Int) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recording = AtomicBoolean(false)
    private val _level = MutableStateFlow(0f)
    val level = _level.asStateFlow()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile private var echoCanceler: AcousticEchoCanceler? = null
    private var captureJob: Job? = null

    val isNoiseSuppressionAvailable: Boolean
        get() = NoiseSuppressor.isAvailable()
    val isEchoCancellationAvailable: Boolean
        get() = AcousticEchoCanceler.isAvailable()

    suspend fun start(sampleRate: Int = VoiceCodec.SAMPLE_RATE_16_KHZ, frameDurationMs: Int = 200) {
        require(sampleRate == VoiceCodec.SAMPLE_RATE_8_KHZ ||
            sampleRate == VoiceCodec.SAMPLE_RATE_16_KHZ)
        require(frameDurationMs in 200..400)
        if (!recording.compareAndSet(false, true)) return
        try {
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT
            )
            check(minBuffer > 0) { "AudioRecord configuration is unsupported: $minBuffer" }
            val frameSamples = sampleRate * frameDurationMs / 1_000
            val bufferSamples = maxOf(frameSamples * 2, minBuffer / 2)
            val audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSamples * 2
            )
            check(audioRecord.state == AudioRecord.STATE_INITIALIZED) {
                audioRecord.release()
                "AudioRecord could not be initialized"
            }
            recorder = audioRecord
            noiseSuppressor = if (NoiseSuppressor.isAvailable()) {
                runCatching { NoiseSuppressor.create(audioRecord.audioSessionId) }.getOrNull()
            } else null
            echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
                runCatching { AcousticEchoCanceler.create(audioRecord.audioSessionId) }.getOrNull()
            } else null
            noiseSuppressor?.enabled = true
            echoCanceler?.enabled = true
            audioRecord.startRecording()
            check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Microphone did not enter recording state"
            }
            captureJob = scope.launch {
                captureLoop(audioRecord, frameSamples, sampleRate)
            }
        } catch (error: Throwable) {
            recording.set(false)
            releaseAudio()
            throw error
        }
    }

    suspend fun stop() {
        if (!recording.compareAndSet(true, false)) return
        runCatching { recorder?.stop() }
        captureJob?.cancelAndJoin()
        captureJob = null
        withContext(Dispatchers.IO) { releaseAudio() }
        _level.value = 0f
    }

    private suspend fun captureLoop(audioRecord: AudioRecord, frameSamples: Int, sampleRate: Int) {
        val frame = ShortArray(frameSamples)
        val readBuffer = ShortArray(maxOf(256, frameSamples / 2))
        var filled = 0
        try {
            while (recording.get()) {
                currentCoroutineContext().ensureActive()
                val count = audioRecord.read(readBuffer, 0, readBuffer.size)
                if (count < 0) error("AudioRecord read failed: $count")
                if (count == 0) continue
                var offset = 0
                while (offset < count) {
                    val copyCount = minOf(frameSamples - filled, count - offset)
                    readBuffer.copyInto(frame, filled, offset, offset + copyCount)
                    filled += copyCount
                    offset += copyCount
                    if (filled == frameSamples) {
                        _level.value = calculateRms(frame)
                        onEncodedFrame(VoiceCodec.encode(frame), frameSamples, sampleRate)
                        filled = 0
                    }
                }
            }
        } finally {
            recording.set(false)
            _level.value = 0f
            releaseAudio()
        }
    }

    private fun calculateRms(samples: ShortArray): Float {
        var sumSquares = 0.0
        samples.forEach { sample ->
            val normalized = sample.toDouble() / Short.MAX_VALUE
            sumSquares += normalized * normalized
        }
        return kotlin.math.sqrt(sumSquares / samples.size).toFloat().coerceIn(0f, 1f)
    }

    private fun releaseAudio() {
        runCatching { noiseSuppressor?.release() }
        runCatching { echoCanceler?.release() }
        noiseSuppressor = null
        echoCanceler = null
        runCatching { recorder?.release() }
        recorder = null
    }
}
