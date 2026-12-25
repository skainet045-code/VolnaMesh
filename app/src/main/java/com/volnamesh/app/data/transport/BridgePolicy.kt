package com.volnamesh.app.data.transport

import com.volnamesh.app.domain.mesh.transport.TransportId

enum class HybridNetworkState {
    ONLINE_HYBRID,
    OFFLINE_MESH
}

/** Pure policy for the optional Internet bridge; packet deduplication remains in MeshRouter. */
object BridgePolicy {
    const val BATTERY_LOW_PERCENT = 15

    fun effectiveBridgeEnabled(
        userEnabled: Boolean,
        batteryPercent: Int
    ): Boolean {
        require(batteryPercent in 0..100)
        return userEnabled && batteryPercent > BATTERY_LOW_PERCENT
    }

    /**
     * Only crosses the MQTT boundary. A route is rejected if the bridge is disabled,
     * battery-low policy is active, TTL cannot survive another relay, or source/target
     * are the same transport. Mesh-to-mesh forwarding is not controlled by this policy.
     */
    fun shouldBridge(
        enabled: Boolean,
        batteryPercent: Int,
        ttl: Int,
        source: TransportId,
        target: TransportId
    ): Boolean {
        require(batteryPercent in 0..100)
        require(ttl in 0..5)
        if (!effectiveBridgeEnabled(enabled, batteryPercent) || ttl <= 1 || source == target) {
            return false
        }
        val sourceIsMqtt = source == TransportId.MQTT
        val targetIsMqtt = target == TransportId.MQTT
        return sourceIsMqtt xor targetIsMqtt
    }

    fun networkState(
        localMeshAvailable: Boolean,
        mqttConnected: Boolean
    ): HybridNetworkState =
        if (localMeshAvailable && mqttConnected) {
            HybridNetworkState.ONLINE_HYBRID
        } else {
            HybridNetworkState.OFFLINE_MESH
        }
}
