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
class MessengerGroupMigrationTest {
    @Test
    fun migration4To5AddsGroupTablesAndPreservesExistingMessengerData() {
        val context = RuntimeEnvironment.getApplication()
        val name = "messenger-group-migration-4-5-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE msg_history (messageId TEXT NOT NULL PRIMARY KEY, peerPubkey TEXT NOT NULL, createdAtSeconds INTEGER NOT NULL, outgoing INTEGER NOT NULL, encryptedText TEXT NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE msg_outbox (eventId TEXT NOT NULL PRIMARY KEY, recipientPubkey TEXT NOT NULL, eventJson TEXT NOT NULL, createdAtMillis INTEGER NOT NULL, status TEXT NOT NULL, attemptCount INTEGER NOT NULL, nextAttemptAtMillis INTEGER NOT NULL, lastError TEXT, acceptedAtMillis INTEGER)"
                        )
                        db.execSQL(
                            "CREATE TABLE msg_contacts (pubkey TEXT NOT NULL PRIMARY KEY, relayHint TEXT, petname TEXT, updatedAtSeconds INTEGER NOT NULL, sourceEventId TEXT NOT NULL)"
                        )
                        db.execSQL("INSERT INTO msg_history VALUES ('history-1', 'peer', 10, 1, 'ciphertext')")
                        db.execSQL("INSERT INTO msg_outbox VALUES ('event-1', 'peer', '{}', 10, 'PENDING', 0, 0, NULL, NULL)")
                        db.execSQL("INSERT INTO msg_contacts VALUES ('peer', NULL, 'friend', 10, 'event-1')")
                    }

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            db.setForeignKeyConstraintsEnabled(true)
            MessengerDatabase.MIGRATION_4_5.migrate(db)

            assertEquals(1, count(db, "SELECT COUNT(*) FROM msg_history"))
            assertEquals(1, count(db, "SELECT COUNT(*) FROM msg_outbox"))
            assertEquals(1, count(db, "SELECT COUNT(*) FROM msg_contacts"))

            db.execSQL(
                "INSERT INTO msg_groups VALUES ('group-1', 'Test group', 'creator-key', 100, 100)"
            )
            db.execSQL(
                "INSERT INTO msg_group_members VALUES ('group-1', 'creator-key', 'OWNER', 100)"
            )
            assertEquals(1, count(db, "SELECT COUNT(*) FROM msg_group_members"))

            db.execSQL("DELETE FROM msg_groups WHERE groupId = 'group-1'")
            assertEquals(0, count(db, "SELECT COUNT(*) FROM msg_group_members"))

            db.query("PRAGMA foreign_key_list(msg_group_members)").use { cursor ->
                assertTrue("Group member foreign key is missing", cursor.moveToFirst())
                assertEquals("msg_groups", cursor.getString(cursor.getColumnIndexOrThrow("table")))
            }
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    private fun count(db: SupportSQLiteDatabase, sql: String): Int =
        db.query(sql).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getInt(0)
        }
}
