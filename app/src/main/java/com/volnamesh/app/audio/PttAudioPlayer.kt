package com.volnamesh.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Bounded, single-speaker playback queue with a short jitter buffer.
 * Incoming payloads must be authenticated/decrypted by the Mesh layer before enqueue.
 */
class PttAudioPlayer(context: Context) {
    private data class Frame(
        val speakerId: String,
        val encoded: ByteArray,
        val sampleCount: Int,
        val sampleRate: Int
    )

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Frame>(capacity = MAX_QUEUED_FRAMES)
    private val running = AtomicBoolean(true)
    private val _activeSpeaker = MutableStateFlow<String?>(null)
    val activeSpeaker = _activeSpeaker.asStateFlow()
    @Volatile private var track: AudioTrack? = null
    @Volatile private var trackRate: Int = 0

    init {
        scope.launch { playbackLoop() }
    }

    /** Returns false when the bounded queue is full or the speaker id is invalid. */
    fun enqueue(
        speakerId: String,
        encoded: ByteArray,
        sampleCount: Int,
        sampleRate: Int
    ): Boolean {
        if (!running.get() || speakerId.isBlank()) return false
        if (sampleRate !in setOf(VoiceCodec.SAMPLE_RATE_8_KHZ, VoiceCodec.SAMPLE_RATE_16_KHZ)) return false
        if (sampleCount !in 1..sampleRate) return false
        return queue.trySend(Frame(speakerId, encoded.copyOf(), sampleCount, sampleRate)).isSuccess
    }

    suspend fun endTransmission(speakerId: String? = null) {
        if (speakerId == null || _activeSpeaker.value == speakerId) {
            playRogerBeep()
            vibrateRogerBeep()
            _activeSpeaker.value = null
        }
    }

    suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        queue.close()
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        releaseTrack()
        _activeSpeaker.value = null
    }

    private suspend fun playbackLoop() {
        val pending = ArrayDeque<Frame>()
        try {
            while (running.get()) {
                val first = queue.receiveCatching().getOrNull() ?: break
                pending.addLast(first)
                // Give one additional frame time to arrive before playback starts.
                delay(JITTER_BUFFER_DELAY_MS)
                repeat(JITTER_BUFFER_FRAMES - 1) {
                    val next = queue.tryReceive().getOrNull() ?: return@repeat
                    pending.addLast(next)
                }
                while (pending.isNotEmpty()) {
                    val frame = pending.removeFirst()
                    _activeSpeaker.value = frame.speakerId
                    ensureTrack(frame.sampleRate)
                    val pcm = VoiceCodec.decode(frame.encoded, frame.sampleCount)
                    val audioTrack = track ?: continue
                    audioTrack.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // A malformed frame is discarded; later frames may still be playable.
        } finally {
            _activeSpeaker.value = null
            releaseTrack()
        }
    }

    private suspend fun ensureTrack(sampleRate: Int) {
        if (track != null && trackRate == sampleRate) return
        releaseTrack()
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "AudioTrack configuration is unsupported: $minBuffer" }
        val created = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 2, sampleRate / 5 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        check(created.state == AudioTrack.STATE_INITIALIZED) {
            created.release()
            "AudioTrack could not be initialized"
        }
        created.play()
        track = created
        trackRate = sampleRate
    }

    private fun playRogerBeep() {
        val sampleRate = 16_000
        val samples = ShortArray((sampleRate * BEEP_DURATION_MS / 1_000))
        for (i in samples.indices) {
            val frequency = if (i < samples.size / 2) 880.0 else 1_320.0
            val envelope = (1.0 - i.toDouble() / samples.size).coerceIn(0.0, 1.0)
            samples[i] = (kotlin.math.sin(2.0 * Math.PI * frequency * i / sampleRate) *
                envelope * BEEP_AMPLITUDE).toInt().toShort()
        }
        runCatching {
            val beepTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            beepTrack.write(samples, 0, samples.size)
            beepTrack.play()
            scope.launch {
                delay(BEEP_DURATION_MS.toLong() + 50)
                runCatching { beepTrack.release() }
            }
        }
    }

    private fun vibrateRogerBeep() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(55, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(55)
            }
        }
    }

    private fun releaseTrack() {
        val old = track
        track = null
        trackRate = 0
        if (old != null) {
            runCatching { old.pause() }
            runCatching { old.flush() }
            runCatching { old.stop() }
            runCatching { old.release() }
        }
    }

    companion object {
        private const val MAX_QUEUED_FRAMES = 16
        private const val JITTER_BUFFER_FRAMES = 2
        private const val JITTER_BUFFER_DELAY_MS = 40L
        private const val BEEP_DURATION_MS = 180
        private const val BEEP_AMPLITUDE = 3_000
    }
}
