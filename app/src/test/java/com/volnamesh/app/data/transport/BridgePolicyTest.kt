package com.volnamesh.app.data.transport

import com.volnamesh.app.domain.mesh.transport.TransportId
import org.junit.Assert.*
import org.junit.Test

class BridgePolicyTest {
    @Test
    fun bridgeForwardsOnlyAcrossMeshAndMqttBoundary() {
        assertTrue(
            BridgePolicy.shouldBridge(
                enabled = true, batteryPercent = 80, ttl = 3,
                source = TransportId.BLE, target = TransportId.MQTT
            )
        )
        assertTrue(
            BridgePolicy.shouldBridge(
                enabled = true, batteryPercent = 80, ttl = 3,
                source = TransportId.MQTT, target = TransportId.WIFI_DIRECT
            )
        )
        assertFalse(
            BridgePolicy.shouldBridge(
                enabled = true, batteryPercent = 80, ttl = 3,
                source = TransportId.BLE, target = TransportId.WIFI_DIRECT
            )
        )
    }

    @Test
    fun disabledBridgeOrExpiredPacketIsRejected() {
        assertFalse(
            BridgePolicy.shouldBridge(
                enabled = false, batteryPercent = 80, ttl = 3,
                source = TransportId.BLE, target = TransportId.MQTT
            )
        )
        assertFalse(
            BridgePolicy.shouldBridge(
                enabled = true, batteryPercent = 80, ttl = 0,
                source = TransportId.BLE, target = TransportId.MQTT
            )
        )
        assertFalse(
            BridgePolicy.shouldBridge(
                enabled = true, batteryPercent = 80, ttl = 1,
                source = TransportId.BLE, target = TransportId.MQTT
            )
        )
        assertFalse(
            BridgePolicy.shouldBridge(
                enabled = true, batteryPercent = 80, ttl = 3,
                source = TransportId.MQTT, target = TransportId.MQTT
            )
        )
    }

    @Test
    fun batteryLowOverridesUserBridgePreference() {
        assertTrue(BridgePolicy.effectiveBridgeEnabled(true, 16))
        assertFalse(BridgePolicy.effectiveBridgeEnabled(true, 15))
        assertFalse(BridgePolicy.effectiveBridgeEnabled(false, 90))
    }

    @Test
    fun hybridOnlineRequiresBothLocalMeshAndMqttConnection() {
        assertEquals(
            HybridNetworkState.ONLINE_HYBRID,
            BridgePolicy.networkState(localMeshAvailable = true, mqttConnected = true)
        )
        assertEquals(
            HybridNetworkState.OFFLINE_MESH,
            BridgePolicy.networkState(localMeshAvailable = true, mqttConnected = false)
        )
        assertEquals(
            HybridNetworkState.OFFLINE_MESH,
            BridgePolicy.networkState(localMeshAvailable = false, mqttConnected = true)
        )
    }
}
