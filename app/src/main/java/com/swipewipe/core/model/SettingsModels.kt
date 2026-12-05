package com.swipewipe.core.model

import com.swipewipe.core.ui.theme.ThemeMode

enum class AnimationSpeed { REDUCED, NORMAL, FAST }

data class AppSettings(
    val retentionDays: Int = 10,
    val automaticDeletion: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val gridColumns: Int = 3,
    val defaultSort: MediaSort = MediaSort.DATE_NEWEST,
    val swipeSensitivity: Float = 1f,
    val hapticsEnabled: Boolean = true,
    val animationSpeed: AnimationSpeed = AnimationSpeed.NORMAL,
    val videoAutoplay: Boolean = true,
    val videoMuted: Boolean = true,
    val excludedAlbumKeys: Set<String> = emptySet(),
    val protectedAlbumKeys: Set<String> = emptySet(),
    val expirationNotifications: Boolean = true,
    val sessionNotifications: Boolean = true,
    val cleanupReminders: Boolean = false,
    val biometricProtection: Boolean = false,
) {
    init {
        require(retentionDays > 0) { "Retention must be positive" }
        require(gridColumns in 2..6) { "Grid columns must be between 2 and 6" }
        require(swipeSensitivity in 0.5f..1.75f) { "Invalid swipe sensitivity" }
    }
}
