package com.volnamesh.app.domain.mesh

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleIdentityHandshakeV2Test {
    private val serviceUuid = UUID.fromString("c6c4a1e0-5e0b-4c5a-9b91-2e3b2c7e4101")

    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private fun hello(key: KeyPair, nonceByte: Byte): BleIdentityHello {
        val publicKey = key.public.encoded
        return BleIdentityHello(
            NodeIdentityFingerprint.fullNodeIdForPublicKey(publicKey),
            publicKey,
            ByteArray(BleIdentityHello.NONCE_BYTES) { nonceByte }
        )
    }

    private fun proof(
        key: KeyPair,
        initiator: BleIdentityHello,
        responder: BleIdentityHello,
        role: BleHandshakeRole
    ): BleIdentityProof {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(key.private)
        signer.update(
            BleIdentityHandshakeV2.signingBytes(serviceUuid, initiator, responder, role)
        )
        return BleIdentityProof(role, signer.sign())
    }

    @Test
    fun roundTripsHelloAndRoleBoundMutualProofs() {
        val initiatorKey = keyPair()
        val responderKey = keyPair()
        val initiator = hello(initiatorKey, 1)
        val responder = hello(responderKey, 2)

        val decodedInitiator = BleIdentityHandshakeV2.decodeHello(
            BleIdentityHandshakeV2.encodeHello(initiator)
        )
        val decodedResponder = BleIdentityHandshakeV2.decodeHello(
            BleIdentityHandshakeV2.encodeHello(responder)
        )
        val initiatorProof = proof(
            initiatorKey, decodedInitiator, decodedResponder, BleHandshakeRole.INITIATOR
        )
        val responderProof = proof(
            responderKey, decodedInitiator, decodedResponder, BleHandshakeRole.RESPONDER
        )

        assertTrue(BleIdentityHandshakeV2.verifyHello(decodedInitiator))
        assertTrue(BleIdentityHandshakeV2.verifyHello(decodedResponder))
        assertTrue(BleIdentityHandshakeV2.verifyProof(
            initiatorProof, BleHandshakeRole.INITIATOR, serviceUuid,
            decodedInitiator, decodedResponder, initiatorKey.public.encoded
        ))
        assertTrue(BleIdentityHandshakeV2.verifyProof(
            responderProof, BleHandshakeRole.RESPONDER, serviceUuid,
            decodedInitiator, decodedResponder, responderKey.public.encoded
        ))
    }

    @Test
    fun rejectsWrongRoleWrongServiceUuidAndChangedNonce() {
        val initiatorKey = keyPair()
        val responderKey = keyPair()
        val initiator = hello(initiatorKey, 3)
        val responder = hello(responderKey, 4)
        val validProof = proof(
            initiatorKey, initiator, responder, BleHandshakeRole.INITIATOR
        )

        assertFalse(BleIdentityHandshakeV2.verifyProof(
            validProof, BleHandshakeRole.RESPONDER, serviceUuid,
            initiator, responder, initiatorKey.public.encoded
        ))
        assertFalse(BleIdentityHandshakeV2.verifyProof(
            validProof, BleHandshakeRole.INITIATOR, UUID.randomUUID(),
            initiator, responder, initiatorKey.public.encoded
        ))
        val replayContext = responder.copy(nonce = ByteArray(32) { 9 })
        assertFalse(BleIdentityHandshakeV2.verifyProof(
            validProof, BleHandshakeRole.INITIATOR, serviceUuid,
            initiator, replayContext, initiatorKey.public.encoded
        ))
    }

    @Test
    fun rejectsSpoofedIdentityAndWrongSigningKey() {
        val initiatorKey = keyPair()
        val responderKey = keyPair()
        val otherKey = keyPair()
        val initiator = hello(initiatorKey, 5)
        val responder = hello(responderKey, 6)
        val validProof = proof(
            initiatorKey, initiator, responder, BleHandshakeRole.INITIATOR
        )
        val spoofed = initiator.copy(fullNodeId = hello(otherKey, 7).fullNodeId)

        assertFalse(BleIdentityHandshakeV2.verifyHello(spoofed))
        assertFalse(BleIdentityHandshakeV2.verifyProof(
            validProof, BleHandshakeRole.INITIATOR, serviceUuid,
            initiator, responder, otherKey.public.encoded
        ))
    }

    @Test
    fun malformedHelloAndProofAreRejected() {
        val key = keyPair()
        val peerKey = keyPair()
        val hello = hello(key, 8)
        val peerHello = hello(peerKey, 9)
        val encodedHello = BleIdentityHandshakeV2.encodeHello(hello)
        val encodedProof = BleIdentityHandshakeV2.encodeProof(
            proof(key, hello, peerHello, BleHandshakeRole.INITIATOR)
        )
        assertFalse(runCatching {
            BleIdentityHandshakeV2.decodeHello(encodedHello.copyOf(encodedHello.size - 1))
        }.isSuccess)
        assertFalse(runCatching {
            BleIdentityHandshakeV2.decodeHello(encodedHello + byteArrayOf(0))
        }.isSuccess)
        assertFalse(runCatching {
            BleIdentityHandshakeV2.decodeProof(encodedProof.copyOf(encodedProof.size - 1))
        }.isSuccess)
        assertFalse(runCatching {
            BleIdentityHandshakeV2.decodeProof(encodedProof.copyOf().also { it[5] = 9 })
        }.isSuccess)
    }

    @Test
    fun freshRandomNoncesChangeTheSignedTranscript() {
        val random = SecureRandom()
        val key = keyPair()
        val firstNonce = ByteArray(32).also(random::nextBytes)
        val secondNonce = ByteArray(32).also(random::nextBytes)
        assertFalse(firstNonce.contentEquals(secondNonce))
        val first = hello(key, 0).copy(nonce = firstNonce)
        val second = hello(keyPair(), 1).copy(nonce = secondNonce)
        assertFalse(
            BleIdentityHandshakeV2.signingBytes(
                serviceUuid, first, second, BleHandshakeRole.INITIATOR
            ).contentEquals(
                BleIdentityHandshakeV2.signingBytes(
                    serviceUuid, first.copy(nonce = ByteArray(32)), second,
                    BleHandshakeRole.INITIATOR
                )
            )
        )
    }
}
