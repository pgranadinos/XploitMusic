package com.xploitmusic.app.core.theme

import android.app.Activity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

enum class AppTheme {
    NOCHE,
    ARENA
}

val ColorScheme.warning: Color
    get() = if (this.background == ArenaBackground) ArenaWarning else NocheWarning

val ColorScheme.textAccent: Color
    get() = if (this.background == ArenaBackground) this.primary else NochePrimaryLight

val NocheColorScheme = darkColorScheme(
    primary = NochePrimary,
    onPrimary = NocheOnPrimary,
    primaryContainer = NochePrimaryLight,
    onPrimaryContainer = NocheOnPrimary,
    secondary = NochePrimary,
    onSecondary = NocheOnPrimary,
    secondaryContainer = NocheCard,
    onSecondaryContainer = NocheTextPrimary,
    tertiary = NochePrimaryLight,
    onTertiary = NocheOnPrimary,
    background = NocheBackground,
    surface = NocheSurface,
    surfaceVariant = NocheCard,
    surfaceContainerLowest = NocheBackground,
    surfaceContainerLow = NocheSurface,
    surfaceContainer = NocheSurface,
    surfaceContainerHigh = NocheCard,
    surfaceContainerHighest = NocheBorder,
    onBackground = NocheTextPrimary,
    onSurface = NocheTextPrimary,
    onSurfaceVariant = NocheTextSecondary,
    error = AuraErrorTheme,
    onError = NocheOnPrimary,
    outline = NocheBorder,
    outlineVariant = NocheBorder,
    surfaceTint = Color.Transparent
)

val ArenaColorScheme = lightColorScheme(
    primary = ArenaPrimary,
    onPrimary = ArenaOnPrimary,
    primaryContainer = ArenaPrimaryLight,
    onPrimaryContainer = ArenaTextPrimary,
    secondary = ArenaPrimary,
    onSecondary = ArenaOnPrimary,
    secondaryContainer = ArenaCard,
    onSecondaryContainer = ArenaTextPrimary,
    tertiary = ArenaPrimaryLight,
    onTertiary = ArenaOnPrimary,
    background = ArenaBackground,
    surface = ArenaSurface,
    surfaceVariant = ArenaCard,
    surfaceContainerLowest = ArenaBackground,
    surfaceContainerLow = ArenaBackground,
    surfaceContainer = ArenaCard,
    surfaceContainerHigh = ArenaCard,
    surfaceContainerHighest = ArenaBorder,
    onBackground = ArenaTextPrimary,
    onSurface = ArenaTextPrimary,
    onSurfaceVariant = ArenaTextSecondary,
    error = ArenaError,
    onError = ArenaOnPrimary,
    outline = ArenaBorder,
    outlineVariant = ArenaBorder,
    surfaceTint = Color.Transparent
)

@Composable
fun XploitMusicTheme(
    themeMode: AppTheme = AppTheme.NOCHE,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppTheme.NOCHE -> NocheColorScheme
        AppTheme.ARENA -> ArenaColorScheme
    }

    val isLight = themeMode == AppTheme.ARENA

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            window.navigationBarColor = colorScheme.surface.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = isLight
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = isLight
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = XploitShapes,
        content = content
    )
}
