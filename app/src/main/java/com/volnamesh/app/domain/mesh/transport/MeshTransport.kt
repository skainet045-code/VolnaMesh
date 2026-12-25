package com.volnamesh.app.domain.mesh.transport

import com.volnamesh.app.domain.mesh.MeshPacket
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Transport adapter boundary. Domain routing remains above this interface.
 * Each adapter emits complete MeshPackets only after transport framing/reassembly.
 */
interface MeshTransport {
    val id: TransportId
    val status: StateFlow<TransportStatus>
    val incoming: Flow<MeshPacket>

    suspend fun start()
    suspend fun stop()
    suspend fun send(packet: MeshPacket): Result<Unit>
}
