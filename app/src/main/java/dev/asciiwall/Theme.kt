package dev.asciiwall

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Scheme = darkColorScheme(
    primary = Color(0xFF7DF0A8),
    onPrimary = Color(0xFF00391C),
    primaryContainer = Color(0xFF1B3A2A),
    onPrimaryContainer = Color(0xFFB4F5CB),
    secondary = Color(0xFFB7CCBC),
    onSecondary = Color(0xFF223529),
    secondaryContainer = Color(0xFF2B3A30),
    onSecondaryContainer = Color(0xFFD3E8D8),
    background = Color(0xFF0E1110),
    onBackground = Color(0xFFE0E4E0),
    surface = Color(0xFF0E1110),
    onSurface = Color(0xFFE0E4E0),
    surfaceVariant = Color(0xFF3F4942),
    onSurfaceVariant = Color(0xFFBFC9C1),
    outline = Color(0xFF89938B),
    outlineVariant = Color(0xFF3F4942),
    surfaceContainerLowest = Color(0xFF090C0B),
    surfaceContainerLow = Color(0xFF131715),
    surfaceContainer = Color(0xFF171B19),
    surfaceContainerHigh = Color(0xFF1E2321),
    surfaceContainerHighest = Color(0xFF282D2A),
)

@Composable
fun AsciiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
