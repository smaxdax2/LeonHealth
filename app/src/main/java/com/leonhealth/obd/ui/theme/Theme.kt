package com.leonhealth.obd.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val HealthEmerald = Color(0xFF10B981)
val HealthCyan = Color(0xFF06B6D4)
val HealthAmber = Color(0xFFF59E0B)
val HealthRed = Color(0xFFEF4444)
val HealthSlateBg = Color(0xFF0B1120)
val HealthSurface = Color(0xFF131C31)
val HealthSurfaceVariant = Color(0xFF1E293B)

private val DarkScheme = darkColorScheme(
    primary = HealthEmerald,
    onPrimary = Color(0xFF022C22),
    secondary = HealthCyan,
    background = HealthSlateBg,
    surface = HealthSurface,
    surfaceVariant = HealthSurfaceVariant,
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8)
)

@Composable
fun LeonHealthTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
