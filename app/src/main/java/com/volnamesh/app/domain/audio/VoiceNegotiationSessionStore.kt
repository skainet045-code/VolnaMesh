package com.volnamesh.app.domain.audio

import kotlinx.coroutines.delay
import java.security.SecureRandom

/**
 * Holds one short-lived, unicast PTT negotiation. Broadcast HD remains disabled
 * until a trustworthy complete channel roster is available.
 */
class VoiceNegotiationSessionStore(
    private val random: SecureRandom = SecureRandom()
) {
    private val ledger = VoiceNegotiationLedger()
    private var activeChannelId: Int? = null
    private var activePeerId: String? = null
    private var activeSessionId: Long? = null
    private var expiresAtEpochMillis: Long = 0

    @Synchronized
    fun beginPrivate(channelId: Int, peerId: String, nowEpochMillis: Long = System.currentTimeMillis()): Long {
        require(channelId in 1..99)
        require(peerId.matches(Regex("[a-fA-F0-9]{16}")))
        var session = random.nextLong() and Long.MAX_VALUE
        if (session == 0L) session = 1L
        val expiry = nowEpochMillis + NEGOTIATION_LIFETIME_MS
        activeChannelId = channelId
        activePeerId = peerId.lowercase()
        activeSessionId = session
        expiresAtEpochMillis = expiry
        ledger.begin(
            channelId = channelId,
            sessionId = session,
            intendedPeerIds = setOf(peerId.lowercase()),
            rosterIsComplete = true,
            expiresAtEpochMillis = expiry
        )
        return session
    }

    @Synchronized
    fun acknowledge(
        senderId: String,
        channelId: Int,
        sessionId: Long,
        expiresAtEpochMillis: Long,
        supportsAdpcm: Boolean,
        supportsOpus48Khz: Boolean,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (activeChannelId != channelId || activeSessionId != sessionId) return false
        if (nowEpochMillis > this.expiresAtEpochMillis) return false
        return ledger.acknowledge(
            senderId = senderId.lowercase(),
            channelId = channelId,
            sessionId = sessionId,
            expiresAtEpochMillis = expiresAtEpochMillis,
            capabilities = VoiceCodecCapabilities(supportsAdpcm, supportsOpus48Khz),
            nowEpochMillis = nowEpochMillis
        )
    }

    suspend fun awaitOpus(channelId: Int, timeoutMillis: Long = ACK_WAIT_MILLIS): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() <= deadline) {
            if (isOpusEnabled(channelId)) return true
            delay(POLL_INTERVAL_MILLIS)
        }
        return isOpusEnabled(channelId)
    }

    @Synchronized
    fun isOpusEnabled(channelId: Int, nowEpochMillis: Long = System.currentTimeMillis()): Boolean =
        activeChannelId == channelId &&
            activeSessionId != null &&
            nowEpochMillis <= expiresAtEpochMillis &&
            ledger.selectedCodec(channelId, nowEpochMillis) == VoiceCodecId.OPUS

    @Synchronized
    fun isCurrentPeerSession(
        peerId: String,
        channelId: Int,
        sessionId: Long,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): Boolean =
        activePeerId == peerId.lowercase() &&
            activeChannelId == channelId &&
            activeSessionId == sessionId &&
            nowEpochMillis <= expiresAtEpochMillis

    @Synchronized
    fun sessionIdFor(channelId: Int): Long? =
        if (activeChannelId == channelId && System.currentTimeMillis() <= expiresAtEpochMillis) {
            activeSessionId
        } else null

    @Synchronized
    fun recipientIdFor(channelId: Int): String? =
        if (activeChannelId == channelId && System.currentTimeMillis() <= expiresAtEpochMillis) {
            activePeerId
        } else null

    @Synchronized
    fun clear() {
        ledger.clear()
        activeChannelId = null
        activePeerId = null
        activeSessionId = null
        expiresAtEpochMillis = 0
    }

    companion object {
        const val NEGOTIATION_LIFETIME_MS = 15_000L
        const val ACK_WAIT_MILLIS = 1_500L
        private const val POLL_INTERVAL_MILLIS = 25L
    }
}
