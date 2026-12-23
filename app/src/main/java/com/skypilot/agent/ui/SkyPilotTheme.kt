package com.skypilot.agent.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object SkyColors {
    val Bg = Color(0xFF070B14)
    val Surface = Color(0xFF0F172A)
    val SurfaceElevated = Color(0xFF162138)
    val Border = Color(0xFF24334E)
    val Sky = Color(0xFF38BDF8)
    val SkyBright = Color(0xFF7DD3FC)
    val Violet = Color(0xFFA78BFA)
    val Green = Color(0xFF22C55E)
    val Amber = Color(0xFFF59E0B)
    val Red = Color(0xFFEF4444)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
}

private val SkyPilotDarkScheme = darkColorScheme(
    primary = SkyColors.Sky,
    onPrimary = Color(0xFF06101E),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = SkyColors.Violet,
    onSecondary = Color(0xFF110A2B),
    background = SkyColors.Bg,
    onBackground = SkyColors.TextPrimary,
    surface = SkyColors.Surface,
    onSurface = SkyColors.TextPrimary,
    surfaceVariant = SkyColors.SurfaceElevated,
    onSurfaceVariant = SkyColors.TextSecondary,
    outline = SkyColors.Border,
    error = SkyColors.Red,
    onError = Color.White
)

@Composable
fun SkyPilotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkyPilotDarkScheme,
        content = content
    )
}
