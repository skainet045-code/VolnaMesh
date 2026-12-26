package com.volnamesh.app.domain.audio

/**
 * Conservative sender-side adaptation for 20 ms Opus voice frames.
 *
 * The controller uses locally observable send congestion and capture-queue drops.
 * It does not pretend these are exact RF/network packet-loss measurements.
 */
class AdaptiveVoiceController(
    private val stableWindowsToUpgrade: Int = 8
) {
    enum class Profile(val bitrateBps: Int, val fec: Boolean, val expectedLossPercent: Int) {
        HD(32_000, true, 5),
        BALANCED(24_000, true, 5),
        RESILIENT(16_000, true, 12)
    }

    private var profile = Profile.HD
    private var stableWindows = 0

    init {
        require(stableWindowsToUpgrade > 0)
    }

    @Synchronized
    fun observe(sendLatencyMillis: Long, newlyDroppedCaptureFrames: Long): Profile {
        require(sendLatencyMillis >= 0)
        require(newlyDroppedCaptureFrames >= 0)

        val congested = sendLatencyMillis >= HIGH_LATENCY_MS || newlyDroppedCaptureFrames >= 2
        val stressed = sendLatencyMillis >= MODERATE_LATENCY_MS || newlyDroppedCaptureFrames > 0

        when {
            congested -> {
                profile = Profile.RESILIENT
                stableWindows = 0
            }
            stressed -> {
                profile = if (profile == Profile.RESILIENT) Profile.RESILIENT else Profile.BALANCED
                stableWindows = 0
            }
            else -> {
                stableWindows++
                if (stableWindows >= stableWindowsToUpgrade) {
                    profile = when (profile) {
                        Profile.RESILIENT -> Profile.BALANCED
                        Profile.BALANCED -> Profile.HD
                        Profile.HD -> Profile.HD
                    }
                    stableWindows = 0
                }
            }
        }
        return profile
    }

    /**
     * Receiver feedback is authoritative for the remote link. These values are
     * derived from sequence gaps and arrival jitter, not an RTT estimate.
     */
    @Synchronized
    fun observeRemoteQuality(lossPercent: Int, jitterMillis: Int): Profile {
        require(lossPercent in 0..100)
        require(jitterMillis >= 0)
        profile = when {
            lossPercent >= 8 || jitterMillis >= 80 -> Profile.RESILIENT
            lossPercent >= 3 || jitterMillis >= 35 -> Profile.BALANCED
            else -> profile
        }
        stableWindows = 0
        return profile
    }

    @Synchronized
    fun currentProfile(): Profile = profile

    companion object {
        const val MODERATE_LATENCY_MS = 90L
        const val HIGH_LATENCY_MS = 180L
    }
}
