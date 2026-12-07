package com.pocketdigicam.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Dark-only theme: the camera UI is always shown on a black body. */
private val DigicamColors = darkColorScheme(
    primary = Color(0xFFFF8A1F),
    onPrimary = Color(0xFF111111),
    background = Color(0xFF1B1B1B),
    onBackground = Color(0xFFE8E8E8),
    surface = Color(0xFF222222),
    onSurface = Color(0xFFE8E8E8),
    secondary = Color(0xFF8FA3B0),
    error = Color(0xFFFF5A4E),
)

@Composable
fun PocketDigicamTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DigicamColors, content = content)
}
