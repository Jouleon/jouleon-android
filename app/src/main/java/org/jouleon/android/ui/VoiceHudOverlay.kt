package org.jouleon.android.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.ui.theme.CyberPalette
import org.jouleon.android.voice.NanoStatus

/**
 * Voice-first floating HUD in Jouleon colors.
 * Automatically compacts to a sleek single-row bar in landscape mode so Schematic (left)
 * and Signal Plotter (right) retain maximum vertical room.
 */
@Composable
fun VoiceHudOverlay(
    isListening: Boolean,
    isProcessing: Boolean,
    rmsDb: Float,
    transcript: String,
    feedbackMessage: String,
    nanoStatus: NanoStatus,
    compact: Boolean = false,
    onVoiceOrbClick: () -> Unit,
    onPhotoImportClick: () -> Unit,
    onUndoClick: () -> Unit,
    onQuickVoicePhrase: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val idleTransition = rememberInfiniteTransition(label = "orbIdle")
    val idlePulse by idleTransition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "idlePulse",
    )
    val reactiveScale by animateFloatAsState(
        targetValue = if (isListening) (1.0f + rmsDb * 0.45f) else idlePulse,
        animationSpec = tween(90),
        label = "reactiveScale",
    )

    val bannerText = when {
        isListening && transcript.isNotBlank() -> "“$transcript”"
        isListening -> "HÖRE ZU… SCHALTUNGSBEFEHL SPRECHEN"
        isProcessing -> "ANALYSIERE LOKAL…"
        feedbackMessage.isNotBlank() -> feedbackMessage
        else -> "ORB TIPPEN ZUM SPRECHEN"
    }
    val bannerColor = when {
        isListening -> CyberPalette.NeonCyan
        isProcessing -> CyberPalette.PlasmaAmber
        else -> CyberPalette.TextPrimary
    }
    val orbColor = when {
        isListening -> CyberPalette.NeonMagenta
        isProcessing -> CyberPalette.WireBlue
        else -> CyberPalette.NeonCyan
    }

    if (compact) {
        // Landscape compact single-row HUD bar
        Row(
            modifier = modifier
                .fillMaxWidth()
                .background(CyberPalette.PanelSurface)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircleHudIcon(
                icon = Icons.Rounded.CameraAlt,
                contentDescription = "Photo schematic import",
                tint = CyberPalette.PlasmaAmber,
                borderColor = CyberPalette.NeonCyan.copy(alpha = 0.55f),
                sizeDp = 38,
                onClick = onPhotoImportClick,
            )

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(onClick = onVoiceOrbClick),
                contentAlignment = Alignment.Center,
            ) {
                VoiceOrbCanvas(orbColor, reactiveScale, 48)
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = "Voice command",
                    tint = orbColor,
                    modifier = Modifier.size(22.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CyberPalette.PanelElevated)
                    .border(
                        1.dp,
                        if (isListening) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = bannerText,
                    color = bannerColor,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            CircleHudIcon(
                icon = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = "Undo",
                tint = CyberPalette.TextPrimary,
                borderColor = CyberPalette.BorderGlow,
                sizeDp = 38,
                onClick = onUndoClick,
            )
        }
        return
    }

    // Compact portrait HUD (keeps maximum height free for both Schematic and Signal Plotter)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CyberPalette.PanelSurface.copy(alpha = 0.96f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(CyberPalette.PanelElevated)
                .border(
                    width = 1.dp,
                    color = if (isListening) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                    shape = RoundedCornerShape(10.dp),
                )
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = bannerText,
                color = bannerColor,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            listOf(
                "Tiefpass 1 kHz",
                "Buck mit Regler",
                "Buck mit Kühlkörper",
                "Zeige Verluste",
                "Bode-Diagramm",
                "Feste Temperatur 60 Grad an CP",
            ).forEach { phrase ->
                Text(
                    text = "“$phrase”",
                    color = CyberPalette.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyberPalette.VoidBg)
                        .border(1.dp, CyberPalette.BorderGlow.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .clickable { onQuickVoicePhrase(phrase) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CircleHudIcon(
                icon = Icons.Rounded.CameraAlt,
                contentDescription = "Photo schematic import",
                tint = CyberPalette.PlasmaAmber,
                borderColor = CyberPalette.NeonCyan.copy(alpha = 0.55f),
                sizeDp = 38,
                onClick = onPhotoImportClick,
            )

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clickable(onClick = onVoiceOrbClick),
                    contentAlignment = Alignment.Center,
                ) {
                    VoiceOrbCanvas(orbColor, reactiveScale, 52)
                    Icon(
                        imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = "Voice command",
                        tint = orbColor,
                        modifier = Modifier.size(23.dp),
                    )
                }
                val engineLabel = when (nanoStatus) {
                    NanoStatus.AVAILABLE -> "GEMINI NANO"
                    NanoStatus.DOWNLOADING -> "NANO LADEN…"
                    NanoStatus.DOWNLOADABLE -> "NANO BEREIT"
                    NanoStatus.CHECKING -> "NANO…"
                    NanoStatus.UNAVAILABLE -> "LOKAL"
                }
                Text(
                    text = engineLabel,
                    color = if (nanoStatus == NanoStatus.AVAILABLE) CyberPalette.MatrixEmerald else CyberPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 8.sp,
                )
            }

            CircleHudIcon(
                icon = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = "Undo",
                tint = CyberPalette.TextPrimary,
                borderColor = CyberPalette.BorderGlow,
                sizeDp = 38,
                onClick = onUndoClick,
            )
        }
    }
}

@Composable
private fun VoiceOrbCanvas(orbColor: Color, reactiveScale: Float, sizeDp: Int) {
    Canvas(modifier = Modifier.size(sizeDp.dp)) {
        val baseR = size.minDimension * 0.34f
        drawCircle(
            color = orbColor.copy(alpha = 0.14f),
            radius = (baseR * reactiveScale * 1.35f).coerceAtMost(size.minDimension * 0.5f),
        )
        drawCircle(
            color = orbColor.copy(alpha = 0.48f),
            radius = (baseR * reactiveScale * 1.08f).coerceAtMost(size.minDimension * 0.46f),
            style = Stroke(width = 2.2f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(orbColor.copy(alpha = 0.32f), CyberPalette.PanelElevated),
            ),
            radius = baseR,
        )
        drawCircle(
            color = orbColor,
            radius = baseR,
            style = Stroke(width = 2.6f),
        )
    }
}

@Composable
private fun CircleHudIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    borderColor: Color,
    sizeDp: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(CyberPalette.PanelElevated)
            .border(1.dp, borderColor, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size((sizeDp * 0.46f).dp),
        )
    }
}
