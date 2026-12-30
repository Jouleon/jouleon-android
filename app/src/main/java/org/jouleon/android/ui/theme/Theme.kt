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
 * Cyber-oscilloscope dark color tokens for the futuristic Jouleon Android cockpit.
 */
object CyberPalette {
    val VoidBg = Color(0xFF05080F)
    val PanelSurface = Color(0xFF0A1120)
    val PanelElevated = Color(0xFF101B30)
    val GridLine = Color(0xFF132238)
    val GridMajor = Color(0xFF1D3354)
    val BorderGlow = Color(0xFF1F4068)

    val NeonCyan = Color(0xFF00F0FF)
    val PlasmaAmber = Color(0xFFFFB800)
    val MatrixEmerald = Color(0xFF00FF9D)
    val NeonMagenta = Color(0xFFFF2E93)
    val Ultraviolet = Color(0xFFA855F7)

    val TextPrimary = Color(0xFFE6F1FF)
    val TextSecondary = Color(0xFF7B93B2)
    val TextMuted = Color(0xFF475C78)
    val ErrorRed = Color(0xFFFF4D6D)

    val TraceColors = listOf(
        NeonCyan,
        PlasmaAmber,
        MatrixEmerald,
        NeonMagenta,
        Ultraviolet,
    )
}

private val JouleonDarkColors = darkColorScheme(
    primary = CyberPalette.NeonCyan,
    onPrimary = CyberPalette.VoidBg,
    secondary = CyberPalette.PlasmaAmber,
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
