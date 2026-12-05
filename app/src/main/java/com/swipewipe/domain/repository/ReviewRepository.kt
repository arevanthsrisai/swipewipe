package com.swipewipe.domain.repository

import com.swipewipe.core.model.CleaningHistory
import com.swipewipe.core.model.ReviewAction
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewProgress
import com.swipewipe.core.model.ReviewSession
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.model.ReviewSummary
import kotlinx.coroutines.flow.Flow

interface ReviewRepository {
    suspend fun startSession(config: ReviewSessionConfig): ReviewSession
    suspend fun resumeLatestSession(): ReviewSession?
    suspend fun session(sessionId: String): ReviewSession?
    fun observeProgress(sessionId: String): Flow<ReviewProgress>
    suspend fun recordDecision(
        sessionId: String,
        decision: ReviewDecision,
        trashId: String? = null,
    ): ReviewAction
    suspend fun nextUndoAction(sessionId: String): ReviewAction?
    suspend fun undo(sessionId: String, restoredMediaKey: String? = null): ReviewAction?
    suspend fun remapRestoredMedia(sessionId: String, previousKey: String, restoredKey: String)
    suspend fun completeSession(sessionId: String): ReviewSummary
    suspend fun summary(sessionId: String): ReviewSummary?
    suspend fun resetReviewHistory()
    fun observeHistory(): Flow<List<CleaningHistory>>
}
