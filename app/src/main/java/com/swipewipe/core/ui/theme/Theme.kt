package com.swipewipe.core.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

@Immutable
data class ReviewColors(
    val keep: Color,
    val onKeep: Color,
    val delete: Color,
    val onDelete: Color,
)

val LocalReviewColors = staticCompositionLocalOf {
    ReviewColors(KeepLight, Color.White, DeleteLight, Color.White)
}

private val LightScheme = lightColorScheme(
    primary = GoldLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9D9A9),
    onPrimaryContainer = Color(0xFF302407),
    secondary = KeepLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC9E4D4),
    onSecondaryContainer = Color(0xFF102B1E),
    error = DeleteLight,
    onError = Color.White,
    errorContainer = Color(0xFFF5D6D0),
    onErrorContainer = Color(0xFF48120D),
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = PaperSunken,
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = PaperRaised,
    surfaceContainerLow = PaperRaised,
    surfaceContainer = Paper,
    surfaceContainerHigh = PaperSunken,
    outline = Color(0xFF858477),
    outlineVariant = Color(0xFFCAC6B9),
    scrim = Color.Black,
)

private val DarkScheme = darkColorScheme(
    primary = GoldDark,
    onPrimary = Color(0xFF3B2D06),
    primaryContainer = Color(0xFF594614),
    onPrimaryContainer = Color(0xFFFFEAB3),
    secondary = KeepDark,
    onSecondary = Color(0xFF103522),
    secondaryContainer = Color(0xFF264B38),
    onSecondaryContainer = Color(0xFFC9E4D4),
    error = DeleteDark,
    onError = Color(0xFF680008),
    errorContainer = Color(0xFF8C2F28),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Carbon,
    onBackground = Chalk,
    surface = Carbon,
    onSurface = Chalk,
    surfaceVariant = CarbonRaised,
    onSurfaceVariant = ChalkMuted,
    surfaceContainerLowest = CarbonSunken,
    surfaceContainerLow = Carbon,
    surfaceContainer = CarbonRaised,
    surfaceContainerHigh = Color(0xFF2B2F27),
    outline = Color(0xFF919386),
    outlineVariant = Color(0xFF464A40),
    scrim = Color.Black,
)

@Composable
fun SwipeWipeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val context = LocalContext.current
    val base = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> DarkScheme
        else -> LightScheme
    }
    val scheme = if (themeMode == ThemeMode.AMOLED) {
        base.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF080908),
            surfaceContainer = Color(0xFF111310),
        )
    } else base

    MaterialTheme(
        colorScheme = scheme,
        typography = SwipeWipeTypography,
    ) {
        val reviewColors = ReviewColors(
            keep = if (dark) KeepDark else KeepLight,
            onKeep = if (dark) Color(0xFF103522) else Color.White,
            delete = if (dark) DeleteDark else DeleteLight,
            onDelete = if (dark) Color(0xFF680008) else Color.White,
        )
        androidx.compose.runtime.CompositionLocalProvider(
            LocalReviewColors provides reviewColors,
            LocalSpacing provides Spacing(),
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
        }
    }
}

val ColorScheme.review: ReviewColors
    @Composable get() = LocalReviewColors.current
