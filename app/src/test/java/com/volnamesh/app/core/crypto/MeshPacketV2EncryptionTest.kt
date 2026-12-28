package com.volnamesh.app.core.crypto

import com.volnamesh.app.domain.mesh.MeshPacketV2
import com.volnamesh.app.domain.mesh.MeshPayloadType
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MeshPacketV2EncryptionTest {
    private val sender = "00112233445566778899aabbccddeeff"
    private val recipient = "ffeeddccbbaa99887766554433221100"
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val encryption = MeshPacketV2Encryption()

    private fun packet() = encryption.seal(
        plaintext = "authenticated v2 payload".toByteArray(),
        key = key,
        senderId = sender,
        recipientId = recipient,
        channelId = 12,
        payloadType = MeshPayloadType.TEXT,
        packetId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"),
        timestampEpochMillis = 1_700_000_000_000L
    )

    @Test
    fun roundTripsAndAllowsRelayToDecrementTtl() {
        val original = packet()
        val forwarded = original.copy(ttl = original.ttl - 1)
        assertArrayEquals("authenticated v2 payload".toByteArray(), encryption.open(forwarded, key))
    }

    @Test
    fun rejectsChangesToFullIdentityAndImmutableHeader() {
        val original = packet()
        val changedPackets = listOf(
            original.copy(senderId = "10112233445566778899aabbccddeeff"),
            original.copy(recipientId = "10eeddccbbaa99887766554433221100"),
            original.copy(packetId = UUID.randomUUID()),
            original.copy(channelId = 13),
            original.copy(payloadType = MeshPayloadType.FILE),
            original.copy(timestampEpochMillis = original.timestampEpochMillis + 1)
        )
        changedPackets.forEach { changed ->
            assertThrows(AEADBadTagException::class.java) {
                encryption.open(changed, key)
            }
        }
    }

    @Test
    fun broadcastAndUnicastHaveDistinctAuthenticatedAddressing() {
        val broadcast = encryption.seal(
            plaintext = byteArrayOf(7),
            key = key,
            senderId = sender,
            channelId = 1,
            payloadType = MeshPayloadType.CONTROL
        )
        assertArrayEquals(byteArrayOf(7), encryption.open(broadcast, key))
        val repackaged = broadcast.copy(recipientId = recipient)
        assertThrows(AEADBadTagException::class.java) {
            encryption.open(repackaged, key)
        }
    }
}
