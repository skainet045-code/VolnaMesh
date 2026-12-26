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
        // MQTT is an Internet Mesh transport in its own right. Requiring a
        // simultaneously connected BLE/Wi-Fi peer incorrectly marked a healthy
        // 4G+ broker session as offline when no nearby peer was present.
        if (mqttConnected) NetworkMode.ONLINE_HYBRID else NetworkMode.OFFLINE_MESH
}
