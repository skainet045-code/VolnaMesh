package com.volnamesh.app.core.crypto

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the complete MeshPacket for transit through an untrusted MQTT broker.
 * Routing topic and envelope metadata are not a substitute for broker ACLs.
 */
object MqttPacketEnvelope {
    private const val MAGIC = 0x564D5145 // VMQE
    private const val VERSION = 1
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val MAX_PLAINTEXT_BYTES = 300 * 1024
    private const val MAX_ENVELOPE_BYTES = MAX_PLAINTEXT_BYTES + NONCE_BYTES + TAG_BYTES + 9
    private val secureRandom = SecureRandom()

    fun seal(packet: MeshPacket, material: ChannelKeyMaterial): ByteArray {
        val plaintext = MeshPacketCodec.encode(packet)
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) { "Mesh packet is too large for MQTT" }
        val nonce = ByteArray(NONCE_BYTES).also(secureRandom::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, material.encryptionKey, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData(material.topic))
        val encrypted = cipher.doFinal(plaintext)

        return ByteArrayOutputStream(4 + 1 + NONCE_BYTES + 4 + encrypted.size).use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(MAGIC)
                data.writeByte(VERSION)
                data.write(nonce)
                data.writeInt(encrypted.size)
                data.write(encrypted)
            }
            output.toByteArray()
        }.also { require(it.size <= MAX_ENVELOPE_BYTES) }
    }

    fun open(envelope: ByteArray, material: ChannelKeyMaterial): MeshPacket {
        require(envelope.size in MIN_ENVELOPE_BYTES..MAX_ENVELOPE_BYTES) {
            "Invalid MQTT envelope size"
        }
        val input = DataInputStream(ByteArrayInputStream(envelope))
        try {
            require(input.readInt() == MAGIC) { "Invalid MQTT envelope magic" }
            require(input.readUnsignedByte() == VERSION) { "Unsupported MQTT envelope version" }
            val nonce = ByteArray(NONCE_BYTES).also(input::readFully)
            val encryptedSize = input.readInt()
            require(encryptedSize in TAG_BYTES..(MAX_PLAINTEXT_BYTES + TAG_BYTES))
            require(encryptedSize == input.available()) { "MQTT envelope length mismatch" }
            val encrypted = ByteArray(encryptedSize).also(input::readFully)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, material.encryptionKey, GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(associatedData(material.topic))
            val plaintext = cipher.doFinal(encrypted)
            require(plaintext.size <= MAX_PLAINTEXT_BYTES)
            return MeshPacketCodec.decode(plaintext)
        } catch (e: EOFException) {
            throw IllegalArgumentException("Truncated MQTT envelope", e)
        }
    }

    private fun associatedData(topic: String): ByteArray =
        ("volnamesh/mqtt/envelope/v1\u0000" + topic).toByteArray(StandardCharsets.UTF_8)

    private const val MIN_ENVELOPE_BYTES = 4 + 1 + NONCE_BYTES + 4 + TAG_BYTES
}
