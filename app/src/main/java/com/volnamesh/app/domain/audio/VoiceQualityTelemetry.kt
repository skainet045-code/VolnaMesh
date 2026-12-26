package com.volnamesh.app.domain.audio

import kotlin.math.abs
import kotlin.math.roundToInt

data class VoiceQualitySnapshot(
    val channelId: Int,
    val senderId: String,
    val sessionId: Long,
    val lossPercent: Int,
    val jitterMillis: Int,
    val fecRecoveries: Int,
    val plcFrames: Int,
    val decodeErrors: Int
)

/**
 * Windowed receiver telemetry for 20 ms voice frames. Loss is estimated from
 * sequence gaps reported by the jitter buffer; jitter is RFC3550-style smoothed
 * variation in arrival spacing. This is not an RTT measurement.
 */
class VoiceQualityTelemetry(
    private val channelId: Int,
    private val senderId: String,
    private val sessionId: Long,
    private val reportEveryFrames: Int = 25
) {
    private var received = 0
    private var lost = 0
    private var fec = 0
    private var plc = 0
    private var decodeErrors = 0
    private var previousArrival: Long? = null
    private var jitter = 0.0

    init {
        require(channelId in 1..99)
        require(senderId.isNotBlank())
        require(sessionId > 0)
        require(reportEveryFrames > 0)
    }

    @Synchronized
    fun onPacketArrival(nowElapsedMillis: Long) {
        require(nowElapsedMillis >= 0)
        received++
        previousArrival?.let { previous ->
            val transitDelta = abs((nowElapsedMillis - previous) - FRAME_DURATION_MS.toLong())
            jitter += (transitDelta - jitter) / JITTER_SMOOTHING_DIVISOR
        }
        previousArrival = nowElapsedMillis
    }

    @Synchronized
    fun onGap(missingFrames: Int) {
        require(missingFrames >= 0)
        lost += missingFrames
    }

    @Synchronized
    fun onFecRecovery() {
        fec++
    }

    @Synchronized
    fun onPlc(frames: Int = 1) {
        require(frames >= 0)
        plc += frames
    }

    @Synchronized
    fun onDecodeError() {
        decodeErrors++
    }

    @Synchronized
    fun shouldReport(): Boolean = received >= reportEveryFrames

    @Synchronized
    fun snapshotAndReset(): VoiceQualitySnapshot {
        val total = received + lost
        val lossPercent = if (total == 0) 0 else (lost * 100.0 / total).roundToInt().coerceIn(0, 100)
        val snapshot = VoiceQualitySnapshot(
            channelId = channelId,
            senderId = senderId,
            sessionId = sessionId,
            lossPercent = lossPercent,
            jitterMillis = jitter.roundToInt().coerceIn(0, 60_000),
            fecRecoveries = fec.coerceAtMost(65_535),
            plcFrames = plc.coerceAtMost(65_535),
            decodeErrors = decodeErrors.coerceAtMost(65_535)
        )
        received = 0
        lost = 0
        fec = 0
        plc = 0
        decodeErrors = 0
        jitter = 0.0
        previousArrival = null
        return snapshot
    }

    companion object {
        const val FRAME_DURATION_MS = 20
        private const val JITTER_SMOOTHING_DIVISOR = 16.0
    }
}
