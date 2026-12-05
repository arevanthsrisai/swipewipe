package com.swipewipe.domain.repository

import com.swipewipe.core.model.AnimationSpeed
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun current(): AppSettings
    suspend fun setRetentionDays(days: Int)
    suspend fun setAutomaticDeletion(enabled: Boolean)
    suspend fun setTheme(mode: ThemeMode)
    suspend fun setDynamicColor(enabled: Boolean)
    suspend fun setGridColumns(columns: Int)
    suspend fun setDefaultSort(sort: MediaSort)
    suspend fun setSwipeSensitivity(sensitivity: Float)
    suspend fun setHaptics(enabled: Boolean)
    suspend fun setAnimationSpeed(speed: AnimationSpeed)
    suspend fun setVideoAutoplay(enabled: Boolean)
    suspend fun setVideoMuted(enabled: Boolean)
    suspend fun setAlbumExcluded(albumKey: String, excluded: Boolean)
    suspend fun setAlbumProtected(albumKey: String, protected: Boolean)
    suspend fun setExpirationNotifications(enabled: Boolean)
    suspend fun setSessionNotifications(enabled: Boolean)
    suspend fun setCleanupReminders(enabled: Boolean)
    suspend fun setBiometricProtection(enabled: Boolean)
}
