package com.volnamesh.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

/** Locally synthesized two-tone Roger Beep; no prerecorded copyrighted audio. */
class RogerBeep(context: Context) {
    private val appContext = context.applicationContext

    suspend fun playAndVibrate() = withContext(Dispatchers.IO) {
        val pcm = createTone()
        val minimumBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minimumBuffer > 0) {
            runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE_HZ)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minimumBuffer, pcm.size * 2))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                    .useTrack { track ->
                        track.write(pcm, 0, pcm.size)
                        track.play()
                        Thread.sleep(TONE_DURATION_MS.toLong())
                    }
            }
        }
        vibrate()
    }

    private fun createTone(): ShortArray {
        val totalSamples = SAMPLE_RATE_HZ * TONE_DURATION_MS / 1_000
        val split = totalSamples / 2
        return ShortArray(totalSamples) { index ->
            val frequency = if (index < split) FIRST_TONE_HZ else SECOND_TONE_HZ
            val localIndex = if (index < split) index else index - split
            val fadeSamples = SAMPLE_RATE_HZ / 200
            val fade = when {
                localIndex < fadeSamples -> localIndex.toDouble() / fadeSamples
                index >= totalSamples - fadeSamples ->
                    (totalSamples - index).toDouble() / fadeSamples
                else -> 1.0
            }.coerceIn(0.0, 1.0)
            (sin(2.0 * PI * frequency * index / SAMPLE_RATE_HZ) * AMPLITUDE * fade)
                .toInt().toShort()
        }
    }

    private fun vibrate() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(
                        VIBRATION_DURATION_MS,
                        VibrationEffect.DEFAULT_AMPLITUDE
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(VIBRATION_DURATION_MS)
            }
        }
    }

    private inline fun AudioTrack.useTrack(block: (AudioTrack) -> Unit) {
        try {
            block(this)
        } finally {
            runCatching { stop() }
            release()
        }
    }

    companion object {
        private const val SAMPLE_RATE_HZ = 8_000
        private const val FIRST_TONE_HZ = 880
        private const val SECOND_TONE_HZ = 1_320
        private const val TONE_DURATION_MS = 120
        private const val VIBRATION_DURATION_MS = 55L
        private const val AMPLITUDE = 7_500.0
    }
}
