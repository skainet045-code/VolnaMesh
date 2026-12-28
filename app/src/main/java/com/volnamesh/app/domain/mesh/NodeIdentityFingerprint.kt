package com.volnamesh.app.domain.mesh

import java.security.MessageDigest

/**
 * Key-derived node identifiers.
 *
 * The current MeshPacket v1 identity remains 64-bit for wire compatibility.
 * The v2 canonical identity is 128-bit; its 64-bit prefix is only a BLE
 * discovery hint and must never be used as an authenticated peer identity.
 */
object NodeIdentityFingerprint {
    fun fullNodeIdForPublicKey(encodedPublicKey: ByteArray): String {
        require(encodedPublicKey.isNotEmpty()) { "Public key must not be empty" }
        val digest = MessageDigest.getInstance("SHA-256").digest(encodedPublicKey)
        return digest.take(FULL_NODE_ID_BYTES).toLowerHex()
    }

    /**
     * Returns the compact 64-bit BLE discovery hint for a canonical v2 ID.
     * This value is deliberately not collision-safe and is not an identity proof.
     */
    fun bleDiscoveryHintForFullNodeId(fullNodeId: String): String {
        require(fullNodeId.matches(FULL_NODE_ID_PATTERN)) {
            "Full node ID must be 128-bit lowercase hexadecimal"
        }
        return fullNodeId.take(BLE_DISCOVERY_HINT_HEX_CHARS)
    }

    /**
     * Legacy MeshPacket v1 ID. Kept byte-compatible with the historical derivation.
     */
    fun nodeIdForPublicKey(encodedPublicKey: ByteArray): String {
        require(encodedPublicKey.isNotEmpty()) { "Public key must not be empty" }
        val digest = MessageDigest.getInstance("SHA-256").digest(encodedPublicKey)
        return digest.take(LEGACY_NODE_ID_BYTES).toLowerHex()
    }

    private fun List<Byte>.toLowerHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private const val FULL_NODE_ID_BYTES = 16
    private const val LEGACY_NODE_ID_BYTES = 8
    private const val BLE_DISCOVERY_HINT_HEX_CHARS = 16
    private val FULL_NODE_ID_PATTERN = Regex("[a-f0-9]{32}")
}
