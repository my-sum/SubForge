package com.subforge.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val StudioDarkColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF062030),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFFFACC15),
    onSecondary = Color(0xFF1F1900),
    secondaryContainer = Color(0xFF423600),
    onSecondaryContainer = Color(0xFFFEF08A),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF022C22),
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF161A23),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1F2533),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0A0A)
)

@Composable
fun SubForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        content = content
    )
}
