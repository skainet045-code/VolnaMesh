package com.volnamesh.app.data.transport.wifi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket

class WifiDirectSocketStateTest {
    @Test
    fun recognizesConnectedGroupOwnerPeerWithoutClientSocket() {
        ServerSocket(0).use { server ->
            Socket("127.0.0.1", server.localPort).use {
                server.accept().use { accepted ->
                    assertTrue(
                        WifiDirectSocketState.hasConnectedPeerSocket(
                            activeSocket = null,
                            serverPeerSockets = listOf(accepted)
                        )
                    )
                }
            }
        }
    }

    @Test
    fun recognizesConnectedClientSocket() {
        ServerSocket(0).use { server ->
            Socket("127.0.0.1", server.localPort).use { client ->
                server.accept().use {
                    assertTrue(
                        WifiDirectSocketState.hasConnectedPeerSocket(
                            activeSocket = client,
                            serverPeerSockets = emptyList()
                        )
                    )
                }
            }
        }
    }

    @Test
    fun closesAndUnregistersAllGroupOwnerPeersOnRoleTransition() {
        ServerSocket(0).use { server ->
            val peers = linkedMapOf<Socket, Unit>()
            repeat(2) {
                Socket("127.0.0.1", server.localPort).also { client ->
                    val accepted = server.accept()
                    peers[accepted] = Unit
                    client.close()
                }
            }

            val sockets = peers.keys.toList()
            WifiDirectSocketState.closeServerPeerSockets(peers)

            assertTrue(peers.isEmpty())
            assertTrue(sockets.all { it.isClosed })
        }
    }

    @Test
    fun ignoresClosedGroupOwnerPeerSocket() {
        ServerSocket(0).use { server ->
            Socket("127.0.0.1", server.localPort).use {
                val accepted = server.accept()
                accepted.close()

                assertFalse(
                    WifiDirectSocketState.hasConnectedPeerSocket(
                        activeSocket = null,
                        serverPeerSockets = listOf(accepted)
                    )
                )
            }
        }
    }
}
