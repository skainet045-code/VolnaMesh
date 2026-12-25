package com.volnamesh.app.core.crypto

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Mac

/**
 * Derives separate encryption and routing keys from a closed-channel passphrase.
 *
 * The returned topic is an opaque identifier, not broker-side authorization:
 * public brokers may allow arbitrary clients to subscribe to any known topic.
 */
class ChannelKeyDeriver(
    private val iterations: Int = DEFAULT_ITERATIONS
) {
    init {
        require(iterations >= MIN_ITERATIONS)
    }

    /**
     * Derives a deterministic, publicly known key for an open channel.
     * This makes packets interoperable without a password, but provides NO confidentiality:
     * every client that knows the protocol can derive this key and decrypt the traffic.
     */
    fun deriveOpenChannel(channelId: Int): ChannelKeyMaterial {
        require(channelId in 1..99)
        val name = "open-$channelId"
        val suffix = channelId.toString().toByteArray(StandardCharsets.UTF_8)
        val encryptionBytes = sha256(OPEN_ENCRYPTION_PREFIX + suffix)
        val topicKey = sha256(OPEN_TOPIC_PREFIX + suffix)
        val salt = sha256(OPEN_SALT_PREFIX + suffix).copyOf(SALT_BYTES)
        return ChannelKeyMaterial(
            channelName = name,
            salt = salt,
            encryptionKey = SecretKeySpec(encryptionBytes, "AES"),
            topicKey = topicKey,
            topic = "volnamesh/v1/open/$channelId",
            isPublic = true
        )
    }

    fun derive(
        password: CharArray,
        salt: ByteArray,
        channelName: String
    ): ChannelKeyMaterial {
        require(password.size >= MIN_PASSWORD_CHARS) { "Channel passphrase is too short" }
        require(salt.size == SALT_BYTES) { "Channel salt must be 16 bytes" }
        require(channelName.isNotBlank()) { "Channel name is required" }

        val normalizedName = channelName.trim()
        val nameBytes = normalizedName.toByteArray(StandardCharsets.UTF_8)
        require(nameBytes.size <= MAX_CHANNEL_NAME_BYTES)

        val pbeSalt = ByteBuffer.allocate(PBE_SALT_PREFIX.size + salt.size + nameBytes.size)
            .put(PBE_SALT_PREFIX)
            .put(salt)
            .put(nameBytes)
            .array()
        val keySpec = PBEKeySpec(password, pbeSalt, iterations, MASTER_KEY_BITS)
        var master = ByteArray(0)
        var encryptionBytes = ByteArray(0)
        var topicKey = ByteArray(0)

        try {
            master = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(keySpec)
                .encoded
            encryptionBytes = hmacSha256(master, ENCRYPTION_LABEL)
            topicKey = hmacSha256(master, TOPIC_LABEL)
            val topicDigest = hmacSha256(topicKey, nameBytes)
            return ChannelKeyMaterial(
                channelName = normalizedName,
                salt = salt.copyOf(),
                encryptionKey = SecretKeySpec(encryptionBytes.copyOf(), "AES"),
                topicKey = topicKey.copyOf(),
                topic = TOPIC_PREFIX + topicDigest.toHex(),
                isPublic = false
            )
        } finally {
            keySpec.clearPassword()
            password.fill('\u0000')
            master.fill(0)
            encryptionBytes.fill(0)
            topicKey.fill(0)
            pbeSalt.fill(0)
        }
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    companion object {
        const val DEFAULT_ITERATIONS = 210_000
        const val MIN_ITERATIONS = 100_000
        const val MIN_PASSWORD_CHARS = 12
        const val SALT_BYTES = 16
        const val MAX_CHANNEL_NAME_BYTES = 128

        private val OPEN_ENCRYPTION_PREFIX = "volnamesh/v1/public-open/aes-gcm/".toByteArray(StandardCharsets.UTF_8)
        private val OPEN_TOPIC_PREFIX = "volnamesh/v1/public-open/topic/".toByteArray(StandardCharsets.UTF_8)
        private val OPEN_SALT_PREFIX = "volnamesh/v1/public-open/salt/".toByteArray(StandardCharsets.UTF_8)
        private val PBE_SALT_PREFIX = "volnamesh/v1/pbkdf2/".toByteArray(StandardCharsets.UTF_8)
        private val ENCRYPTION_LABEL = "volnamesh/v1/aes-gcm".toByteArray(StandardCharsets.UTF_8)
        private val TOPIC_LABEL = "volnamesh/v1/mqtt-topic".toByteArray(StandardCharsets.UTF_8)
        private const val MASTER_KEY_BITS = 256
        private const val TOPIC_PREFIX = "volnamesh/v1/ch/"
    }
}

data class ChannelKeyMaterial internal constructor(
    val channelName: String,
    val salt: ByteArray,
    val encryptionKey: SecretKey,
    val topicKey: ByteArray,
    val topic: String,
    val isPublic: Boolean = false
)
