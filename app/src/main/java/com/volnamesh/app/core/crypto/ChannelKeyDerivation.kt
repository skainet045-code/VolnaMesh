package com.volnamesh.app.core.crypto

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Shared deterministic channel key derivation. A channel password must be a strong
 * passphrase: the deterministic channel salt allows independent devices to derive
 * the same key, but does not prevent offline guessing of weak passwords.
 */
object ChannelKeyDerivation {
    const val MIN_PASSPHRASE_LENGTH = 12
    const val PBKDF2_ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val KDF_DOMAIN = "volnamesh/channel-key/v1/"
    private const val TOPIC_DOMAIN = "volnamesh/mqtt-topic/v1/"

    fun derive(channelName: String, passphrase: CharArray): SecretKey {
        val normalizedName = normalizeChannelName(channelName)
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) {
            "Channel passphrase must contain at least $MIN_PASSPHRASE_LENGTH characters"
        }

        val salt = MessageDigest.getInstance("SHA-256")
            .digest((KDF_DOMAIN + normalizedName).toByteArray(StandardCharsets.UTF_8))
            .copyOf(SALT_BYTES)
        val spec = PBEKeySpec(passphrase.copyOf(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            val rawKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            SecretKeySpec(rawKey, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** Opaque deterministic topic suffix; not an authorization boundary. */
    fun topicId(channelName: String, key: SecretKey): String {
        val normalizedName = normalizeChannelName(channelName)
        val keyBytes = requireNotNull(key.encoded) { "Channel key must be exportable for HMAC" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        val digest = mac.doFinal((TOPIC_DOMAIN + normalizedName).toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            "%02x".format(Locale.ROOT, byte.toInt() and 0xff)
        }
    }

    fun normalizeChannelName(channelName: String): String {
        val normalized = channelName.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
        require(normalized.isNotEmpty()) { "Channel name must not be blank" }
        require(normalized.toByteArray(StandardCharsets.UTF_8).size <= 128) {
            "Channel name is too long"
        }
        return normalized
    }
}
