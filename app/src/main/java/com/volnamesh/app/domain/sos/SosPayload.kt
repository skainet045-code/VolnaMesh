package com.volnamesh.app.domain.sos

/** Plain SOS payload; it is encrypted by MeshPacketEncryption before transport. */
data class SosPayload(
    val timestampEpochMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val callSign: String
)
