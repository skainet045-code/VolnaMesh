package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.BleHandshakeRole
import com.volnamesh.app.domain.mesh.BleIdentityHandshakeSession
import com.volnamesh.app.domain.mesh.BleIdentityHandshakeV2
import com.volnamesh.app.domain.mesh.BleIdentityHello
import com.volnamesh.app.domain.mesh.NodeIdentityFingerprint
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleIdentityGattExchangeProtocolTest {
    private val serviceUuid =
        UUID.fromString("c6c4a1e0-5e0b-4c5a-9b91-2e3b2c7e4101")

    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private fun hello(key: KeyPair, nonce: Byte): BleIdentityHello {
        val publicKey = key.public.encoded
        return BleIdentityHello(
            fullNodeId = NodeIdentityFingerprint.fullNodeIdForPublicKey(publicKey),
            encodedPublicKey = publicKey,
            nonce = ByteArray(32) { nonce }
        )
    }

    private fun signer(key: KeyPair): (ByteArray) -> ByteArray = { message ->
        Signature.getInstance("SHA256withECDSA").run {
            initSign(key.private)
            update(message)
            sign()
        }
    }

    private fun transferAtMinimumMtu(
        value: ByteArray,
        transferId: Int
    ): ByteArray {
        val frames = BleIdentityFragmentCodec.fragment(value, mtu = 23, transferId = transferId)
        assertTrue(frames.all { it.size <= 20 })
        val receiver = BleIdentityFragmentReassembler()
        var complete: ByteArray? = null
        // Model the receiver seeing an out-of-order delivery, then a retry of
        // the first fragment. The protocol reassembles bytes, not GATT callbacks.
        frames.asReversed().forEachIndexed { index, frame ->
            complete = receiver.accept(frame) ?: complete
            if (index == 0) receiver.accept(frame) // identical retry is ignored
        }
        assertArrayEquals(value, complete)
        return requireNotNull(complete)
    }

    @Test
    fun fullMutualHandshakeSurvivesMtu23FragmentedHelloAndProofExchange() {
        val initiatorKey = keyPair()
        val responderKey = keyPair()
        val initiatorHello = hello(initiatorKey, 1)
        val responderHello = hello(responderKey, 2)

        val initiator = BleIdentityHandshakeSession(
            BleHandshakeRole.INITIATOR, initiatorHello, serviceUuid, 1_000L
        )
        val responder = BleIdentityHandshakeSession(
            BleHandshakeRole.RESPONDER, responderHello, serviceUuid, 1_000L
        )

        val receivedResponderHello = transferAtMinimumMtu(
            BleIdentityHandshakeV2.encodeHello(responderHello), 11
        )
        val receivedInitiatorHello = transferAtMinimumMtu(
            BleIdentityHandshakeV2.encodeHello(initiatorHello), 12
        )
        assertTrue(initiator.acceptPeerHello(receivedResponderHello, 1_100L))
        assertTrue(responder.acceptPeerHello(receivedInitiatorHello, 1_100L))
        assertFalse(initiator.isAuthenticated)
        assertFalse(responder.isAuthenticated)

        val initiatorProof = requireNotNull(
            initiator.createLocalProof(signer(initiatorKey), 1_200L)
        )
        val responderProof = requireNotNull(
            responder.createLocalProof(signer(responderKey), 1_200L)
        )
        val receivedResponderProof = transferAtMinimumMtu(responderProof, 13)
        val receivedInitiatorProof = transferAtMinimumMtu(initiatorProof, 14)

        assertTrue(initiator.acceptPeerProof(receivedResponderProof, 1_300L))
        assertTrue(responder.acceptPeerProof(receivedInitiatorProof, 1_300L))
        assertTrue(initiator.isAuthenticated)
        assertTrue(responder.isAuthenticated)
    }
}
