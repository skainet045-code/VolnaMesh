package com.volnamesh.app.domain.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeshPacketTtlTest {
    @Test
    fun ttlOneCanBeForwardedExactlyOnceAsTtlZero() {
        val forwarded = packet(ttl = 1).forwarded()
        assertEquals(0, forwarded?.ttl)
    }

    @Test
    fun ttlZeroIsNotForwarded() {
        assertNull(packet(ttl = 0).forwarded())
    }

    @Test
    fun forwardingDecrementsHigherTtlByOne() {
        assertEquals(4, packet(ttl = 5).forwarded()?.ttl)
    }

    private fun packet(ttl: Int) = MeshPacket(
        senderId = "0123456789abcdef",
        channelId = 1,
        ttl = ttl,
        payloadType = MeshPayloadType.TEXT,
        nonce = ByteArray(MeshPacket.NONCE_BYTES),
        encryptedPayload = byteArrayOf(1)
    )
}
