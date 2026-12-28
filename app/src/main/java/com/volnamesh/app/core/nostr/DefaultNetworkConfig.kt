package com.volnamesh.app.core.nostr

import java.net.URI

/**
 * Built-in defaults for the internet messenger.
 *
 * These are discovery candidates only: a relay is usable only after a real
 * WebSocket connection succeeds, and media origins must be resolved to a provider's
 * documented Blossom/NIP-96 upload endpoint before uploading.
 */
object DefaultNetworkConfig {
    val nostrRelays: List<String> = listOf(
        "wss://relay.damus.io",
        "wss://nos.lol",
        "wss://relay.primal.net",
        "wss://nostr.wine",
        "wss://relay.snort.social",
        "wss://nostr-pub.wellorder.net",
        "wss://offchain.pub"
    )

    /** Normalize a user-supplied secure relay URL, or reject it. */
    fun normalizeRelayUrl(raw: String): String? = runCatching {
        val value = raw.trim()
        require(value.isNotEmpty() && value.none { it.isWhitespace() })
        val uri = URI(value)
        require(uri.scheme.equals("wss", ignoreCase = true))
        require(!uri.host.isNullOrBlank())
        require(uri.rawUserInfo == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
        URI(
            "wss", null, uri.host.lowercase(), uri.port,
            uri.rawPath?.takeIf { it.isNotEmpty() }, uri.rawQuery, null
        ).toASCIIString()
    }.getOrNull()

    val mediaProviderOrigins: List<String> = listOf(
        "https://primal.net",
        "https://nostr.build",
        "https://satellite.earth"
    )

    val stunServers: List<String> = listOf(
        "stun:stun.cloudflare.com:3478",
        "stun:stun.l.google.com:19302",
        "stun:stun.nextcloud.com:443",
        "stun:stun.sipgate.net:3478"
    )

    fun rankRelays(results: Collection<RelayProbeResult>): List<RelayProbeResult> =
        rankRelays(results, nostrRelays)

    fun rankRelays(results: Collection<RelayProbeResult>, configuredOrder: List<String>): List<RelayProbeResult> {
        val order = configuredOrder.withIndex().associate { it.value to it.index }
        return results.sortedWith(
            compareBy<RelayProbeResult> { !it.reachable }
                .thenBy { if (it.reachable) it.latencyMillis ?: Long.MAX_VALUE else Long.MAX_VALUE }
                .thenBy { order[it.url] ?: Int.MAX_VALUE }
        )
    }
}

data class RelayProbeResult(
    val url: String,
    val reachable: Boolean,
    val latencyMillis: Long? = null
) {
    init {
        require(url.startsWith("wss://")) { "Nostr relays must use secure WebSockets" }
        require(latencyMillis == null || latencyMillis >= 0L) { "Latency cannot be negative" }
        require(!reachable || latencyMillis != null) { "Reachable relays require a measured latency" }
    }
}
