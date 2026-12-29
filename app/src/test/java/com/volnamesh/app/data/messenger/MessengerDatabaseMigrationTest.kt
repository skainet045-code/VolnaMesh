package com.volnamesh.app.data.messenger

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MessengerDatabaseMigrationTest {
    @Test
    fun migration3To4AddsContactsAndBlocksWithoutDroppingMessengerTables() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-migration-3-4-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE msg_history (messageId TEXT NOT NULL PRIMARY KEY, peerPubkey TEXT NOT NULL, createdAtSeconds INTEGER NOT NULL, outgoing INTEGER NOT NULL, encryptedText TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE msg_outbox (eventId TEXT NOT NULL PRIMARY KEY, recipientPubkey TEXT NOT NULL, eventJson TEXT NOT NULL, createdAtMillis INTEGER NOT NULL, status TEXT NOT NULL, attemptCount INTEGER NOT NULL, nextAttemptAtMillis INTEGER NOT NULL, lastError TEXT, acceptedAtMillis INTEGER)")
                        db.execSQL("INSERT INTO msg_history VALUES ('history-1', 'peer', 10, 1, 'ciphertext')")
                        db.execSQL("INSERT INTO msg_outbox VALUES ('event-1', 'peer', '{}', 10, 'PENDING', 0, 0, NULL, NULL)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            MessengerDatabase.MIGRATION_3_4.migrate(db)
            db.query("SELECT COUNT(*) FROM msg_history").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM msg_outbox").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
            listOf("msg_contacts", "msg_contact_blocks", "msg_contact_sync_state").forEach { table ->
                db.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { cursor ->
                    assertTrue("Missing table $table", cursor.moveToFirst())
                }
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migration5To6CreatesPendingGroupInviteTableAndLookupIndex() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-migration-5-6-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            MessengerDatabase.MIGRATION_5_6.migrate(db)

            db.query("PRAGMA table_info(msg_group_invites)").use { cursor ->
                val columns = mutableSetOf<String>()
                while (cursor.moveToNext()) columns += cursor.getString(cursor.getColumnIndexOrThrow("name"))
                assertEquals(
                    setOf("groupId", "title", "creatorPubkey", "inviteePubkey", "createdAtSeconds", "status"),
                    columns
                )
            }
            db.query(
                "SELECT name FROM sqlite_master WHERE type='index' AND name=?",
                arrayOf("index_msg_group_invites_creatorPubkey_createdAtSeconds")
            ).use { cursor ->
                assertTrue("Missing group invitation lookup index", cursor.moveToFirst())
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }


    @Test
    fun migration6To7PreservesExistingInvitesAndAddsUniqueInvitationIds() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-migration-6-7-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE msg_group_invites (groupId TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, creatorPubkey TEXT NOT NULL, inviteePubkey TEXT NOT NULL, createdAtSeconds INTEGER NOT NULL, status TEXT NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO msg_group_invites VALUES ('group-1', 'Existing', 'creator', 'invitee', 42, 'PENDING')"
                        )
                        db.execSQL(
                            "CREATE INDEX index_msg_group_invites_creatorPubkey_createdAtSeconds ON msg_group_invites(creatorPubkey, createdAtSeconds)"
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            MessengerDatabase.MIGRATION_6_7.migrate(db)
            db.query("SELECT inviteId, groupId, title, status FROM msg_group_invites").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("legacy:group-1", cursor.getString(0))
                assertEquals("group-1", cursor.getString(1))
                assertEquals("Existing", cursor.getString(2))
                assertEquals("PENDING", cursor.getString(3))
            }
            db.query("PRAGMA table_info(msg_group_invites)").use { cursor ->
                var inviteIdIsPrimaryKey = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "inviteId") {
                        inviteIdIsPrimaryKey = cursor.getInt(cursor.getColumnIndexOrThrow("pk")) == 1
                    }
                }
                assertTrue("inviteId must be the new primary key", inviteIdIsPrimaryKey)
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migration7To8AddsMembershipRevisionWithoutLosingGroups() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-migration-7-8-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE msg_groups (groupId TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, creatorPubkey TEXT NOT NULL, createdAtMillis INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)"
                        )
                        db.execSQL("INSERT INTO msg_groups VALUES ('group-7', 'Existing group', 'creator', 10, 20)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            MessengerDatabase.MIGRATION_7_8.migrate(db)
            db.query("SELECT groupId, title, membershipRevision FROM msg_groups").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("group-7", cursor.getString(0))
                assertEquals("Existing group", cursor.getString(1))
                assertEquals(1L, cursor.getLong(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }


    @Test
    fun migration8To9CreatesIndexedGroupMessageHistoryTable() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-migration-8-9-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            MessengerDatabase.MIGRATION_8_9.migrate(db)
            db.execSQL(
                "INSERT INTO msg_group_messages VALUES ('message-1', 'group-1', 'sender-1', 100, 0, 'ciphertext')"
            )
            db.query("SELECT messageId, groupId, encryptedText FROM msg_group_messages").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("message-1", cursor.getString(0))
                assertEquals("group-1", cursor.getString(1))
                assertEquals("ciphertext", cursor.getString(2))
            }
            db.query(
                "SELECT name FROM sqlite_master WHERE type='index' AND name=?",
                arrayOf("index_msg_group_messages_groupId_createdAtSeconds")
            ).use { cursor ->
                assertTrue("Missing group timeline index", cursor.moveToFirst())
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }



    @Test
    fun migration9To10AddsActiveMembershipFlagDefaultingToTrue() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-migration-9-10-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE msg_groups (groupId TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, creatorPubkey TEXT NOT NULL, createdAtMillis INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL, membershipRevision INTEGER NOT NULL DEFAULT 1)")
                        db.execSQL("INSERT INTO msg_groups VALUES ('group-1', 'Test', 'creator', 1, 2, 4)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            MessengerDatabase.MIGRATION_9_10.migrate(db)
            db.query("SELECT membershipRevision, localMembershipActive FROM msg_groups WHERE groupId='group-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(4L, cursor.getLong(0))
                assertEquals(1, cursor.getInt(1))
            }
            db.execSQL("INSERT INTO msg_groups (groupId, title, creatorPubkey, createdAtMillis, updatedAtMillis, membershipRevision) VALUES ('group-2', 'New', 'creator', 1, 2, 1)")
            db.query("SELECT localMembershipActive FROM msg_groups WHERE groupId='group-2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

}
