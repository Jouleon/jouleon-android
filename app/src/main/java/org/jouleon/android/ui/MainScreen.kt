package org.jouleon.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
 * Slim Jouleon Schematic Android cockpit screen:
 * - Official Jouleon-S logo + Jouleon slate-navy / amber-gold / ivory palette
 * - Portrait SPLIT: Schematic (top) + Signal Plotter / Losses (bottom)
 * - Landscape SPLIT: Schematic (LEFT) + Signal Plotter / Losses (RIGHT) with compact voice bar
 * - Prominent SPLIT | SCHEMA | PLOT buttons, ? Help sheet, and VERLUSTE panel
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
    onToggleLossesPanel: () -> Unit,
    onSelectJunctionTemp: (Double) -> Unit,
    onOpenHelp: () -> Unit,
    onDismissHelp: () -> Unit,
    onDismissPhotoDialog: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(CyberPalette.VoidBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        val isLandscape = maxWidth > maxHeight

        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar with official Jouleon-S logo + SPLIT / SCHEMA / PLOT + ? Help button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = if (isLandscape) 4.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JouleonLogoMark(modifier = Modifier.size(if (isLandscape) 26.dp else 32.dp))
                    Column {
                        Text(
                            text = "JOULEON S",
                            color = CyberPalette.TextPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (!isLandscape) {
                            Text(
                                text = if (uiState.isSimulating) "SOLVING IN JOULEON-CORE…" else uiState.coreVersion,
                                color = CyberPalette.TextMuted,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 9.sp,
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    ViewportChip("SPLIT", uiState.viewportMode == ViewportMode.SPLIT) {
                        onViewportChange(ViewportMode.SPLIT)
                    }
                    ViewportChip("SCHEMA", uiState.viewportMode == ViewportMode.SCHEMATIC) {
                        onViewportChange(ViewportMode.SCHEMATIC)
                    }
                    ViewportChip("PLOT", uiState.viewportMode == ViewportMode.PLOT) {
                        onViewportChange(ViewportMode.PLOT)
                    }
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(CyberPalette.PanelElevated)
                            .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.65f), CircleShape)
                            .clickable(onClick = onOpenHelp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = "Hilfe & Sprachbefehle",
                            tint = CyberPalette.NeonCyan,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = CyberPalette.BorderGlow.copy(alpha = 0.6f), thickness = 1.dp)

            val togglePlotOnly: () -> Unit = {
                val next = if (uiState.viewportMode == ViewportMode.PLOT) {
                    ViewportMode.SPLIT
                } else {
                    ViewportMode.PLOT
                }
                onViewportChange(next)
            }

            // Main viewport: Landscape = Schema LEFT + Plot RIGHT; Portrait = Schema TOP + Plot BOTTOM
            if (isLandscape && uiState.viewportMode == ViewportMode.SPLIT) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    SchematicCanvas(
                        circuit = uiState.circuit,
                        probedTarget = uiState.probedTarget,
                        nodeTelemetryVolts = uiState.nodeTelemetryVolts,
                        deviceLossWatts = uiState.deviceLossWatts,
                        onProbeSelected = onProbeSelected,
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(0.5f),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(1.dp)
                            .background(CyberPalette.NeonCyan.copy(alpha = 0.45f)),
                    )
                    SignalPlotter(
                        simulation = uiState.simulation,
                        enabledTraces = uiState.enabledTraces,
                        onToggleTrace = onToggleTrace,
                        isPlotFullscreen = false,
                        onTogglePlotFullscreen = togglePlotOnly,
                        showLossesPanel = uiState.showLossesPanel,
                        onToggleLossesPanel = onToggleLossesPanel,
                        junctionTempC = uiState.junctionTempC,
                        onSelectJunctionTemp = onSelectJunctionTemp,
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(0.5f),
                    )
                }
            } else {
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (uiState.viewportMode != ViewportMode.PLOT) {
                        SchematicCanvas(
                            circuit = uiState.circuit,
                            probedTarget = uiState.probedTarget,
                            nodeTelemetryVolts = uiState.nodeTelemetryVolts,
                            deviceLossWatts = uiState.deviceLossWatts,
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
                                .background(CyberPalette.NeonCyan.copy(alpha = 0.45f)),
                        )
                    }

                    if (uiState.viewportMode != ViewportMode.SCHEMATIC) {
                        SignalPlotter(
                            simulation = uiState.simulation,
                            enabledTraces = uiState.enabledTraces,
                            onToggleTrace = onToggleTrace,
                            isPlotFullscreen = uiState.viewportMode == ViewportMode.PLOT,
                            onTogglePlotFullscreen = togglePlotOnly,
                            showLossesPanel = uiState.showLossesPanel,
                            onToggleLossesPanel = onToggleLossesPanel,
                            junctionTempC = uiState.junctionTempC,
                            onSelectJunctionTemp = onSelectJunctionTemp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (uiState.viewportMode == ViewportMode.SPLIT) 0.52f else 1f),
                        )
                    }
                }
            }

            // Voice-first bottom HUD (compact single row in landscape)
            VoiceHudOverlay(
                isListening = speechState.isListening,
                isProcessing = uiState.isProcessingVoice,
                rmsDb = speechState.rmsDb,
                transcript = speechState.partialTranscript,
                feedbackMessage = speechState.errorMessage ?: uiState.feedbackMessage,
                nanoStatus = uiState.nanoStatus,
                compact = isLandscape,
                onVoiceOrbClick = onVoiceOrbClick,
                onPhotoImportClick = onPhotoImportClick,
                onUndoClick = onUndoClick,
                onQuickVoicePhrase = onQuickVoicePhrase,
            )
        }
    }

    if (uiState.showHelpDialog) {
        HelpCommandDialog(
            coreVersion = uiState.coreVersion,
            onSelectExample = onQuickVoicePhrase,
            onDismiss = onDismissHelp,
        )
    }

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
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) CyberPalette.NeonCyan else CyberPalette.PanelElevated)
            .border(
                1.dp,
                if (selected) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}
