package com.swipewipe.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StorageDao {
    @Insert
    suspend fun insertEvent(event: StorageEventEntity): Long

    @Query("SELECT COALESCE(SUM(CASE WHEN kind = 'PERMANENT_TRASH_DELETION' THEN reclaimedBytes ELSE -reclaimedBytes END), 0) FROM storage_event")
    fun observeReclaimedBytes(): Flow<Long>

    @Query("SELECT * FROM storage_event ORDER BY createdAtMillis DESC")
    fun observeEvents(): Flow<List<StorageEventEntity>>

    @Query("UPDATE review_session SET actualReclaimedBytes = actualReclaimedBytes + :bytes WHERE id = :sessionId")
    suspend fun addSessionReclaimedBytes(sessionId: String, bytes: Long)

    @Query("UPDATE cleaning_history SET reclaimedBytes = reclaimedBytes + :bytes WHERE sessionId = :sessionId")
    suspend fun addHistoryReclaimedBytes(sessionId: String, bytes: Long)
}
