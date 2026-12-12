package app.fader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// A mixing-desk palette: near-black panel, warm amber for anything that is "live".
private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB454),
    onPrimary = Color(0xFF2B1A00),
    primaryContainer = Color(0xFF4A3210),
    onPrimaryContainer = Color(0xFFFFDDB0),
    secondary = Color(0xFFD9C3A5),
    onSecondary = Color(0xFF3B2E1A),
    secondaryContainer = Color(0xFF2A2D35),
    onSecondaryContainer = Color(0xFFE4E2DD),
    background = Color(0xFF0F1013),
    onBackground = Color(0xFFE9E6E0),
    surface = Color(0xFF0F1013),
    onSurface = Color(0xFFE9E6E0),
    surfaceVariant = Color(0xFF262932),
    onSurfaceVariant = Color(0xFF9FA3AE),
    surfaceContainerLowest = Color(0xFF0B0C0E),
    surfaceContainerLow = Color(0xFF15171C),
    surfaceContainer = Color(0xFF191C22),
    surfaceContainerHigh = Color(0xFF21242C),
    surfaceContainerHighest = Color(0xFF2A2E37),
    outline = Color(0xFF5B606C),
    outlineVariant = Color(0xFF30343E),
    error = Color(0xFFFFB4A9),
    onError = Color(0xFF680003),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFA85A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDDB8),
    onPrimaryContainer = Color(0xFF361B00),
    secondary = Color(0xFF6F5B41),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9E4DB),
    onSecondaryContainer = Color(0xFF26221B),
    background = Color(0xFFF6F3EE),
    onBackground = Color(0xFF1B1B1D),
    surface = Color(0xFFF6F3EE),
    onSurface = Color(0xFF1B1B1D),
    surfaceVariant = Color(0xFFE3DED6),
    onSurfaceVariant = Color(0xFF5E5A54),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0EDE7),
    surfaceContainer = Color(0xFFEBE7E0),
    surfaceContainerHigh = Color(0xFFE5E1DA),
    surfaceContainerHighest = Color(0xFFDFDBD3),
    outline = Color(0xFF8A857D),
    outlineVariant = Color(0xFFCFC9C0),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
)

@Composable
fun FaderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
