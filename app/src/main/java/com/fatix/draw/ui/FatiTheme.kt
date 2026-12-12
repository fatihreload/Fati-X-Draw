package com.fatix.draw.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFF8B5CF6), background = Color(0xFF0F0A1E), surface = Color(0xFF1A1426)
)
private val Light = lightColorScheme(
    primary = Color(0xFF6D28D9), background = Color(0xFFF5F3FA), surface = Color(0xFFFFFFFF)
)

@Composable
fun FatiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
