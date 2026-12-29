package com.volnamesh.app.core.nostr

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/** Nostr secp256k1 secret stored as AES-GCM ciphertext under an Android Keystore key. */
@Singleton
class NostrIdentityStore @Inject constructor(
    @ApplicationContext context: Context,
    private val nip44: NostrNip44,
    private val nip04: NostrNip04
) : LocalHistoryCipher {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @Synchronized
    fun publicKeyHex(): String = NostrSchnorr.publicKey(loadOrCreateSecret()).toHex()

    /** Public, shareable NIP-19 identifier. Safe to display in profile and QR. */
    @Synchronized
    fun publicKeyNpub(): String = NostrBech32.encodeNpub(NostrSchnorr.publicKey(loadOrCreateSecret()))

    /**
     * Explicit private-key backup operation. Never call from onboarding or normal UI.
     * The returned nsec must only be shown after a user-initiated backup confirmation.
     */
    @Synchronized
    fun exportPrivateKeyNsecForBackup(): String =
        NostrBech32.encodeNsec(loadOrCreateSecret())

    /**
     * Creates a portable, passphrase-encrypted backup. The Android Keystore key is
     * deliberately not exported; only the 32-byte Nostr secret is encrypted for transfer.
     * The caller must obtain explicit user confirmation before exposing the result.
     */
    @Synchronized
    fun createEncryptedBackup(passphrase: CharArray): String {
        require(passphrase.size >= MIN_BACKUP_PASSPHRASE_LENGTH) {
            "Backup passphrase must contain at least 12 characters"
        }
        val secret = loadOrCreateSecret()
        val salt = ByteArray(BACKUP_SALT_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveBackupKey(passphrase, salt),
            GCMParameterSpec(TAG_BITS, ByteArray(IV_BYTES).also(random::nextBytes))
        )
        val encrypted = cipher.iv + cipher.doFinal(secret)
        val payload = BACKUP_MAGIC + byteArrayOf(BACKUP_VERSION.toByte()) + salt + encrypted
        return BACKUP_PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    /**
     * Restores a previously exported backup atomically after AES-GCM authentication
     * and secp256k1 secret validation. Existing identity is unchanged on any failure.
     */
    @Synchronized
    fun restoreEncryptedBackup(backup: String, passphrase: CharArray) {
        require(passphrase.size >= MIN_BACKUP_PASSPHRASE_LENGTH) {
            "Backup passphrase must contain at least 12 characters"
        }
        require(backup.startsWith(BACKUP_PREFIX)) { "Unsupported backup format" }
        val packed = Base64.decode(backup.removePrefix(BACKUP_PREFIX), Base64.NO_WRAP)
        val headerSize = BACKUP_MAGIC.size + 1 + BACKUP_SALT_BYTES
        require(packed.size == headerSize + IV_BYTES + 32 + TAG_BYTES / 8) {
            "Backup data is incomplete or invalid"
        }
        require(packed.copyOfRange(0, BACKUP_MAGIC.size).contentEquals(BACKUP_MAGIC)) {
            "Invalid backup header"
        }
        require(packed[BACKUP_MAGIC.size].toInt() == BACKUP_VERSION) {
            "Unsupported backup version"
        }
        val saltStart = BACKUP_MAGIC.size + 1
        val salt = packed.copyOfRange(saltStart, saltStart + BACKUP_SALT_BYTES)
        val encrypted = packed.copyOfRange(saltStart + BACKUP_SALT_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            deriveBackupKey(passphrase, salt),
            GCMParameterSpec(TAG_BITS, encrypted.copyOfRange(0, IV_BYTES))
        )
        val secret = cipher.doFinal(encrypted.copyOfRange(IV_BYTES, encrypted.size))
        require(secret.size == 32) { "Invalid Nostr secret in backup" }
        NostrSchnorr.publicKey(secret)

        val localCipher = Cipher.getInstance(TRANSFORMATION)
        localCipher.init(Cipher.ENCRYPT_MODE, getOrCreateEncryptionKey())
        val locallyEncrypted = localCipher.iv + localCipher.doFinal(secret)
        check(
            preferences.edit()
                .putString(SECRET_KEY, Base64.encodeToString(locallyEncrypted, Base64.NO_WRAP))
                .commit()
        ) { "Unable to save restored Nostr identity" }
    }

    private fun deriveBackupKey(passphrase: CharArray, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(passphrase, salt, BACKUP_PBKDF2_ITERATIONS, 256)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            javax.crypto.spec.SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    @Synchronized
    fun signEventId(eventId32: ByteArray): ByteArray =
        NostrSchnorr.sign(eventId32, loadOrCreateSecret(), ByteArray(32).also(random::nextBytes))

    /** Encrypt a NIP-44 v2 payload for a peer's x-only public key. */
    @Synchronized
    fun encryptMessage(plaintext: String, peerPublicKeyHex: String): String {
        val peerPublicKey = peerPublicKeyHex.hexToBytes()
        require(peerPublicKey.size == 32) { "Peer public key must be 32-byte hex" }
        val conversationKey = nip44.conversationKey(loadOrCreateSecret(), peerPublicKey)
        return nip44.encrypt(plaintext, conversationKey)
    }

    /** Decrypt a NIP-44 v2 payload from a peer after validating its NIP-01 event. */
    @Synchronized
    fun decryptMessage(payload: String, peerPublicKeyHex: String): String {
        val peerPublicKey = peerPublicKeyHex.hexToBytes()
        require(peerPublicKey.size == 32) { "Peer public key must be 32-byte hex" }
        val conversationKey = nip44.conversationKey(loadOrCreateSecret(), peerPublicKey)
        return nip44.decrypt(payload, conversationKey)
    }

    /** Decrypt a legacy NIP-04 kind-4 payload. Use only after NIP-01 signature verification. */
    @Synchronized
    fun decryptLegacyMessage(payload: String, peerPublicKeyHex: String): String {
        val peerPublicKey = peerPublicKeyHex.hexToBytes()
        require(peerPublicKey.size == 32) { "Peer public key must be 32-byte hex" }
        return nip04.decrypt(payload, loadOrCreateSecret(), peerPublicKey)
    }

    /** Encrypt local chat history with a separate Android Keystore AES-GCM key. */
    @Synchronized
    override fun encryptLocalHistory(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateHistoryKey())
        val packed = cipher.iv + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    /** Decrypt one locally stored history item; authentication failures are propagated. */
    @Synchronized
    override fun decryptLocalHistory(payload: String): String {
        val packed = Base64.decode(payload, Base64.NO_WRAP)
        require(packed.size > IV_BYTES + TAG_BYTES / 8) { "Stored chat history item is truncated" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateHistoryKey(),
            GCMParameterSpec(TAG_BITS, packed.copyOfRange(0, IV_BYTES))
        )
        return cipher.doFinal(packed.copyOfRange(IV_BYTES, packed.size)).toString(Charsets.UTF_8)
    }

    private fun getOrCreateHistoryKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(HISTORY_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    HISTORY_KEY_ALIAS,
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

    private fun loadOrCreateSecret(): ByteArray {
        val encoded = preferences.getString(SECRET_KEY, null)
        if (encoded != null) {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > IV_BYTES + TAG_BYTES / 8) { "Stored Nostr secret is truncated" }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateEncryptionKey(),
                GCMParameterSpec(TAG_BITS, packed.copyOfRange(0, IV_BYTES))
            )
            return cipher.doFinal(packed.copyOfRange(IV_BYTES, packed.size)).also {
                require(it.size == 32)
                NostrSchnorr.publicKey(it)
            }
        }

        val secret = ByteArray(32)
        do {
            random.nextBytes(secret)
        } while (secret.all { it == 0.toByte() } || !isValidSecret(secret))

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateEncryptionKey())
        val encrypted = cipher.iv + cipher.doFinal(secret)
        check(preferences.edit().putString(SECRET_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "Unable to persist Nostr identity"
        }
        return secret
    }

    private fun isValidSecret(secret: ByteArray): Boolean =
        runCatching { NostrSchnorr.publicKey(secret); true }.getOrDefault(false)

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

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray {
        require(length == 64 && all { it in "0123456789abcdefABCDEF" }) { "Peer public key must be 32-byte hex" }
        return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    private companion object {
        const val PREFERENCES = "volnamesh_nostr_identity"
        const val SECRET_KEY = "encrypted_secp256k1_secret"
        const val KEY_ALIAS = "volnamesh_nostr_identity_aes_gcm_v1"
        const val HISTORY_KEY_ALIAS = "volnamesh_messenger_history_aes_gcm_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS
        const val BACKUP_PREFIX = "VOLNAMESH-KEY-BACKUP-V1:"
        const val BACKUP_VERSION = 1
        const val BACKUP_SALT_BYTES = 16
        const val BACKUP_PBKDF2_ITERATIONS = 310_000
        const val MIN_BACKUP_PASSPHRASE_LENGTH = 12
        val BACKUP_MAGIC = byteArrayOf(0x56, 0x4D, 0x42, 0x4B)
    }
}
