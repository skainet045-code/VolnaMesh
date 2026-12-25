package com.volnamesh.app.data.identity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Persistent anonymous 64-bit node id, encrypted at rest with an Android Keystore AES key. */
class NodeIdentityStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun getOrCreateNodeId(): String {
        val encrypted = preferences.getString(KEY_CIPHERTEXT, null)
        val nonce = preferences.getString(KEY_NONCE, null)
        if (encrypted != null && nonce != null) {
            val plaintext = decrypt(
                Base64.decode(encrypted, Base64.NO_WRAP),
                Base64.decode(nonce, Base64.NO_WRAP)
            )
            require(plaintext.size == NODE_ID_BYTES) { "Stored node identity has invalid length" }
            return plaintext.toHex()
        }

        val rawId = ByteArray(NODE_ID_BYTES).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(rawId)
        val editor = preferences.edit()
            .putString(KEY_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString(KEY_NONCE, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        check(editor.commit()) { "Unable to persist node identity" }
        return rawId.toHex()
    }

    private fun decrypt(ciphertext: ByteArray, nonce: ByteArray): ByteArray {
        require(nonce.size == GCM_NONCE_BYTES) { "Invalid node identity nonce" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        private const val PREFERENCES_NAME = "volnamesh_identity"
        private const val KEY_CIPHERTEXT = "node_id_ciphertext"
        private const val KEY_NONCE = "node_id_nonce"
        private const val KEY_ALIAS = "com.volnamesh.app.node_identity"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NODE_ID_BYTES = 8
        private const val GCM_NONCE_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
