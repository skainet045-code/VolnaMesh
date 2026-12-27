package com.volnamesh.app.core.nostr

/**
 * Built-in defaults for the internet messenger.
 *
 * These are discovery candidates only: a relay is usable only after a real
 * WebSocket connection succeeds, and media origins must be resolved to a
 * provider's documented Blossom/NIP-96 upload endpoint before uploading.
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

    /**
     * Provider origins, not upload URLs. The upload adapter must discover or
     * configure a provider's actual NIP-96/Blossom endpoint and verify its
     * protocol response before treating the provider as available.
     */
    val mediaProviderOrigins: List<String> = listOf(
        "https://primal.net",
        "https://nostr.build",
        "https://satellite.earth"
    )

    /**
     * RFC 7064 STUN URI syntax is stun:host[:port], never stun:https://host.
     * Duplicate Google entries from the initial product brief are collapsed.
     */
    val stunServers: List<String> = listOf(
        "stun:stun.cloudflare.com:3478",
        "stun:stun.l.google.com:19302",
        "stun:stun.nextcloud.com:443",
        "stun:stun.sipgate.net:3478"
    )

    fun rankRelays(results: Collection<RelayProbeResult>): List<RelayProbeResult> =
        results.sortedWith(
            compareBy<RelayProbeResult> { !it.reachable }
                .thenBy { if (it.reachable) it.latencyMillis ?: Long.MAX_VALUE else Long.MAX_VALUE }
                .thenBy { nostrRelays.indexOf(it.url).let { index -> if (index < 0) Int.MAX_VALUE else index } }
        )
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
