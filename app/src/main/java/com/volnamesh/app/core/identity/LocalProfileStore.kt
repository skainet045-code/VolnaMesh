package com.volnamesh.app.core.identity

import android.content.Context
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local call-sign and closed-channel password storage.
 *
 * Preference values contain only IV + AES-GCM ciphertext. The AES key is held
 * by Android Keystore and is not exportable from the app process.
 */
class LocalProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun saveNickname(nickname: String) {
        val normalized = NicknamePolicy.normalize(nickname)
            ?: throw IllegalArgumentException("Ник должен содержать 2–24 буквы, цифры, _ или -")
        savePrivateValue(NICKNAME_KEY, normalized)
    }

    fun nickname(): String? = readPrivateValue(NICKNAME_KEY)

    fun saveCallSign(callSign: String) {
        val normalized = callSign.trim()
        require(normalized.length in 1..MAX_CALL_SIGN_LENGTH) { "Call sign must be 1–32 characters" }
        require(normalized.all { it.isLetterOrDigit() || it in " -_" }) {
            "Call sign contains unsupported characters"
        }
        savePrivateValue(CALL_SIGN_KEY, normalized)
    }

    fun callSign(): String? = readPrivateValue(CALL_SIGN_KEY)

    fun saveChannelPassword(channelId: Int, passphrase: CharArray) {
        require(channelId in MIN_CLOSED_CHANNEL_ID..MAX_CHANNEL_ID) {
            "Closed channel ID must be in 2..99"
        }
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH) {
            "Channel password must contain at least 12 and at most 128 characters"
        }
        val copy = passphrase.concatToString()
        try {
            savePrivateValue(channelPasswordKey(channelId), copy)
        } finally {
            passphrase.fill('\u0000')
        }
    }

    fun channelPassword(channelId: Int): CharArray? {
        require(channelId in MIN_CLOSED_CHANNEL_ID..MAX_CHANNEL_ID)
        return readPrivateValue(channelPasswordKey(channelId))?.toCharArray()
    }

    fun removeChannelPassword(channelId: Int) {
        require(channelId in MIN_CLOSED_CHANNEL_ID..MAX_CHANNEL_ID)
        preferences.edit().remove(channelPasswordKey(channelId)).apply()
    }

    private fun savePrivateValue(preferenceKey: String, plaintext: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(preferenceKey.toByteArray(StandardCharsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val stored = cipher.iv + ciphertext
        preferences.edit()
            .putString(preferenceKey, Base64.encodeToString(stored, Base64.NO_WRAP))
            .apply()
    }

    private fun readPrivateValue(preferenceKey: String): String? {
        val encoded = preferences.getString(preferenceKey, null) ?: return null
        return runCatching {
            val stored = Base64.decode(encoded, Base64.NO_WRAP)
            require(stored.size > IV_BYTES + GCM_TAG_BYTES / 8)

            val iv = stored.copyOfRange(0, IV_BYTES)
            val ciphertext = stored.copyOfRange(IV_BYTES, stored.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            cipher.updateAAD(preferenceKey.toByteArray(StandardCharsets.UTF_8))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun channelPasswordKey(channelId: Int): String = "channel_password_$channelId"

    companion object {
        private const val PREFERENCES_NAME = "volnamesh_private_profile"
        private const val KEY_ALIAS = "volnamesh_profile_aes_gcm_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val CALL_SIGN_KEY = "call_sign"
        private const val NICKNAME_KEY = "messenger_nickname"
        private const val MIN_CLOSED_CHANNEL_ID = 2
        private const val MAX_CHANNEL_ID = 99
        private const val MAX_CALL_SIGN_LENGTH = 32
        private const val MIN_PASSPHRASE_LENGTH = 12
        private const val MAX_PASSPHRASE_LENGTH = 128
        private const val IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 128
    }
}
