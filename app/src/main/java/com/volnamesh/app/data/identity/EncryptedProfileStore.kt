package com.volnamesh.app.data.identity

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stable anonymous node identity plus encrypted local callsign/channel secrets. */
class EncryptedProfileStore(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadOrCreate(callsign: String = DEFAULT_CALLSIGN): NodeProfile {
        val existing = readState()
        if (existing != null) return existing.profile.copy(senderId = existing.profile.senderId.copyOf())
        val profile = NodeProfile(
            senderId = ByteArray(SENDER_ID_BYTES).also(SecureRandom()::nextBytes),
            callsign = callsign.trim().ifBlank { DEFAULT_CALLSIGN }
        )
        writeState(StoreState(profile, emptyMap()))
        return profile.copy(senderId = profile.senderId.copyOf())
    }

    @Synchronized
    fun updateCallsign(callsign: String): NodeProfile {
        val state = readState() ?: StoreState(
            NodeProfile(ByteArray(SENDER_ID_BYTES).also(SecureRandom()::nextBytes), DEFAULT_CALLSIGN),
            emptyMap()
        )
        val normalized = callsign.trim()
        require(normalized.isNotBlank())
        require(normalized.toByteArray(StandardCharsets.UTF_8).size <= MAX_CALLSIGN_BYTES)
        val profile = state.profile.copy(callsign = normalized)
        writeState(state.copy(profile = profile))
        return profile.copy(senderId = profile.senderId.copyOf())
    }

    /** Channel passphrases are only stored inside the single Keystore-encrypted blob. */
    @Synchronized
    fun saveChannelPassword(channelId: Int, password: CharArray) {
        require(channelId in 1..99)
        require(password.size >= MIN_PASSWORD_CHARS)
        val state = readState() ?: StoreState(
            NodeProfile(ByteArray(SENDER_ID_BYTES).also(SecureRandom()::nextBytes), DEFAULT_CALLSIGN),
            emptyMap()
        )
        val encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password))
        val bytes = ByteArray(encoded.remaining()).also(encoded::get)
        password.fill('\u0000')
        val updated = state.secrets.toMutableMap()
        updated[channelSecretName(channelId)] = bytes
        writeState(state.copy(secrets = updated))
        bytes.fill(0)
    }

    @Synchronized
    fun loadChannelPassword(channelId: Int): CharArray? {
        require(channelId in 1..99)
        val state = readState() ?: return null
        val bytes = state.secrets[channelSecretName(channelId)] ?: return null
        val decoded = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes))
        return CharArray(decoded.remaining()).also(decoded::get)
    }

    @Synchronized
    fun deleteChannelPassword(channelId: Int) {
        require(channelId in 1..99)
        val state = readState() ?: return
        val updated = state.secrets.toMutableMap()
        updated.remove(channelSecretName(channelId))?.fill(0)
        writeState(state.copy(secrets = updated))
    }

    private fun readState(): StoreState? {
        val encoded = preferences.getString(ENCRYPTED_STATE_KEY, null) ?: return null
        val blob = Base64.decode(encoded, Base64.NO_WRAP)
        require(blob.size in (NONCE_BYTES + TAG_BYTES)..MAX_ENCRYPTED_BLOB_BYTES)
        val iv = blob.copyOfRange(0, NONCE_BYTES)
        val encrypted = blob.copyOfRange(NONCE_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val plaintext = cipher.doFinal(encrypted)
        return decodeState(plaintext).also { plaintext.fill(0) }
    }

    private fun writeState(state: StoreState) {
        val plaintext = encodeState(state)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(plaintext)
        val blob = cipher.iv + encrypted
        require(blob.size <= MAX_ENCRYPTED_BLOB_BYTES)
        val saved = preferences.edit()
            .putString(ENCRYPTED_STATE_KEY, Base64.encodeToString(blob, Base64.NO_WRAP))
            .commit()
        plaintext.fill(0)
        blob.fill(0)
        require(saved) { "Unable to persist encrypted profile" }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE).run {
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

    private fun encodeState(state: StoreState): ByteArray =
        ByteArrayOutputStream().use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(STORE_MAGIC)
                data.writeByte(STORE_VERSION)
                data.write(state.profile.senderId)
                val callsign = state.profile.callsign.toByteArray(StandardCharsets.UTF_8)
                require(callsign.size in 1..MAX_CALLSIGN_BYTES)
                data.writeByte(callsign.size)
                data.write(callsign)
                require(state.secrets.size <= MAX_SECRETS)
                data.writeByte(state.secrets.size)
                state.secrets.toSortedMap().forEach { (name, value) ->
                    val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
                    require(nameBytes.size in 1..MAX_SECRET_NAME_BYTES)
                    require(value.size in 1..MAX_SECRET_VALUE_BYTES)
                    data.writeByte(nameBytes.size)
                    data.write(nameBytes)
                    data.writeInt(value.size)
                    data.write(value)
                }
            }
            output.toByteArray()
        }

    private fun decodeState(bytes: ByteArray): StoreState {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        require(input.readInt() == STORE_MAGIC)
        require(input.readUnsignedByte() == STORE_VERSION)
        val senderId = ByteArray(SENDER_ID_BYTES).also(input::readFully)
        val callsignLength = input.readUnsignedByte()
        require(callsignLength in 1..MAX_CALLSIGN_BYTES)
        val callsignBytes = ByteArray(callsignLength).also(input::readFully)
        val callsign = StandardCharsets.UTF_8.newDecoder()
            .decode(java.nio.ByteBuffer.wrap(callsignBytes)).toString()
        val secretCount = input.readUnsignedByte()
        require(secretCount <= MAX_SECRETS)
        val secrets = linkedMapOf<String, ByteArray>()
        repeat(secretCount) {
            val nameLength = input.readUnsignedByte()
            require(nameLength in 1..MAX_SECRET_NAME_BYTES)
            val nameBytes = ByteArray(nameLength).also(input::readFully)
            val name = StandardCharsets.UTF_8.newDecoder()
                .decode(java.nio.ByteBuffer.wrap(nameBytes)).toString()
            val valueLength = input.readInt()
            require(valueLength in 1..MAX_SECRET_VALUE_BYTES)
            val value = ByteArray(valueLength).also(input::readFully)
            require(secrets.put(name, value) == null)
        }
        require(input.available() == 0) { "Trailing encrypted profile bytes" }
        return StoreState(NodeProfile(senderId, callsign), secrets)
    }

    private fun channelSecretName(channelId: Int) = "channel-password-$channelId"

    private data class StoreState(val profile: NodeProfile, val secrets: Map<String, ByteArray>)

    companion object {
        const val SENDER_ID_BYTES = 8
        private const val PREFERENCES_NAME = "volnamesh_encrypted_profile"
        private const val ENCRYPTED_STATE_KEY = "profile_ciphertext"
        private const val KEY_ALIAS = "volnamesh.profile.aesgcm.v1"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
        private const val STORE_MAGIC = 0x564D5052 // VMPR
        private const val STORE_VERSION = 1
        private const val DEFAULT_CALLSIGN = "Волна"
        private const val MIN_PASSWORD_CHARS = 12
        private const val MAX_CALLSIGN_BYTES = 64
        private const val MAX_SECRET_NAME_BYTES = 64
        private const val MAX_SECRET_VALUE_BYTES = 1024
        private const val MAX_SECRETS = 99
        private const val MAX_ENCRYPTED_BLOB_BYTES = 32 * 1024
        private val AAD = "com.volnamesh.app/profile/v1".toByteArray(StandardCharsets.UTF_8)
    }
}

data class NodeProfile(
    val senderId: ByteArray,
    val callsign: String
) {
    init {
        require(senderId.size == EncryptedProfileStore.SENDER_ID_BYTES)
        require(callsign.isNotBlank())
    }

    fun senderIdHex(): String = senderId.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
