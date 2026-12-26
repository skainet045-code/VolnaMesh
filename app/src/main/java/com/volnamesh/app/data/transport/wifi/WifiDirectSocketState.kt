package com.volnamesh.app.data.transport.wifi

import java.net.Socket

/** Shared connection-state check for both Wi-Fi Direct group-owner and client roles. */
internal object WifiDirectSocketState {
    fun hasConnectedPeerSocket(
        activeSocket: Socket?,
        serverPeerSockets: Collection<Socket>
    ): Boolean {
        val clientConnected = activeSocket?.let { it.isConnected && !it.isClosed } == true
        return clientConnected || serverPeerSockets.any { it.isConnected && !it.isClosed }
    }
}
