package com.volnamesh.app.core.nostr

import androidx.room.Room
import com.volnamesh.app.data.messenger.MessengerDatabase
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupEpochKeyManagerTest {
    private lateinit var database: MessengerDatabase
    private lateinit var manager: GroupEpochKeyManager
    private val groupId = "a".repeat(64)
    private val rosterHash = "b".repeat(64)

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(), MessengerDatabase::class.java
        ).allowMainThreadQueries().build()
        manager = GroupEpochKeyManager(TestCipher(), database.messengerEventDao())
    }

    @After fun tearDown() { database.close() }

    @Test fun createsEncryptedKeyAndReusesItForSameEpoch() = runBlocking {
        val created = manager.createOrLoad(groupId, 1L, rosterHash, 100L)
        val loaded = manager.createOrLoad(groupId, 1L, rosterHash, 200L)
        assertEquals(32, created.size)
        assertArrayEquals(created, loaded)
        val stored = database.messengerEventDao().findGroupEpochKey(groupId, 1L)!!
        assertTrue(stored.encryptedKey.startsWith(TestCipher.PREFIX))
        assertNotEquals(Base64.getEncoder().encodeToString(created), stored.encryptedKey)
        assertEquals(100L, stored.createdAtMillis)
    }

    @Test fun concurrentCreationForSameEpochReturnsThePersistedWinnerToEveryCaller() = runBlocking {
        val barrierCipher = BarrierCipher(parties = 8)
        val concurrentManager = GroupEpochKeyManager(barrierCipher, database.messengerEventDao())
        val keys = coroutineScope {
            (1..8).map {
                async(Dispatchers.IO) {
                    concurrentManager.createOrLoad(groupId, 7L, rosterHash, 700L + it)
                }
            }.map { it.await() }
        }

        assertEquals(1, keys.distinctBy { it.toList() }.size)
        assertArrayEquals(keys.first(), concurrentManager.load(groupId, 7L, rosterHash))
        assertEquals(1, database.messengerEventDao().getGroupEpochKeys(groupId).count { it.epoch == 7L })
    }

    @Test fun loadReturnsNullForMissingAndListsAvailableEpochsNewestFirst() = runBlocking {
        assertNull(manager.load(groupId, 1L, rosterHash))
        manager.createOrLoad(groupId, 1L, rosterHash, 100L)
        manager.createOrLoad(groupId, 3L, rosterHash, 300L)
        manager.createOrLoad(groupId, 2L, rosterHash, 200L)
        assertEquals(listOf(3L, 2L, 1L), manager.availableEpochs(groupId))
        assertEquals(emptyList<Long>(), manager.availableEpochs("c".repeat(64)))
    }

    @Test fun rosterHashMismatchCannotLoadOrReplaceExistingKey() = runBlocking {
        val original = manager.createOrLoad(groupId, 4L, rosterHash, 100L)
        val changedRoster = "d".repeat(64)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { manager.load(groupId, 4L, changedRoster) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { manager.createOrLoad(groupId, 4L, changedRoster, 200L) }
        }
        assertArrayEquals(original, manager.load(groupId, 4L, rosterHash))
    }

    @Test fun rejectsInvalidIdentifiersEpochAndCreationTime() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { manager.createOrLoad("bad", 1L, rosterHash) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { manager.createOrLoad(groupId, 0L, rosterHash) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { manager.createOrLoad(groupId, 1L, rosterHash, 0L) } }
        Unit
    }

    private class BarrierCipher(parties: Int) : LocalHistoryCipher {
        private val barrier = CountDownLatch(parties)
        private val ciphertexts = java.util.concurrent.ConcurrentHashMap<String, String>()

        override fun encryptLocalHistory(plaintext: String): String {
            val encrypted = PREFIX + Base64.getEncoder().encodeToString(plaintext.toByteArray())
            ciphertexts[encrypted] = plaintext
            barrier.countDown()
            check(barrier.await(10, TimeUnit.SECONDS)) {
                "Concurrent key creators did not all reach the insert race"
            }
            return encrypted
        }

        override fun decryptLocalHistory(payload: String): String =
            ciphertexts[payload] ?: error("Unknown or tampered local ciphertext")

        companion object { const val PREFIX = "barrier-test-cipher:" }
    }

    private class TestCipher : LocalHistoryCipher {
        private val ciphertexts = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun encryptLocalHistory(plaintext: String): String {
            val encrypted = PREFIX + Base64.getEncoder().encodeToString(plaintext.toByteArray())
            ciphertexts[encrypted] = plaintext
            return encrypted
        }
        override fun decryptLocalHistory(payload: String): String =
            ciphertexts[payload] ?: error("Unknown or tampered local ciphertext")
        companion object { const val PREFIX = "test-local-cipher:" }
    }
}
