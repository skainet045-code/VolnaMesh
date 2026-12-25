package com.volnamesh.app.data.transport.ble

/** Privacy-safe BLE observation; the device's Bluetooth address is never exposed. */
data class BleDiscoveredPeer(
    val nodeId: String,
    val rssi: Int,
    val lastSeenElapsedRealtimeMs: Long,
    val sosBeaconActive: Boolean
)

/** Parses the VolnaMesh service-data prefix: flags byte followed by an 8-byte node ID. */
object BleBeaconParser {
    private const val FLAG_BYTES = 1
    private const val NODE_ID_BYTES = 8
    private const val REQUIRED_BYTES = FLAG_BYTES + NODE_ID_BYTES
    private const val SOS_FLAG = 0x01

    fun parse(
        serviceData: ByteArray,
        rssi: Int,
        nowElapsedRealtimeMs: Long,
        localNodeId: String
    ): BleDiscoveredPeer? {
        if (serviceData.size < REQUIRED_BYTES || nowElapsedRealtimeMs < 0L) return null
        if (!localNodeId.matches(Regex("(?i)[0-9a-f]{16}"))) return null
        if (rssi !in -127..20) return null

        val nodeId = serviceData.copyOfRange(FLAG_BYTES, REQUIRED_BYTES)
            .joinToString(separator = "") { byte ->
                "%02x".format(byte.toInt() and 0xFF)
            }
        if (nodeId.equals(localNodeId, ignoreCase = true)) return null

        val flags = serviceData[0].toInt() and 0xFF
        return BleDiscoveredPeer(
            nodeId = nodeId,
            rssi = rssi,
            lastSeenElapsedRealtimeMs = nowElapsedRealtimeMs,
            sosBeaconActive = (flags and SOS_FLAG) != 0
        )
    }
}
