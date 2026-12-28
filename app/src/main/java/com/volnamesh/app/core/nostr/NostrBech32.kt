package com.volnamesh.app.core.nostr

/**
 * NIP-19 Bech32 encoding for public and private Nostr keys.
 * Private-key encoding is exposed only for an explicit backup action.
 */
object NostrBech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val GENERATOR_A = 0x3b6a57b2
    private const val GENERATOR_B = 0x26508e6d
    private const val GENERATOR_C = 0x1ea119fa
    private const val GENERATOR_D = 0x3d4233dd
    private const val GENERATOR_E = 0x2a1462b3
    private const val BECH32_CONST = 1

    fun encodeNpub(publicKey32: ByteArray): String = encode("npub", publicKey32)
    fun encodeNsec(secretKey32: ByteArray): String = encode("nsec", secretKey32)

    fun decodeNpub(value: String): ByteArray = decode(value, "npub")
    fun decodeNsec(value: String): ByteArray = decode(value, "nsec")

    private fun encode(hrp: String, bytes: ByteArray): String {
        require(hrp == "npub" || hrp == "nsec") { "Unsupported NIP-19 key prefix" }
        require(bytes.size == 32) { "Nostr keys must contain exactly 32 bytes" }
        val data = convertBits(bytes.map { it.toInt() and 0xff }, 8, 5, true)
        val checksum = createChecksum(hrp, data)
        return hrp + "1" + (data + checksum).joinToString("") { CHARSET[it].toString() }
    }

    private fun decode(value: String, expectedHrp: String): ByteArray {
        require(value.length in 8..90) { "Invalid Bech32 length" }
        require(value == value.lowercase() || value == value.uppercase()) { "Mixed-case Bech32 is invalid" }
        val normalized = value.lowercase()
        val separator = normalized.lastIndexOf('1')
        require(separator in 1 until normalized.length - 6) { "Invalid Bech32 separator" }
        val hrp = normalized.substring(0, separator)
        require(hrp == expectedHrp) { "Expected $expectedHrp key" }
        val data = normalized.substring(separator + 1).map { char ->
            val index = CHARSET.indexOf(char)
            require(index >= 0) { "Invalid Bech32 character" }
            index
        }
        require(polymod(hrpExpand(hrp) + data) == BECH32_CONST) { "Invalid Bech32 checksum" }
        val payload = data.dropLast(6)
        val decoded = convertBits(payload, 5, 8, false)
        require(decoded.size == 32) { "Nostr keys must contain exactly 32 bytes" }
        return decoded.map { it.toByte() }.toByteArray()
    }

    private fun createChecksum(hrp: String, data: List<Int>): List<Int> {
        val values = hrpExpand(hrp) + data + List(6) { 0 }
        val mod = polymod(values) xor BECH32_CONST
        return (0 until 6).map { index ->
            (mod ushr (5 * (5 - index))) and 31
        }
    }

    private fun polymod(values: List<Int>): Int {
        var checksum = 1
        values.forEach { value ->
            val top = checksum ushr 25
            checksum = ((checksum and 0x1ffffff) shl 5) xor value
            if ((top and 1) != 0) checksum = checksum xor GENERATOR_A
            if ((top and 2) != 0) checksum = checksum xor GENERATOR_B
            if ((top and 4) != 0) checksum = checksum xor GENERATOR_C
            if ((top and 8) != 0) checksum = checksum xor GENERATOR_D
            if ((top and 16) != 0) checksum = checksum xor GENERATOR_E
        }
        return checksum
    }

    private fun hrpExpand(hrp: String): List<Int> =
        hrp.map { it.code ushr 5 } + listOf(0) + hrp.map { it.code and 31 }

    private fun convertBits(data: List<Int>, fromBits: Int, toBits: Int, pad: Boolean): List<Int> {
        var accumulator = 0
        var bits = 0
        val result = ArrayList<Int>()
        val maxValue = (1 shl toBits) - 1
        val maxAccumulator = (1 shl (fromBits + toBits - 1)) - 1
        data.forEach { value ->
            require(value >= 0 && (value ushr fromBits) == 0) { "Invalid Bech32 data value" }
            accumulator = ((accumulator shl fromBits) or value) and maxAccumulator
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                result += (accumulator ushr bits) and maxValue
            }
        }
        if (pad) {
            if (bits > 0) result += (accumulator shl (toBits - bits)) and maxValue
        } else {
            require(bits < fromBits) { "Invalid Bech32 padding" }
            require(((accumulator shl (toBits - bits)) and maxValue) == 0) { "Non-zero Bech32 padding" }
        }
        return result
    }
}
