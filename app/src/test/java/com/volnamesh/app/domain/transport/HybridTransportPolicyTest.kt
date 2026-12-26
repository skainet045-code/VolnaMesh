package com.volnamesh.app.domain.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.volnamesh.app.core.power.BatteryPowerPolicy

class HybridTransportPolicyTest {
    @Test
    fun bridgeAttemptsAreNotBlockedByDelayedNetworkValidationButRespectUserAndBattery() {
        assertTrue(HybridTransportPolicy.shouldRunInternetBridge(
            userEnabled = true,
            internetValidated = true,
            batteryPercent = 80,
            systemLow = false
        ))
        assertTrue(HybridTransportPolicy.shouldRunInternetBridge(
            userEnabled = true,
            internetValidated = false,
            batteryPercent = 80,
            systemLow = false
        ))
        assertFalse(HybridTransportPolicy.shouldRunInternetBridge(
            userEnabled = true,
            internetValidated = true,
            batteryPercent = 15,
            systemLow = false
        ))
    }

    @Test
    fun onlineHybridIsReportedWhenMqttBrokerIsConnectedWithoutNearbyPeers() {
        assertEquals(
            NetworkMode.ONLINE_HYBRID,
            HybridTransportPolicy.resolveNetworkMode(
                mqttConnected = true,
                localMeshConnected = true
            )
        )
        assertEquals(
            NetworkMode.ONLINE_HYBRID,
            HybridTransportPolicy.resolveNetworkMode(
                mqttConnected = true,
                localMeshConnected = false
            )
        )
        assertEquals(
            NetworkMode.OFFLINE_MESH,
            HybridTransportPolicy.resolveNetworkMode(
                mqttConnected = false,
                localMeshConnected = true
            )
        )
    }
}
