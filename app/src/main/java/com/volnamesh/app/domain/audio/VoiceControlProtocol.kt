package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class VoiceControlType(val wireValue: Int) {
    CAPABILITY_REQUEST(1),
    CAPABILITY_ACK(2),
    QUALITY_REPORT(3);

    companion object {
        fun fromWire(value: Int): VoiceControlType =
            entries.firstOrNull { it.wireValue == value }
                ?: throw IllegalArgumentException("Unknown voice control type")
    }
}

/**
 * Authenticated by the enclosing AES-GCM MeshPacket (senderId/channelId).
 * The inner channel/session/expiry fields prevent stale acknowledgements from
 * accidentally authorizing a later voice session.
 */
data class VoiceControlMessage(
    val type: VoiceControlType,
    val channelId: Int,
    val sessionId: Long,
    val issuedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val supportsAdpcm: Boolean = true,
    val supportsOpus48Khz: Boolean = false,
    val lossPercent: Int = 0,
    val jitterMillis: Int = 0,
    val roundTripMillis: Int = 0,
    val fecRecoveries: Int = 0,
    val plcFrames: Int = 0,
    val decodeErrors: Int = 0
) {
    init {
        require(channelId in 1..99)
        require(sessionId > 0)
        require(issuedAtEpochMillis > 0)
        require(expiresAtEpochMillis > issuedAtEpochMillis)
        require(expiresAtEpochMillis - issuedAtEpochMillis <= MAX_LIFETIME_MS)
        require(supportsAdpcm || supportsOpus48Khz)
        require(lossPercent in 0..100)
        require(jitterMillis in 0..MAX_METRIC_MS)
        require(roundTripMillis in 0..MAX_METRIC_MS)
        require(fecRecoveries in 0..MAX_COUNTER)
        require(plcFrames in 0..MAX_COUNTER)
        require(decodeErrors in 0..MAX_COUNTER)
        when (type) {
            VoiceControlType.CAPABILITY_REQUEST, VoiceControlType.CAPABILITY_ACK -> {
                require(
                    lossPercent == 0 && jitterMillis == 0 && roundTripMillis == 0 &&
                        fecRecoveries == 0 && plcFrames == 0 && decodeErrors == 0
                )
            }
            VoiceControlType.QUALITY_REPORT -> Unit
        }
    }

    fun isValidAt(nowEpochMillis: Long): Boolean =
        nowEpochMillis in issuedAtEpochMillis..expiresAtEpochMillis

    companion object {
        const val MAX_LIFETIME_MS = 60_000L
        const val MAX_METRIC_MS = 60_000
        const val MAX_COUNTER = 65_535
    }
}

object VoiceControlMessageCodec {
    private const val MAGIC = 0x5643544c // VCTL
    private const val VERSION = 1
    const val ENCODED_BYTES = 41

    fun encode(message: VoiceControlMessage): ByteArray {
        val flags = (if (message.supportsAdpcm) 1 else 0) or
            (if (message.supportsOpus48Khz) 2 else 0)
        return ByteBuffer.allocate(ENCODED_BYTES).order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .put(VERSION.toByte())
            .put(message.type.wireValue.toByte())
            .put(message.channelId.toByte())
            .put(flags.toByte())
            .putLong(message.sessionId)
            .putLong(message.issuedAtEpochMillis)
            .putInt(message.expiresAtEpochMillis.let { (it - message.issuedAtEpochMillis).toInt() })
            .put(message.lossPercent.toByte())
            .putShort(message.jitterMillis.toShort())
            .putShort(message.roundTripMillis.toShort())
            .putShort(message.fecRecoveries.toShort())
            .putShort(message.plcFrames.toShort())
            .putShort(message.decodeErrors.toShort())
            .putShort(0) // reserved; must remain zero in version 1
            .array()
    }

    fun decode(bytes: ByteArray): VoiceControlMessage {
        require(bytes.size == ENCODED_BYTES) { "Invalid voice control message size" }
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(input.int == MAGIC) { "Invalid voice control message magic" }
        require((input.get().toInt() and 0xff) == VERSION) { "Unsupported voice control version" }
        val type = VoiceControlType.fromWire(input.get().toInt() and 0xff)
        val channel = input.get().toInt() and 0xff
        val flags = input.get().toInt() and 0xff
        require(flags and 0xfc == 0) { "Unknown voice capability flags" }
        val session = input.long
        val issued = input.long
        val lifetime = input.int
        val loss = input.get().toInt() and 0xff
        val jitter = input.short.toInt() and 0xffff
        val rtt = input.short.toInt() and 0xffff
        val fec = input.short.toInt() and 0xffff
        val plc = input.short.toInt() and 0xffff
        val decodeErrors = input.short.toInt() and 0xffff
        require(input.short.toInt() == 0) { "Unknown voice control reserved bits" }
        require(lifetime in 1..VoiceControlMessage.MAX_LIFETIME_MS.toInt())
        return VoiceControlMessage(
            type = type,
            channelId = channel,
            sessionId = session,
            issuedAtEpochMillis = issued,
            expiresAtEpochMillis = issued + lifetime,
            supportsAdpcm = flags and 1 != 0,
            supportsOpus48Khz = flags and 2 != 0,
            lossPercent = loss,
            jitterMillis = jitter,
            roundTripMillis = rtt,
            fecRecoveries = fec,
            plcFrames = plc,
            decodeErrors = decodeErrors
        )
    }
}

/**
 * Session-scoped all-receiver acknowledgement ledger. The caller must supply
 * a complete intended-recipient roster; an empty or incomplete roster can never
 * authorize Opus. Sender IDs come from authenticated MeshPacket headers.
 */
class VoiceNegotiationLedger {
    private var channelId: Int? = null
    private var sessionId: Long? = null
    private var expiresAtEpochMillis: Long = 0
    private var intendedPeers: Set<String> = emptySet()
    private var acknowledgements: MutableMap<String, VoiceCodecCapabilities> = mutableMapOf()
    private var rosterComplete = false

    @Synchronized
    fun begin(
        channelId: Int,
        sessionId: Long,
        intendedPeerIds: Set<String>,
        rosterIsComplete: Boolean,
        expiresAtEpochMillis: Long
    ) {
        require(channelId in 1..99)
        require(sessionId > 0)
        require(intendedPeerIds.all { it.isNotBlank() && it.length <= 64 })
        this.channelId = channelId
        this.sessionId = sessionId
        this.intendedPeers = intendedPeerIds.toSet()
        this.rosterComplete = rosterIsComplete && intendedPeerIds.isNotEmpty()
        this.expiresAtEpochMillis = expiresAtEpochMillis
        acknowledgements = mutableMapOf()
    }

    @Synchronized
    fun acknowledge(
        senderId: String,
        channelId: Int,
        sessionId: Long,
        expiresAtEpochMillis: Long,
        capabilities: VoiceCodecCapabilities,
        nowEpochMillis: Long
    ): Boolean {
        if (this.channelId != channelId || this.sessionId != sessionId) return false
        if (nowEpochMillis > this.expiresAtEpochMillis || nowEpochMillis > expiresAtEpochMillis) return false
        if (senderId !in intendedPeers) return false
        acknowledgements[senderId] = capabilities
        return true
    }

    @Synchronized
    fun selectedCodec(channelId: Int, nowEpochMillis: Long): VoiceCodecId {
        if (this.channelId != channelId) return VoiceCodecId.IMA_ADPCM
        if (!rosterComplete || nowEpochMillis > expiresAtEpochMillis || intendedPeers.isEmpty()) {
            return VoiceCodecId.IMA_ADPCM
        }
        if (acknowledgements.keys != intendedPeers) return VoiceCodecId.IMA_ADPCM
        return if (acknowledgements.values.all { it.supportsOpus48Khz }) {
            VoiceCodecId.OPUS
        } else {
            VoiceCodecId.IMA_ADPCM
        }
    }

    @Synchronized
    fun clear() {
        channelId = null
        sessionId = null
        expiresAtEpochMillis = 0
        intendedPeers = emptySet()
        acknowledgements.clear()
        rosterComplete = false
    }
}
