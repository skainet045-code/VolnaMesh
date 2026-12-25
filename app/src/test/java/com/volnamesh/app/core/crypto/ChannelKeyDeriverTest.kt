package com.volnamesh.app.core.crypto

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import org.junit.Assert.*
import org.junit.Test

class ChannelKeyDeriverTest {
    private val deriver = ChannelKeyDeriver()

    @Test
    fun sameInviteProducesSameTopicAndDifferentSaltOrNameProducesDifferentTopic() {
        val salt = ByteArray(16) { it.toByte() }
        val first = deriver.derive("correct horse battery".toCharArray(), salt, "north-team")
        val same = deriver.derive("correct horse battery".toCharArray(), salt, "north-team")
        val otherSalt = deriver.derive(
            "correct horse battery".toCharArray(),
            ByteArray(16) { (it + 1).toByte() },
            "north-team"
        )
        val otherName = deriver.derive("correct horse battery".toCharArray(), salt, "south-team")

        assertEquals(first.topic, same.topic)
        assertTrue(first.topic.startsWith("volnamesh/v1/ch/"))
        assertEquals(64, first.topic.substringAfterLast('/').length)
        assertNotEquals(first.topic, otherSalt.topic)
        assertNotEquals(first.topic, otherName.topic)
        assertArrayEquals(first.encryptionKey.encoded, same.encryptionKey.encoded)
    }

    @Test
    fun rejectsWeakPasswordAndInvalidSalt() {
        assertThrows(IllegalArgumentException::class.java) {
            deriver.derive("short".toCharArray(), ByteArray(16), "north-team")
        }
        assertThrows(IllegalArgumentException::class.java) {
            deriver.derive("correct horse battery".toCharArray(), ByteArray(8), "north-team")
        }
    }

    @Test
    fun publicOpenChannelsAreDeterministicAndExplicitlyNotPrivate() {
        val first = deriver.deriveOpenChannel(7)
        val same = deriver.deriveOpenChannel(7)
        val other = deriver.deriveOpenChannel(8)

        assertTrue(first.isPublic)
        assertEquals("volnamesh/v1/open/7", first.topic)
        assertEquals(first.topic, same.topic)
        assertArrayEquals(first.encryptionKey.encoded, same.encryptionKey.encoded)
        assertNotEquals(first.topic, other.topic)
        assertFalse(first.encryptionKey.encoded.contentEquals(other.encryptionKey.encoded))
    }

    @Test
    fun encryptionAndTopicKeysAreSeparated() {
        val material = deriver.derive(
            "correct horse battery".toCharArray(),
            ByteArray(16) { 4 },
            "north-team"
        )

        assertFalse(material.encryptionKey.encoded.contentEquals(material.topicKey))
    }
}

class MqttPacketEnvelopeTest {
    private val deriver = ChannelKeyDeriver()

    private fun samplePacket() = MeshPacket(
        senderId = "node-a",
        recipientId = MeshPacket.BROADCAST_RECIPIENT,
        channelId = 7,
        payloadType = MeshPayloadType.PTT_AUDIO,
        nonce = ByteArray(MeshPacket.NONCE_BYTES) { 3 },
        encryptedPayload = ByteArray(64) { (it % 13).toByte() }
    )

    @Test
    fun encryptedEnvelopeRoundTripsTheCompleteMeshPacket() {
        val material = deriver.derive(
            "correct horse battery".toCharArray(),
            ByteArray(16) { it.toByte() },
            "north-team"
        )
        val packet = samplePacket()

        val envelope = MqttPacketEnvelope.seal(packet, material)
        val restored = MqttPacketEnvelope.open(envelope, material)

        assertFalse(envelope.contentEquals(MeshPacketCodec.encode(packet)))
        assertEquals(packet.packetId, restored.packetId)
        assertEquals(packet.senderId, restored.senderId)
        assertEquals(packet.recipientId, restored.recipientId)
        assertEquals(packet.channelId, restored.channelId)
        assertEquals(packet.payloadType, restored.payloadType)
        assertEquals(packet.timestampEpochMillis, restored.timestampEpochMillis)
        assertEquals(packet.ttl, restored.ttl)
        assertArrayEquals(packet.nonce, restored.nonce)
        assertArrayEquals(packet.encryptedPayload, restored.encryptedPayload)
    }

    @Test
    fun envelopeRejectsTamperingAndWrongChannelKey() {
        val salt = ByteArray(16) { 9 }
        val material = deriver.derive("correct horse battery".toCharArray(), salt, "north-team")
        val wrongKey = deriver.derive("another strong passphrase".toCharArray(), salt, "north-team")
        val envelope = MqttPacketEnvelope.seal(samplePacket(), material)
        val tampered = envelope.copyOf().apply {
            this[this.lastIndex] = (this[this.lastIndex].toInt() xor 0x40).toByte()
        }

        assertThrows(Exception::class.java) { MqttPacketEnvelope.open(tampered, material) }
        assertThrows(Exception::class.java) { MqttPacketEnvelope.open(envelope, wrongKey) }
    }

    @Test
    fun envelopeRejectsTruncatedAndOversizedInput() {
        val material = deriver.derive(
            "correct horse battery".toCharArray(),
            ByteArray(16) { 1 },
            "north-team"
        )
        val envelope = MqttPacketEnvelope.seal(samplePacket(), material)

        assertThrows(IllegalArgumentException::class.java) {
            MqttPacketEnvelope.open(envelope.copyOf(envelope.size - 1), material)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MqttPacketEnvelope.open(ByteArray(300 * 1024 + 1), material)
        }
    }
}
