package app.postfocus.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Scheme = darkColorScheme(
    primary = Color(0xFF7FB2FF),
    onPrimary = Color(0xFF00213F),
    secondary = Color(0xFFB9C7E0),
    background = Color(0xFF0E1116),
    surface = Color(0xFF161B22),
    surfaceVariant = Color(0xFF1F2630),
    onBackground = Color(0xFFE8EEF7),
    onSurface = Color(0xFFE8EEF7),
    onSurfaceVariant = Color(0xFFB4BDC9),
    error = Color(0xFFFF8A80),
)

/** Thème sombre unique : mieux adapté à la retouche photo et à l'usage en extérieur sur OLED. */
@Composable
fun PostFocusTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
