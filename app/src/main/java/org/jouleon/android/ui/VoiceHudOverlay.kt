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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.ui.theme.CyberPalette
import org.jouleon.android.voice.NanoStatus

/**
 * Hybrid Voice + Text command HUD in Jouleon colors.
 * Includes an editable single-line command text field directly next to the Voice Orb so users
 * can type commands, quickly fix speech-recognition typos, or speak values for a tapped part.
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
    commandInput: String,
    lastTranscript: String,
    probedTarget: String?,
    compact: Boolean = false,
    onCommandInputChange: (String) -> Unit,
    onSubmitCommand: () -> Unit,
    onEditLastTranscript: () -> Unit,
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
        else -> "BEFEHL TIPPEN ODER ORB SPRECHEN"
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
    val engineLabel = when (nanoStatus) {
        NanoStatus.AVAILABLE -> "NANO"
        NanoStatus.DOWNLOADING -> "LADEN…"
        NanoStatus.DOWNLOADABLE -> "NANO"
        NanoStatus.CHECKING -> "…"
        NanoStatus.UNAVAILABLE -> "LOKAL"
    }

    val inputPlaceholder = when {
        isListening && transcript.isNotBlank() -> "“$transcript”"
        isListening -> "Höre zu…"
        !probedTarget.isNullOrBlank() && !compact -> "Befehl oder Wert für $probedTarget tippen…"
        compact -> bannerText
        else -> "Befehl tippen (z. B. Tiefpass 1 kHz)…"
    }

    if (compact) {
        // Landscape compact single-row HUD bar with inline text command input
        Row(
            modifier = modifier
                .fillMaxWidth()
                .background(CyberPalette.PanelSurface)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircleHudIcon(
                icon = Icons.Rounded.CameraAlt,
                contentDescription = "Photo schematic import",
                tint = CyberPalette.PlasmaAmber,
                borderColor = CyberPalette.NeonCyan.copy(alpha = 0.55f),
                sizeDp = 34,
                onClick = onPhotoImportClick,
            )

            CommandTextInputField(
                value = commandInput,
                placeholder = inputPlaceholder,
                isListening = isListening,
                onValueChange = onCommandInputChange,
                onSubmit = onSubmitCommand,
                modifier = Modifier.weight(1f),
            )

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clickable(onClick = onVoiceOrbClick),
                contentAlignment = Alignment.Center,
            ) {
                VoiceOrbCanvas(orbColor, reactiveScale, 42)
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = "Voice command",
                    tint = orbColor,
                    modifier = Modifier.size(19.dp),
                )
            }

            CircleHudIcon(
                icon = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = "Undo",
                tint = CyberPalette.TextPrimary,
                borderColor = CyberPalette.BorderGlow,
                sizeDp = 34,
                onClick = onUndoClick,
            )
        }
        return
    }

    // Compact portrait HUD: status banner + quick chips + unified [Camera | Text Input + Send | Mic Orb | Undo]
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CyberPalette.PanelSurface.copy(alpha = 0.96f))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(CyberPalette.PanelElevated)
                .border(
                    width = 1.dp,
                    color = if (isListening) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                    shape = RoundedCornerShape(9.dp),
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = bannerText,
                color = bannerColor,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (lastTranscript.isNotBlank() && !isListening) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "Letzten Befehl bearbeiten",
                    tint = CyberPalette.TextSecondary,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable(onClick = onEditLastTranscript),
                )
            }
            Text(
                text = engineLabel,
                color = if (nanoStatus == NanoStatus.AVAILABLE) CyberPalette.MatrixEmerald else CyberPalette.TextMuted,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 9.sp,
                maxLines = 1,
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
                "Neues Schema",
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

        Spacer(Modifier.height(5.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CircleHudIcon(
                icon = Icons.Rounded.CameraAlt,
                contentDescription = "Photo schematic import",
                tint = CyberPalette.PlasmaAmber,
                borderColor = CyberPalette.NeonCyan.copy(alpha = 0.55f),
                sizeDp = 34,
                onClick = onPhotoImportClick,
            )

            CommandTextInputField(
                value = commandInput,
                placeholder = inputPlaceholder,
                isListening = isListening,
                onValueChange = onCommandInputChange,
                onSubmit = onSubmitCommand,
                modifier = Modifier.weight(1f),
            )

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(onClick = onVoiceOrbClick),
                contentAlignment = Alignment.Center,
            ) {
                VoiceOrbCanvas(orbColor, reactiveScale, 44)
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = "Voice command",
                    tint = orbColor,
                    modifier = Modifier.size(20.dp),
                )
            }

            CircleHudIcon(
                icon = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = "Undo",
                tint = CyberPalette.TextPrimary,
                borderColor = CyberPalette.BorderGlow,
                sizeDp = 34,
                onClick = onUndoClick,
            )
        }
    }
}

@Composable
private fun CommandTextInputField(
    value: String,
    placeholder: String,
    isListening: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hasText = value.isNotBlank()

    fun triggerSend() {
        if (value.isNotBlank()) {
            onSubmit()
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(CyberPalette.VoidBg)
            .border(
                width = 1.dp,
                color = when {
                    isListening -> CyberPalette.NeonCyan
                    hasText -> CyberPalette.NeonCyan.copy(alpha = 0.85f)
                    else -> CyberPalette.BorderGlow
                },
                shape = RoundedCornerShape(11.dp),
            )
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = CyberPalette.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = CyberPalette.TextPrimary,
                    fontSize = 12.sp,
                ),
                cursorBrush = SolidColor(CyberPalette.NeonCyan),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { triggerSend() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (hasText) CyberPalette.NeonCyan else CyberPalette.PanelElevated,
                )
                .clickable(enabled = hasText) { triggerSend() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = "Befehl senden",
                tint = if (hasText) CyberPalette.VoidBg else CyberPalette.TextMuted,
                modifier = Modifier.size(15.dp),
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
            modifier = Modifier.size((sizeDp * 0.48f).dp),
        )
    }
}
