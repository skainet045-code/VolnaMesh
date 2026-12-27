package com.volnamesh.app.domain.transport

import com.volnamesh.app.core.power.PowerProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class TransportStatus {
    STOPPED,
    CONNECTING,
    CONNECTED,
    DEGRADED,
    FAILED
}

/** Optional human-readable diagnostics for a transport's latest connection failure. */
interface MeshTransportDiagnostics {
    val diagnosticMessage: StateFlow<String?>
}

/**
 * Optional hook for transports that require an explicit acknowledgement after the
 * packet has been durably accepted by the application.
 */
interface MeshTransportIncomingAcknowledger {
    suspend fun acknowledgeIncoming(packetId: java.util.UUID): Boolean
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

    /** Effective power mode may override advertising/scanning and Internet relay policy. */
    fun updatePowerProfile(profile: PowerProfile) = Unit

    suspend fun start()
    suspend fun stop()

    /** Returns false when disconnected, invalid or not routable through this transport. */
    suspend fun send(encodedPacket: ByteArray): Boolean
}
