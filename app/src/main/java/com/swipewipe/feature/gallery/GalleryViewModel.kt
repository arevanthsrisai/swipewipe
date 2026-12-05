package com.swipewipe.feature.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.MediaSyncState
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.PendingConsent
import com.swipewipe.core.model.TrashPreparation
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.SettingsRepository
import com.swipewipe.domain.repository.TrashRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface GalleryRow {
    data class Header(val id: String, val title: String) : GalleryRow
    data class Entry(val item: MediaItem) : GalleryRow
}

enum class TimelineGroup { DAY, MONTH, YEAR }

class GalleryViewModel(
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
    private val trashRepository: TrashRepository,
    initialBucketKey: String? = null,
    initialCategory: MediaCategory? = null,
) : ViewModel() {
    private val _query = MutableStateFlow(MediaQuery(bucketKey = initialBucketKey, category = initialCategory ?: MediaCategory.ALL))
    val query: StateFlow<MediaQuery> = _query.asStateFlow()

    private val _gridColumns = MutableStateFlow(3)
    val gridColumns: StateFlow<Int> = _gridColumns.asStateFlow()
    private var gridCustomized = initialBucketKey != null
    private var defaultSortApplied = false

    private val _timelineGroup = MutableStateFlow(TimelineGroup.DAY)
    val timelineGroup: StateFlow<TimelineGroup> = _timelineGroup.asStateFlow()

    private val _selectedItems = MutableStateFlow<Map<String, MediaItem>>(emptyMap())
    val selectedItems: StateFlow<Map<String, MediaItem>> = _selectedItems.asStateFlow()

    private val _pendingConsents = MutableStateFlow<List<PendingConsent>>(emptyList())
    val pendingConsents: StateFlow<List<PendingConsent>> = _pendingConsents.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    val syncState: StateFlow<MediaSyncState> = mediaRepository.syncState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaSyncState())

    @OptIn(ExperimentalCoroutinesApi::class)
    val media: Flow<PagingData<GalleryRow>> = query.flatMapLatest { queryValue ->
        mediaRepository.observeMedia(queryValue).map { paging ->
            paging.map<MediaItem, GalleryRow> { GalleryRow.Entry(it) }.insertSeparators { before, after ->
                val entry = after as? GalleryRow.Entry ?: return@insertSeparators null
                val previous = (before as? GalleryRow.Entry)?.item
                val group = _timelineGroup.value
                if (queryValue.sort != MediaSort.DATE_NEWEST && queryValue.sort != MediaSort.DATE_OLDEST) return@insertSeparators null
                if (previous == null || dateKey(previous, group) != dateKey(entry.item, group)) {
                    GalleryRow.Header("${dateKey(entry.item, group)}:${entry.item.key}", formatDate(entry.item, group))
                } else null
            }
        }
    }.cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                if (!gridCustomized) _gridColumns.value = settings.gridColumns
                if (!defaultSortApplied && _query.value.bucketKey == null && _query.value.category == MediaCategory.ALL && _query.value.search.isEmpty()) {
                    _query.value = _query.value.copy(sort = settings.defaultSort)
                    defaultSortApplied = true
                }
            }
        }
    }

    fun setSearch(value: String) {
        _query.value = _query.value.copy(search = value.take(200))
    }

    fun setCategory(category: MediaCategory) {
        _query.value = _query.value.copy(category = category)
        clearSelection()
    }

    fun setType(type: MediaType?) {
        _query.value = _query.value.copy(type = type)
        clearSelection()
    }

    fun setSort(sort: MediaSort) {
        _query.value = _query.value.copy(sort = sort)
    }

    fun setTimelineGroup(group: TimelineGroup) {
        _timelineGroup.value = group
        // Re-emit the query to rebuild separators without invalidating the underlying MediaStore data.
        _query.value = _query.value.copy()
    }

    fun setGridColumns(columns: Int) {
        gridCustomized = true
        _gridColumns.value = columns.coerceIn(2, 6)
        viewModelScope.launch { settingsRepository.setGridColumns(columns.coerceIn(2, 6)) }
    }

    fun toggleSelection(item: MediaItem) {
        _selectedItems.value = _selectedItems.value.toMutableMap().apply {
            if (containsKey(item.key)) remove(item.key) else put(item.key, item)
        }
    }

    fun clearSelection() {
        _selectedItems.value = emptyMap()
    }

    fun selectAll() = viewModelScope.launch {
        // Select every item in the active gallery/filter context, not only rows already rendered.
        val items = mediaRepository.media(_query.value)
        _selectedItems.value = items.associateBy { it.key }
    }

    fun favoriteSelected() = viewModelScope.launch {
        val items = _selectedItems.value.values.toList()
        for (item in items) {
            when (val result = mediaRepository.setFavorite(item, true)) {
                is MediaOperationResult.NeedsConsent -> enqueueConsent(PendingConsent(result.intentSender))
                is MediaOperationResult.Failure -> _error.value = result.message
                MediaOperationResult.Success -> Unit
            }
        }
        clearSelection()
    }

    fun deleteSelected() = viewModelScope.launch {
        val items = _selectedItems.value.values.toList()
        for (item in items) {
            runCatching {
                val staged = trashRepository.stage(item)
                val prepared = trashRepository.secureCopy(staged.id)
                prepared.consentIntentSender?.let { enqueueConsent(PendingConsent(it, staged.id)) }
            }.onFailure { _error.value = it.message ?: "Could not move ${item.displayName} to the recycle bin" }
        }
        clearSelection()
    }

    fun completeConsent(approved: Boolean) = viewModelScope.launch {
        val pending = _pendingConsents.value.firstOrNull() ?: return@launch
        runCatching {
            if (pending.trashId != null) trashRepository.completeOriginalRemoval(pending.trashId, approved)
        }.onFailure { _error.value = it.message }.also {
            _pendingConsents.value = _pendingConsents.value.drop(1)
            mediaRepository.synchronize()
        }
    }

    fun consumeError() {
        _error.value = null
    }

    private fun enqueueConsent(consent: PendingConsent) {
        _pendingConsents.value = _pendingConsents.value + consent
    }

    private fun dateKey(item: MediaItem, group: TimelineGroup): String {
        val date = Instant.ofEpochSecond(item.dateAddedSeconds).atZone(ZoneId.systemDefault())
        return when (group) {
            TimelineGroup.DAY -> String.format("%04d-%02d-%02d", date.year, date.monthValue, date.dayOfMonth)
            TimelineGroup.MONTH -> String.format("%04d-%02d", date.year, date.monthValue)
            TimelineGroup.YEAR -> date.year.toString()
        }
    }

    private fun formatDate(item: MediaItem, group: TimelineGroup): String {
        val date = Instant.ofEpochSecond(item.dateAddedSeconds).atZone(ZoneId.systemDefault())
        val formatter = when (group) {
            TimelineGroup.DAY -> DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")
            TimelineGroup.MONTH -> DateTimeFormatter.ofPattern("MMMM yyyy")
            TimelineGroup.YEAR -> DateTimeFormatter.ofPattern("yyyy")
        }
        return formatter.format(date)
    }
}
