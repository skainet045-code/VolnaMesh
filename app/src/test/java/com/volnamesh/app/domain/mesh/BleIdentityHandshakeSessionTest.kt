package com.volnamesh.app.domain.mesh

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleIdentityHandshakeSessionTest {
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
            ByteArray(32) { nonceByte }
        )
    }

    private fun signer(key: KeyPair): (ByteArray) -> ByteArray = { message ->
        Signature.getInstance("SHA256withECDSA").run {
            initSign(key.private)
            update(message)
            sign()
        }
    }

    private data class PairSessions(
        val initiator: BleIdentityHandshakeSession,
        val responder: BleIdentityHandshakeSession,
        val initiatorKey: KeyPair,
        val responderKey: KeyPair
    )

    private fun sessions(): PairSessions {
        val initiatorKey = keyPair()
        val responderKey = keyPair()
        return PairSessions(
            BleIdentityHandshakeSession(
                BleHandshakeRole.INITIATOR, hello(initiatorKey, 1),
                serviceUuid, 1_000L
            ),
            BleIdentityHandshakeSession(
                BleHandshakeRole.RESPONDER, hello(responderKey, 2),
                serviceUuid, 1_000L
            ),
            initiatorKey,
            responderKey
        )
    }

    @Test
    fun authenticatesOnlyAfterBothProofsAreAccepted() {
        val pair = sessions()
        assertTrue(pair.initiator.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(pair.responder.localHello), 1_100L
        ))
        assertTrue(pair.responder.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(pair.initiator.localHello), 1_100L
        ))
        assertFalse(pair.initiator.isAuthenticated)
        assertFalse(pair.responder.isAuthenticated)

        val initiatorProof = pair.initiator.createLocalProof(signer(pair.initiatorKey), 1_200L)
        val responderProof = pair.responder.createLocalProof(signer(pair.responderKey), 1_200L)
        assertNotNull(initiatorProof)
        assertNotNull(responderProof)
        assertTrue(pair.initiator.acceptPeerProof(responderProof!!, 1_300L))
        assertTrue(pair.responder.acceptPeerProof(initiatorProof!!, 1_300L))
        assertTrue(pair.initiator.isAuthenticated)
        assertTrue(pair.responder.isAuthenticated)
    }

    @Test
    fun rejectsSpoofedHelloAndCannotRetryAfterRejection() {
        val pair = sessions()
        val impostor = hello(keyPair(), 3).copy(
            fullNodeId = pair.responder.localHello.fullNodeId
        )
        assertFalse(pair.initiator.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(impostor), 1_100L
        ))
        assertEquals(BleIdentityHandshakeSession.State.REJECTED, pair.initiator.state)
        assertFalse(pair.initiator.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(pair.responder.localHello), 1_200L
        ))
    }

    @Test
    fun rejectsSameNodeAndSameNonce() {
        val pair = sessions()
        val sameNode = pair.initiator.localHello.copy(nonce = ByteArray(32) { 9 })
        assertFalse(pair.initiator.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(sameNode), 1_100L
        ))
        assertEquals(BleIdentityHandshakeSession.State.REJECTED, pair.initiator.state)

        val other = BleIdentityHandshakeSession(
            BleHandshakeRole.INITIATOR,
            pair.initiator.localHello,
            serviceUuid,
            1_000L
        )
        val sameNonceOtherKey = hello(keyPair(), 1)
        assertFalse(other.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(sameNonceOtherKey), 1_100L
        ))
    }

    @Test
    fun expiresAtBoundAndRejectsLateMessages() {
        val pair = sessions()
        assertFalse(pair.initiator.expireIfTimedOut(11_000L))
        assertTrue(pair.initiator.expireIfTimedOut(11_001L))
        assertEquals(BleIdentityHandshakeSession.State.EXPIRED, pair.initiator.state)
        assertFalse(pair.initiator.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(pair.responder.localHello), 11_002L
        ))
    }

    @Test
    fun doesNotAcceptWrongRoleOrProofBeforeHello() {
        val pair = sessions()
        val proof = BleIdentityHandshakeV2.encodeProof(
            BleIdentityProof(BleHandshakeRole.INITIATOR, byteArrayOf(1, 2, 3))
        )
        assertFalse(pair.initiator.acceptPeerProof(proof, 1_100L))
        assertEquals(BleIdentityHandshakeSession.State.REJECTED, pair.initiator.state)
    }

    @Test
    fun localProofCannotBeCreatedTwice() {
        val pair = sessions()
        assertTrue(pair.initiator.acceptPeerHello(
            BleIdentityHandshakeV2.encodeHello(pair.responder.localHello), 1_100L
        ))
        assertNotNull(pair.initiator.createLocalProof(signer(pair.initiatorKey), 1_200L))
        assertNull(pair.initiator.createLocalProof(signer(pair.initiatorKey), 1_300L))
    }
}
