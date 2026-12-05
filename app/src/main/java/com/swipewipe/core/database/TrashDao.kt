package com.swipewipe.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TrashDao {
    @Upsert
    suspend fun upsert(item: TrashEntity)

    @Query("SELECT * FROM trash WHERE id = :id")
    suspend fun get(id: String): TrashEntity?

    @Query("SELECT * FROM trash WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<TrashEntity>

    @Query("SELECT * FROM trash ORDER BY deletedAtMillis DESC")
    fun observeBin(): Flow<List<TrashEntity>>

    @Query("SELECT * FROM trash WHERE state = 'IN_BIN' ORDER BY deletedAtMillis DESC")
    suspend fun binItems(): List<TrashEntity>

    @Query("SELECT * FROM trash WHERE state IN ('IN_BIN', 'PENDING_ORIGINAL_REMOVAL') ORDER BY deletedAtMillis DESC")
    suspend fun purgeCandidates(): List<TrashEntity>

    @Query("SELECT * FROM trash WHERE sessionId = :sessionId ORDER BY deletedAtMillis DESC")
    suspend fun sessionItems(sessionId: String): List<TrashEntity>

    @Query("SELECT * FROM trash WHERE state IN ('SECURING', 'PENDING_ORIGINAL_REMOVAL', 'RESTORING', 'PURGING')")
    suspend fun interruptedItems(): List<TrashEntity>

    @Query("SELECT * FROM trash WHERE state = 'IN_BIN' AND expiresAtMillis IS NOT NULL AND expiresAtMillis <= :nowMillis")
    suspend fun expired(nowMillis: Long): List<TrashEntity>

    @Query("SELECT * FROM trash WHERE state = 'PENDING_ORIGINAL_REMOVAL' AND expiresAtMillis IS NOT NULL AND expiresAtMillis <= :nowMillis")
    suspend fun expiredAwaitingRemoval(nowMillis: Long): List<TrashEntity>

    @Query("DELETE FROM trash WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM trash WHERE id = :id AND state IN ('SECURING', 'PENDING_ORIGINAL_REMOVAL')")
    suspend fun deleteStaged(id: String): Int

    @Query("DELETE FROM trash WHERE id = :id AND state = 'RESTORING'")
    suspend fun deleteRestoring(id: String): Int

    @Query("DELETE FROM trash WHERE id = :id AND state = 'PURGING'")
    suspend fun deletePurging(id: String): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM trash WHERE state IN ('IN_BIN', 'PENDING_ORIGINAL_REMOVAL')")
    fun observeBinBytes(): Flow<Long>

    @Query("SELECT COUNT(*) FROM trash WHERE state = 'IN_BIN'")
    fun observeBinCount(): Flow<Int>

    @Query("UPDATE trash SET expiresAtMillis = CASE WHEN :automatic = 1 THEN deletedAtMillis + :retentionMillis ELSE NULL END WHERE state IN ('IN_BIN', 'PENDING_ORIGINAL_REMOVAL')")
    suspend fun updateRetention(automatic: Boolean, retentionMillis: Long)
}
