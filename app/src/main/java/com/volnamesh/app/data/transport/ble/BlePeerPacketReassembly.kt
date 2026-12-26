package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragment
import com.volnamesh.app.domain.mesh.PacketReassembler
import com.volnamesh.app.domain.mesh.PacketFragmenter

/**
 * Keeps BLE fragment assembly isolated by the connected GATT peer.
 *
 * The compact on-air transfer token is only 32 bits, so two different peers
 * may legitimately use the same token at the same time. Their fragments must
 * never enter the same PacketReassembler instance.
 */
internal class BlePeerPacketReassembly(
    private val maxPeers: Int = DEFAULT_MAX_PEERS,
    private val maxPendingTransfersPerPeer: Int = DEFAULT_PENDING_TRANSFERS_PER_PEER
) {
    private val peers = LinkedHashMap<String, PacketReassembler>(16, 0.75f, true)

    init {
        require(maxPeers > 0)
        require(maxPendingTransfersPerPeer > 0)
    }

    @Synchronized
    fun accept(peerAddress: String, fragment: PacketFragment): ByteArray? {
        require(peerAddress.isNotBlank())
        val reassembler = peers[peerAddress] ?: run {
            while (peers.size >= maxPeers) {
                val eldest = peers.keys.iterator()
                if (eldest.hasNext()) peers.remove(eldest.next())
            }
            PacketReassembler(maxPendingTransfers = maxPendingTransfersPerPeer).also {
                peers[peerAddress] = it
            }
        }
        return reassembler.accept(fragment)
    }

    @Synchronized
    fun removePeer(peerAddress: String) {
        peers.remove(peerAddress)
    }

    @Synchronized
    fun clear() {
        peers.clear()
    }

    companion object {
        const val DEFAULT_MAX_PEERS = 16
        const val DEFAULT_PENDING_TRANSFERS_PER_PEER = 24
    }
}
