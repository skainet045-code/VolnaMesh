package com.volnamesh.app.data.transport.wifi

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.io.DataInputStream

class SocketFrameFanOutTest {
    @Test
    fun sendsSameFrameToEveryConnectedPeer() {
        ServerSocket(0).use { firstServer ->
            ServerSocket(0).use { secondServer ->
                Socket("127.0.0.1", firstServer.localPort).use { firstClient ->
                    Socket("127.0.0.1", secondServer.localPort).use { secondClient ->
                        firstServer.accept().use { firstPeer ->
                            secondServer.accept().use { secondPeer ->
                                val payload = byteArrayOf(9, 8, 7, 6)
                                val result = SocketFrameFanOut.send(
                                    peers = listOf(firstPeer, secondPeer),
                                    payload = payload
                                )

                                assertTrue(result.delivered)
                                assertTrue(result.failedSockets.isEmpty())
                                assertArrayEquals(
                                    payload,
                                    SocketFrameCodec.readFrame(DataInputStream(firstClient.getInputStream()))
                                )
                                assertArrayEquals(
                                    payload,
                                    SocketFrameCodec.readFrame(DataInputStream(secondClient.getInputStream()))
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun closedPeerDoesNotPreventDeliveryToHealthyPeer() {
        ServerSocket(0).use { healthyServer ->
            ServerSocket(0).use { closedServer ->
                Socket("127.0.0.1", healthyServer.localPort).use { healthyClient ->
                    Socket("127.0.0.1", closedServer.localPort).use {
                        healthyServer.accept().use { healthyPeer ->
                            val closedPeer = closedServer.accept()
                            closedPeer.close()

                            val payload = byteArrayOf(1, 3, 5, 7)
                            val result = SocketFrameFanOut.send(
                                peers = listOf(closedPeer, healthyPeer),
                                payload = payload
                            )

                            assertTrue(result.delivered)
                            assertEquals(listOf(closedPeer), result.failedSockets)
                            assertArrayEquals(
                                payload,
                                SocketFrameCodec.readFrame(DataInputStream(healthyClient.getInputStream()))
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun staleClientSocketIsRejectedAndReported() {
        ServerSocket(0).use { server ->
            Socket("127.0.0.1", server.localPort).use {
                server.accept().use { peer ->
                    val result = SocketFrameFanOut.send(
                        peers = listOf(peer),
                        payload = byteArrayOf(2),
                        isCurrent = { false }
                    )

                    assertFalse(result.delivered)
                    assertEquals(listOf(peer), result.failedSockets)
                }
            }
        }
    }
}
