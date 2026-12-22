package com.flaxeo.iptv.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Colors = darkColorScheme(
    primary = Color(0xFF4FC3F7),
    onPrimary = Color(0xFF00243A),
    primaryContainer = Color(0xFF0D3B5C),
    onPrimaryContainer = Color(0xFFCDEBFF),
    secondary = Color(0xFFFFB74D),
    background = Color(0xFF101418),
    surface = Color(0xFF101418),
    surfaceContainer = Color(0xFF1A2027),
    surfaceContainerHigh = Color(0xFF232A32),
    surfaceVariant = Color(0xFF26303A),
)

@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
