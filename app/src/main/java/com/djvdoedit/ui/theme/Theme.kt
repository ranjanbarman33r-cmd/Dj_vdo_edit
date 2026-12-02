package com.djvdoedit.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val EditorColors = darkColorScheme(
    primary = Color(0xFFFF6A3D),
    onPrimary = Color(0xFF1A0A04),
    secondary = Color(0xFF7DD3FC),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFE6E8EC),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFE6E8EC),
    surfaceVariant = Color(0xFF232833),
    onSurfaceVariant = Color(0xFFB4BAC6),
)

/** Colours of the editor chrome, sampled from the reference design. */
object EditorPalette {
    val Bar = Color(0xFF1C1C1E)
    val PreviewBg = Color(0xFF25272B)
    val Pill = Color(0xFF2B2C31)
    val Handle = Color(0xFF5E616A)
    val Accent = Color(0xFF2EE6A8)
    val Marker = Color(0xFFD9456F)
    val TickMajor = Color(0xFF8A8D95)
    val TickMinor = Color(0xFF4A4C52)
    val BarBase = Color(0xFF3A3D45)
    val Icon = Color(0xFFD8D9DD)
    val IconDisabled = Color(0xFF5A5C62)
}

/** A video editor reads best on a dark canvas, so the app is dark regardless of the system setting. */
@Composable
fun DjTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE")
    val systemDark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = EditorColors, content = content)
}
