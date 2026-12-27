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
