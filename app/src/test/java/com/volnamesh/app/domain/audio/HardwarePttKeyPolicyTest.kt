package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HardwarePttKeyPolicyTest {
    @Test
    fun firstDownStartsAndRepeatDownDoesNotRestart() {
        val policy = HardwarePttKeyPolicy()
        assertEquals(PttKeyAction.START, policy.onKey(PttHardwareKey.VOLUME_DOWN, 0, 0))
        assertNull(policy.onKey(PttHardwareKey.VOLUME_DOWN, 0, 1))
        assertNull(policy.onKey(PttHardwareKey.VOLUME_DOWN, 0, 2))
    }

    @Test
    fun matchingUpStopsAndAllowsNextPress() {
        val policy = HardwarePttKeyPolicy()
        assertEquals(PttKeyAction.START, policy.onKey(PttHardwareKey.VOLUME_UP, 0, 0))
        assertEquals(PttKeyAction.STOP, policy.onKey(PttHardwareKey.VOLUME_UP, 1, 0))
        assertEquals(PttKeyAction.START, policy.onKey(PttHardwareKey.HEADSET, 0, 0))
    }

    @Test
    fun mismatchedUpDoesNotStopTheActiveKey() {
        val policy = HardwarePttKeyPolicy()
        assertEquals(PttKeyAction.START, policy.onKey(PttHardwareKey.VOLUME_DOWN, 0, 0))
        assertNull(policy.onKey(PttHardwareKey.VOLUME_UP, 1, 0))
        assertEquals(PttKeyAction.STOP, policy.onKey(PttHardwareKey.VOLUME_DOWN, 1, 0))
    }

    @Test
    fun simultaneousSecondKeyIsIgnoredUntilFirstKeyIsReleased() {
        val policy = HardwarePttKeyPolicy()
        assertEquals(PttKeyAction.START, policy.onKey(PttHardwareKey.VOLUME_DOWN, 0, 0))
        assertNull(policy.onKey(PttHardwareKey.HEADSET, 0, 0))
        assertNull(policy.onKey(PttHardwareKey.HEADSET, 1, 0))
        assertEquals(PttKeyAction.STOP, policy.onKey(PttHardwareKey.VOLUME_DOWN, 1, 0))
    }
}
