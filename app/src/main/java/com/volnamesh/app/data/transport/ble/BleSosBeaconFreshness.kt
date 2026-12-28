package com.volnamesh.app.data.transport.ble

/** Pure freshness policy for SOS markers keyed by the advertising device address. */
internal object BleSosBeaconFreshness {
    fun retainFresh(
        lastSeenByAddress: Map<String, Long>,
        nowEpochMillis: Long,
        maxAgeMillis: Long
    ): Set<String> {
        require(nowEpochMillis >= 0L)
        require(maxAgeMillis >= 0L)
        return lastSeenByAddress.asSequence()
            .filter { (_, lastSeen) ->
                nowEpochMillis >= lastSeen && nowEpochMillis - lastSeen <= maxAgeMillis
            }
            .map { (address, _) -> address }
            .toSet()
    }
}
