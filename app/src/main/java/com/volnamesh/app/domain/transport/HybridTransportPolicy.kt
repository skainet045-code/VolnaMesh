package com.volnamesh.app.domain.transport

import com.volnamesh.app.core.power.BatteryPowerPolicy

object HybridTransportPolicy {
    fun shouldRunInternetBridge(
        userEnabled: Boolean,
        internetValidated: Boolean,
        batteryPercent: Int,
        systemLow: Boolean
    ): Boolean =
        internetValidated && BatteryPowerPolicy.isBridgeAllowed(
            userEnabled = userEnabled,
            batteryPercent = batteryPercent,
            systemLow = systemLow
        )

    fun resolveNetworkMode(
        mqttConnected: Boolean,
        localMeshConnected: Boolean
    ): NetworkMode =
        if (mqttConnected && localMeshConnected) {
            NetworkMode.ONLINE_HYBRID
        } else {
            NetworkMode.OFFLINE_MESH
        }
}
