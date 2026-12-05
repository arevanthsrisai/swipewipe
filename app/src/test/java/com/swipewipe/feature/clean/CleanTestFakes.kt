package com.swipewipe.feature.clean

import android.content.IntentSender
import android.net.Uri
import androidx.paging.PagingData
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.CleaningHistory
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.MediaSyncState
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReclaimedStorage
import com.swipewipe.core.model.RestoreResult
import com.swipewipe.core.model.ReviewAction
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewProgress
import com.swipewipe.core.model.ReviewSession
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.model.ReviewSummary
import com.swipewipe.core.model.TrashItem
import com.swipewipe.core.model.TrashPreparation
import com.swipewipe.core.model.TrashState
import com.swipewipe.core.ui.theme.ThemeMode
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.ReviewRepository
import com.swipewipe.domain.repository.SettingsRepository
import com.swipewipe.domain.repository.TrashRepository
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull

internal fun cleanTestMedia(
    number: Int = 1,
    type: MediaType = MediaType.PHOTO,
    favorite: Boolean = false,
): MediaItem = MediaItem(
    key = "external:$number",
    id = number.toLong(),
    volumeName = "external",
    uri = Uri.parse("content://media/external/images/media/$number"),
    type = type,
    displayName = "field-$number.jpg",
    mimeType = if (type == MediaType.PHOTO) "image/jpeg" else "video/mp4",
    sizeBytes = number * 1_024L * 1_024L,
    dateAddedSeconds = 1_700_000_000L + number,
    dateModifiedSeconds = 1_700_000_000L + number,
    dateTakenMillis = null,
    width = 1_080,
    height = 1_920,
    durationMs = if (type == MediaType.VIDEO) 12_000L else null,
    orientation = 0,
    bucketId = 10L,
    bucketKey = "external:10",
    bucketName = "Camera",
    relativePath = "DCIM/Camera/",
    isFavorite = favorite,
    latitude = null,
    longitude = null,
    generation = 1L,
)

internal fun cleanTestSession(
    id: String = "session-1",
    total: Int = 3,
    config: ReviewSessionConfig = ReviewSessionConfig(),
): ReviewSession = ReviewSession(
    id = id,
    config = config,
    startedAtMillis = 1_000L,
    lastActiveAtMillis = 1_000L,
    completedAtMillis = null,
    currentPosition = 0,
    totalItems = total,
    reviewedCount = 0,
    keptPhotos = 0,
    keptVideos = 0,
    deletedPhotos = 0,
    deletedVideos = 0,
    favoritesAdded = 0,
    markedBytes = 0L,
    actualReclaimedBytes = 0L,
)

internal class FakeMediaRepository(
    initialItems: List<MediaItem>,
    private val calls: MutableList<String> = mutableListOf(),
) : MediaRepository {
    val items = initialItems.associateBy { it.key }.toMutableMap()
    override val syncState: Flow<MediaSyncState> = MutableStateFlow(MediaSyncState())
    var favoriteResult: MediaOperationResult = MediaOperationResult.Success
    var synchronizeError: IOException? = null
    var synchronizeCount = 0

    override fun observeMedia(query: MediaQuery): Flow<PagingData<MediaItem>> = emptyFlow()
    override fun observeAlbums(): Flow<List<Album>> = MutableStateFlow(emptyList())
    override fun observeMedia(key: String): Flow<MediaItem?> = MutableStateFlow(items[key])
    override suspend fun synchronize(forceFull: Boolean) {
        synchronizeCount += 1
        calls += "media:synchronize"
        synchronizeError?.let { throw it }
    }

    override suspend fun media(query: MediaQuery, limit: Int?, offset: Int): List<MediaItem> = items.values.toList()
    override suspend fun media(key: String): MediaItem? = items[key]
    override suspend fun mediaByKeys(keys: List<String>): List<MediaItem> = keys.mapNotNull(items::get)
    override suspend fun rename(item: MediaItem, newDisplayName: String): MediaOperationResult = MediaOperationResult.Success

    override suspend fun setFavorite(item: MediaItem, favorite: Boolean): MediaOperationResult {
        calls += "media:favorite:$favorite"
        val result = favoriteResult
        if (result == MediaOperationResult.Success) items[item.key] = item.copy(isFavorite = favorite)
        return result
    }

    override suspend fun copyTo(item: MediaItem, destinationRelativePath: String): MediaOperationResult = MediaOperationResult.Success
    override suspend fun moveTo(item: MediaItem, destinationRelativePath: String): MediaOperationResult = MediaOperationResult.Success
    override suspend fun deleteDirect(item: MediaItem): MediaOperationResult = MediaOperationResult.Success
    override fun inferType(mimeType: String): MediaType? = if (mimeType.startsWith("video/")) MediaType.VIDEO else MediaType.PHOTO
}

private data class PositionedAction(val action: ReviewAction, val position: Int)

internal class FakeReviewRepository(
    initialItems: List<MediaItem>,
    private val calls: MutableList<String> = mutableListOf(),
) : ReviewRepository {
    var queue = initialItems
    var activeSession: ReviewSession? = cleanTestSession(total = initialItems.size)
        private set
    var recordError: IOException? = null
    var completedSummary: ReviewSummary? = null
        private set
    private val progress = MutableStateFlow<ReviewProgress?>(null)
    private val actions = mutableListOf<PositionedAction>()
    private val undoneActionIds = mutableSetOf<Long>()
    private var nextActionId = 1L

    init {
        activeSession?.let { publish(it) }
    }

    override suspend fun startSession(config: ReviewSessionConfig): ReviewSession {
        calls += "review:start"
        actions.clear()
        undoneActionIds.clear()
        return cleanTestSession(total = queue.size, config = config).also {
            activeSession = it
            publish(it)
        }
    }

    override suspend fun resumeLatestSession(): ReviewSession? {
        calls += "review:resume"
        return activeSession?.takeIf { it.completedAtMillis == null }
    }

    override suspend fun session(sessionId: String): ReviewSession? = activeSession?.takeIf { it.id == sessionId }
    override fun observeProgress(sessionId: String): Flow<ReviewProgress> = progress.filterNotNull()

    override suspend fun recordDecision(sessionId: String, decision: ReviewDecision, trashId: String?): ReviewAction {
        calls += "review:record:$decision:$trashId"
        recordError?.let { throw it }
        val session = activeSession ?: error("No active session")
        check(session.id == sessionId)
        val media = queue[session.currentPosition]
        val action = ReviewAction(
            id = nextActionId++,
            sessionId = sessionId,
            mediaKey = media.key,
            decision = decision,
            previousFavorite = media.isFavorite,
            trashId = trashId,
            timestampMillis = 2_000L + nextActionId,
        )
        actions += PositionedAction(action, session.currentPosition)
        val photo = media.type == MediaType.PHOTO
        val updated = session.copy(
            currentPosition = session.currentPosition + 1,
            reviewedCount = session.reviewedCount + if (decision == ReviewDecision.SKIP) 0 else 1,
            keptPhotos = session.keptPhotos + if (photo && decision == ReviewDecision.KEEP) 1 else 0,
            keptVideos = session.keptVideos + if (!photo && decision == ReviewDecision.KEEP) 1 else 0,
            deletedPhotos = session.deletedPhotos + if (photo && decision == ReviewDecision.DELETE) 1 else 0,
            deletedVideos = session.deletedVideos + if (!photo && decision == ReviewDecision.DELETE) 1 else 0,
            favoritesAdded = session.favoritesAdded + if (decision == ReviewDecision.FAVORITE && !media.isFavorite) 1 else 0,
            markedBytes = session.markedBytes + if (decision == ReviewDecision.DELETE) media.sizeBytes else 0L,
            lastActiveAtMillis = 3_000L,
        )
        activeSession = updated
        publish(updated)
        return action
    }

    override suspend fun nextUndoAction(sessionId: String): ReviewAction? {
        calls += "review:nextUndo"
        return actions.lastOrNull { it.action.id !in undoneActionIds }?.action
    }

    override suspend fun remapRestoredMedia(sessionId: String, previousKey: String, restoredKey: String) {
        calls += "review:remap:$previousKey:$restoredKey"
        val positioned = actions.lastOrNull { it.action.mediaKey == previousKey } ?: error("No action for $previousKey")
        queue = queue.toMutableList().also { it[positioned.position] = queue[positioned.position].copy(key = restoredKey) }
    }

    override suspend fun undo(sessionId: String, restoredMediaKey: String?): ReviewAction? {
        calls += "review:undo"
        val positioned = actions.lastOrNull { it.action.id !in undoneActionIds } ?: return null
        undoneActionIds += positioned.action.id
        val action = positioned.action
        val session = activeSession ?: return null
        if (restoredMediaKey != null) {
            queue = queue.toMutableList().also {
                it[positioned.position] = it[positioned.position].copy(key = restoredMediaKey)
            }
        }
        val photo = queue[positioned.position].type == MediaType.PHOTO
        val updated = session.copy(
            currentPosition = positioned.position,
            reviewedCount = (session.reviewedCount - if (action.decision == ReviewDecision.SKIP) 0 else 1).coerceAtLeast(0),
            keptPhotos = (session.keptPhotos - if (photo && action.decision == ReviewDecision.KEEP) 1 else 0).coerceAtLeast(0),
            keptVideos = (session.keptVideos - if (!photo && action.decision == ReviewDecision.KEEP) 1 else 0).coerceAtLeast(0),
            deletedPhotos = (session.deletedPhotos - if (photo && action.decision == ReviewDecision.DELETE) 1 else 0).coerceAtLeast(0),
            deletedVideos = (session.deletedVideos - if (!photo && action.decision == ReviewDecision.DELETE) 1 else 0).coerceAtLeast(0),
            favoritesAdded = (session.favoritesAdded - if (action.decision == ReviewDecision.FAVORITE && !action.previousFavorite) 1 else 0).coerceAtLeast(0),
            markedBytes = (session.markedBytes - if (action.decision == ReviewDecision.DELETE) queue[positioned.position].sizeBytes else 0L).coerceAtLeast(0L),
            completedAtMillis = null,
        )
        activeSession = updated
        publish(updated)
        return action
    }

    override suspend fun completeSession(sessionId: String): ReviewSummary {
        calls += "review:complete"
        val session = activeSession ?: error("No active session")
        activeSession = session.copy(completedAtMillis = 66_000L)
        return ReviewSummary(
            sessionId = sessionId,
            reviewed = session.reviewedCount,
            keptPhotos = session.keptPhotos,
            keptVideos = session.keptVideos,
            deletedPhotos = session.deletedPhotos,
            deletedVideos = session.deletedVideos,
            favoritesAdded = session.favoritesAdded,
            markedBytes = session.markedBytes,
            actualReclaimedBytes = session.actualReclaimedBytes,
            elapsedMillis = 65_000L,
        ).also { completedSummary = it }
    }

    override suspend fun summary(sessionId: String): ReviewSummary? = completedSummary
    override suspend fun resetReviewHistory() = Unit
    override fun observeHistory(): Flow<List<CleaningHistory>> = emptyFlow()

    private fun publish(session: ReviewSession) {
        progress.value = ReviewProgress(
            session = session,
            current = queue.getOrNull(session.currentPosition),
            upcoming = queue.drop(session.currentPosition + 1).take(3),
            remaining = (session.totalItems - session.currentPosition).coerceAtLeast(0),
            canUndo = actions.any { it.action.id !in undoneActionIds },
        )
    }
}

internal class FakeTrashRepository(
    private val calls: MutableList<String> = mutableListOf(),
) : TrashRepository {
    var consentIntentSender: IntentSender? = null
    var secureError: IOException? = null
    private val staged = mutableMapOf<String, TrashItem>()

    override fun observeBin(): Flow<List<TrashItem>> = MutableStateFlow(staged.values.toList())
    override suspend fun binItems(): List<TrashItem> = staged.values.toList()
    override suspend fun purgeCandidates(): List<TrashItem> = staged.values.toList()

    override suspend fun stage(item: MediaItem, sessionId: String?): TrashItem {
        calls += "trash:stage"
        return TrashItem(
            id = "trash-${item.id}",
            mediaKey = item.key,
            sessionId = sessionId,
            originalUri = item.uri,
            originalVolume = item.volumeName,
            originalMediaId = item.id,
            originalDisplayName = item.displayName,
            originalRelativePath = item.relativePath,
            storedFilePath = "/trash/${item.id}",
            mimeType = item.mimeType,
            type = item.type,
            sizeBytes = item.sizeBytes,
            width = item.width,
            height = item.height,
            durationMs = item.durationMs,
            dateTakenMillis = item.dateTakenMillis,
            deletedAtMillis = 2_000L,
            expiresAtMillis = null,
            sha256 = "verified",
            state = TrashState.SECURING,
            restoredUri = null,
            lastError = null,
        ).also { staged[it.id] = it }
    }

    override suspend fun secureCopy(trashId: String): TrashPreparation.Ready {
        calls += "trash:secure"
        secureError?.let { throw it }
        return TrashPreparation.Ready(trashId, consentIntentSender)
    }

    override suspend fun completeOriginalRemoval(trashId: String, originalRemoved: Boolean) {
        calls += "trash:complete:$originalRemoved"
        if (!originalRemoved) staged.remove(trashId)
    }

    override suspend fun cancelStaged(trashId: String) {
        calls += "trash:cancel"
        staged.remove(trashId)
    }

    override suspend fun restore(trashId: String): RestoreResult {
        calls += "trash:restore:$trashId"
        val item = staged[trashId] ?: error("Trash item missing")
        if (item.state == TrashState.SECURING || item.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
            staged.remove(trashId)
        }
        return RestoreResult(trashId, item.originalUri, item.mediaKey, true)
    }

    override suspend fun finalizeRestore(trashId: String) {
        calls += "trash:finalize:$trashId"
        staged.remove(trashId)
    }

    override suspend fun sessionItems(sessionId: String): List<TrashItem> =
        staged.values.filter { it.sessionId == sessionId }

    override suspend fun preparePermanentDeletion(trashIds: List<String>): TrashPreparation.Ready {
        calls += "trash:preparePurge:${trashIds.joinToString(",")}"
        return TrashPreparation.Ready(trashIds.firstOrNull().orEmpty(), null)
    }

    override suspend fun completeOriginalRemovalBatch(trashIds: List<String>, approved: Boolean) {
        calls += "trash:completeBatch:$approved"
    }

    override suspend fun restoreAll(): List<RestoreResult> = emptyList()
    override suspend fun permanentlyDelete(trashIds: List<String>): ReclaimedStorage = ReclaimedStorage(0L, 0)
    override suspend fun emptyBin(): ReclaimedStorage = ReclaimedStorage(0L, 0)
    override suspend fun purgeExpired(nowMillis: Long): ReclaimedStorage = ReclaimedStorage(0L, 0)
    override suspend fun reconcileInterruptedOperations() = Unit
    override suspend fun applyRetentionPolicy() = Unit
}

internal class FakeSettingsRepository : SettingsRepository {
    override val settings = MutableStateFlow(AppSettings())
    override suspend fun current(): AppSettings = settings.value
    override suspend fun setRetentionDays(days: Int) = Unit
    override suspend fun setAutomaticDeletion(enabled: Boolean) = Unit
    override suspend fun setTheme(mode: ThemeMode) = Unit
    override suspend fun setDynamicColor(enabled: Boolean) = Unit
    override suspend fun setGridColumns(columns: Int) = Unit
    override suspend fun setDefaultSort(sort: MediaSort) = Unit
    override suspend fun setSwipeSensitivity(sensitivity: Float) = Unit
    override suspend fun setHaptics(enabled: Boolean) = Unit
    override suspend fun setAnimationSpeed(speed: com.swipewipe.core.model.AnimationSpeed) = Unit
    override suspend fun setVideoAutoplay(enabled: Boolean) = Unit
    override suspend fun setVideoMuted(enabled: Boolean) = Unit
    override suspend fun setAlbumExcluded(albumKey: String, excluded: Boolean) = Unit
    override suspend fun setAlbumProtected(albumKey: String, protected: Boolean) = Unit
    override suspend fun setExpirationNotifications(enabled: Boolean) = Unit
    override suspend fun setSessionNotifications(enabled: Boolean) = Unit
    override suspend fun setCleanupReminders(enabled: Boolean) = Unit
    override suspend fun setBiometricProtection(enabled: Boolean) = Unit
}
