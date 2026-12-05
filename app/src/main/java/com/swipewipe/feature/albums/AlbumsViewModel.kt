package com.swipewipe.feature.albums

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swipewipe.core.model.Album
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AlbumsViewModel(
    mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val albums: StateFlow<List<Album>> = mediaRepository.observeAlbums()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setExcluded(album: Album, excluded: Boolean) = viewModelScope.launch {
        settingsRepository.setAlbumExcluded(album.key, excluded)
    }

    fun setProtected(album: Album, protected: Boolean) = viewModelScope.launch {
        settingsRepository.setAlbumProtected(album.key, protected)
    }
}
