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

    /** Provides channel-to-topic routing before start; transports without topics may ignore it. */
    fun configureChannelTopics(topicsByChannelId: Map<Int, String>) = Unit

    /** Called by the manager when screen, PTT or battery policy changes. */
    fun updateActivityContext(
        screenInteractive: Boolean,
        pttActive: Boolean,
        batteryPercent: Int,
        batteryLow: Boolean
    ) = Unit

    suspend fun start()
    suspend fun stop()

    /** Returns false when disconnected, invalid or not routable through this transport. */
    suspend fun send(encodedPacket: ByteArray): Boolean
}
