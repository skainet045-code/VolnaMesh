package com.volnamesh.app.domain.mesh

import com.volnamesh.app.core.crypto.MeshPayloadCipher
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MeshProtocolTest {
    private fun samplePacket(payload: ByteArray = byteArrayOf(1, 2, 3)): MeshPacket {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val encrypted = MeshPayloadCipher().encrypt(payload, key)
        return MeshPacket(
            senderId = "node-a",
            recipientId = MeshPacket.BROADCAST_RECIPIENT,
            channelId = 7,
            payloadType = MeshPayloadType.TEXT,
            nonce = encrypted.nonce,
            encryptedPayload = encrypted.ciphertext
        )
    }

    @Test fun packetCodecRoundTripsAllFields() {
        val original = samplePacket()
        val decoded = MeshPacketCodec.decode(MeshPacketCodec.encode(original))
        assertEquals(original.packetId, decoded.packetId)
        assertEquals(original.senderId, decoded.senderId)
        assertEquals(original.recipientId, decoded.recipientId)
        assertEquals(original.channelId, decoded.channelId)
        assertEquals(original.ttl, decoded.ttl)
        assertEquals(original.payloadType, decoded.payloadType)
        assertEquals(original.timestampEpochMillis, decoded.timestampEpochMillis)
        assertArrayEquals(original.nonce, decoded.nonce)
        assertArrayEquals(original.encryptedPayload, decoded.encryptedPayload)
    }

    @Test fun codecRejectsCorruptMagicAndTruncatedPayload() {
        val encoded = MeshPacketCodec.encode(samplePacket())
        encoded[0] = 0
        assertThrows(IllegalArgumentException::class.java) { MeshPacketCodec.decode(encoded) }
        assertThrows(IllegalArgumentException::class.java) {
            MeshPacketCodec.decode(MeshPacketCodec.encode(samplePacket()).dropLast(1).toByteArray())
        }
    }

    @Test fun forwardingDecrementsTtlAndStopsAtOne() {
        val packet = samplePacket().copy(ttl = 2)
        assertEquals(1, packet.forwarded()?.ttl)
        assertNull(packet.forwarded()?.forwarded())
    }

    @Test fun deduplicatorAcceptsOnlyFirstOccurrenceAndEvictsLru() = runBlocking {
        val deduplicator = PacketDeduplicator(capacity = 2)
        val a = samplePacket()
        val b = samplePacket()
        val c = samplePacket()
        assertTrue(deduplicator.markIfNew(a))
        assertTrue(deduplicator.markIfNew(b))
        assertFalse(deduplicator.markIfNew(a))
        assertTrue(deduplicator.markIfNew(c))
        assertTrue(deduplicator.markIfNew(b))
    }

    @Test fun fragmentsReassembleOutOfOrderAndIgnoreExactDuplicates() {
        val bytes = ByteArray(4097) { (it % 251).toByte() }
        val fragments = PacketFragmenter.fragment(bytes, 180)
        val reassembler = PacketReassembler()
        fragments.dropLast(1).reversed().forEach { fragment ->
            assertNull(reassembler.accept(fragment))
            assertNull(reassembler.accept(fragment))
        }
        assertArrayEquals(bytes, reassembler.accept(fragments.last()))
    }

    @Test fun reassemblerRejectsCorruptedFragment() {
        val fragment = PacketFragmenter.fragment(byteArrayOf(1, 2, 3), 2).first()
        val corrupted = fragment.copy(payload = byteArrayOf(9, 9))
        assertThrows(IllegalArgumentException::class.java) {
            PacketReassembler().accept(corrupted)
        }
    }

    @Test fun aesGcmAuthenticatesAndDecryptsPayload() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = MeshPayloadCipher()
        val clear = "ВолнаMesh offline".toByteArray()
        val aad = "channel:7".toByteArray()
        val encrypted = cipher.encrypt(clear, key, aad)
        assertArrayEquals(clear, cipher.decrypt(encrypted, key, aad))
        assertThrows(Exception::class.java) {
            cipher.decrypt(encrypted, key, "channel:8".toByteArray())
        }
    }
    @Test fun packetEncryptionAuthenticatesRoutingHeader() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val encryption = MeshPacketEncryption()
        val packet = encryption.seal(
            plaintext = "secret".toByteArray(),
            key = key,
            senderId = "node-a",
            recipientId = "node-b",
            channelId = 12,
            payloadType = MeshPayloadType.TEXT
        )
        assertArrayEquals("secret".toByteArray(), encryption.open(packet, key))
        assertThrows(Exception::class.java) {
            encryption.open(packet.copy(channelId = 13), key)
        }
    }

    @Test
    fun voicePayloadTypesKeepStableWireValuesAndRoundTrip() {
        assertEquals(6, MeshPayloadType.PTT_AUDIO.wireValue)
        assertEquals(7, MeshPayloadType.VOICE_NOTE.wireValue)
        listOf(MeshPayloadType.PTT_AUDIO, MeshPayloadType.VOICE_NOTE).forEach { type ->
            val encoded = MeshPacketCodec.encode(samplePacket().copy(payloadType = type))
            assertEquals(type, MeshPacketCodec.decode(encoded).payloadType)
        }
    }

}
