package com.volnamesh.app.data.chat

import androidx.room.Room
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.transport.MeshTransportId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RoomIncomingPacketReplayStoreTest {
    private lateinit var database: VolnaDatabase
    private lateinit var store: RoomIncomingPacketReplayStore

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            VolnaDatabase::class.java
        ).allowMainThreadQueries().build()
        store = RoomIncomingPacketReplayStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun firstIngressAtomicallyPersistsReplayFingerprintAndEncryptedInboxRow() = runBlocking {
        val packet = packet()

        assertTrue(store.persistIfNew(packet, MeshTransportId.INTERNET_MQTT, 10_000L))
        assertEquals(
            listOf(packet.packetId.toString()),
            database.chatMessageDao().getPendingIncomingPackets(10).map { it.packetId }
        )
        assertFalse(
            store.persistIfNew(packet, MeshTransportId.INTERNET_MQTT, 10_001L)
        )
        assertEquals(1, database.chatMessageDao().getPendingIncomingPackets(10).size)
    }

    @Test
    fun sosInboxQuerySelectsOnlySosAndBeaconPayloads() = runBlocking {
        val text = packet()
        val beacon = packet().copy(payloadType = MeshPayloadType.SOS_BEACON)
        val beaconText = packet().copy(payloadType = MeshPayloadType.SOS_BEACON_TEXT)

        assertTrue(store.persistIfNew(text, MeshTransportId.BLE, 1_000L))
        assertTrue(store.persistIfNew(beacon, MeshTransportId.BLE, 1_001L))
        assertTrue(store.persistIfNew(beaconText, MeshTransportId.BLE, 1_002L))

        assertEquals(
            setOf(beacon.packetId.toString(), beaconText.packetId.toString()),
            database.chatMessageDao().getPendingIncomingSosPackets(10).map { it.packetId }.toSet()
        )
    }

    @Test
    fun replayMarkerExpiryDoesNotConflictWithAnExistingInboxRow() = runBlocking {
        val shortRetentionStore = RoomIncomingPacketReplayStore(
            database,
            retentionMillis = 100L,
            maxEntries = 10
        )
        val packet = packet()

        assertTrue(shortRetentionStore.persistIfNew(packet, MeshTransportId.BLE, 1_000L))
        assertFalse(shortRetentionStore.persistIfNew(packet, MeshTransportId.WIFI_DIRECT, 1_101L))
        assertEquals(1, database.chatMessageDao().getPendingIncomingPackets(10).size)
    }

    @Test
    fun inboxInsertFailureRollsBackReplayFingerprint() = runBlocking {
        val packet = packet()
        database.chatMessageDao().insertIncomingPacket(
            IncomingPacketEntity(
                packetId = packet.packetId.toString(),
                ingress = MeshTransportId.BLE.name,
                receivedAtEpochMillis = 1L,
                payloadType = MeshPayloadType.TEXT.wireValue,
                encodedPacket = byteArrayOf(1)
            )
        )
        val conflictingPacket = packet.copy(encryptedPayload = byteArrayOf(9, 8, 7))

        var failed = false
        try {
            store.persistIfNew(conflictingPacket, MeshTransportId.WIFI_DIRECT, 2L)
        } catch (_: IllegalStateException) {
            failed = true
        }
        assertTrue("The conflicting inbox row must abort the transaction", failed)

        // If the transaction rolled back correctly, the replay fingerprint was not
        // committed and can be claimed by the regular replay adapter.
        assertTrue(
            RoomPacketReplayStore(database.packetReplayDao()).markIfNew(
                conflictingPacket,
                3L
            )
        )
    }

    private fun packet() = MeshPacket(
        packetId = UUID.randomUUID(),
        senderId = "0123456789abcdef",
        channelId = 7,
        payloadType = MeshPayloadType.TEXT,
        timestampEpochMillis = 1_000L,
        nonce = ByteArray(12) { 5 },
        encryptedPayload = byteArrayOf(1, 2, 3)
    )
}
