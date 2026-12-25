package com.volnamesh.app.domain.mesh.transport

/** Physical or logical path a MeshPacket arrived from or can be forwarded through. */
enum class TransportId {
    BLE,
    WIFI_DIRECT,
    BLUETOOTH_CLASSIC,
    MQTT
}
