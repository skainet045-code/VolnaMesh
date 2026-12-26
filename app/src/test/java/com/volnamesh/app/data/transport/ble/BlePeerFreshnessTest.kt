package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class BlePeerFreshnessTest {
    @Test
    fun removesPeersOlderThanThirtySecondsEvenWhenNoNewScanResultArrives() {
        val fresh = peer("0102030405060708", lastSeen = 70_000L)
        val stale = peer("1112131415161718", lastSeen = 69_999L)

        val retained = BlePeerFreshness.retainFresh(
            peers = listOf(stale, fresh),
            nowEpochMillis = 100_000L,
            maxAgeMillis = 30_000L
        )

        assertEquals(listOf(fresh), retained)
    }

    @Test
    fun returnsNewestFreshObservationsFirst() {
        val older = peer("0102030405060708", lastSeen = 95_000L)
        val newer = peer("1112131415161718", lastSeen = 99_000L)

        val retained = BlePeerFreshness.retainFresh(
            peers = listOf(older, newer),
            nowEpochMillis = 100_000L,
            maxAgeMillis = 30_000L
        )

        assertEquals(listOf(newer, older), retained)
    }

    private fun peer(nodeId: String, lastSeen: Long) = BleDiscoveredPeer(
        nodeId = nodeId,
        rssiDbm = -65,
        sosBeaconActive = false,
        lastSeenEpochMillis = lastSeen
    )
}
