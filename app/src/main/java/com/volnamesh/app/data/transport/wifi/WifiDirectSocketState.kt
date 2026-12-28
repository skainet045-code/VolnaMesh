package com.volnamesh.app.data.transport.wifi

import java.net.Socket

/** Shared connection-state and lifecycle helpers for both Wi-Fi Direct roles. */
internal object WifiDirectSocketState {
    fun hasConnectedPeerSocket(
        activeSocket: Socket?,
        serverPeerSockets: Collection<Socket>
    ): Boolean {
        val clientConnected = activeSocket?.let { it.isConnected && !it.isClosed } == true
        return clientConnected || serverPeerSockets.any { it.isConnected && !it.isClosed }
    }

    /** Closes and unregisters every group-owner peer before switching to client role. */
    fun closeServerPeerSockets(serverPeerSockets: MutableMap<Socket, Unit>) {
        serverPeerSockets.keys.toList().forEach { socket ->
            if (serverPeerSockets.remove(socket) != null) {
                runCatching { socket.close() }
            }
        }
    }
}
