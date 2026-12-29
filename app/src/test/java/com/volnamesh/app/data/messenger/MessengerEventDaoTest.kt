package com.volnamesh.app.data.messenger

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessengerEventDaoTest {
    private lateinit var database: MessengerDatabase
    private lateinit var dao: MessengerEventDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MessengerDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.messengerEventDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun duplicateRelayDeliveryIsIgnoredAndDoesNotReplaceCachedEnvelope() = runBlocking {
        val eventId = "a".repeat(64)
        val original = MessengerEventEntity(
            eventId = eventId,
            pubkey = "b".repeat(64),
            createdAtSeconds = 1_700_000_000L,
            kind = 1059,
            encryptedContent = "original-ciphertext",
            tagsJson = """[["p","cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"]]""",
            relayUrl = "wss://relay-one.example"
        )
        val duplicate = original.copy(
            encryptedContent = "different-ciphertext",
            relayUrl = "wss://relay-two.example"
        )

        assertTrue(dao.insert(original) > 0L)
        assertEquals(-1L, dao.insert(duplicate))

        val cached = dao.findById(eventId)
        assertEquals("original-ciphertext", cached?.encryptedContent)
        assertEquals("wss://relay-one.example", cached?.relayUrl)
    }
}
