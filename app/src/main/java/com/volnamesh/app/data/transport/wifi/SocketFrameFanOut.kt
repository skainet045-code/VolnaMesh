package com.volnamesh.app.data.transport.wifi

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket

internal data class SocketFrameFanOutResult(
    val delivered: Boolean,
    val failedSockets: List<Socket>
)

/** Sends one framed packet to every snapshot peer without letting one broken peer block others. */
internal object SocketFrameFanOut {
    fun send(
        peers: List<Socket>,
        payload: ByteArray,
        isCurrent: (Socket) -> Boolean = { true }
    ): SocketFrameFanOutResult {
        var delivered = false
        val failed = ArrayList<Socket>()

        peers.forEach { socket ->
            if (!socket.isConnected || socket.isClosed || !isCurrent(socket)) {
                failed += socket
            } else {
                try {
                    val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    SocketFrameCodec.writeFrame(output, payload)
                    delivered = true
                } catch (_: IOException) {
                    failed += socket
                }
            }
        }
        return SocketFrameFanOutResult(delivered, failed)
    }
}
