package com.swipewipe.data.review

import androidx.room.withTransaction
import com.swipewipe.core.database.CleaningHistoryEntity
import com.swipewipe.core.database.ReviewActionEntity
import com.swipewipe.core.database.ReviewQueueEntity
import com.swipewipe.core.database.ReviewStateEntity
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.database.toDomain
import com.swipewipe.core.database.toEntity
import com.swipewipe.core.model.CleaningHistory
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewAction
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewOrder
import com.swipewipe.core.model.ReviewProgress
import com.swipewipe.core.model.ReviewSession
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.model.ReviewSummary
import com.swipewipe.core.model.TrashState
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.ReviewRepository
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RoomReviewRepository(
    private val database: SwipeWipeDatabase,
    private val mediaRepository: MediaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ReviewRepository {
    private val reviewDao = database.reviewDao()
    private val actionMutex = Mutex()

    override suspend fun startSession(config: ReviewSessionConfig): ReviewSession = withContext(ioDispatcher) {
        actionMutex.withLock {
            val previous = reviewDao.latestActiveSession()
            if (previous != null) {
                val now = System.currentTimeMillis()
                database.withTransaction {
                    reviewDao.updateSession(previous.copy(completedAtMillis = now, lastActiveAtMillis = now))
                    if (previous.reviewedCount > 0) insertHistory(previous.toDomain(), now)
                }
            }

            val sort = when (config.order) {
                ReviewOrder.CHRONOLOGICAL -> MediaSort.DATE_OLDEST
                ReviewOrder.REVERSE_CHRONOLOGICAL, ReviewOrder.RANDOM -> MediaSort.DATE_NEWEST
                ReviewOrder.LARGEST_FIRST -> MediaSort.SIZE_LARGEST
            }
            val filter = config.filter
            val query = MediaQuery(
                category = filter.category,
                type = filter.type,
                bucketKey = filter.bucketKey,
                startDateSeconds = filter.startDateSeconds,
                endDateSeconds = filter.endDateSeconds,
                minimumSizeBytes = filter.minimumSizeBytes,
                sort = sort,
                includeReviewed = !filter.unreviewedOnly,
            )
            var items = mediaRepository.media(query)
            if (config.order == ReviewOrder.RANDOM) items = items.shuffled(Random(config.randomSeed))
            val now = System.currentTimeMillis()
            val session = ReviewSession(
                id = UUID.randomUUID().toString(), config = config,
                startedAtMillis = now, lastActiveAtMillis = now, completedAtMillis = null,
                currentPosition = 0, totalItems = items.size, reviewedCount = 0,
                keptPhotos = 0, keptVideos = 0, deletedPhotos = 0, deletedVideos = 0,
                favoritesAdded = 0, markedBytes = 0L, actualReclaimedBytes = 0L,
            )
            database.withTransaction {
                reviewDao.insertSession(session.toEntity())
                items.chunked(1_000).forEachIndexed { chunkIndex, chunk ->
                    reviewDao.insertQueue(chunk.mapIndexed { index, item ->
                        ReviewQueueEntity(session.id, chunkIndex * 1_000 + index, item.key)
                    })
                }
            }
            session
        }
    }

    override suspend fun resumeLatestSession(): ReviewSession? = withContext(ioDispatcher) {
        reviewDao.latestActiveSession()?.toDomain()
    }

    override suspend fun session(sessionId: String): ReviewSession? = withContext(ioDispatcher) {
        reviewDao.session(sessionId)?.toDomain()
    }

    override fun observeProgress(sessionId: String): Flow<ReviewProgress> =
        reviewDao.observeSession(sessionId).filterNotNull().map { entity ->
            val session = entity.toDomain()
            val window = reviewDao.queueWindow(sessionId, session.currentPosition, 5)
            val media = mediaRepository.mediaByKeys(window.map { it.mediaKey }).associateBy { it.key }
            ReviewProgress(
                session = session,
                current = window.firstOrNull()?.let { media[it.mediaKey] },
                upcoming = window.drop(1).mapNotNull { media[it.mediaKey] }.take(3),
                remaining = (session.totalItems - session.currentPosition).coerceAtLeast(0),
                canUndo = reviewDao.latestUndoableAction(sessionId) != null,
            )
        }.flowOn(ioDispatcher)

    override suspend fun recordDecision(
        sessionId: String,
        decision: ReviewDecision,
        trashId: String?,
    ): ReviewAction = withContext(ioDispatcher) {
        require(decision != ReviewDecision.DELETE || trashId != null) {
            "A delete decision must reference a staged recoverable trash item"
        }
        actionMutex.withLock {
            database.withTransaction {
                val session = reviewDao.session(sessionId)?.toDomain()
                    ?: error("Review session no longer exists")
                check(session.completedAtMillis == null) { "Review session is already complete" }
                val queueItem = reviewDao.queueItem(sessionId, session.currentPosition)
                    ?: error("No media at the current review position")
                val media = reviewMediaSnapshot(sessionId, queueItem.mediaKey, decision, trashId)
                val previousState = reviewDao.reviewState(queueItem.mediaKey)
                val now = System.currentTimeMillis()
                val action = ReviewActionEntity(
                    sessionId = sessionId,
                    position = session.currentPosition,
                    mediaKey = media.key,
                    decision = decision,
                    mediaType = media.type,
                    mediaSizeBytes = media.sizeBytes,
                    previousFavorite = media.isFavorite,
                    trashId = trashId,
                    timestampMillis = now,
                    previousReviewDecision = previousState?.decision,
                    previousReviewedAtMillis = previousState?.reviewedAtMillis,
                    previousSourceModifiedSeconds = previousState?.sourceModifiedSeconds,
                    previousSourceSizeBytes = previousState?.sourceSizeBytes,
                    previousReviewSessionId = previousState?.sessionId,
                )
                val actionId = reviewDao.insertAction(action)
                if (decision != ReviewDecision.SKIP) {
                    reviewDao.saveReviewState(ReviewStateEntity(
                        mediaKey = media.key,
                        decision = decision,
                        reviewedAtMillis = now,
                        sourceModifiedSeconds = media.modifiedSeconds,
                        sourceSizeBytes = media.sizeBytes,
                        sessionId = sessionId,
                    ))
                }
                val isPhoto = media.type == MediaType.PHOTO
                val updated = session.copy(
                    lastActiveAtMillis = now,
                    currentPosition = session.currentPosition + 1,
                    reviewedCount = session.reviewedCount + if (decision == ReviewDecision.SKIP) 0 else 1,
                    keptPhotos = session.keptPhotos + if (isPhoto && decision == ReviewDecision.KEEP) 1 else 0,
                    keptVideos = session.keptVideos + if (!isPhoto && decision == ReviewDecision.KEEP) 1 else 0,
                    deletedPhotos = session.deletedPhotos + if (isPhoto && decision == ReviewDecision.DELETE) 1 else 0,
                    deletedVideos = session.deletedVideos + if (!isPhoto && decision == ReviewDecision.DELETE) 1 else 0,
                    favoritesAdded = session.favoritesAdded + if (decision == ReviewDecision.FAVORITE && !media.isFavorite) 1 else 0,
                    markedBytes = session.markedBytes + if (decision == ReviewDecision.DELETE) media.sizeBytes else 0L,
                )
                reviewDao.updateSession(updated.toEntity())
                action.copy(id = actionId).toDomain()
            }
        }
    }

    override suspend fun nextUndoAction(sessionId: String): ReviewAction? = withContext(ioDispatcher) {
        reviewDao.latestUndoableAction(sessionId)?.toDomain()
    }

    override suspend fun remapRestoredMedia(sessionId: String, previousKey: String, restoredKey: String) =
        withContext(ioDispatcher) {
            actionMutex.withLock {
                database.withTransaction {
                    val session = reviewDao.session(sessionId) ?: error("Review session no longer exists")
                    val changed = reviewDao.remapQueueMedia(
                        sessionId = sessionId,
                        position = session.currentPosition,
                        previousKey = previousKey,
                        restoredKey = restoredKey,
                    )
                    check(changed == 1) { "The restored media no longer matches the current review position" }
                }
            }
        }

    override suspend fun undo(sessionId: String, restoredMediaKey: String?): ReviewAction? = withContext(ioDispatcher) {
        actionMutex.withLock {
            database.withTransaction {
                val session = reviewDao.session(sessionId)?.toDomain() ?: return@withTransaction null
                val action = reviewDao.latestUndoableAction(sessionId) ?: return@withTransaction null
                if (restoredMediaKey != null) {
                    val changed = reviewDao.remapQueueMedia(
                        sessionId = sessionId,
                        position = action.position,
                        previousKey = action.mediaKey,
                        restoredKey = restoredMediaKey,
                    )
                    check(changed == 1) { "The restored media no longer matches the action being undone" }
                }
                reviewDao.markActionUndone(action.id)
                if (action.decision != ReviewDecision.SKIP) {
                    reviewDao.deleteReviewState(action.mediaKey)
                    if (action.previousReviewDecision != null) {
                        reviewDao.saveReviewState(ReviewStateEntity(
                            mediaKey = restoredMediaKey ?: action.mediaKey,
                            decision = action.previousReviewDecision,
                            reviewedAtMillis = action.previousReviewedAtMillis ?: action.timestampMillis,
                            sourceModifiedSeconds = action.previousSourceModifiedSeconds ?: 0L,
                            sourceSizeBytes = action.previousSourceSizeBytes ?: action.mediaSizeBytes,
                            sessionId = action.previousReviewSessionId ?: sessionId,
                        ))
                    }
                }
                val isPhoto = action.mediaType == MediaType.PHOTO
                val decremented = session.copy(
                    lastActiveAtMillis = System.currentTimeMillis(),
                    completedAtMillis = null,
                    currentPosition = action.position,
                    reviewedCount = (session.reviewedCount - if (action.decision == ReviewDecision.SKIP) 0 else 1).coerceAtLeast(0),
                    keptPhotos = (session.keptPhotos - if (isPhoto && action.decision == ReviewDecision.KEEP) 1 else 0).coerceAtLeast(0),
                    keptVideos = (session.keptVideos - if (!isPhoto && action.decision == ReviewDecision.KEEP) 1 else 0).coerceAtLeast(0),
                    deletedPhotos = (session.deletedPhotos - if (isPhoto && action.decision == ReviewDecision.DELETE) 1 else 0).coerceAtLeast(0),
                    deletedVideos = (session.deletedVideos - if (!isPhoto && action.decision == ReviewDecision.DELETE) 1 else 0).coerceAtLeast(0),
                    favoritesAdded = (session.favoritesAdded - if (action.decision == ReviewDecision.FAVORITE && !action.previousFavorite) 1 else 0).coerceAtLeast(0),
                    markedBytes = (session.markedBytes - if (action.decision == ReviewDecision.DELETE) action.mediaSizeBytes else 0L).coerceAtLeast(0L),
                )
                reviewDao.updateSession(decremented.toEntity())
                action.toDomain()
            }
        }
    }

    override suspend fun completeSession(sessionId: String): ReviewSummary = withContext(ioDispatcher) {
        actionMutex.withLock {
            database.withTransaction {
                val session = reviewDao.session(sessionId)?.toDomain() ?: error("Review session no longer exists")
                if (session.completedAtMillis == null) {
                    val now = System.currentTimeMillis()
                    val completed = session.copy(completedAtMillis = now, lastActiveAtMillis = now)
                    reviewDao.updateSession(completed.toEntity())
                    insertHistory(completed, now)
                    completed.toSummary()
                } else session.toSummary()
            }
        }
    }

    override suspend fun summary(sessionId: String): ReviewSummary? = withContext(ioDispatcher) {
        reviewDao.session(sessionId)?.toDomain()?.toSummary()
    }

    override suspend fun resetReviewHistory() = withContext(ioDispatcher) {
        actionMutex.withLock {
            database.withTransaction {
                reviewDao.resetReviewHistory()
                reviewDao.clearActions()
                reviewDao.clearQueues()
                reviewDao.clearSessions()
            }
        }
    }

    override fun observeHistory(): Flow<List<CleaningHistory>> = reviewDao.observeHistory()
        .map { rows -> rows.map { it.toDomain() } }
        .flowOn(ioDispatcher)

    private suspend fun reviewMediaSnapshot(
        sessionId: String,
        mediaKey: String,
        decision: ReviewDecision,
        trashId: String?,
    ): ReviewMediaSnapshot {
        val live = mediaRepository.media(mediaKey)
        if (decision != ReviewDecision.DELETE) {
            val media = live ?: error("Media is no longer available; skip it and synchronize")
            return ReviewMediaSnapshot(
                key = media.key,
                type = media.type,
                sizeBytes = media.sizeBytes,
                isFavorite = media.isFavorite,
                modifiedSeconds = media.dateModifiedSeconds,
            )
        }

        val trash = database.trashDao().get(requireNotNull(trashId))
            ?: error("The recoverable trash item no longer exists")
        check(trash.state == TrashState.IN_BIN || trash.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
            "The media has not been secured in the recycle bin"
        }
        check(trash.sessionId == sessionId && trash.mediaKey == mediaKey) {
            "The recoverable item does not belong to this review decision"
        }
        return ReviewMediaSnapshot(
            key = mediaKey,
            type = live?.type ?: trash.type,
            sizeBytes = trash.sizeBytes,
            isFavorite = live?.isFavorite ?: trash.sourceIsFavorite,
            modifiedSeconds = live?.dateModifiedSeconds ?: trash.sourceModifiedSeconds,
        )
    }

    private data class ReviewMediaSnapshot(
        val key: String,
        val type: MediaType,
        val sizeBytes: Long,
        val isFavorite: Boolean,
        val modifiedSeconds: Long,
    )

    private suspend fun insertHistory(session: ReviewSession, completedAt: Long) {
        reviewDao.insertHistory(CleaningHistoryEntity(
            sessionId = session.id,
            completedAtMillis = completedAt,
            reviewed = session.reviewedCount,
            deleted = session.deletedPhotos + session.deletedVideos,
            favorites = session.favoritesAdded,
            markedBytes = session.markedBytes,
            reclaimedBytes = session.actualReclaimedBytes,
            elapsedMillis = (completedAt - session.startedAtMillis).coerceAtLeast(0L),
        ))
    }

    private fun ReviewSession.toSummary(): ReviewSummary = ReviewSummary(
        sessionId = id,
        reviewed = reviewedCount,
        keptPhotos = keptPhotos,
        keptVideos = keptVideos,
        deletedPhotos = deletedPhotos,
        deletedVideos = deletedVideos,
        favoritesAdded = favoritesAdded,
        markedBytes = markedBytes,
        actualReclaimedBytes = actualReclaimedBytes,
        elapsedMillis = ((completedAtMillis ?: System.currentTimeMillis()) - startedAtMillis).coerceAtLeast(0L),
    )
}
