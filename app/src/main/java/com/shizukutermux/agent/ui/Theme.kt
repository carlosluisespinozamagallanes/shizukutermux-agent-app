package com.shizukutermux.agent.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7CDFA0),
    onPrimary = Color(0xFF003919),
    secondary = Color(0xFF8AB4F8),
    background = Color(0xFF0F1115),
    surface = Color(0xFF161A20),
    surfaceVariant = Color(0xFF222831),
    onBackground = Color(0xFFE3E6EA),
    onSurface = Color(0xFFE3E6EA),
    error = Color(0xFFFF8A80)
)

object StatusColors {
    val Ok = Color(0xFF4CD787)
    val Warn = Color(0xFFFFC857)
    val Off = Color(0xFFFF6B6B)
}

@Composable
fun AgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}
