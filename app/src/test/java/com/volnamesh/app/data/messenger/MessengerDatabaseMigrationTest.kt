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
}
