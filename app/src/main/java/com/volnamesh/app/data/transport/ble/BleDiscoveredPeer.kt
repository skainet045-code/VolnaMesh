package com.volnamesh.app.data.transport.ble

/** A nearby peer identified from a VolnaMesh BLE service beacon. */
data class BleDiscoveredPeer(
    val nodeId: String,
    val rssiDbm: Int,
    val sosBeaconActive: Boolean,
    val lastSeenEpochMillis: Long
) {
    init {
        require(nodeId.matches(Regex("[a-fA-F0-9]{16}")))
        require(rssiDbm in -127..20)
        require(lastSeenEpochMillis > 0)
    }
}

/** Pure freshness policy shared by scan callbacks and the periodic expiry loop. */
internal object BlePeerFreshness {
    fun retainFresh(
        peers: Iterable<BleDiscoveredPeer>,
        nowEpochMillis: Long,
        maxAgeMillis: Long
    ): List<BleDiscoveredPeer> {
        require(nowEpochMillis >= 0L)
        require(maxAgeMillis >= 0L)
        return peers.asSequence()
            .filter { peer ->
                nowEpochMillis >= peer.lastSeenEpochMillis &&
                    nowEpochMillis - peer.lastSeenEpochMillis <= maxAgeMillis
            }
            .sortedByDescending { it.lastSeenEpochMillis }
            .toList()
    }
}
