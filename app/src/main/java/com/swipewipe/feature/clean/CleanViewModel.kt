package com.swipewipe.feature.clean

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.ReviewAction
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewProgress
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.model.ReviewSummary
import com.swipewipe.core.model.TrashState
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.ReviewRepository
import com.swipewipe.domain.repository.SettingsRepository
import com.swipewipe.domain.repository.TrashRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class CleanOperation {
    RESUMING,
    STARTING,
    SECURING_COPY,
    WAITING_FOR_CONSENT,
    SAVING_DECISION,
    CHANGING_FAVORITE,
    UNDOING,
    RESTORING,
    SYNCHRONIZING,
    COMPLETING,
}

enum class CleanConsentKind { DELETE_ORIGINAL, CHANGE_FAVORITE }
enum class FavoriteCompletion { RECORD_DECISION, FINISH_UNDO, CANCEL_UNRECORDED }

data class CleanConsentRequest(
    val requestId: Long,
    val kind: CleanConsentKind,
    val intentSender: IntentSender,
)

data class PendingDeletion(
    val sessionId: String,
    val mediaKey: String,
    val trashId: String,
)

data class PendingFavorite(
    val sessionId: String,
    val media: MediaItem,
    val targetFavorite: Boolean,
    val completion: FavoriteCompletion,
    val undoAction: ReviewAction? = null,
)

data class PendingRecovery(
    val action: ReviewAction,
)

data class CleanUiState(
    val isLoading: Boolean = true,
    val operation: CleanOperation? = CleanOperation.RESUMING,
    val progress: ReviewProgress? = null,
    val settings: AppSettings = AppSettings(),
    val albums: List<Album> = emptyList(),
    val summary: ReviewSummary? = null,
    val showConfiguration: Boolean = false,
    val consentRequest: CleanConsentRequest? = null,
    val pendingDeletion: PendingDeletion? = null,
    val pendingFavorite: PendingFavorite? = null,
    val pendingRecovery: PendingRecovery? = null,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    val feedbackEventId: Long = 0L,
    val lastCommittedDecision: ReviewDecision? = null,
) {
    val hasOutstandingOperation: Boolean
        get() = pendingDeletion != null || pendingFavorite != null || pendingRecovery != null

    val actionsEnabled: Boolean
        get() = !isLoading && operation == null && consentRequest == null &&
            !hasOutstandingOperation && summary == null && progress?.current != null

    val canConfigure: Boolean
        get() = !isLoading && operation == null && consentRequest == null && !hasOutstandingOperation

    val isMissingCurrentMedia: Boolean
        get() {
            val value = progress ?: return false
            return value.session.totalItems > 0 &&
                value.session.currentPosition < value.session.totalItems && value.current == null
        }
}

/**
 * Owns the review transaction choreography. In particular, a delete is not recorded until a
 * verified recoverable copy exists and any Android original-removal consent has completed.
 */
class CleanViewModel(
    private val mediaRepository: MediaRepository,
    private val reviewRepository: ReviewRepository,
    private val trashRepository: TrashRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(CleanUiState())
    val uiState: StateFlow<CleanUiState> = mutableState.asStateFlow()

    private val actionMutex = Mutex()
    private var progressJob: Job? = null
    private var completionJob: Job? = null
    private var completingSessionId: String? = null
    private var nextConsentRequestId = 1L
    private var nextFeedbackEventId = 1L

    init {
        observeSettings()
        observeAlbums()
        resumeLatestSession()
    }

    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.settings
                .catch { error -> showError("Could not load cleaning preferences", error) }
                .collect { settings -> mutableState.update { it.copy(settings = settings) } }
        }
    }

    private fun observeAlbums() {
        viewModelScope.launch {
            mediaRepository.observeAlbums()
                .catch { error -> showError("Could not load albums for session configuration", error) }
                .collect { albums -> mutableState.update { it.copy(albums = albums) } }
        }
    }

    fun resumeLatestSession() {
        viewModelScope.launch {
            actionMutex.withLock {
                if (mutableState.value.hasOutstandingOperation) return@withLock
                mutableState.update {
                    it.copy(isLoading = true, operation = CleanOperation.RESUMING, errorMessage = null)
                }
                try {
                    try {
                        trashRepository.reconcileInterruptedOperations()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        showError("Some interrupted recycle-bin work still needs attention", error)
                    }
                    val session = reviewRepository.resumeLatestSession()
                    if (session == null) {
                        progressJob?.cancel()
                        mutableState.update {
                            it.copy(
                                isLoading = false,
                                operation = null,
                                progress = null,
                                summary = null,
                                showConfiguration = true,
                            )
                        }
                    } else {
                        mutableState.update {
                            it.copy(
                                isLoading = false,
                                operation = null,
                                summary = null,
                                showConfiguration = false,
                            )
                        }
                        observeSession(session.id)
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.update {
                        it.copy(isLoading = false, operation = null, showConfiguration = true)
                    }
                    showError("Could not resume the last cleaning session", error)
                }
            }
        }
    }

    fun startSession(config: ReviewSessionConfig) {
        requireValid(config)
        viewModelScope.launch {
            actionMutex.withLock {
                val snapshot = mutableState.value
                if (!snapshot.canConfigure && snapshot.progress != null) return@withLock
                mutableState.update {
                    it.copy(
                        isLoading = true,
                        operation = CleanOperation.STARTING,
                        errorMessage = null,
                        noticeMessage = null,
                    )
                }
                try {
                    val session = reviewRepository.startSession(config)
                    completionJob?.cancel()
                    completingSessionId = null
                    mutableState.update {
                        it.copy(
                            isLoading = false,
                            operation = null,
                            summary = null,
                            showConfiguration = false,
                            errorMessage = null,
                        )
                    }
                    observeSession(session.id)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.update {
                        it.copy(isLoading = false, operation = null, showConfiguration = true)
                    }
                    showError("Could not start the cleaning session. No media was changed", error)
                }
            }
        }
    }

    private fun observeSession(sessionId: String) {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            reviewRepository.observeProgress(sessionId)
                .catch { error ->
                    mutableState.update { it.copy(isLoading = false) }
                    showError("Could not read session progress", error)
                }
                .collectLatest { progress ->
                    mutableState.update {
                        it.copy(isLoading = false, progress = progress, errorMessage = it.errorMessage)
                    }
                    recoverSessionTrash(progress)
                    if (progress.session.currentPosition >= progress.session.totalItems &&
                        progress.session.totalItems > 0
                    ) {
                        completeSessionOnce(sessionId)
                    }
                }
        }
    }

    /** Restores pending consent/deletion/undo work durably described by Room after process death. */
    private fun recoverSessionTrash(progress: ReviewProgress) {
        viewModelScope.launch {
            actionMutex.withLock {
                val snapshot = mutableState.value
                val persistedAction = try {
                    reviewRepository.nextUndoAction(progress.session.id)
                } catch (_: Exception) {
                    null
                }
                val currentKey = snapshot.progress?.current?.key ?: persistedAction?.mediaKey ?: return@withLock
                val staleCurrent = snapshot.progress?.current == null
                if (!snapshot.actionsEnabled && !staleCurrent) return@withLock
                val item = try {
                    trashRepository.sessionItems(progress.session.id)
                        .firstOrNull { it.mediaKey == currentKey }
                } catch (_: Exception) {
                    null
                } ?: return@withLock
                if (item.sessionId != progress.session.id) return@withLock
                when (item.state) {
                    TrashState.IN_BIN -> {
                        val work = PendingDeletion(progress.session.id, currentKey, item.id)
                        mutableState.update { it.copy(pendingDeletion = work) }
                        finalizeDelete(work)
                    }
                    TrashState.SECURING, TrashState.PENDING_ORIGINAL_REMOVAL -> {
                        val work = PendingDeletion(progress.session.id, currentKey, item.id)
                        mutableState.update { it.copy(pendingDeletion = work) }
                        continueDelete(work)
                    }
                    TrashState.RESTORING -> {
                        try {
                            val undoAction = reviewRepository.nextUndoAction(progress.session.id)
                            if (undoAction?.trashId == item.id) {
                                restoreDeletedAction(undoAction)
                            } else {
                                val restored = trashRepository.restore(item.id)
                                if (restored.restoredMediaKey != currentKey) {
                                    reviewRepository.remapRestoredMedia(progress.session.id, currentKey, restored.restoredMediaKey)
                                }
                                val cleanupError = runCatching { trashRepository.finalizeRestore(item.id) }
                                    .exceptionOrNull()?.message
                                val syncError = synchronizeAfterRestore()
                                mutableState.update {
                                    it.copy(
                                        errorMessage = cleanupError ?: syncError,
                                        noticeMessage = "A previous deletion was cancelled safely",
                                    )
                                }
                            }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            mutableState.update { it.copy(pendingRecovery = PendingRecovery(ReviewAction(
                                id = 0, sessionId = progress.session.id, mediaKey = currentKey,
                                decision = ReviewDecision.DELETE, previousFavorite = false,
                                trashId = item.id, timestampMillis = System.currentTimeMillis(),
                            ))) }
                            showError("A previous restoration still needs attention. The recoverable copy was retained", error)
                        }
                    }
                    TrashState.PURGING -> Unit
                }
            }
        }
    }

    private fun completeSessionOnce(sessionId: String) {
        if (completingSessionId == sessionId || mutableState.value.summary?.sessionId == sessionId) return
        completingSessionId = sessionId
        completionJob?.cancel()
        completionJob = viewModelScope.launch {
            mutableState.update { it.copy(operation = CleanOperation.COMPLETING) }
            try {
                val summary = reviewRepository.completeSession(sessionId)
                mutableState.update {
                    it.copy(operation = null, summary = summary, showConfiguration = false)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                completingSessionId = null
                mutableState.update { it.copy(operation = null) }
                showError("The session ended, but its summary could not be saved", error)
            }
        }
    }

    fun keep() = requestDecision(ReviewDecision.KEEP)
    fun delete() = requestDecision(ReviewDecision.DELETE)
    fun favorite() = requestDecision(ReviewDecision.FAVORITE)
    fun skip() = requestDecision(ReviewDecision.SKIP)

    private fun requestDecision(decision: ReviewDecision) {
        val media = mutableState.value.progress?.current ?: return
        if (!mutableState.value.actionsEnabled) return
        viewModelScope.launch {
            actionMutex.withLock {
                val state = mutableState.value
                if (!state.actionsEnabled || state.progress?.current?.key != media.key) return@withLock
                when (decision) {
                    ReviewDecision.KEEP, ReviewDecision.SKIP -> recordSimpleDecision(media, decision)
                    ReviewDecision.DELETE -> beginDelete(media)
                    ReviewDecision.FAVORITE -> beginFavorite(media)
                }
            }
        }
    }

    private suspend fun recordSimpleDecision(media: MediaItem, decision: ReviewDecision) {
        val sessionId = mutableState.value.progress?.session?.id ?: return
        mutableState.update { it.copy(operation = CleanOperation.SAVING_DECISION, errorMessage = null) }
        try {
            reviewRepository.recordDecision(sessionId, decision)
            decisionCommitted(decision)
            mutableState.update { it.copy(operation = null, errorMessage = null) }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError("Could not save ${decision.name.lowercase()}; the same item is still selected", error)
        }
    }

    private suspend fun beginDelete(media: MediaItem) {
        val sessionId = mutableState.value.progress?.session?.id ?: return
        mutableState.update { it.copy(operation = CleanOperation.SECURING_COPY, errorMessage = null) }
        try {
            val staged = trashRepository.stage(media, sessionId)
            val work = PendingDeletion(sessionId, media.key, staged.id)
            mutableState.update { it.copy(pendingDeletion = work) }
            continueDelete(work)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError("Could not stage a recoverable copy. The original was not removed", error)
        }
    }

    fun retryPendingDeletion() {
        val work = mutableState.value.pendingDeletion ?: return
        if (mutableState.value.consentRequest != null) {
            retryPendingConsent()
            return
        }
        viewModelScope.launch {
            actionMutex.withLock { continueDelete(work) }
        }
    }

    private suspend fun continueDelete(work: PendingDeletion) {
        mutableState.update {
            it.copy(operation = CleanOperation.SECURING_COPY, errorMessage = null, pendingDeletion = work)
        }
        try {
            val preparation = trashRepository.secureCopy(work.trashId)
            val sender = preparation.consentIntentSender
            if (sender != null) {
                val request = CleanConsentRequest(
                    requestId = nextConsentRequestId++,
                    kind = CleanConsentKind.DELETE_ORIGINAL,
                    intentSender = sender,
                )
                mutableState.update {
                    it.copy(operation = CleanOperation.WAITING_FOR_CONSENT, consentRequest = request)
                }
            } else {
                finalizeDelete(work)
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError(
                "Deletion is not complete. The original and any verified recoverable copy are preserved; retry or cancel deletion",
                error,
            )
        }
    }

    private suspend fun finalizeDelete(work: PendingDeletion) {
        mutableState.update { it.copy(operation = CleanOperation.SAVING_DECISION) }
        try {
            reviewRepository.recordDecision(work.sessionId, ReviewDecision.DELETE, work.trashId)
            decisionCommitted(ReviewDecision.DELETE)
            mutableState.update {
                it.copy(
                    operation = null,
                    consentRequest = null,
                    pendingDeletion = null,
                    errorMessage = null,
                )
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError(
                "The recoverable copy is safe, but the review decision was not saved. Retry saving or cancel deletion to restore the item",
                error,
            )
        }
    }

    /** Cancelling is safe in every trash state: staged items are cancelled and bin items restored. */
    fun cancelPendingDeletion() {
        val work = mutableState.value.pendingDeletion ?: return
        viewModelScope.launch {
            actionMutex.withLock {
                mutableState.update {
                    it.copy(
                        operation = CleanOperation.RESTORING,
                        consentRequest = null,
                        errorMessage = null,
                    )
                }
                try {
                    val restored = trashRepository.restore(work.trashId)
                    if (restored.restoredMediaKey != work.mediaKey) {
                        reviewRepository.remapRestoredMedia(work.sessionId, work.mediaKey, restored.restoredMediaKey)
                    }
                    val needsFinalize = trashRepository.sessionItems(work.sessionId)
                        .any { it.id == work.trashId && it.state == TrashState.RESTORING }
                    val cleanupError = if (needsFinalize) {
                        runCatching { trashRepository.finalizeRestore(work.trashId) }.exceptionOrNull()?.message
                    } else null
                    val syncError = synchronizeAfterRestore()
                    mutableState.update {
                        it.copy(
                            operation = null,
                            pendingDeletion = null,
                            consentRequest = null,
                            noticeMessage = "Deletion cancelled. The original media is safe",
                            errorMessage = cleanupError ?: syncError,
                        )
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.update { it.copy(operation = null) }
                    showError("Could not cancel deletion. Both recoverable data and the pending operation were retained", error)
                }
            }
        }
    }

    private suspend fun beginFavorite(media: MediaItem) {
        val sessionId = mutableState.value.progress?.session?.id ?: return
        if (media.isFavorite) {
            recordSimpleDecision(media, ReviewDecision.FAVORITE)
            return
        }
        val work = PendingFavorite(sessionId, media, true, FavoriteCompletion.RECORD_DECISION)
        mutableState.update { it.copy(pendingFavorite = work) }
        continueFavorite(work)
    }

    fun retryPendingFavorite() {
        val work = mutableState.value.pendingFavorite ?: return
        if (mutableState.value.consentRequest != null) {
            retryPendingConsent()
            return
        }
        viewModelScope.launch {
            actionMutex.withLock { continueFavorite(work) }
        }
    }

    private suspend fun continueFavorite(work: PendingFavorite) {
        mutableState.update {
            it.copy(operation = CleanOperation.CHANGING_FAVORITE, errorMessage = null, pendingFavorite = work)
        }
        try {
            val latest = mediaRepository.media(work.media.key)
            val item = latest ?: work.media
            if (latest == null && work.completion == FavoriteCompletion.RECORD_DECISION) {
                throw IOException("Media is no longer available; no favorite decision was recorded")
            }
            if (item.isFavorite == work.targetFavorite) {
                completeFavoriteChange(work)
            } else {
                when (val result = mediaRepository.setFavorite(item, work.targetFavorite)) {
                    MediaOperationResult.Success -> completeFavoriteChange(work)
                    is MediaOperationResult.NeedsConsent -> {
                        val request = CleanConsentRequest(
                            requestId = nextConsentRequestId++,
                            kind = CleanConsentKind.CHANGE_FAVORITE,
                            intentSender = result.intentSender,
                        )
                        mutableState.update {
                            it.copy(
                                operation = CleanOperation.WAITING_FOR_CONSENT,
                                consentRequest = request,
                            )
                        }
                    }
                    is MediaOperationResult.Failure -> {
                        throw IOException(result.message, result.cause)
                    }
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            val prefix = if (work.completion == FavoriteCompletion.RECORD_DECISION) {
                "Could not update favorite. The review did not advance"
            } else {
                "The card was restored, but its previous favorite state still needs to be restored"
            }
            showError(prefix, error)
        }
    }

    private suspend fun completeFavoriteChange(work: PendingFavorite) {
        if (work.completion == FavoriteCompletion.CANCEL_UNRECORDED) {
            mutableState.update {
                it.copy(
                    operation = null,
                    pendingFavorite = null,
                    consentRequest = null,
                    errorMessage = null,
                    noticeMessage = "Favorite review cancelled; its previous state was restored",
                )
            }
            return
        }
        if (work.completion == FavoriteCompletion.FINISH_UNDO) {
            mutableState.update { it.copy(operation = CleanOperation.UNDOING) }
            try {
                reviewRepository.undo(work.sessionId)
                decisionCommitted(null)
                mutableState.update {
                    it.copy(
                        operation = null,
                        pendingFavorite = null,
                        consentRequest = null,
                        errorMessage = null,
                        noticeMessage = "Previous item and favorite state restored",
                    )
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(operation = null) }
                showError("Favorite state was restored, but the review position still needs to be restored", error)
            }
            return
        }

        mutableState.update { it.copy(operation = CleanOperation.SAVING_DECISION) }
        try {
            reviewRepository.recordDecision(work.sessionId, ReviewDecision.FAVORITE)
            decisionCommitted(ReviewDecision.FAVORITE)
            mutableState.update {
                it.copy(
                    operation = null,
                    pendingFavorite = null,
                    consentRequest = null,
                    errorMessage = null,
                )
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError("Favorite was changed, but the review decision was not saved. Retry to finish this item", error)
        }
    }

    /** Only an unrecorded favorite change can be cancelled; an undo must finish restoring state. */
    fun cancelPendingFavorite() {
        val work = mutableState.value.pendingFavorite ?: return
        if (work.completion != FavoriteCompletion.RECORD_DECISION) return
        viewModelScope.launch {
            actionMutex.withLock {
                val reverted = work.copy(
                    targetFavorite = work.media.isFavorite,
                    completion = FavoriteCompletion.CANCEL_UNRECORDED,
                )
                mutableState.update {
                    it.copy(
                        operation = CleanOperation.CHANGING_FAVORITE,
                        pendingFavorite = reverted,
                        consentRequest = null,
                        errorMessage = null,
                    )
                }
                continueFavorite(reverted)
            }
        }
    }

    fun undo() {
        val progress = mutableState.value.progress ?: return
        if (!progress.canUndo || mutableState.value.operation != null || mutableState.value.hasOutstandingOperation) return
        viewModelScope.launch {
            actionMutex.withLock { performUndo(progress.session.id) }
        }
    }

    private suspend fun performUndo(sessionId: String) {
        mutableState.update { it.copy(operation = CleanOperation.UNDOING, errorMessage = null) }
        val action = try {
            reviewRepository.nextUndoAction(sessionId)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError("Could not read the review action to undo", error)
            return
        }
        if (action == null) {
            mutableState.update { it.copy(operation = null, noticeMessage = "There is nothing to undo") }
            return
        }

        when {
            action.decision == ReviewDecision.DELETE && action.trashId != null -> {
                restoreDeletedAction(action)
            }
            action.decision == ReviewDecision.FAVORITE && !action.previousFavorite -> {
                val media = try {
                    mediaRepository.media(action.mediaKey)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    null
                }
                if (media == null) {
                    mutableState.update { it.copy(operation = null) }
                    mutableState.update {
                        it.copy(errorMessage = "The media is unavailable, so favorite state could not be restored. The review action was left unchanged")
                    }
                } else {
                    val work = PendingFavorite(sessionId, media, false, FavoriteCompletion.FINISH_UNDO, action)
                    mutableState.update { it.copy(pendingFavorite = work) }
                    continueFavorite(work)
                }
            }
            else -> {
                try {
                    reviewRepository.undo(sessionId)
                    decisionCommitted(null)
                    mutableState.update {
                        it.copy(operation = null, noticeMessage = "Previous item restored", errorMessage = null)
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.update { it.copy(operation = null) }
                    showError("Could not undo the review action", error)
                }
            }
        }
    }

    private suspend fun restoreDeletedAction(action: ReviewAction) {
        val trashId = action.trashId ?: return
        mutableState.update {
            it.copy(
                operation = CleanOperation.RESTORING,
                pendingRecovery = PendingRecovery(action),
            )
        }
        try {
            val restored = trashRepository.restore(trashId)
            reviewRepository.undo(action.sessionId, restored.restoredMediaKey)
            val cleanupError = runCatching { trashRepository.finalizeRestore(trashId) }
                .exceptionOrNull()?.message
            val syncError = synchronizeAfterRestore()
            decisionCommitted(null)
            mutableState.update {
                it.copy(
                    operation = null,
                    pendingRecovery = null,
                    errorMessage = cleanupError ?: syncError,
                    noticeMessage = "Deleted item restored to your gallery",
                )
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError("Media restoration or review recovery failed. The review action was not discarded; retry restoration", error)
        }
    }

    fun retryPendingRecovery() {
        val recovery = mutableState.value.pendingRecovery ?: return
        viewModelScope.launch {
            actionMutex.withLock { restoreDeletedAction(recovery.action) }
        }
    }

    /** Restoration and synchronization are separate outcomes; never retry a completed restore. */
    private suspend fun synchronizeAfterRestore(): String? {
        mutableState.update { it.copy(operation = CleanOperation.SYNCHRONIZING) }
        val syncError = try {
            mediaRepository.synchronize()
            null
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            "Media was restored safely, but MediaStore synchronization failed. Synchronize to refresh the gallery. ${error.message.orEmpty()}".trim()
        }
        val sessionId = mutableState.value.progress?.session?.id
        if (sessionId != null) observeSession(sessionId)
        return syncError
    }

    /** Receives the ActivityResult from StartIntentSenderForResult. */
    fun onConsentResult(granted: Boolean) {
        val request = mutableState.value.consentRequest ?: return
        viewModelScope.launch {
            actionMutex.withLock {
                if (mutableState.value.consentRequest?.requestId != request.requestId) return@withLock
                mutableState.update { it.copy(consentRequest = null) }
                when (request.kind) {
                    CleanConsentKind.DELETE_ORIGINAL -> onDeleteConsent(granted)
                    CleanConsentKind.CHANGE_FAVORITE -> onFavoriteConsent(granted)
                }
            }
        }
    }

    private suspend fun onDeleteConsent(granted: Boolean) {
        val work = mutableState.value.pendingDeletion ?: return
        if (!granted) {
            mutableState.update { it.copy(operation = CleanOperation.RESTORING) }
            try {
                // The implementation cancels staging and removes the copy only while the original exists.
                trashRepository.completeOriginalRemoval(work.trashId, false)
                mutableState.update {
                    it.copy(
                        operation = null,
                        pendingDeletion = null,
                        errorMessage = null,
                        noticeMessage = "Android deletion approval was denied. The original remains safe",
                    )
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(operation = null) }
                showError("Approval was denied, but cleanup of the staged copy needs attention. The original was not advanced or reviewed as deleted", error)
            }
            return
        }

        mutableState.update { it.copy(operation = CleanOperation.SECURING_COPY) }
        try {
            trashRepository.completeOriginalRemoval(work.trashId, true)
            finalizeDelete(work)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutableState.update { it.copy(operation = null) }
            showError("Android approval did not complete original removal. The review did not advance; retry or cancel deletion", error)
        }
    }

    private suspend fun onFavoriteConsent(granted: Boolean) {
        val work = mutableState.value.pendingFavorite ?: return
        if (!granted) {
            if (work.completion == FavoriteCompletion.RECORD_DECISION) {
                mutableState.update {
                    it.copy(
                        operation = null,
                        pendingFavorite = null,
                        errorMessage = null,
                        noticeMessage = "Favorite approval was denied. The item remains selected",
                    )
                }
            } else {
                mutableState.update { it.copy(operation = null) }
                mutableState.update {
                    it.copy(errorMessage = "Favorite restoration was denied. Retry to finish restoring this item")
                }
            }
        } else {
            // Android normally applies the approved change directly. Re-reading and, if needed,
            // repeating the repository call also covers providers that only grant write access.
            continueFavorite(work)
        }
    }

    fun retryPendingConsent() {
        val current = mutableState.value.consentRequest ?: return
        mutableState.update {
            it.copy(
                operation = CleanOperation.WAITING_FOR_CONSENT,
                consentRequest = current.copy(requestId = nextConsentRequestId++),
                errorMessage = null,
            )
        }
    }

    fun onConsentLaunchFailure(message: String) {
        mutableState.update {
            it.copy(
                operation = null,
                errorMessage = "Could not open Android approval: $message. Retry when the activity is available",
            )
        }
    }

    fun synchronize() {
        if (mutableState.value.operation != null) return
        viewModelScope.launch {
            actionMutex.withLock {
                mutableState.update { it.copy(operation = CleanOperation.SYNCHRONIZING, errorMessage = null) }
                try {
                    mediaRepository.synchronize()
                    val sessionId = mutableState.value.progress?.session?.id
                    if (sessionId != null) {
                        reviewRepository.session(sessionId)
                        observeSession(sessionId)
                    }
                    mutableState.update { it.copy(operation = null) }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.update { it.copy(operation = null) }
                    showError("Media synchronization failed. No review position was changed", error)
                }
            }
        }
    }

    fun finishSession() {
        val sessionId = mutableState.value.progress?.session?.id ?: return
        if (mutableState.value.hasOutstandingOperation) return
        viewModelScope.launch {
            actionMutex.withLock { completeSessionOnce(sessionId) }
        }
    }

    fun showSessionConfiguration() {
        if (!mutableState.value.canConfigure) return
        mutableState.update { it.copy(showConfiguration = true, summary = null, errorMessage = null) }
    }

    fun dismissSessionConfiguration() {
        if (mutableState.value.progress == null) return
        mutableState.update { it.copy(showConfiguration = false) }
    }

    fun dismissSummary() {
        mutableState.update { it.copy(summary = null, showConfiguration = true) }
    }

    fun dismissError() {
        mutableState.update { it.copy(errorMessage = null) }
    }

    fun dismissNotice() {
        mutableState.update { it.copy(noticeMessage = null) }
    }

    private fun decisionCommitted(decision: ReviewDecision?) {
        mutableState.update {
            it.copy(
                feedbackEventId = nextFeedbackEventId++,
                lastCommittedDecision = decision,
            )
        }
    }

    private fun showError(prefix: String, error: Throwable? = null) {
        val detail = error?.message?.takeIf { it.isNotBlank() }
        mutableState.update {
            it.copy(errorMessage = if (detail == null) prefix else "$prefix. $detail")
        }
    }

    private fun requireValid(config: ReviewSessionConfig) {
        val start = config.filter.startDateSeconds
        val end = config.filter.endDateSeconds
        require(start == null || end == null || start <= end) { "Start date must not be after end date" }
        require(config.filter.minimumSizeBytes == null || config.filter.minimumSizeBytes >= 0L) {
            "Minimum file size must not be negative"
        }
    }
}
