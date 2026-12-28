package com.volnamesh.app.domain.transport

import com.volnamesh.app.core.power.BatteryPowerPolicy

object HybridTransportPolicy {
    fun shouldRunInternetBridge(
        userEnabled: Boolean,
        internetValidated: Boolean,
        batteryPercent: Int,
        systemLow: Boolean
    ): Boolean =
        // Do not gate broker connection attempts on Android's network capability callback.
        // It can be delayed or temporarily unavailable on cellular/VPN networks. MQTT's
        // authenticated broker session is the authoritative Internet reachability signal;
        // the transport already retries with bounded backoff while no route is available.
        BatteryPowerPolicy.isBridgeAllowed(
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
