package com.swipewipe.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AnalysisDao {
    @Upsert
    suspend fun upsert(items: List<AnalysisEntity>)

    @Query("SELECT * FROM media_analysis")
    suspend fun all(): List<AnalysisEntity>

    @Query("SELECT * FROM media_analysis")
    fun observeAll(): Flow<List<AnalysisEntity>>

    @Query("SELECT * FROM media_analysis WHERE mediaKey = :mediaKey")
    suspend fun get(mediaKey: String): AnalysisEntity?

    @Query("DELETE FROM media_analysis WHERE mediaKey NOT IN (SELECT `key` FROM media)")
    suspend fun removeOrphans()

    @Query("DELETE FROM media_analysis")
    suspend fun clear()
}
