package com.volnamesh.app.data.chat

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface PacketReplayDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: PacketReplayEntity): Long

    @Query("UPDATE packet_replay SET lastSeenEpochMillis = :observedAtEpochMillis WHERE fingerprint = :fingerprint")
    suspend fun touch(fingerprint: String, observedAtEpochMillis: Long): Int

    @Query("DELETE FROM packet_replay WHERE lastSeenEpochMillis < :cutoffEpochMillis")
    suspend fun deleteOlderThan(cutoffEpochMillis: Long): Int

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
    suspend fun trimTo(maxEntries: Int): Int

    /**
     * The insert/check/touch/prune sequence is one SQLite transaction, so simultaneous
     * BLE, Wi-Fi and MQTT deliveries cannot both claim first observation of one packet.
     */
    @Transaction
    suspend fun markIfNew(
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
