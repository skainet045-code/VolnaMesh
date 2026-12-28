package com.volnamesh.app.data.chat

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class PacketReplayDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(entry: PacketReplayEntity): Long

    @Query("UPDATE packet_replay SET lastSeenEpochMillis = :observedAtEpochMillis WHERE fingerprint = :fingerprint")
    abstract suspend fun touch(fingerprint: String, observedAtEpochMillis: Long): Int

    @Query("DELETE FROM packet_replay WHERE lastSeenEpochMillis < :cutoffEpochMillis")
    abstract suspend fun deleteOlderThan(cutoffEpochMillis: Long): Int

    @Query(
        """
        DELETE FROM packet_replay
        WHERE fingerprint IN (
            SELECT fingerprint FROM packet_replay
            ORDER BY lastSeenEpochMillis DESC, fingerprint ASC
            LIMIT -1 OFFSET :maxEntries
        )
        """
    )
    abstract suspend fun trimTo(maxEntries: Int): Int

    /**
     * Room generates an override that wraps the complete method body in one SQLite
     * transaction. Concurrent transport callbacks therefore cannot both claim first
     * observation of the same fingerprint.
     */
    @Transaction
    open suspend fun markIfNew(
        fingerprint: String,
        observedAtEpochMillis: Long,
        retentionMillis: Long,
        maxEntries: Int
    ): Boolean = markIfNewInCurrentTransaction(
        fingerprint, observedAtEpochMillis, retentionMillis, maxEntries
    )

    /**
     * Caller must already be inside the same Room transaction as any durable inbox
     * insert. This deliberately has no @Transaction wrapper of its own.
     */
    open suspend fun markIfNewInCurrentTransaction(
        fingerprint: String,
        observedAtEpochMillis: Long,
        retentionMillis: Long,
        maxEntries: Int
    ): Boolean {
        require(fingerprint.matches(Regex("[a-f0-9]{64}")))
        require(observedAtEpochMillis >= 0L)
        require(retentionMillis > 0L)
        require(maxEntries > 0)

        val cutoff = (observedAtEpochMillis - retentionMillis).coerceAtLeast(0L)
        deleteOlderThan(cutoff)

        val inserted = insert(
            PacketReplayEntity(
                fingerprint = fingerprint,
                lastSeenEpochMillis = observedAtEpochMillis
            )
        )
        if (inserted == -1L) {
            touch(fingerprint, observedAtEpochMillis)
            return false
        }

        trimTo(maxEntries)
        return true
    }
}
