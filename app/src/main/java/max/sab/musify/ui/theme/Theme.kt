package max.sab.musify.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val MusifyColors = darkColorScheme(
    primary = Green,
    onPrimary = Color.Black,
    primaryContainer = GreenDark,
    onPrimaryContainer = TextPrimary,
    background = Background,
    onBackground = TextPrimary,
    surface = Surface,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariant,
    onSurfaceVariant = TextSecondary,
    secondary = TextSecondary,
    onSecondary = Color.Black,
    error = ErrorRed
)

@Composable
fun MusifyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MusifyColors, typography = Typography, content = content)
}
