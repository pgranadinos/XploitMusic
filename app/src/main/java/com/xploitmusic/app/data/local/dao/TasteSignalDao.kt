package com.xploitmusic.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.xploitmusic.app.data.local.entity.TasteSignalEntity

@Dao
abstract class TasteSignalDao {

    /** Inserción sin purga; solo para importaciones y pruebas de retención. */
    @Insert
    abstract suspend fun insertRaw(signal: TasteSignalEntity): Long

    @Insert
    abstract suspend fun insertRawAll(signals: List<TasteSignalEntity>)

    @Query("SELECT * FROM taste_signals WHERE occurredAt >= :since ORDER BY occurredAt DESC")
    abstract suspend fun getSince(since: Long): List<TasteSignalEntity>

    @Query("SELECT * FROM taste_signals ORDER BY occurredAt DESC")
    abstract suspend fun getAll(): List<TasteSignalEntity>

    @Query("DELETE FROM taste_signals WHERE occurredAt < :cutoff")
    abstract suspend fun purgeOlderThan(cutoff: Long)

    /** Inserción normal: guarda el evento y aplica la retención. */
    @Transaction
    open suspend fun insert(signal: TasteSignalEntity): Long {
        val id = insertRaw(signal)
        purgeExpired()
        return id
    }

    @Transaction
    open suspend fun insertAll(signals: List<TasteSignalEntity>) {
        insertRawAll(signals)
        purgeExpired()
    }

    private suspend fun purgeExpired() {
        purgeOlderThan(System.currentTimeMillis() - RETENTION_MS)
    }

    companion object {
        const val RETENTION_DAYS = 365L
        const val RETENTION_MS = RETENTION_DAYS * 24L * 60L * 60L * 1000L
    }
}
