package com.swipewipe.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swipewipe.core.model.AnimationSpeed
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.ui.theme.ThemeMode
import com.swipewipe.domain.repository.ReviewRepository
import com.swipewipe.domain.repository.SettingsRepository
import com.swipewipe.domain.repository.TrashRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val reviewRepository: ReviewRepository,
    private val trashRepository: TrashRepository,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun setRetention(days: Int) = viewModelScope.launch {
        settingsRepository.setRetentionDays(days)
        trashRepository.applyRetentionPolicy()
    }
    fun setAutomaticDeletion(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.setAutomaticDeletion(enabled)
        trashRepository.applyRetentionPolicy()
    }
    fun setTheme(mode: ThemeMode) = launch { settingsRepository.setTheme(mode) }
    fun setDynamicColor(enabled: Boolean) = launch { settingsRepository.setDynamicColor(enabled) }
    fun setGrid(columns: Int) = launch { settingsRepository.setGridColumns(columns) }
    fun setSort(sort: MediaSort) = launch { settingsRepository.setDefaultSort(sort) }
    fun setSensitivity(value: Float) = launch { settingsRepository.setSwipeSensitivity(value) }
    fun setHaptics(enabled: Boolean) = launch { settingsRepository.setHaptics(enabled) }
    fun setAnimation(speed: AnimationSpeed) = launch { settingsRepository.setAnimationSpeed(speed) }
    fun setAutoplay(enabled: Boolean) = launch { settingsRepository.setVideoAutoplay(enabled) }
    fun setMuted(enabled: Boolean) = launch { settingsRepository.setVideoMuted(enabled) }
    fun setExpirationNotifications(enabled: Boolean) = launch { settingsRepository.setExpirationNotifications(enabled) }
    fun setSessionNotifications(enabled: Boolean) = launch { settingsRepository.setSessionNotifications(enabled) }
    fun setReminders(enabled: Boolean) = launch { settingsRepository.setCleanupReminders(enabled) }
    fun setBiometric(enabled: Boolean) = launch { settingsRepository.setBiometricProtection(enabled) }

    fun resetReviewHistory() = viewModelScope.launch {
        reviewRepository.resetReviewHistory()
        _message.value = "Review decisions and saved sessions were reset. Cleaning history and Recycle Bin items were preserved."
    }

    fun consumeMessage() { _message.value = null }
    private fun launch(operation: suspend () -> Unit) = viewModelScope.launch { operation() }
}
