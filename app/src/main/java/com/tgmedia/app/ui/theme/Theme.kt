package com.tgmedia.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF002E69),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFE3E3E3),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFE3E3E3)
)

@Composable
fun TGMediaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}
