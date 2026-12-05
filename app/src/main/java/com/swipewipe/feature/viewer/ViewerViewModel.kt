package com.swipewipe.feature.viewer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.PendingConsent
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.TrashRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ViewerViewModel(
    mediaKey: String,
    private val mediaRepository: MediaRepository,
    private val trashRepository: TrashRepository,
) : ViewModel() {
    val media: StateFlow<MediaItem?> = mediaRepository.observeMedia(mediaKey)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _pendingConsent = MutableStateFlow<PendingConsent?>(null)
    val pendingConsent: StateFlow<PendingConsent?> = _pendingConsent.asStateFlow()
    private val _movedToBin = MutableStateFlow(false)
    val movedToBin: StateFlow<Boolean> = _movedToBin.asStateFlow()

    fun toggleFavorite() = operate { item ->
        mediaRepository.setFavorite(item, !item.isFavorite)
    }

    fun rename(name: String) = operate { item -> mediaRepository.rename(item, name) }
    fun copy(path: String) = operate { item -> mediaRepository.copyTo(item, path) }
    fun move(path: String) = operate { item -> mediaRepository.moveTo(item, path) }

    fun moveToBin() = viewModelScope.launch {
        val item = media.value ?: return@launch
        _busy.value = true
        runCatching {
            val staged = trashRepository.stage(item)
            val prepared = trashRepository.secureCopy(staged.id)
            if (prepared.consentIntentSender == null) _movedToBin.value = true
            else _pendingConsent.value = PendingConsent(prepared.consentIntentSender, staged.id)
        }.onFailure { _error.value = it.message ?: "Could not secure this item" }
        _busy.value = false
    }

    fun completeConsent(approved: Boolean) = viewModelScope.launch {
        val pending = _pendingConsent.value ?: return@launch
        runCatching {
            if (pending.trashId != null) {
                trashRepository.completeOriginalRemoval(pending.trashId, approved)
                if (approved) _movedToBin.value = true
            }
        }.onFailure { _error.value = it.message }
        _pendingConsent.value = null
        mediaRepository.synchronize()
    }

    fun consumeError() { _error.value = null }

    private fun operate(operation: suspend (MediaItem) -> MediaOperationResult) = viewModelScope.launch {
        val item = media.value ?: return@launch
        _busy.value = true
        when (val result = runCatching { operation(item) }.getOrElse { MediaOperationResult.Failure(it.message ?: "Operation failed", it) }) {
            MediaOperationResult.Success -> Unit
            is MediaOperationResult.NeedsConsent -> _pendingConsent.value = PendingConsent(result.intentSender)
            is MediaOperationResult.Failure -> _error.value = result.message
        }
        _busy.value = false
    }
}
