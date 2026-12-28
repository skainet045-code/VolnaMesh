package com.volnamesh.app.data.messenger

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessengerOutboxDaoTest {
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
    fun pendingEnvelopeSurvivesDaoReadAndRetryKeepsEventIdAndJson() = runBlocking {
        val originalJson = """{"id":"${EVENT_ID}","kind":1059,"content":"ciphertext","sig":"signature"}"""
        val item = MessengerOutboxEntity(
            eventId = EVENT_ID,
            recipientPubkey = RECIPIENT,
            eventJson = originalJson,
            createdAtMillis = 1_000L
        )

        assertTrue(dao.insertOutbox(item) > 0L)
        val firstRead = dao.pendingOutbox(nowMillis = 1_000L).single()
        assertEquals(EVENT_ID, firstRead.eventId)
        assertEquals(originalJson, firstRead.eventJson)

        dao.recordOutboxAttempt(
            eventId = EVENT_ID,
            nextAttemptAtMillis = 5_000L,
            lastError = "temporary relay failure"
        )

        assertTrue(dao.pendingOutbox(nowMillis = 4_999L).isEmpty())
        val retry = dao.pendingOutbox(nowMillis = 5_000L).single()
        assertEquals(EVENT_ID, retry.eventId)
        assertEquals(originalJson, retry.eventJson)
        assertEquals(1, retry.attemptCount)
        assertEquals("temporary relay failure", retry.lastError)
    }

    @Test
    fun acceptedEventIsNotReturnedAsPending() = runBlocking {
        dao.insertOutbox(
            MessengerOutboxEntity(
                eventId = EVENT_ID,
                recipientPubkey = RECIPIENT,
                eventJson = """{"id":"${EVENT_ID}","kind":1059,"content":"ciphertext"}""",
                createdAtMillis = 1_000L
            )
        )

        dao.markOutboxAccepted(EVENT_ID, acceptedAtMillis = 2_000L)

        assertTrue(dao.pendingOutbox(nowMillis = Long.MAX_VALUE).isEmpty())
        val stored = dao.findOutbox(EVENT_ID)
        assertNotNull(stored)
        assertEquals(MessengerOutboxEntity.STATUS_ACCEPTED, stored?.status)
        assertEquals(2_000L, stored?.acceptedAtMillis)
        assertNull(stored?.lastError)
    }


    @Test
    fun duplicateEventIdDoesNotReplaceOriginalEnvelope() = runBlocking {
        val original = """{"id":"${EVENT_ID}","kind":1059,"content":"original-ciphertext"}"""
        val duplicate = """{"id":"${EVENT_ID}","kind":1059,"content":"different-payload"}"""

        assertTrue(
            dao.insertOutbox(
                MessengerOutboxEntity(
                    eventId = EVENT_ID,
                    recipientPubkey = RECIPIENT,
                    eventJson = original,
                    createdAtMillis = 1_000L
                )
            ) > 0L
        )
        assertEquals(
            -1L,
            dao.insertOutbox(
                MessengerOutboxEntity(
                    eventId = EVENT_ID,
                    recipientPubkey = RECIPIENT,
                    eventJson = duplicate,
                    createdAtMillis = 2_000L
                )
            )
        )

        assertEquals(original, dao.findOutbox(EVENT_ID)?.eventJson)
    }

    private companion object {
        const val EVENT_ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val RECIPIENT = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
