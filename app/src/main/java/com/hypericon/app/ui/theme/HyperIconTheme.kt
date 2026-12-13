package com.hypericon.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val HyperIconLightColorScheme = lightColorScheme(
    primary = Color(0xFF1D1D1F),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF6E6E73),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1D1D1F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1D1D1F),
    surfaceVariant = Color(0xFFF5F5F7),
    onSurfaceVariant = Color(0xFF6E6E73),
    outline = Color(0xFFD2D2D7),
    outlineVariant = Color(0xFFE5E5EA),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
)

@Composable
fun HyperIconTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HyperIconLightColorScheme,
        content = content,
    )
}
