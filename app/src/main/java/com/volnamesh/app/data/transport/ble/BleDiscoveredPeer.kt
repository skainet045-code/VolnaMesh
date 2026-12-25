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
