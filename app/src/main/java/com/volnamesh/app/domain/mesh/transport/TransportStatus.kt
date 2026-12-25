package com.volnamesh.app.domain.mesh.transport

enum class TransportConnectionState {
    STOPPED,
    STARTING,
    ADVERTISING,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    DEGRADED,
    FAILED
}

data class TransportStatus(
    val state: TransportConnectionState = TransportConnectionState.STOPPED,
    val connectedPeers: Int = 0,
    val lastError: String? = null
) {
    init { require(connectedPeers >= 0) }

    val isUsable: Boolean
        get() = state == TransportConnectionState.ADVERTISING ||
            state == TransportConnectionState.DISCOVERING ||
            state == TransportConnectionState.CONNECTED ||
            state == TransportConnectionState.DEGRADED
}
