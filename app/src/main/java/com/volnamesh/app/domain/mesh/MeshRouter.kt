package com.volnamesh.app.domain.mesh

import com.volnamesh.app.domain.mesh.transport.TransportId

/**
 * One per-node routing gate for every transport.
 *
 * The router owns the shared packetId deduplication decision. Adapters must not
 * maintain independent forwarding caches, otherwise MQTT <-> BLE loops can occur.
 */
class MeshRouter(
    private val localNodeId: String,
    private val deduplicator: PacketDeduplicator = PacketDeduplicator()
) {
    init {
        require(localNodeId.isNotBlank())
    }

    /** Marks a locally-created packet before the first transport can echo it back. */
    fun markOrigin(packet: MeshPacket): Boolean =
        deduplicator.markIfNew(packet.packetId)

    fun accept(
        packet: MeshPacket,
        sourceTransport: TransportId?,
        availableTransports: Set<TransportId>
    ): RouteDecision {
        if (!deduplicator.markIfNew(packet.packetId)) {
            return RouteDecision(
                duplicate = true,
                deliverLocally = false,
                relayPacket = null,
                relayTargets = emptySet()
            )
        }

        val deliverLocally = packet.recipientId == MeshPacket.BROADCAST_RECIPIENT ||
            packet.recipientId == localNodeId
        val mayRelay = packet.recipientId != localNodeId
        val relayPacket = if (mayRelay) packet.forwarded() else null
        val relayTargets = if (relayPacket == null) {
            emptySet()
        } else {
            availableTransports.filterTo(linkedSetOf()) { it != sourceTransport }
        }

        return RouteDecision(
            duplicate = false,
            deliverLocally = deliverLocally,
            relayPacket = relayPacket,
            relayTargets = relayTargets
        )
    }

    fun clearDeduplicationCache() = deduplicator.clear()
}

data class RouteDecision(
    val duplicate: Boolean,
    val deliverLocally: Boolean,
    val relayPacket: MeshPacket?,
    val relayTargets: Set<TransportId>
)
