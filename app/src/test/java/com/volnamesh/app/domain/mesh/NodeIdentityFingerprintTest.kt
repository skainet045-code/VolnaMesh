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
    fun fullNodeIdUses128BitsAndBleHintIsIts64BitPrefix() {
        val key = publicKey()
        val fullId = NodeIdentityFingerprint.fullNodeIdForPublicKey(key)
        val hint = NodeIdentityFingerprint.bleDiscoveryHintForFullNodeId(fullId)

        assertTrue(fullId.matches(Regex("[a-f0-9]{32}")))
        assertEquals(16, hint.length)
        assertEquals(fullId.take(16), hint)
    }

    @Test
    fun fullNodeIdIsStableAndDistinctFromLegacyV1Id() {
        val key = publicKey()
        val fullId = NodeIdentityFingerprint.fullNodeIdForPublicKey(key)
        assertEquals(fullId, NodeIdentityFingerprint.fullNodeIdForPublicKey(key.copyOf()))
        assertEquals(
            NodeIdentityFingerprint.nodeIdForPublicKey(key),
            NodeIdentityFingerprint.bleDiscoveryHintForFullNodeId(fullId)
        )
        assertNotEquals(16, fullId.length)
    }

    @Test
    fun malformedFullNodeIdCannotProduceBleHint() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NodeIdentityFingerprint.bleDiscoveryHintForFullNodeId("1234")
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NodeIdentityFingerprint.bleDiscoveryHintForFullNodeId("ABCDEF0123456789ABCDEF0123456789")
        }
    }

    @Test
    fun emptyPublicKeyIsRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NodeIdentityFingerprint.nodeIdForPublicKey(ByteArray(0))
        }
    }
}
