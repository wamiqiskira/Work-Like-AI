package org.hyperstarit.keepitapp.work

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
import org.hyperstarit.keepitapp.data.ThemePref
import org.hyperstarit.keepitapp.ui.theme.Typography

val LocalReducedMotion = staticCompositionLocalOf { false }
private val Light = lightColorScheme(
    primary = Color(0xFF38583B), onPrimary = Color.White,
    primaryContainer = Color(0xFFE1EAD8), onPrimaryContainer = Color(0xFF233C25),
    secondary = Color(0xFF62695D), onSecondary = Color.White,
    background = Color(0xFFF7F7F2), onBackground = Color(0xFF20251E),
    surface = Color(0xFFFEFEFA), onSurface = Color(0xFF20251E),
    surfaceVariant = Color(0xFFEEEFE7), onSurfaceVariant = Color(0xFF62695D),
    outline = Color(0xFF7B8375), outlineVariant = Color(0xFFDDE1D5),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFC2D7AB), onPrimary = Color(0xFF1D351E),
    primaryContainer = Color(0xFF2C402A), onPrimaryContainer = Color(0xFFDDEAD1),
    secondary = Color(0xFFB9C2B1), onSecondary = Color(0xFF273024),
    background = Color(0xFF151A16), onBackground = Color(0xFFEDF0E7),
    surface = Color(0xFF1C221D), onSurface = Color(0xFFEDF0E7),
    surfaceVariant = Color(0xFF272E26), onSurfaceVariant = Color(0xFFB5BEB0),
    outline = Color(0xFF828D7C), outlineVariant = Color(0xFF343E32),
)

@Composable
fun WorkTheme(pref: ThemePref, reducedMotion: Boolean, content: @Composable () -> Unit) {
    val dark = when (pref) { ThemePref.Light -> false; ThemePref.System -> isSystemInDarkTheme(); else -> true }
    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light, typography = Typography,
            shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)),
            content = content,
        )
    }
}
