package com.wakebox.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** WakeBox palette: dark, calm blue accent. */
object Wb {
    val Bg = Color(0xFF1F1F23)
    val NavBar = Color(0xFF232328)
    val Surface = Color(0xFF2B2B31)
    val SurfaceHigh = Color(0xFF383840)
    val Outline = Color(0xFF4A4A52)
    val OutlineSoft = Color(0xFF3A3A42)
    val Text = Color(0xFFE6E6E9)
    val TextSecondary = Color(0xFFA9A9B2)
    val Accent = Color(0xFFA8C7FA)
    val OnAccent = Color(0xFF0B2A5C)
    val AccentContainer = Color(0xFF2C3F66)
    val SelectedCard = Color(0xFF242F48)
    val Ok = Color(0xFF81C995)
    val OkContainer = Color(0xFF1F3A2A)
    val Bad = Color(0xFFF28B82)
    val BadContainer = Color(0xFF4A2A2A)
    val Warn = Color(0xFFE0AF68)
    val SwitchOff = Color(0xFF45454D)

    val RingBg = Color(0xFF2A2A2E)
    val RingTrack = Color(0xFF272A37)
    val RingTrail = Color(0xFF263A6B)
    val RingThumb = Color(0xFF2250A8)
    val RingLabel = Color(0xFFC9DCFF)
}

private val WakeBoxColorScheme = darkColorScheme(
    primary = Wb.Accent,
    onPrimary = Wb.OnAccent,
    primaryContainer = Wb.AccentContainer,
    onPrimaryContainer = Wb.Accent,
    background = Wb.Bg,
    onBackground = Wb.Text,
    surface = Wb.Bg,
    onSurface = Wb.Text,
    surfaceVariant = Wb.Surface,
    onSurfaceVariant = Wb.TextSecondary,
    outline = Wb.Outline,
    outlineVariant = Wb.OutlineSoft,
    error = Wb.Bad
)

@Composable
fun WakeBoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = WakeBoxColorScheme, content = content)
}
