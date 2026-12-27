package com.volnamesh.app.data.chat

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ChatMessageOutboxDaoTest {
    private lateinit var database: VolnaDatabase
    private lateinit var dao: ChatMessageDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            VolnaDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.chatMessageDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun pendingTextAndPhotoPacketsRemainQueuedUntilAccepted() = runBlocking {
        val text = outgoing("text-packet", payloadType = 1, timestamp = 10L)
        val photo = outgoing("photo-packet", payloadType = 11, timestamp = 20L)
        dao.insert(photo)
        dao.insert(text)

        assertEquals(
            listOf("text-packet", "photo-packet"),
            dao.getPendingOutgoingPackets(10).map { it.packetId }
        )

        assertEquals(1, dao.markOutgoingPacketAccepted("text-packet"))
        assertEquals(1, dao.markOutgoingPacketAccepted("photo-packet"))
        assertEquals(0, dao.markOutgoingPacketAccepted("photo-packet"))
        assertEquals(emptyList<ChatMessageEntity>(), dao.getPendingOutgoingPackets(10))
    }

    @Test
    fun malformedOutgoingPacketCanBeQuarantinedWithoutBlockingQueue() = runBlocking {
        dao.insert(outgoing("broken-packet", payloadType = 1, timestamp = 10L))
        dao.insert(outgoing("valid-packet", payloadType = 11, timestamp = 20L))

        assertEquals(1, dao.markOutgoingPacketCorrupt("broken-packet"))
        assertEquals(0, dao.markOutgoingPacketCorrupt("broken-packet"))
        assertEquals(listOf("valid-packet"), dao.getPendingOutgoingPackets(10).map { it.packetId })
    }

    private fun outgoing(
        packetId: String,
        payloadType: Int,
        timestamp: Long
    ) = ChatMessageEntity(
        packetId = packetId,
        channelId = 1,
        senderId = "0123456789abcdef",
        recipientId = "*",
        conversationId = "",
        payloadType = payloadType,
        timestampEpochMillis = timestamp,
        encodedPacket = byteArrayOf(1, 2, 3),
        routeLabel = "outgoing-pending"
    )
}
