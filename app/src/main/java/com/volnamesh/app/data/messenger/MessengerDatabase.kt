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
        MessengerGroupMemberEntity::class,
        MessengerGroupInviteEntity::class,
        MessengerGroupMessageEntity::class,
        MessengerGroupEpochKeyEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class MessengerDatabase : RoomDatabase() {
    abstract fun messengerEventDao(): MessengerEventDao

    companion object {
        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_group_epoch_keys (
                        groupId TEXT NOT NULL,
                        epoch INTEGER NOT NULL,
                        rosterHash TEXT NOT NULL,
                        encryptedKey TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(groupId, epoch)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_group_epoch_keys_groupId_createdAtMillis ON msg_group_epoch_keys(groupId, createdAtMillis)"
                )
            }
        }

        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE msg_groups ADD COLUMN localMembershipActive INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_group_messages (
                        messageId TEXT NOT NULL,
                        groupId TEXT NOT NULL,
                        senderPubkey TEXT NOT NULL,
                        createdAtSeconds INTEGER NOT NULL,
                        outgoing INTEGER NOT NULL,
                        encryptedText TEXT NOT NULL,
                        PRIMARY KEY(messageId)
                    )
                    """.trimIndent()
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_msg_group_messages_groupId_createdAtSeconds ON msg_group_messages(groupId, createdAtSeconds)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_msg_group_messages_senderPubkey ON msg_group_messages(senderPubkey)")
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE msg_groups ADD COLUMN membershipRevision INTEGER NOT NULL DEFAULT 1"
                )
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE msg_group_invites RENAME TO msg_group_invites_legacy")
                database.execSQL(
                    """
                    CREATE TABLE msg_group_invites (
                        inviteId TEXT NOT NULL,
                        groupId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        creatorPubkey TEXT NOT NULL,
                        inviteePubkey TEXT NOT NULL,
                        createdAtSeconds INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        PRIMARY KEY(inviteId)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    INSERT INTO msg_group_invites
                    (inviteId, groupId, title, creatorPubkey, inviteePubkey, createdAtSeconds, status)
                    SELECT 'legacy:' || groupId, groupId, title, creatorPubkey, inviteePubkey, createdAtSeconds, status
                    FROM msg_group_invites_legacy
                    """.trimIndent()
                )
                database.execSQL("DROP TABLE msg_group_invites_legacy")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_msg_group_invites_groupId ON msg_group_invites(groupId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_msg_group_invites_creatorPubkey_createdAtSeconds ON msg_group_invites(creatorPubkey, createdAtSeconds)")
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS msg_group_invites (
                        groupId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        creatorPubkey TEXT NOT NULL,
                        inviteePubkey TEXT NOT NULL,
                        createdAtSeconds INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        PRIMARY KEY(groupId)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_msg_group_invites_creatorPubkey_createdAtSeconds ON msg_group_invites(creatorPubkey, createdAtSeconds)"
                )
            }
        }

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
