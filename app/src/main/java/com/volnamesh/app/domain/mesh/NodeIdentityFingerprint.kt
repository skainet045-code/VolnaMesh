package com.volnamesh.app.domain.mesh

import java.security.MessageDigest

/** Stable 64-bit node ID derived from an encoded device public key. */
object NodeIdentityFingerprint {
    fun nodeIdForPublicKey(encodedPublicKey: ByteArray): String {
        require(encodedPublicKey.isNotEmpty()) { "Public key must not be empty" }
        val digest = MessageDigest.getInstance("SHA-256").digest(encodedPublicKey)
        return digest.take(8).joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
    }
}
