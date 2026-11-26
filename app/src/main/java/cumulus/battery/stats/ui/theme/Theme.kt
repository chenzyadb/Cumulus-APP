package cumulus.battery.stats.ui.theme

import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView

private val DefaultLightScrim = AndroidColor.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DefaultDarkScrim = AndroidColor.argb(0x80, 0x1b, 0x1b, 0x1b)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    secondary = Color(0xFF888888),
    tertiary = Color(0xFF404040),
    background = Color(0xFF000000),
    surface = Color(0xFF202020),
    outline = Color(0xFF888888)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF000000),
    secondary = Color(0xFF888888),
    tertiary = Color(0xFFE0E0E0),
    background = Color(0xFFF8F8F8),
    surface = Color(0xFFFFFFFF),
    outline = Color(0xFF888888)
)

fun ComponentActivity.enableCumulusEdgeToEdge() {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(
            AndroidColor.TRANSPARENT,
            AndroidColor.TRANSPARENT
        ),
        navigationBarStyle = SystemBarStyle.auto(
            DefaultLightScrim,
            DefaultDarkScrim
        )
    )
}

fun ComponentActivity.enableCumulusEdgeToEdge(darkTheme: Boolean) {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(
            AndroidColor.TRANSPARENT,
            AndroidColor.TRANSPARENT
        ) { darkTheme },
        navigationBarStyle = SystemBarStyle.auto(
            DefaultLightScrim,
            DefaultDarkScrim
        ) { darkTheme }
    )
}

@Composable
fun CumulusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        DisposableEffect(view, darkTheme) {
            (view.context as? ComponentActivity)?.enableCumulusEdgeToEdge(darkTheme)
            onDispose {}
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
