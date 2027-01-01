package app.circleselect.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Colours of the overlay, which is always dark so it reads over any screenshot. */
object Overlay {
    val Bar = Color(0xFF1E1F24)
    val BarRaised = Color(0xFF2B2C31)
    val Tonal = Color(0xFF3A3B41)
    val OnBar = Color(0xFFE3E2E6)
    val OnBarMuted = Color(0xFFC4C6CF)
    val Accent = Color(0xFFA8C7FA)
    val OnAccent = Color(0xFF062E6F)
    val Selection = Color(0x614C8DF6)
    val Handle = Color(0xFF2F6FED)
    val Veil = Color(0x80080A10)
    val VeilDeep = Color(0xA8080A10)
}

@Composable
fun CircleSelectTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when {
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun OverlayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Overlay.Accent, onPrimary = Overlay.OnAccent,
            surface = Overlay.Bar, onSurface = Overlay.OnBar,
            surfaceContainerHigh = Overlay.BarRaised,
        ),
        content = content,
    )
}

