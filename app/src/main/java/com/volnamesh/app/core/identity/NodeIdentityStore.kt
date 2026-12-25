package com.volnamesh.app.core.identity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local anonymous node identity and encrypted profile storage.
 * The public node ID is an 8-byte random value; profile secrets are encrypted
 * with an Android Keystore AES-GCM key that is not exported from the device.
 */
class NodeIdentityStore(
    context: Context,
    private val secureRandom: SecureRandom = SecureRandom()
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun getOrCreateNodeId(): String {
        val existing = preferences.getString(KEY_NODE_ID, null)
        if (existing != null && NODE_ID_PATTERN.matches(existing)) return existing

        val bytes = ByteArray(NODE_ID_BYTES).also(secureRandom::nextBytes)
        val nodeId = bytes.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
        check(preferences.edit().putString(KEY_NODE_ID, nodeId).commit()) {
            "Unable to persist node identity"
        }
        return nodeId
    }

    @Synchronized
    fun encryptPrivateValue(name: String, clearText: String) {
        require(PROFILE_KEY_PATTERN.matches(name)) { "Invalid profile key" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateEncryptionKey())
        val encrypted = cipher.doFinal(clearText.toByteArray(StandardCharsets.UTF_8))
        val packed = cipher.iv + encrypted
        val encoded = Base64.encodeToString(packed, Base64.NO_WRAP)
        check(preferences.edit().putString(PROFILE_PREFIX + name, encoded).commit()) {
            "Unable to persist encrypted profile value"
        }
    }

    @Synchronized
    fun decryptPrivateValue(name: String): String? {
        require(PROFILE_KEY_PATTERN.matches(name)) { "Invalid profile key" }
        val encoded = preferences.getString(PROFILE_PREFIX + name, null) ?: return null
        val packed = try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (exception: IllegalArgumentException) {
            throw IllegalStateException("Stored profile value is malformed", exception)
        }
        require(packed.size >= GCM_NONCE_BYTES + GCM_TAG_BYTES) {
            "Stored profile value is truncated"
        }
        val nonce = packed.copyOfRange(0, GCM_NONCE_BYTES)
        val ciphertext = packed.copyOfRange(GCM_NONCE_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateEncryptionKey(),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    @Synchronized
    fun removePrivateValue(name: String) {
        require(PROFILE_KEY_PATTERN.matches(name)) { "Invalid profile key" }
        preferences.edit().remove(PROFILE_PREFIX + name).apply()
    }

    private fun getOrCreateEncryptionKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    companion object {
        private const val PREFERENCES_NAME = "volnamesh_identity"
        private const val KEY_NODE_ID = "node_id"
        private const val PROFILE_PREFIX = "encrypted_profile:"
        private const val KEY_ALIAS = "volnamesh_profile_aes_gcm_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NODE_ID_BYTES = 8
        private const val GCM_NONCE_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private val NODE_ID_PATTERN = Regex("[a-f0-9]{16}")
        private val PROFILE_KEY_PATTERN = Regex("[A-Za-z0-9_.-]{1,64}")
    }
}
