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
 * Voice-first futuristic floating HUD:
 * - Pulsing reactive Voice Orb driven by microphone RMS amplitude
 * - Live streaming transcript + command feedback pill
 * - On-device photo import trigger (hook for future camera/sketch import)
 * - Quick voice phrase chips (zero form menus or keyboards)
 */
@Composable
fun VoiceHudOverlay(
    isListening: Boolean,
    isProcessing: Boolean,
    rmsDb: Float,
    transcript: String,
    feedbackMessage: String,
    nanoStatus: NanoStatus,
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

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, CyberPalette.VoidBg.copy(alpha = 0.96f)),
                ),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Live transcript or latest command feedback banner
        val bannerText = when {
            isListening && transcript.isNotBlank() -> "“$transcript”"
            isListening -> "LISTENING… SPEAK CIRCUIT COMMAND"
            isProcessing -> "PARSING ON-DEVICE…"
            feedbackMessage.isNotBlank() -> feedbackMessage
            else -> "TAP ORB TO SPEAK"
        }
        val bannerColor = when {
            isListening -> CyberPalette.NeonCyan
            isProcessing -> CyberPalette.PlasmaAmber
            else -> CyberPalette.TextPrimary
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CyberPalette.PanelElevated.copy(alpha = 0.9f))
                .border(
                    width = 1.dp,
                    color = if (isListening) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(
                text = bannerText,
                color = bannerColor,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(6.dp))

        // Spoken phrase examples (tappable as voice macros for hands-on demo / emulator use)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "Tiefpass 1 kHz",
                "Buck 24V auf 12V",
                "RLC Schwingkreis 5 kHz",
                "Bode-Diagramm",
                "Setze R1 auf 4,7 kΩ",
                "Gleichrichter",
            ).forEach { phrase ->
                Text(
                    text = "“$phrase”",
                    color = CyberPalette.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CyberPalette.PanelSurface)
                        .border(1.dp, CyberPalette.BorderGlow.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .clickable { onQuickVoicePhrase(phrase) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Main control bar: Photo Import | Pulsing Voice Orb | Undo
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            // Photo import entry point (future multimodal schematic import)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CyberPalette.PanelElevated)
                        .border(1.dp, CyberPalette.PlasmaAmber.copy(alpha = 0.6f), CircleShape)
                        .clickable(onClick = onPhotoImportClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = "Photo schematic import",
                        tint = CyberPalette.PlasmaAmber,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = "PHOTO",
                    color = CyberPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }

            // Center Holographic Voice Orb
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clickable(onClick = onVoiceOrbClick),
                    contentAlignment = Alignment.Center,
                ) {
                    val orbColor = when {
                        isListening -> CyberPalette.NeonMagenta
                        isProcessing -> CyberPalette.PlasmaAmber
                        else -> CyberPalette.NeonCyan
                    }
                    Canvas(modifier = Modifier.size(72.dp)) {
                        val baseR = size.minDimension * 0.34f
                        drawCircle(
                            color = orbColor.copy(alpha = 0.14f),
                            radius = (baseR * reactiveScale * 1.35f).coerceAtMost(size.minDimension * 0.5f),
                        )
                        drawCircle(
                            color = orbColor.copy(alpha = 0.45f),
                            radius = (baseR * reactiveScale * 1.08f).coerceAtMost(size.minDimension * 0.46f),
                            style = Stroke(width = 2.2f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(orbColor.copy(alpha = 0.35f), CyberPalette.PanelElevated),
                            ),
                            radius = baseR,
                        )
                        drawCircle(
                            color = orbColor,
                            radius = baseR,
                            style = Stroke(width = 2.6f),
                        )
                    }
                    Icon(
                        imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = "Voice command",
                        tint = if (isListening) CyberPalette.NeonMagenta else CyberPalette.NeonCyan,
                        modifier = Modifier.size(28.dp),
                    )
                }
                val engineLabel = when (nanoStatus) {
                    NanoStatus.AVAILABLE -> "GEMINI NANO · LOCAL"
                    NanoStatus.DOWNLOADING -> "NANO DOWNLOADING…"
                    NanoStatus.DOWNLOADABLE -> "NANO READY"
                    NanoStatus.CHECKING -> "CHECKING NANO…"
                    NanoStatus.UNAVAILABLE -> "LOCAL VOICE ENGINE"
                }
                Text(
                    text = engineLabel,
                    color = if (nanoStatus == NanoStatus.AVAILABLE) CyberPalette.MatrixEmerald else CyberPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 9.sp,
                )
            }

            // Quick Undo
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CyberPalette.PanelElevated)
                        .border(1.dp, CyberPalette.BorderGlow, CircleShape)
                        .clickable(onClick = onUndoClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Undo",
                        tint = CyberPalette.TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = "UNDO",
                    color = CyberPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}
