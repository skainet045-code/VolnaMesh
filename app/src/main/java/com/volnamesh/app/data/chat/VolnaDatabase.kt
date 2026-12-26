package com.volnamesh.app.data.chat

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ChatMessageEntity::class, PacketReplayEntity::class],
    version = 2,
    exportSchema = false
)
abstract class VolnaDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun packetReplayDao(): PacketReplayDao

    companion object {
        /**
         * Preserve the existing encrypted chat table while introducing the replay cache.
         * This migration intentionally adds only a new table and index.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `packet_replay` (
                        `fingerprint` TEXT NOT NULL,
                        `lastSeenEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`fingerprint`)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_packet_replay_lastSeenEpochMillis` " +
                        "ON `packet_replay` (`lastSeenEpochMillis`)"
                )
            }
        }
    }
}
