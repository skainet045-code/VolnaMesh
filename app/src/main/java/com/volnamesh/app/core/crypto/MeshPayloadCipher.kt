package com.volnamesh.app.core.crypto

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM payload protection. Key distribution is deliberately handled separately. */
class MeshPayloadCipher(
    private val secureRandom: SecureRandom = SecureRandom()
) {
    fun encrypt(plaintext: ByteArray, key: SecretKey, associatedData: ByteArray = byteArrayOf()): EncryptedPayload {
        require(plaintext.size <= MAX_PLAINTEXT_BYTES)
        val nonce = ByteArray(NONCE_BYTES).also(secureRandom::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        if (associatedData.isNotEmpty()) cipher.updateAAD(associatedData)
        return EncryptedPayload(nonce, cipher.doFinal(plaintext))
    }

    fun decrypt(payload: EncryptedPayload, key: SecretKey, associatedData: ByteArray = byteArrayOf()): ByteArray {
        require(payload.nonce.size == NONCE_BYTES)
        require(payload.ciphertext.size in TAG_BYTES..(MAX_PLAINTEXT_BYTES + TAG_BYTES))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, payload.nonce))
        if (associatedData.isNotEmpty()) cipher.updateAAD(associatedData)
        return cipher.doFinal(payload.ciphertext)
    }

    data class EncryptedPayload(val nonce: ByteArray, val ciphertext: ByteArray)

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
        private const val NONCE_BYTES = 12
        private const val MAX_PLAINTEXT_BYTES = 256 * 1024
    }
}
