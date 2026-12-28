package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceQualityTelemetryTest {
    @Test
    fun estimatesSequenceLossAndArrivalJitterInBoundedWindow() {
        val telemetry = VoiceQualityTelemetry(4, "0123456789abcdef", 77L, reportEveryFrames = 3)
        telemetry.onPacketArrival(1_000)
        telemetry.onPacketArrival(1_021)
        telemetry.onGap(1)
        telemetry.onPacketArrival(1_063)

        val snapshot = telemetry.snapshotAndReset()
        assertEquals(25, snapshot.lossPercent)
        assertEquals(0, snapshot.plcFrames)
        assertEquals(0, snapshot.fecRecoveries)
        assertEquals(0, snapshot.decodeErrors)
        assertEquals(1, snapshot.jitterMillis)
    }

    @Test
    fun fecAndPlcRecoveryAreCountedSeparately() {
        val telemetry = VoiceQualityTelemetry(4, "0123456789abcdef", 77L)
        telemetry.onPacketArrival(1_000)
        telemetry.onGap(1)
        telemetry.onFecRecovery()
        telemetry.onDecodeError()
        val snapshot = telemetry.snapshotAndReset()
        assertEquals(1, snapshot.fecRecoveries)
        assertEquals(0, snapshot.plcFrames)
        assertEquals(1, snapshot.decodeErrors)
    }

    @Test
    fun successfulPlcConcealmentIsCounted() {
        val telemetry = VoiceQualityTelemetry(4, "0123456789abcdef", 77L)
        telemetry.onPacketArrival(1_000)
        telemetry.onGap(2)
        telemetry.onPlc(2)
        assertEquals(2, telemetry.snapshotAndReset().plcFrames)
    }

    @Test
    fun reportWindowResetsAfterSnapshot() {
        val telemetry = VoiceQualityTelemetry(4, "0123456789abcdef", 77L, reportEveryFrames = 2)
        telemetry.onPacketArrival(1_000)
        telemetry.onPacketArrival(1_020)
        assertEquals(true, telemetry.shouldReport())
        telemetry.snapshotAndReset()
        assertEquals(false, telemetry.shouldReport())
    }
}
