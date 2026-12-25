package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleBeaconParserTest {
    @Test
    fun parsesNodeIdentitySignalAndSosFlag() {
        val nodeId = "1020304050607080"
        val serviceData = byteArrayOf(0x01) + nodeId.hexBytes()

        val peer = BleBeaconParser.parse(
            serviceData = serviceData,
            rssi = -63,
            nowElapsedRealtimeMs = 12_345L,
            localNodeId = "0000000000000000"
        )

        requireNotNull(peer)
        assertEquals(nodeId, peer.nodeId)
        assertEquals(-63, peer.rssi)
        assertEquals(12_345L, peer.lastSeenElapsedRealtimeMs)
        assertTrue(peer.sosBeaconActive)
    }

    @Test
    fun parsesBeaconWithoutSosFlag() {
        val nodeId = "aabbccddeeff0011"
        val peer = BleBeaconParser.parse(
            serviceData = byteArrayOf(0x00) + nodeId.hexBytes(),
            rssi = -75,
            nowElapsedRealtimeMs = 50L,
            localNodeId = "0000000000000000"
        )

        requireNotNull(peer)
        assertFalse(peer.sosBeaconActive)
    }

    @Test
    fun dropsMalformedAndOwnNodeAdvertisements() {
        assertNull(
            BleBeaconParser.parse(
                serviceData = byteArrayOf(0x00, 0x01),
                rssi = -50,
                nowElapsedRealtimeMs = 1L,
                localNodeId = "0000000000000000"
            )
        )
        val ownId = "0000000000000000"
        assertNull(
            BleBeaconParser.parse(
                serviceData = byteArrayOf(0x00) + ownId.hexBytes(),
                rssi = -50,
                nowElapsedRealtimeMs = 1L,
                localNodeId = ownId
            )
        )
    }

    private fun String.hexBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
