package com.panzane.iptv.ui.theme

import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    // The default highlight of the selected item can't be seen on a TV
    val ripple = RippleConfiguration(
        rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.35f, hoveredAlpha = 0.08f, pressedAlpha = 0.1f),
    )
    MaterialTheme(colorScheme = Colors) {
        CompositionLocalProvider(LocalRippleConfiguration provides ripple, content = content)
    }
}
