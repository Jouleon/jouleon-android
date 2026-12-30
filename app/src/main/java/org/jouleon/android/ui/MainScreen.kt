package org.jouleon.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.ui.theme.CyberPalette
import org.jouleon.android.voice.SpeechUiState

/**
 * Slim futuristic cockpit screen:
 * - Top telemetry bar (engine status + SPLIT / SCHEMA / SCOPE view switcher)
 * - Upper viewport: Interactive holographic Schematic Viewer
 * - Lower viewport: Interactive cyber-oscilloscope / Bode Signal Plotter
 * - Bottom floating HUD: Voice-only Orb + Photo Import hook
 */
@Composable
fun MainScreen(
    uiState: CockpitUiState,
    speechState: SpeechUiState,
    onVoiceOrbClick: () -> Unit,
    onPhotoImportClick: () -> Unit,
    onUndoClick: () -> Unit,
    onQuickVoicePhrase: (String) -> Unit,
    onProbeSelected: (String) -> Unit,
    onToggleTrace: (String) -> Unit,
    onViewportChange: (ViewportMode) -> Unit,
    onDismissPhotoDialog: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CyberPalette.VoidBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Minimal futuristic header strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "JOULEON PULSE",
                    color = CyberPalette.NeonCyan,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (uiState.isSimulating) "SOLVING IN JOULEON-CORE…" else uiState.coreVersion,
                    color = CyberPalette.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 9.sp,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ViewportChip("SPLIT", uiState.viewportMode == ViewportMode.SPLIT) {
                    onViewportChange(ViewportMode.SPLIT)
                }
                ViewportChip("SCHEMA", uiState.viewportMode == ViewportMode.SCHEMATIC) {
                    onViewportChange(ViewportMode.SCHEMATIC)
                }
                ViewportChip("SCOPE", uiState.viewportMode == ViewportMode.PLOT) {
                    onViewportChange(ViewportMode.PLOT)
                }
            }
        }

        HorizontalDivider(color = CyberPalette.BorderGlow.copy(alpha = 0.6f), thickness = 1.dp)

        // Main split / full viewport
        Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (uiState.viewportMode != ViewportMode.PLOT) {
                SchematicCanvas(
                    circuit = uiState.circuit,
                    probedTarget = uiState.probedTarget,
                    nodeTelemetryVolts = uiState.nodeTelemetryVolts,
                    onProbeSelected = onProbeSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(if (uiState.viewportMode == ViewportMode.SPLIT) 0.48f else 1f),
                )
            }

            if (uiState.viewportMode == ViewportMode.SPLIT) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(CyberPalette.NeonCyan.copy(alpha = 0.35f)),
                )
            }

            if (uiState.viewportMode != ViewportMode.SCHEMATIC) {
                SignalPlotter(
                    simulation = uiState.simulation,
                    enabledTraces = uiState.enabledTraces,
                    onToggleTrace = onToggleTrace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(if (uiState.viewportMode == ViewportMode.SPLIT) 0.52f else 1f),
                )
            }
        }

        // Voice-first bottom HUD
        VoiceHudOverlay(
            isListening = speechState.isListening,
            isProcessing = uiState.isProcessingVoice,
            rmsDb = speechState.rmsDb,
            transcript = speechState.partialTranscript,
            feedbackMessage = speechState.errorMessage ?: uiState.feedbackMessage,
            nanoStatus = uiState.nanoStatus,
            onVoiceOrbClick = onVoiceOrbClick,
            onPhotoImportClick = onPhotoImportClick,
            onUndoClick = onUndoClick,
            onQuickVoicePhrase = onQuickVoicePhrase,
        )
    }

    // Photo import draft / info modal (experimental multimodal hook)
    if (uiState.photoDraft != null || uiState.photoDialogMessage != null) {
        AlertDialog(
            onDismissRequest = onDismissPhotoDialog,
            containerColor = CyberPalette.PanelElevated,
            titleContentColor = CyberPalette.NeonCyan,
            textContentColor = CyberPalette.TextPrimary,
            title = { Text("Photo Schematic Draft (On-Device)") },
            text = {
                val draft = uiState.photoDraft
                if (draft != null) {
                    val summary = buildString {
                        if (draft.components.isEmpty()) {
                            appendLine("No clear circuit symbols detected in photo.")
                        } else {
                            appendLine("Detected parts:")
                            draft.components.forEach { p ->
                                appendLine("• ${p.id} (${p.kind}) ${p.label.orEmpty()} [${p.nets.joinToString("-")}]")
                            }
                        }
                        if (draft.questions.isNotEmpty()) {
                            appendLine("\nOpen questions:")
                            draft.questions.forEach { q -> appendLine("? $q") }
                        }
                    }
                    Text(summary, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(uiState.photoDialogMessage.orEmpty(), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissPhotoDialog) {
                    Text("OK", color = CyberPalette.NeonCyan)
                }
            },
        )
    }
}

@Composable
private fun ViewportChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) CyberPalette.VoidBg else CyberPalette.TextSecondary,
        style = MaterialTheme.typography.labelMedium,
        fontSize = 10.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) CyberPalette.NeonCyan else CyberPalette.PanelElevated)
            .border(
                1.dp,
                if (selected) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
