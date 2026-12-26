package com.volnamesh.app.domain.mesh

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class SignedSosEnvelopeCodecTest {
    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }

    private fun signedEnvelope(
        keyPair: KeyPair,
        packetId: UUID = UUID.randomUUID(),
        channelId: Int = 7,
        payload: ByteArray = SosLocationPayloadCodec.encode(
            SosLocationPayload(
                latitude = 50.8503,
                longitude = 4.3517,
                accuracyMeters = 8f,
                createdAtEpochMillis = 1_000L
            )
        )
    ): ByteArray {
        val publicKey = keyPair.public.encoded
        val nodeId = NodeIdentityFingerprint.nodeIdForPublicKey(publicKey)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(SignedSosEnvelopeCodec.signingBytes(nodeId, packetId, channelId, payload))
        return SignedSosEnvelopeCodec.encode(
            SignedSosEnvelope(
                senderNodeId = nodeId,
                packetId = packetId,
                channelId = channelId,
                encodedPublicKey = publicKey,
                encodedLocationPayload = payload,
                signature = signer.sign()
            )
        )
    }

    private fun verify(encoded: ByteArray): SosLocationPayload {
        val envelope = SignedSosEnvelopeCodec.decode(encoded)
        return SignedSosEnvelopeCodec.verifyAndDecode(
            encoded = encoded,
            expectedSenderNodeId = envelope.senderNodeId,
            expectedPacketId = envelope.packetId,
            expectedChannelId = envelope.channelId
        )
    }

    @Test
    fun validDeviceSignatureAndPublicKeyFingerprintAreAccepted() {
        val encoded = signedEnvelope(keyPair())
        val decoded = verify(encoded)

        assertEquals(50.8503, decoded.latitude, 0.000001)
        assertEquals(4.3517, decoded.longitude, 0.000001)
        assertEquals(8f, decoded.accuracyMeters, 0f)
    }

    @Test
    fun changedLocationPayloadInvalidatesSignature() {
        val envelope = SignedSosEnvelopeCodec.decode(signedEnvelope(keyPair()))
        val tamperedPayload = envelope.encodedLocationPayload.copyOf().also {
            it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
        }
        val tampered = SignedSosEnvelopeCodec.encode(
            envelope.copy(encodedLocationPayload = tamperedPayload)
        )

        assertThrows(IllegalArgumentException::class.java) { verify(tampered) }
    }

    @Test
    fun packetSenderMustMatchSignedSenderId() {
        val encoded = signedEnvelope(keyPair())
        val envelope = SignedSosEnvelopeCodec.decode(encoded)
        val otherSender = if (envelope.senderNodeId.first() == '0') {
            "1" + envelope.senderNodeId.drop(1)
        } else {
            "0" + envelope.senderNodeId.drop(1)
        }

        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.verifyAndDecode(
                encoded,
                otherSender,
                envelope.packetId,
                envelope.channelId
            )
        }
    }

    @Test
    fun differentPublicKeyCannotClaimExistingNodeId() {
        val firstEnvelope = SignedSosEnvelopeCodec.decode(signedEnvelope(keyPair()))
        val secondEnvelope = SignedSosEnvelopeCodec.decode(signedEnvelope(keyPair()))
        val forged = SignedSosEnvelopeCodec.encode(
            firstEnvelope.copy(encodedPublicKey = secondEnvelope.encodedPublicKey)
        )

        assertThrows(IllegalArgumentException::class.java) { verify(forged) }
    }

    @Test
    fun signatureCannotBeReusedWithAnotherPacketIdOrChannel() {
        val encoded = signedEnvelope(keyPair())
        val envelope = SignedSosEnvelopeCodec.decode(encoded)

        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.verifyAndDecode(
                encoded,
                envelope.senderNodeId,
                UUID.randomUUID(),
                envelope.channelId
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.verifyAndDecode(
                encoded,
                envelope.senderNodeId,
                envelope.packetId,
                if (envelope.channelId == 99) 98 else envelope.channelId + 1
            )
        }
    }

    @Test
    fun signatureCannotBeReusedForAnotherLocationTimestamp() {
        val encoded = signedEnvelope(keyPair())
        val envelope = SignedSosEnvelopeCodec.decode(encoded)
        val decodedPayload = SosLocationPayloadCodec.decode(envelope.encodedLocationPayload)
        val changedPayload = SosLocationPayloadCodec.encode(
            decodedPayload.copy(createdAtEpochMillis = decodedPayload.createdAtEpochMillis + 1)
        )
        val reusedSignature = SignedSosEnvelopeCodec.encode(
            envelope.copy(encodedLocationPayload = changedPayload)
        )

        assertFalse(runCatching { verify(reusedSignature) }.isSuccess)
    }

    @Test
    fun nonP256SigningCurveIsRejectedEvenWithValidSignature() {
        val nonP256Key = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp384r1"))
            generateKeyPair()
        }
        val encoded = signedEnvelope(nonP256Key)

        assertThrows(IllegalArgumentException::class.java) { verify(encoded) }
    }

    @Test
    fun malformedLengthAndUnsupportedVersionAreRejected() {
        val encoded = signedEnvelope(keyPair())
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.decode(encoded.copyOf(encoded.size - 1))
        }

        val unsupportedVersion = encoded.copyOf().also { it[4] = 2 }
        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.decode(unsupportedVersion)
        }
    }
}
