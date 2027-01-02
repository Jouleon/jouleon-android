package org.jouleon.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Official Jouleon dark color palette derived from:
 * - Jouleon brand mark (`assets/logo.svg`): slate navy `#2C3449`, warm ivory `#F5F1E6`, amber gold `#D0A14D`
 * - Jouleon desktop/Flutter theme (`app.dart`): deep-orange accent `#E86A33`
 * - Jouleon scientific plot traces (`line_plot.dart`): Okabe-Ito colorblind-safe series
 */
object CyberPalette {
    // Deep Jouleon Slate Navy surfaces
    val VoidBg = Color(0xFF141926)
    val PanelSurface = Color(0xFF1C2233)
    val PanelElevated = Color(0xFF2C3449) // Exact Jouleon logo tile navy
    val GridLine = Color(0xFF263047)
    val GridMajor = Color(0xFF394664)
    val BorderGlow = Color(0xFF425172)

    // Official Jouleon Brand Accents
    val NeonCyan = Color(0xFFD0A14D)       // Primary Jouleon Amber Gold (logo tail)
    val PlasmaAmber = Color(0xFFF5F1E6)    // Jouleon Warm Ivory (logo curve)
    val MatrixEmerald = Color(0xFF009E73)  // Jouleon Okabe-Ito Emerald Teal
    val NeonMagenta = Color(0xFFE86A33)    // Jouleon Deep Orange (recording / switch accent)
    val Ultraviolet = Color(0xFFCC79A7)    // Jouleon Okabe-Ito Mauve / Op-Amp
    val WireBlue = Color(0xFF56B4E9)       // Jouleon Okabe-Ito Sky Blue

    val TextPrimary = Color(0xFFF5F1E6)    // Warm Ivory
    val TextSecondary = Color(0xFFA6B1C9)
    val TextMuted = Color(0xFF6E7B96)
    val ErrorRed = Color(0xFFE5534B)

    // Official Jouleon scientific plot palette (from jouleon-app line_plot.dart, dark-surface order)
    val TraceColors = listOf(
        Color(0xFF56B4E9), // Sky Blue (primary V(OUT))
        Color(0xFFD0A14D), // Jouleon Gold-Amber (V(IN) / reference)
        Color(0xFF009E73), // Okabe-Ito Emerald Teal (currents)
        Color(0xFFCC79A7), // Okabe-Ito Rose Magenta
        Color(0xFFE86A33), // Jouleon Deep Orange
        Color(0xFFF0E442), // Okabe-Ito Yellow
        Color(0xFF9D8CFF), // Violet
        Color(0xFFF5F1E6), // Jouleon Warm Ivory
    )
}

private val JouleonDarkColors = darkColorScheme(
    primary = CyberPalette.NeonCyan,
    onPrimary = CyberPalette.VoidBg,
    secondary = CyberPalette.WireBlue,
    onSecondary = CyberPalette.VoidBg,
    tertiary = CyberPalette.MatrixEmerald,
    background = CyberPalette.VoidBg,
    onBackground = CyberPalette.TextPrimary,
    surface = CyberPalette.PanelSurface,
    onSurface = CyberPalette.TextPrimary,
    surfaceVariant = CyberPalette.PanelElevated,
    onSurfaceVariant = CyberPalette.TextSecondary,
    error = CyberPalette.ErrorRed,
    outline = CyberPalette.BorderGlow,
)

private val CyberTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = 0.8.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.6.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
    ),
)

@Composable
fun JouleonCyberTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = JouleonDarkColors,
        typography = CyberTypography,
        content = content,
    )
}
