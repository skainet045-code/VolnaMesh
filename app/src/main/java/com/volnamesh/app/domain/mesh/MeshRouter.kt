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
 * Routing policy backed by an atomic replay store. Production supplies a Room-backed
 * store; the in-memory implementation is reserved for isolated tests/fallback use.
 */
class MeshRouter(
    private val replayStore: PacketReplayStore = PacketDeduplicator(),
    private val incomingReplayStore: IncomingPacketReplayStore? = null
) {
    suspend fun accept(
        packet: MeshPacket,
        ingress: MeshTransportId?,
        availableTransports: Set<MeshTransportId>,
        @Suppress("UNUSED_PARAMETER") bridgeEnabled: Boolean = false,
        retryPreviouslyAcceptedLocalPacket: Boolean = false
    ): MeshRoutingDecision? {
        // Internet MQTT is not a Mesh ingress, even if a future caller passes it here.
        if (ingress == MeshTransportId.INTERNET_MQTT) return null
        val forwarded = packet.forwarded()
        val targets = if (forwarded == null) {
            emptySet()
        } else {
            availableTransports.filterTo(linkedSetOf()) { transport ->
                transport != ingress && transport != MeshTransportId.INTERNET_MQTT
            }
        }

        // Do not reserve a locally originated packet ID when no route can carry it.
        // The caller can retry the same packet unchanged once a link becomes available.
        // Incoming packets are still deduplicated and locally delivered without a relay.
        if (ingress == null && targets.isEmpty()) return null

        // Only a locally originated retry may bypass replay protection. Incoming packets
        // always pass through the durable replay store, including packets with the same ID.
        // The retry flag is safe only for an already-persisted local outbox entry.
        if (!(ingress == null && retryPreviouslyAcceptedLocalPacket)) {
            val isNew = if (ingress != null &&
                packet.payloadType != MeshPayloadType.GROUP_LOCATION
            ) {
                // Production stores the encrypted inbox row and replay fingerprint
                // atomically before this packet is exposed to downstream collectors.
                incomingReplayStore?.persistIfNew(packet, ingress)
                    ?: replayStore.markIfNew(packet)
            } else {
                replayStore.markIfNew(packet)
            }
            if (!isNew) return null
        }

        return MeshRoutingDecision(
            packetForLocalDelivery = packet,
            forwardedPacket = forwarded,
            targetTransports = targets
        )
    }
}
