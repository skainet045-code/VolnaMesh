package com.volnamesh.app.domain.mesh

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignedSosEnvelopeCodecTest {
    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }

    private fun signedEnvelope(
        keyPair: KeyPair,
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
        signer.update(SignedSosEnvelopeCodec.signingBytes(nodeId, payload))
        return SignedSosEnvelopeCodec.encode(
            SignedSosEnvelope(
                senderNodeId = nodeId,
                encodedPublicKey = publicKey,
                encodedLocationPayload = payload,
                signature = signer.sign()
            )
        )
    }

    @Test
    fun validDeviceSignatureAndPublicKeyFingerprintAreAccepted() {
        val encoded = signedEnvelope(keyPair())
        val envelope = SignedSosEnvelopeCodec.decode(encoded)

        val decoded = SignedSosEnvelopeCodec.verifyAndDecode(encoded, envelope.senderNodeId)

        assertEquals(50.8503, decoded.latitude, 0.000001)
        assertEquals(4.3517, decoded.longitude, 0.000001)
        assertEquals(8f, decoded.accuracyMeters)
    }

    @Test
    fun changedLocationPayloadInvalidatesSignature() {
        val original = signedEnvelope(keyPair())
        val envelope = SignedSosEnvelopeCodec.decode(original)
        val tamperedPayload = envelope.encodedLocationPayload.copyOf().also {
            it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
        }
        val tampered = SignedSosEnvelopeCodec.encode(envelope.copy(
            encodedLocationPayload = tamperedPayload
        ))

        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.verifyAndDecode(tampered, envelope.senderNodeId)
        }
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
            SignedSosEnvelopeCodec.verifyAndDecode(encoded, otherSender)
        }
    }

    @Test
    fun differentPublicKeyCannotClaimExistingNodeId() {
        val first = signedEnvelope(keyPair())
        val firstEnvelope = SignedSosEnvelopeCodec.decode(first)
        val secondEnvelope = SignedSosEnvelopeCodec.decode(signedEnvelope(keyPair()))
        val forged = SignedSosEnvelopeCodec.encode(firstEnvelope.copy(
            encodedPublicKey = secondEnvelope.encodedPublicKey
        ))

        assertThrows(IllegalArgumentException::class.java) {
            SignedSosEnvelopeCodec.verifyAndDecode(forged, firstEnvelope.senderNodeId)
        }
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

    @Test
    fun signatureCannotBeReusedForAnotherLocationTimestamp() {
        val keyPair = keyPair()
        val encoded = signedEnvelope(keyPair)
        val envelope = SignedSosEnvelopeCodec.decode(encoded)
        val decodedPayload = SosLocationPayloadCodec.decode(envelope.encodedLocationPayload)
        val changedPayload = SosLocationPayloadCodec.encode(
            decodedPayload.copy(createdAtEpochMillis = decodedPayload.createdAtEpochMillis + 1)
        )
        val reusedSignature = SignedSosEnvelopeCodec.encode(envelope.copy(
            encodedLocationPayload = changedPayload
        ))

        assertFalse(
            runCatching {
                SignedSosEnvelopeCodec.verifyAndDecode(reusedSignature, envelope.senderNodeId)
            }.isSuccess
        )
    }
}
