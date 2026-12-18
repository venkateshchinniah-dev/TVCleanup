package com.livetv.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = TvFocusRing,
    secondary = TvGold,
    tertiary = TvFocusGlow,
    background = TvBackground,
    surface = TvSurface,
    onPrimary = TvTextPrimary,
    onSecondary = TvBackground,
    onBackground = TvTextPrimary,
    onSurface = TvTextPrimary
)

@Composable
fun LiveTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = TvTypography,
        content = content
    )
}
