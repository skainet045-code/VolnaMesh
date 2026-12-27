package com.volnamesh.app.data.messenger

import androidx.room.Room
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessengerContactDaoTest {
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
    fun contactListReplacementRejectsOlderEventsAndKeepsBlocklistSeparate() = runBlocking {
        val author = "a".repeat(64)
        val peer = "b".repeat(64)
        val first = MessengerContactEntity(
            pubkey = peer,
            relayHint = null,
            petname = "First",
            updatedAtSeconds = 100L,
            sourceEventId = "f".repeat(64)
        )
        assertTrue(dao.replaceContactListIfNewer(author, first.sourceEventId, 100L, listOf(first)))

        val stale = first.copy(petname = "Stale", updatedAtSeconds = 99L, sourceEventId = "e".repeat(64))
        assertFalse(dao.replaceContactListIfNewer(author, stale.sourceEventId, 99L, listOf(stale)))
        assertEquals("First", dao.observeContacts().first().single().petname)

        dao.putContactBlock(MessengerContactBlockEntity(peer, 1_000L, "user blocked"))
        assertTrue(dao.isContactBlocked(peer))
        assertEquals(1, dao.observeContacts().first().size)

        val newerEmptyList = "d".repeat(64)
        assertTrue(dao.replaceContactListIfNewer(author, newerEmptyList, 101L, emptyList()))
        assertTrue(dao.observeContacts().first().isEmpty())
        assertTrue(dao.isContactBlocked(peer))
    }
}
