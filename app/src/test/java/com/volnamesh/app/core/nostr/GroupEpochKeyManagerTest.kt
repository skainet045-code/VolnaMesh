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


    @Test fun importsKeyOnlyForExactAppliedRosterAndEncryptsAtRest() = runBlocking {
        val local = "c".repeat(64); val creator = "d".repeat(64); val now = 1_000L
        val roster = NostrGroupRosterSnapshot(groupId, "Test group", creator, 2L, listOf(NostrGroupRosterMember(creator, "OWNER"), NostrGroupRosterMember(local, "MEMBER")))
        database.messengerEventDao().createGroupWithMembers(
            com.volnamesh.app.data.messenger.MessengerGroupEntity(groupId, roster.title, creator, now, now, membershipRevision = 2L),
            roster.members.map { com.volnamesh.app.data.messenger.MessengerGroupMemberEntity(groupId, it.pubkey, it.role, now) })
        val raw = ByteArray(32) { (it + 1).toByte() }
        val bundle = NostrGroupEpochKeyBundle(roster, NostrGroupEpochKeyEnvelope(groupId, creator, local, 2L, NostrGroupRosterDigest.compute(roster), Base64.getEncoder().encodeToString(raw), 10L))
        assertTrue(manager.importBundle(bundle, local, 2_000L))
        assertArrayEquals(raw, manager.load(groupId, 2L, bundle.epochKey.rosterHash))
        val stored = database.messengerEventDao().findGroupEpochKey(groupId, 2L)!!
        assertTrue(stored.encryptedKey.startsWith(TestCipher.PREFIX))
        assertNotEquals(bundle.epochKey.keyBase64, stored.encryptedKey)
        assertTrue(manager.importBundle(bundle, local, 3_000L))
        assertEquals(2_000L, database.messengerEventDao().findGroupEpochKey(groupId, 2L)!!.createdAtMillis)
    }

    @Test fun rejectsWrongSizedImportedKeyWithoutPersistingIt() = runBlocking {
        val local = "c".repeat(64); val creator = "d".repeat(64); val now = 1_000L
        val roster = NostrGroupRosterSnapshot(
            groupId, "Test group", creator, 2L,
            listOf(NostrGroupRosterMember(creator, "OWNER"), NostrGroupRosterMember(local, "MEMBER"))
        )
        database.messengerEventDao().createGroupWithMembers(
            com.volnamesh.app.data.messenger.MessengerGroupEntity(groupId, roster.title, creator, now, now, membershipRevision = 2L),
            roster.members.map { com.volnamesh.app.data.messenger.MessengerGroupMemberEntity(groupId, it.pubkey, it.role, now) }
        )
        val bundle = NostrGroupEpochKeyBundle(
            roster,
            NostrGroupEpochKeyEnvelope(
                groupId, creator, local, 2L, NostrGroupRosterDigest.compute(roster),
                Base64.getEncoder().encodeToString(ByteArray(16) { 7 }), 10L
            )
        )

        assertThrows(IllegalArgumentException::class.java) { runBlocking { manager.importBundle(bundle, local, 2_000L) } }
        assertNull(database.messengerEventDao().findGroupEpochKey(groupId, 2L))
    }

    @Test fun refusesBundleWhenLocalRosterDiffers() = runBlocking {
        val local = "c".repeat(64); val creator = "d".repeat(64); val now = 1_000L
        val roster = NostrGroupRosterSnapshot(groupId, "Test group", creator, 2L, listOf(NostrGroupRosterMember(creator, "OWNER"), NostrGroupRosterMember(local, "MEMBER")))
        database.messengerEventDao().createGroupWithMembers(
            com.volnamesh.app.data.messenger.MessengerGroupEntity(groupId, roster.title, creator, now, now, membershipRevision = 2L),
            roster.members.map { com.volnamesh.app.data.messenger.MessengerGroupMemberEntity(groupId, it.pubkey, it.role, now) })
        val altered = roster.copy(members = listOf(NostrGroupRosterMember(creator, "OWNER"), NostrGroupRosterMember("e".repeat(64), "MEMBER")))
        val bundle = NostrGroupEpochKeyBundle(altered, NostrGroupEpochKeyEnvelope(groupId, creator, local, 2L, NostrGroupRosterDigest.compute(altered), Base64.getEncoder().encodeToString(ByteArray(32) { 7 }), 10L))
        assertFalse(manager.importBundle(bundle, local, 2_000L))
        assertNull(manager.load(groupId, 2L, NostrGroupRosterDigest.compute(roster)))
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
