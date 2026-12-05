package com.swipewipe.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.swipewipe.core.model.AnimationSpeed
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.ui.theme.ThemeMode
import com.swipewipe.domain.repository.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "swipewipe_settings")

class SettingsDataStore(private val context: Context) : SettingsRepository {
    private object Keys {
        val retentionDays = intPreferencesKey("retention_days")
        val automaticDeletion = booleanPreferencesKey("automatic_deletion")
        val theme = stringPreferencesKey("theme")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val gridColumns = intPreferencesKey("grid_columns")
        val defaultSort = stringPreferencesKey("default_sort")
        val swipeSensitivity = floatPreferencesKey("swipe_sensitivity")
        val haptics = booleanPreferencesKey("haptics")
        val animationSpeed = stringPreferencesKey("animation_speed")
        val autoplay = booleanPreferencesKey("video_autoplay")
        val muted = booleanPreferencesKey("video_muted")
        val excludedAlbums = stringSetPreferencesKey("excluded_albums")
        val protectedAlbums = stringSetPreferencesKey("protected_albums")
        val expirationNotifications = booleanPreferencesKey("expiration_notifications")
        val sessionNotifications = booleanPreferencesKey("session_notifications")
        val cleanupReminders = booleanPreferencesKey("cleanup_reminders")
        val biometric = booleanPreferencesKey("biometric")
    }

    override val settings: Flow<AppSettings> = context.settingsDataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::toSettings)

    override suspend fun current(): AppSettings = settings.first()

    override suspend fun setRetentionDays(days: Int) = edit { it[Keys.retentionDays] = days.coerceIn(1, 3650) }
    override suspend fun setAutomaticDeletion(enabled: Boolean) = edit { it[Keys.automaticDeletion] = enabled }
    override suspend fun setTheme(mode: ThemeMode) = edit { it[Keys.theme] = mode.name }
    override suspend fun setDynamicColor(enabled: Boolean) = edit { it[Keys.dynamicColor] = enabled }
    override suspend fun setGridColumns(columns: Int) = edit { it[Keys.gridColumns] = columns.coerceIn(2, 6) }
    override suspend fun setDefaultSort(sort: MediaSort) = edit { it[Keys.defaultSort] = sort.name }
    override suspend fun setSwipeSensitivity(sensitivity: Float) = edit { it[Keys.swipeSensitivity] = sensitivity.coerceIn(0.5f, 1.75f) }
    override suspend fun setHaptics(enabled: Boolean) = edit { it[Keys.haptics] = enabled }
    override suspend fun setAnimationSpeed(speed: AnimationSpeed) = edit { it[Keys.animationSpeed] = speed.name }
    override suspend fun setVideoAutoplay(enabled: Boolean) = edit { it[Keys.autoplay] = enabled }
    override suspend fun setVideoMuted(enabled: Boolean) = edit { it[Keys.muted] = enabled }
    override suspend fun setExpirationNotifications(enabled: Boolean) = edit { it[Keys.expirationNotifications] = enabled }
    override suspend fun setSessionNotifications(enabled: Boolean) = edit { it[Keys.sessionNotifications] = enabled }
    override suspend fun setCleanupReminders(enabled: Boolean) = edit { it[Keys.cleanupReminders] = enabled }
    override suspend fun setBiometricProtection(enabled: Boolean) = edit { it[Keys.biometric] = enabled }

    override suspend fun setAlbumExcluded(albumKey: String, excluded: Boolean) = editSet(Keys.excludedAlbums, albumKey, excluded)
    override suspend fun setAlbumProtected(albumKey: String, protected: Boolean) = editSet(Keys.protectedAlbums, albumKey, protected)

    private suspend fun editSet(key: Preferences.Key<Set<String>>, value: String, included: Boolean) = edit { prefs ->
        prefs[key] = prefs[key].orEmpty().toMutableSet().apply { if (included) add(value) else remove(value) }
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.settingsDataStore.edit { mutable -> block(mutable) }
    }

    private fun toSettings(prefs: Preferences): AppSettings = AppSettings(
        retentionDays = prefs[Keys.retentionDays] ?: 10,
        automaticDeletion = prefs[Keys.automaticDeletion] ?: true,
        themeMode = prefs[Keys.theme].enumOr(ThemeMode.SYSTEM),
        dynamicColor = prefs[Keys.dynamicColor] ?: true,
        gridColumns = prefs[Keys.gridColumns] ?: 3,
        defaultSort = prefs[Keys.defaultSort].enumOr(MediaSort.DATE_NEWEST),
        swipeSensitivity = prefs[Keys.swipeSensitivity] ?: 1f,
        hapticsEnabled = prefs[Keys.haptics] ?: true,
        animationSpeed = prefs[Keys.animationSpeed].enumOr(AnimationSpeed.NORMAL),
        videoAutoplay = prefs[Keys.autoplay] ?: true,
        videoMuted = prefs[Keys.muted] ?: true,
        excludedAlbumKeys = prefs[Keys.excludedAlbums].orEmpty(),
        protectedAlbumKeys = prefs[Keys.protectedAlbums].orEmpty(),
        expirationNotifications = prefs[Keys.expirationNotifications] ?: true,
        sessionNotifications = prefs[Keys.sessionNotifications] ?: true,
        cleanupReminders = prefs[Keys.cleanupReminders] ?: false,
        biometricProtection = prefs[Keys.biometric] ?: false,
    )

    private inline fun <reified T : Enum<T>> String?.enumOr(default: T): T =
        this?.let { value -> enumValues<T>().firstOrNull { it.name == value } } ?: default
}
