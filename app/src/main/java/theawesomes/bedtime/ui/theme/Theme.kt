package theawesomes.bedtime.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme()

private val LightColorScheme = lightColorScheme()

/**
 * Template-style Material 3 theme. Uses dynamic color (Android 12+) when available,
 * otherwise the Material 3 baseline light or dark scheme.
 */
@Composable
fun BedtimeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}

/**
 * Fixed colours of the control box card (story #124 (f)), independent of dynamic colour and
 * dark mode: every text and the sliders' thumb and active track have at least 7:1 contrast
 * against [ControlBoxBackground] (white about 15:1, [ControlBoxAccent] about 10:1).
 */
val ControlBoxBackground = Color(0xFF1A2340)
val ControlBoxText = Color(0xFFFFFFFF)
val ControlBoxAccent = Color(0xFFFFCC80)
val ControlBoxInactiveTrack = Color(0xFF4A5578)

private val ControlBoxColorScheme = darkColorScheme(
    primary = ControlBoxAccent,
    onPrimary = ControlBoxBackground,
    secondary = ControlBoxAccent,
    onSecondary = ControlBoxBackground,
    surface = ControlBoxBackground,
    onSurface = ControlBoxText,
    surfaceVariant = ControlBoxInactiveTrack,
    onSurfaceVariant = ControlBoxText,
    secondaryContainer = ControlBoxInactiveTrack,
    onSecondaryContainer = ControlBoxText,
    background = ControlBoxBackground,
    onBackground = ControlBoxText,
    outline = ControlBoxAccent,
)

/** The control box's own fixed colour scheme, used inside the card and the splash. */
@Composable
fun ControlBoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ControlBoxColorScheme, typography = MaterialTheme.typography, content = content)
}
