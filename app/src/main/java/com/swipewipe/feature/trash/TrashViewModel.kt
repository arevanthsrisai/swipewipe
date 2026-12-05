package com.swipewipe.feature.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swipewipe.core.model.PendingConsent
import com.swipewipe.core.model.ReclaimedStorage
import com.swipewipe.core.model.TrashItem
import com.swipewipe.core.model.TrashState
import com.swipewipe.domain.repository.TrashRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TrashViewModel(private val trashRepository: TrashRepository) : ViewModel() {
    val items: StateFlow<List<TrashItem>> = trashRepository.observeBin()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _pendingConsent = MutableStateFlow<PendingConsent?>(null)
    val pendingConsent: StateFlow<PendingConsent?> = _pendingConsent.asStateFlow()

    init {
        viewModelScope.launch { runCatching { trashRepository.reconcileInterruptedOperations() } }
    }

    fun toggleSelection(id: String) {
        _selected.value = _selected.value.toMutableSet().apply { if (!add(id)) remove(id) }
    }

    fun clearSelection() { _selected.value = emptySet() }

    fun selectAll() {
        _selected.value = items.value.map { it.id }.toSet()
    }

    fun restore(id: String) = launchOperation("Restored to its original folder when available") {
        trashRepository.restore(id)
        finalizeIfRestoring(id)
        null
    }

    fun restoreSelected() = launchOperation("Selected items restored") {
        _selected.value.forEach { id ->
            trashRepository.restore(id)
            finalizeIfRestoring(id)
        }
        _selected.value = emptySet()
        null
    }

    fun restoreAll() = launchOperation("Recycle Bin restored") {
        trashRepository.restoreAll()
        null
    }

    fun deleteSelected() = launchOperation(null) {
        deleteWithConsent(_selected.value.toList()).also { ids -> if (ids != null) _selected.value = emptySet() }
    }

    fun emptyBin() = launchOperation(null) {
        deleteWithConsent(trashRepository.purgeCandidates().map { it.id })
    }

    fun retryOriginalRemoval(item: TrashItem) = viewModelScope.launch {
        _busy.value = true
        runCatching {
            val prepared = trashRepository.preparePermanentDeletion(listOf(item.id))
            prepared.consentIntentSender?.let { sender ->
                _pendingConsent.value = PendingConsent(sender, item.id, listOf(item.id))
            }
        }.onFailure { _message.value = it.message }
        _busy.value = false
    }

    fun completeConsent(approved: Boolean) = viewModelScope.launch {
        val pending = _pendingConsent.value ?: return@launch
        val ids = pending.trashIds ?: pending.trashId?.let(::listOf).orEmpty()
        runCatching {
            if (ids.isNotEmpty()) trashRepository.completeOriginalRemovalBatch(ids, approved)
        }.onSuccess {
            _message.value = if (approved) "Originals approved for permanent removal" else "Permanent deletion was denied; recoverable copies were retained"
        }.onFailure { _message.value = it.message }
        _pendingConsent.value = null
    }

    fun finalizeApprovedBatch() {
        val pending = _pendingConsent.value ?: return
        val ids = pending.trashIds ?: pending.trashId?.let(::listOf).orEmpty()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            runCatching { trashRepository.permanentlyDelete(ids) }
                .onSuccess { reclaimed ->
                    _message.value = "Permanently deleted ${reclaimed.items} items · ${format(reclaimed.bytes)} reclaimed"
                }
                .onFailure { _message.value = it.message ?: "Permanent deletion failed; recoverable media was retained" }
            _busy.value = false
        }
    }

    fun consumeMessage() { _message.value = null }

    private suspend fun finalizeIfRestoring(id: String) {
        val item = trashRepository.binItems().firstOrNull { it.id == id }
        if (item?.state == TrashState.RESTORING) trashRepository.finalizeRestore(id)
    }

    /** Returns null when Android batch consent is needed; otherwise permanently deletes the IDs. */
    private suspend fun deleteWithConsent(ids: List<String>): ReclaimedStorage? {
        require(ids.isNotEmpty()) { "No recycle-bin items were selected" }
        val prepared = trashRepository.preparePermanentDeletion(ids)
        prepared.consentIntentSender?.let { sender ->
            _pendingConsent.value = PendingConsent(sender, prepared.trashId, ids)
            return null
        }
        return trashRepository.permanentlyDelete(ids)
    }

    private fun launchOperation(successMessage: String?, operation: suspend () -> ReclaimedStorage?) = viewModelScope.launch {
        _busy.value = true
        runCatching { operation() }.onSuccess { reclaimed ->
            _message.value = when {
                reclaimed != null -> "Permanently deleted ${reclaimed.items} items · ${format(reclaimed.bytes)} reclaimed"
                else -> successMessage
            }
        }.onFailure { _message.value = it.message ?: "Operation failed; recoverable media was retained" }
        _busy.value = false
    }

    private fun format(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> "%.1f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
        else -> "$bytes B"
    }
}
