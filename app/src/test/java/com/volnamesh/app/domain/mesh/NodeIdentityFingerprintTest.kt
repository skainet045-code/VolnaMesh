package com.volnamesh.app.domain.mesh

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeIdentityFingerprintTest {
    private fun publicKey(): ByteArray =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair().public.encoded
        }

    @Test
    fun nodeIdIsStableForSamePublicKeyAndHasEightByteHexEncoding() {
        val key = publicKey()
        val first = NodeIdentityFingerprint.nodeIdForPublicKey(key)
        val second = NodeIdentityFingerprint.nodeIdForPublicKey(key.copyOf())

        assertEquals(first, second)
        assertTrue(first.matches(Regex("[a-f0-9]{16}")))
    }

    @Test
    fun differentDevicePublicKeysProduceDifferentNodeIds() {
        assertNotEquals(
            NodeIdentityFingerprint.nodeIdForPublicKey(publicKey()),
            NodeIdentityFingerprint.nodeIdForPublicKey(publicKey())
        )
    }

    @Test
    fun emptyPublicKeyIsRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NodeIdentityFingerprint.nodeIdForPublicKey(ByteArray(0))
        }
    }
}
