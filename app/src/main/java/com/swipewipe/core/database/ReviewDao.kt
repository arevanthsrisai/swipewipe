package com.swipewipe.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ReviewDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSession(session: ReviewSessionEntity)

    @Upsert
    suspend fun updateSession(session: ReviewSessionEntity)

    @Query("SELECT * FROM review_session WHERE id = :sessionId")
    suspend fun session(sessionId: String): ReviewSessionEntity?

    @Query("SELECT * FROM review_session WHERE id = :sessionId")
    fun observeSession(sessionId: String): Flow<ReviewSessionEntity?>

    @Query("SELECT * FROM review_session WHERE completedAtMillis IS NULL ORDER BY lastActiveAtMillis DESC LIMIT 1")
    suspend fun latestActiveSession(): ReviewSessionEntity?

    @Query("SELECT * FROM review_session WHERE completedAtMillis IS NULL ORDER BY lastActiveAtMillis DESC LIMIT 1")
    fun observeActiveSession(): Flow<ReviewSessionEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueue(items: List<ReviewQueueEntity>)

    @Query("SELECT * FROM review_queue WHERE sessionId = :sessionId AND position >= :start ORDER BY position ASC LIMIT :limit")
    suspend fun queueWindow(sessionId: String, start: Int, limit: Int): List<ReviewQueueEntity>

    @Query("SELECT * FROM review_queue WHERE sessionId = :sessionId AND position = :position")
    suspend fun queueItem(sessionId: String, position: Int): ReviewQueueEntity?

    @Query("UPDATE review_queue SET mediaKey = :restoredKey WHERE sessionId = :sessionId AND position = :position AND mediaKey = :previousKey")
    suspend fun remapQueueMedia(sessionId: String, position: Int, previousKey: String, restoredKey: String): Int

    @Query("DELETE FROM review_queue WHERE sessionId = :sessionId")
    suspend fun deleteQueue(sessionId: String)

    @Upsert
    suspend fun saveReviewState(state: ReviewStateEntity)

    @Query("SELECT * FROM review_state WHERE mediaKey = :mediaKey")
    suspend fun reviewState(mediaKey: String): ReviewStateEntity?

    @Query("SELECT mediaKey FROM review_state")
    suspend fun reviewedKeys(): List<String>

    @Query("DELETE FROM review_state WHERE mediaKey = :mediaKey")
    suspend fun deleteReviewState(mediaKey: String)

    @Query("DELETE FROM review_state")
    suspend fun resetReviewHistory()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAction(action: ReviewActionEntity): Long

    @Query("SELECT * FROM review_action WHERE sessionId = :sessionId AND undone = 0 ORDER BY id DESC LIMIT 1")
    suspend fun latestUndoableAction(sessionId: String): ReviewActionEntity?

    @Query("SELECT * FROM review_action WHERE id = :actionId")
    suspend fun action(actionId: Long): ReviewActionEntity?

    @Query("UPDATE review_action SET undone = 1 WHERE id = :actionId")
    suspend fun markActionUndone(actionId: Long)

    @Query("SELECT * FROM review_action WHERE sessionId = :sessionId ORDER BY id DESC")
    fun observeActions(sessionId: String): Flow<List<ReviewActionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(history: CleaningHistoryEntity): Long

    @Query("SELECT * FROM cleaning_history ORDER BY completedAtMillis DESC")
    fun observeHistory(): Flow<List<CleaningHistoryEntity>>

    @Query("DELETE FROM review_action")
    suspend fun clearActions()

    @Query("DELETE FROM review_queue")
    suspend fun clearQueues()

    @Query("DELETE FROM review_session")
    suspend fun clearSessions()
}
