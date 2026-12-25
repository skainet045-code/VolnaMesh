package com.volnamesh.app.domain.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class TransportStatus {
    STOPPED,
    CONNECTING,
    CONNECTED,
    DEGRADED,
    FAILED
}

/** Raw encoded MeshPacket envelope received from or sent to one transport. */
interface MeshTransport {
    val id: MeshTransportId
    val state: StateFlow<TransportStatus>
    val incomingPackets: Flow<ByteArray>

    suspend fun start()
    suspend fun stop()

    /** Returns false when disconnected, invalid or not routable through this transport. */
    suspend fun send(encodedPacket: ByteArray): Boolean
}
