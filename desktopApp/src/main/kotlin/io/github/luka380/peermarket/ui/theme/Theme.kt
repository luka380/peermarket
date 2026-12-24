package io.github.luka380.peermarket.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.luka380.peermarket.ui.store.ThemeChoice

/** Colours with a fixed meaning, next to those of the Material theme. */
class Signals(val good: Color, val warning: Color, val bad: Color, val quiet: Color)

val LocalSignals = staticCompositionLocalOf { lightSignals }

private val lightSignals = Signals(Color(0xFF1B7F4B), Color(0xFF9A5B00), Color(0xFFB3261E), Color(0xFF5B6472))
private val darkSignals = Signals(Color(0xFF6CD49B), Color(0xFFF2B75C), Color(0xFFFF8A80), Color(0xFF9AA4B2))

private val light =
    lightColorScheme(
        primary = Color(0xFF0B5FA5),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD6E7F8),
        onPrimaryContainer = Color(0xFF06304F),
        secondaryContainer = Color(0xFFD5DBE3),
        background = Color(0xFFF3F5F8),
        onBackground = Color(0xFF1A2029),
        surface = Color.White,
        onSurface = Color(0xFF1A2029),
        surfaceVariant = Color(0xFFE9EDF2),
        onSurfaceVariant = Color(0xFF4A5361),
        outline = Color(0xFF8A94A3),
        outlineVariant = Color(0xFFD5DBE3),
        error = Color(0xFFB3261E),
    )

private val dark =
    darkColorScheme(
        primary = Color(0xFF8CC4F5),
        onPrimary = Color(0xFF06304F),
        primaryContainer = Color(0xFF1D4263),
        onPrimaryContainer = Color(0xFFD6E7F8),
        secondaryContainer = Color(0xFF323B48),
        background = Color(0xFF10141A),
        onBackground = Color(0xFFE4E8EE),
        surface = Color(0xFF181D25),
        onSurface = Color(0xFFE4E8EE),
        surfaceVariant = Color(0xFF242B36),
        onSurfaceVariant = Color(0xFFB4BDCA),
        outline = Color(0xFF7A8594),
        outlineVariant = Color(0xFF323B48),
        error = Color(0xFFFF8A80),
    )

private val shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(10.dp))

@Composable
fun PeerMarketTheme(choice: ThemeChoice, content: @Composable () -> Unit) {
    val useDark =
        when (choice) {
            ThemeChoice.SYSTEM -> isSystemInDarkTheme()
            ThemeChoice.LIGHT -> false
            ThemeChoice.DARK -> true
        }
    CompositionLocalProvider(LocalSignals provides if (useDark) darkSignals else lightSignals) {
        MaterialTheme(colorScheme = if (useDark) dark else light, shapes = shapes, content = content)
    }
}
