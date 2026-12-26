package com.volnamesh.app.domain.mesh

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SignedSosEnvelopeV2CodecTest {
    private fun keyPair() = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private fun signed(key: KeyPair = keyPair(), packetId: UUID = UUID.randomUUID()): ByteArray {
        val publicKey = key.public.encoded
        val nodeId = NodeIdentityFingerprint.fullNodeIdForPublicKey(publicKey)
        val payload = SosLocationPayloadCodec.encode(
            SosLocationPayload(51.5, -0.12, 4f, 1_000L)
        )
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(key.private)
        signer.update(SignedSosEnvelopeV2Codec.signingBytes(nodeId, packetId, 7, payload))
        return SignedSosEnvelopeV2Codec.encode(
            SignedSosEnvelopeV2(nodeId, packetId, 7, publicKey, payload, signer.sign())
        )
    }

    private fun verify(bytes: ByteArray): SosLocationPayload {
        val envelope = SignedSosEnvelopeV2Codec.decode(bytes)
        return SignedSosEnvelopeV2Codec.verifyAndDecode(
            bytes, envelope.senderNodeId, envelope.packetId, envelope.channelId
        )
    }

    @Test
    fun acceptsValidV2SignatureAndFull128BitFingerprint() {
        val bytes = signed()
        val envelope = SignedSosEnvelopeV2Codec.decode(bytes)
        assertEquals(32, envelope.senderNodeId.length)
        assertEquals(51.5, verify(bytes).latitude, 0.000001)
    }

    @Test
    fun v2RejectsLegacyV1EnvelopeAndWrongVersion() {
        val bytes = signed()
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeV2Codec.decode(bytes.copyOf().also { it[4] = 1 })
        }
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeV2Codec.decode(bytes.copyOf().also { it[4] = 3 })
        }
    }

    @Test
    fun signatureCannotBeMovedToAnotherPacketOrChannel() {
        val bytes = signed()
        val envelope = SignedSosEnvelopeV2Codec.decode(bytes)
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeV2Codec.verifyAndDecode(
                bytes, envelope.senderNodeId, UUID.randomUUID(), envelope.channelId
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeV2Codec.verifyAndDecode(
                bytes, envelope.senderNodeId, envelope.packetId, envelope.channelId + 1
            )
        }
    }

    @Test
    fun changedPayloadAndPublicKeyAreRejected() {
        val bytes = signed()
        val envelope = SignedSosEnvelopeV2Codec.decode(bytes)
        val changed = envelope.copy(
            encodedLocationPayload = envelope.encodedLocationPayload.copyOf().also {
                it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
            }
        )
        assertThrows(IllegalArgumentException::class.java) {
            verify(SignedSosEnvelopeV2Codec.encode(changed))
        }
        val otherKey = keyPair().public.encoded
        assertThrows(IllegalArgumentException::class.java) {
            verify(SignedSosEnvelopeV2Codec.encode(envelope.copy(encodedPublicKey = otherKey)))
        }
    }

    @Test
    fun truncatedAndTrailingBytesAreRejected() {
        val bytes = signed()
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeV2Codec.decode(bytes.copyOf(bytes.size - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeV2Codec.decode(bytes + byteArrayOf(0))
        }
    }
}
