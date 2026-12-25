package com.volnamesh.app.domain.mesh

import com.volnamesh.app.domain.transport.MeshTransportId

/**
 * One accepted packet and the routes that may receive its decremented-TTL copy.
 * Local delivery always receives the original packet; relay uses forwardedPacket.
 */
data class MeshRoutingDecision(
    val packetForLocalDelivery: MeshPacket,
    val forwardedPacket: MeshPacket?,
    val targetTransports: Set<MeshTransportId>
)

/**
 * Stateless routing policy with a bounded, thread-safe packet-id deduplicator.
 * Transport IO is deliberately performed by the caller, never from this class.
 */
class MeshRouter(
    private val deduplicator: PacketDeduplicator = PacketDeduplicator()
) {
    @Synchronized
    fun accept(
        packet: MeshPacket,
        ingress: MeshTransportId?,
        availableTransports: Set<MeshTransportId>,
        bridgeEnabled: Boolean
    ): MeshRoutingDecision? {
        if (!deduplicator.markIfNew(packet.packetId)) return null

        val forwarded = packet.forwarded()
        val targets = if (forwarded == null) {
            emptySet()
        } else {
            availableTransports.filterTo(linkedSetOf()) { transport ->
                transport != ingress &&
                    (transport != MeshTransportId.INTERNET_MQTT || bridgeEnabled)
            }
        }

        return MeshRoutingDecision(
            packetForLocalDelivery = packet,
            forwardedPacket = forwarded,
            targetTransports = targets
        )
    }

    @Synchronized
    fun clearSeenPackets() = deduplicator.clear()
}
