package cumulus.battery.stats.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

open class CumulusColor(
    val blue: Color,
    val yellow: Color,
    val pink: Color,
    val purple: Color,
    val danger: Color,
    val badgeBlueBg: Color,
    val badgeBlueFg: Color,
    val badgeGreenBg: Color,
    val badgeGreenFg: Color,
    val popupShadow: Color,
    val popupBorder: Color
)

object CumulusLightColor : CumulusColor(
    blue = Color(0xFF1A6AE6),
    yellow = Color(0xFFFFB000),
    pink = Color(0xFF9A4675),
    purple = Color(0xFF4F3E9C),
    danger = Color(0xFFD93025),
    badgeBlueBg = Color(0xFFE7F1FF),
    badgeBlueFg = Color(0xFF1A6AE6),
    badgeGreenBg = Color(0xFFE7F6EC),
    badgeGreenFg = Color(0xFF1E7E45),
    popupShadow = Color(0x24000000),
    popupBorder = Color(0x59E0E0E0)
)

object CumulusDarkColor : CumulusColor(
    blue = Color(0xFF3D8AFF),
    yellow = Color(0xFFFFA500),
    pink = Color(0xFFC05F97),
    purple = Color(0xFF6A5ACD),
    danger = Color(0xFFFF6B6B),
    badgeBlueBg = Color(0xFF203B60),
    badgeBlueFg = Color(0xFF81B5FF),
    badgeGreenBg = Color(0xFF193826),
    badgeGreenFg = Color(0xFF6DD595),
    popupShadow = Color(0x7A000000),
    popupBorder = Color(0xB3404040)
)

@Composable
fun cumulusColor(): CumulusColor {
    return when {
        isSystemInDarkTheme() -> CumulusDarkColor
        else -> CumulusLightColor
    }
}