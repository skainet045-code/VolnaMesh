package com.volnamesh.app.core.nostr

/**
 * Applies the NIP-59 timestamp privacy window independently to seals and gift wraps.
 * The caller supplies a uniformly selected offset in the inclusive 0..48h range.
 */
internal object NostrTimestampRandomizer {
    const val MAX_RANDOMIZATION_SECONDS = 172_800

    fun randomize(nowSeconds: Long, offsetSeconds: Int): Long {
        require(nowSeconds >= 0L) { "Timestamp cannot be negative" }
        require(offsetSeconds in 0..MAX_RANDOMIZATION_SECONDS) { "Offset is outside the NIP-59 window" }
        return (nowSeconds - offsetSeconds).coerceAtLeast(0L)
    }
}
