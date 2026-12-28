package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultNetworkConfigTest {
    @Test
    fun builtInRelayPoolContainsAllRequestedSecureRelays() {
        assertEquals(
            listOf(
                "wss://relay.damus.io",
                "wss://nos.lol",
                "wss://relay.primal.net",
                "wss://nostr.wine",
                "wss://relay.snort.social",
                "wss://nostr-pub.wellorder.net",
                "wss://offchain.pub"
            ),
            DefaultNetworkConfig.nostrRelays
        )
        assertTrue(DefaultNetworkConfig.nostrRelays.all { it.startsWith("wss://") })
    }

    @Test
    fun relayRankingPrefersReachableLowestLatencyAndStableDefaultOrder() {
        val ranked = DefaultNetworkConfig.rankRelays(
            listOf(
                RelayProbeResult("wss://nos.lol", true, 85),
                RelayProbeResult("wss://relay.damus.io", true, 85),
                RelayProbeResult("wss://offchain.pub", false),
                RelayProbeResult("wss://nostr.wine", true, 24)
            )
        )

        assertEquals(
            listOf(
                "wss://nostr.wine",
                "wss://relay.damus.io",
                "wss://nos.lol",
                "wss://offchain.pub"
            ),
            ranked.map { it.url }
        )
    }

    @Test
    fun relayUrlNormalizationRequiresSecureWebSocketAndCanonicalizesHost() {
        assertEquals("wss://relay.example.com/path?x=1",
            DefaultNetworkConfig.normalizeRelayUrl(" WSS://Relay.Example.Com/path?x=1 "))
        assertEquals(null, DefaultNetworkConfig.normalizeRelayUrl("ws://relay.example.com"))
        assertEquals(null, DefaultNetworkConfig.normalizeRelayUrl("https://relay.example.com"))
        assertEquals(null, DefaultNetworkConfig.normalizeRelayUrl("wss://user:pass@relay.example.com"))
        assertEquals(null, DefaultNetworkConfig.normalizeRelayUrl("wss://relay.example.com/#fragment"))
        assertEquals(null, DefaultNetworkConfig.normalizeRelayUrl("wss:///missing-host"))
    }

    @Test
    fun customRelayOrderIsStableAfterLatencyRanking() {
        val custom = listOf("wss://second.example", "wss://first.example")
        val ranked = DefaultNetworkConfig.rankRelays(
            listOf(RelayProbeResult(custom[1], true, 30), RelayProbeResult(custom[0], true, 30)),
            custom
        )
        assertEquals(custom, ranked.map { it.url })
    }

    @Test
    fun mediaOriginsAreNotMisrepresentedAsUploadEndpoints() {
        assertEquals(
            listOf("https://primal.net", "https://nostr.build", "https://satellite.earth"),
            DefaultNetworkConfig.mediaProviderOrigins
        )
        assertTrue(DefaultNetworkConfig.mediaProviderOrigins.all { it.startsWith("https://") })
    }

    @Test
    fun stunUrisUseHostPortSyntaxAndContainNoDuplicateEntries() {
        assertTrue(DefaultNetworkConfig.stunServers.all {
            it.startsWith("stun:") && !it.contains("https://")
        })
        assertEquals(
            DefaultNetworkConfig.stunServers.size,
            DefaultNetworkConfig.stunServers.distinct().size
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun reachableRelayMustHaveMeasuredLatency() {
        RelayProbeResult("wss://relay.damus.io", reachable = true)
    }

    @Test(expected = IllegalArgumentException::class)
    fun relayLatencyCannotBeNegative() {
        RelayProbeResult("wss://relay.damus.io", reachable = true, latencyMillis = -1)
    }
}
