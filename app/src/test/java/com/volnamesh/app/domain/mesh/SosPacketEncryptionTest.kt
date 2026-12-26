package com.volnamesh.app.domain.mesh

import com.volnamesh.app.core.crypto.ChannelKeyDerivation
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class SosPacketEncryptionTest {
    @Test
    fun coordinatesAreEncryptedAndAuthenticateBeforeUse() {
        val key = ChannelKeyDerivation.derive(
            "channel-42",
            "a-strong-private-passphrase".toCharArray()
        )
        val plain = SosLocationPayloadCodec.encode(
            SosLocationPayload(
                latitude = 50.8503,
                longitude = 4.3517,
                accuracyMeters = 3.2f,
                createdAtEpochMillis = 1_798_000_000_000L
            )
        )
        val encryption = MeshPacketEncryption()
        val packet = encryption.seal(
            plaintext = plain,
            key = key,
            senderId = "0123456789abcdef",
            channelId = 42,
            payloadType = MeshPayloadType.SOS
        )

        assertFalse(packet.encryptedPayload.contentEquals(plain))
        assertArrayEquals(plain, encryption.open(packet, key))
        assertThrows(Exception::class.java) {
            encryption.open(
                packet.copy(encryptedPayload = packet.encryptedPayload.copyOf().apply {
                    this[lastIndex] = (this[lastIndex].toInt() xor 0x40).toByte()
                }),
                key
            )
        }
    }

    @Test
    fun publicChannelKeyIsNotUsedByClosedChannelTestVector() {
        val privateKey = ChannelKeyDerivation.derive(
            "channel-42",
            "a-strong-private-passphrase".toCharArray()
        )
        val wrongKey = ChannelKeyDerivation.derive(
            "channel-42",
            "another-strong-passphrase".toCharArray()
        )
        val encryption = MeshPacketEncryption()
        val packet = encryption.seal(
            plaintext = byteArrayOf(1, 2, 3, 4),
            key = privateKey,
            senderId = "0123456789abcdef",
            channelId = 42,
            payloadType = MeshPayloadType.SOS
        )

        assertThrows(Exception::class.java) {
            encryption.open(packet, wrongKey)
        }
    }
}
