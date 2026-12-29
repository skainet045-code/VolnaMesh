package com.volnamesh.app.data.messenger

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Physically separate Room file for the internet messenger.
 * It must never share Mesh/Radio entities or database migrations.
 */
@Database(
    entities = [
        MessengerEventEntity::class,
        MessengerHistoryEntity::class,
        MessengerOutboxEntity::class,
        MessengerContactEntity::class,
        MessengerContactBlockEntity::class,
        MessengerContactSyncStateEntity::class,
        MessengerGroupEntity::class,
        MessengerGroupMemberEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class MessengerDatabase : RoomDatabase() {
    abstract fun messengerEventDao(): MessengerEventDao

    companion object {
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_groups (
                        groupId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        creatorPubkey TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(groupId)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_groups_updatedAtMillis ON msg_groups(updatedAtMillis)"
                )
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_group_members (
                        groupId TEXT NOT NULL,
                        pubkey TEXT NOT NULL,
                        role TEXT NOT NULL,
                        addedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(groupId, pubkey),
                        FOREIGN KEY(groupId) REFERENCES msg_groups(groupId) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_group_members_pubkey ON msg_group_members(pubkey)"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_contacts (
                        pubkey TEXT NOT NULL,
                        relayHint TEXT,
                        petname TEXT,
                        updatedAtSeconds INTEGER NOT NULL,
                        sourceEventId TEXT NOT NULL,
                        PRIMARY KEY(pubkey)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_contacts_petname ON msg_contacts(petname)"
                )
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_contact_blocks (
                        pubkey TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        reason TEXT,
                        PRIMARY KEY(pubkey)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_contact_sync_state (
                        authorPubkey TEXT NOT NULL,
                        lastCreatedAtSeconds INTEGER NOT NULL,
                        lastEventId TEXT NOT NULL,
                        PRIMARY KEY(authorPubkey)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_outbox (
                        eventId TEXT NOT NULL,
                        recipientPubkey TEXT NOT NULL,
                        eventJson TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        attemptCount INTEGER NOT NULL,
                        nextAttemptAtMillis INTEGER NOT NULL,
                        lastError TEXT,
                        acceptedAtMillis INTEGER,
                        PRIMARY KEY(eventId)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_outbox_status_nextAttemptAtMillis ON msg_outbox(status, nextAttemptAtMillis)"
                )
            }
        }

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_history (
                        messageId TEXT NOT NULL,
                        peerPubkey TEXT NOT NULL,
                        createdAtSeconds INTEGER NOT NULL,
                        outgoing INTEGER NOT NULL,
                        encryptedText TEXT NOT NULL,
                        PRIMARY KEY(messageId)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_history_peerPubkey_createdAtSeconds ON msg_history(peerPubkey, createdAtSeconds)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_history_createdAtSeconds ON msg_history(createdAtSeconds)"
                )
            }
        }
    }
}
