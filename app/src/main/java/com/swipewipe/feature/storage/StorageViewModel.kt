package com.swipewipe.feature.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swipewipe.core.model.StorageSnapshot
import com.swipewipe.domain.repository.StorageRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class StorageViewModel(repository: StorageRepository) : ViewModel() {
    val storage: StateFlow<StorageSnapshot?> = repository.observeStorage()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
