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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.layout.DrawTool
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.ui.theme.CyberPalette
import org.jouleon.android.voice.SpeechUiState

/**
 * Slim Jouleon Simple Schematic Android cockpit screen:
 * - Official Jouleon-S logo + Jouleon slate-navy / amber-gold / ivory palette
 * - Portrait SPLIT: Schematic (top) + Signal Plotter / Losses (bottom)
 * - Landscape SPLIT: Schematic (LEFT) + Signal Plotter / Losses (RIGHT) with compact command bar
 * - Interactive Finger-Touch Schematic Drawing (`ZEICHNEN`, `NEU`, `WERT`) + Floating Text Popover + Voice + Gemini Nano
 */
@Composable
fun MainScreen(
    uiState: CockpitUiState,
    speechState: SpeechUiState,
    onSelectLanguage: (AppLanguage) -> Unit,
    onOpenCommandPopover: (prefillLast: Boolean) -> Unit,
    onDismissCommandPopover: () -> Unit,
    onCommandInputChange: (String) -> Unit,
    onSubmitCommand: () -> Unit,
    onEditLastTranscript: () -> Unit,
    onVoiceOrbClick: () -> Unit,
    onPhotoImportClick: () -> Unit,
    onUndoClick: () -> Unit,
    onQuickVoicePhrase: (String) -> Unit,
    onProbeSelected: (String) -> Unit,
    onToggleDrawMode: () -> Unit,
    onNewEmptySchematic: () -> Unit,
    onSelectDrawTool: (DrawTool) -> Unit,
    onDrawGestureFinished: (GridPoint, GridPoint) -> Unit,
    onDrawTap: (GridPoint, String?) -> Unit,
    onMoveComponent: (String, GridPoint) -> Unit,
    onSaveEditedComponent: (ComponentSpec) -> Unit,
    onRotateEditingComponent: () -> Unit,
    onDeleteEditingComponent: () -> Unit,
    onDismissEditDialog: () -> Unit,
    onToggleTrace: (String) -> Unit,
    onViewportChange: (ViewportMode) -> Unit,
    onToggleLossesPanel: () -> Unit,
    onSelectJunctionTemp: (Double) -> Unit,
    onOpenHelp: () -> Unit,
    onDismissHelp: () -> Unit,
    onDismissPhotoDialog: () -> Unit,
) {
    val s = LocalAppStrings.current
    // Articles of the explained calculation. Kept here because the plotter moves to another place
    // of the layout when the device is turned.
    var explained by rememberSaveable { mutableStateOf<List<String>?>(null) }
    explained?.let { EncyclopediaDialog(steps = it, onDismiss = { explained = null }) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(CyberPalette.VoidBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        val isLandscape = maxWidth > maxHeight

        Column(modifier = Modifier.fillMaxSize()) {
            // Compact single-line top bar: logo + title take remaining space so SPLIT|SCHEMA|PLOT|DE/EN|? never clip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JouleonLogoMark(modifier = Modifier.size(26.dp))
                    Text(
                        text = if (uiState.isSimulating) s.solvingTitle else "Jouleon Simple Schematic",
                        color = CyberPalette.TextPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ViewportChip(s.chipSplit, uiState.viewportMode == ViewportMode.SPLIT) {
                        onViewportChange(ViewportMode.SPLIT)
                    }
                    ViewportChip(s.chipSchema, uiState.viewportMode == ViewportMode.SCHEMATIC) {
                        onViewportChange(ViewportMode.SCHEMATIC)
                    }
                    ViewportChip(s.chipPlot, uiState.viewportMode == ViewportMode.PLOT) {
                        onViewportChange(ViewportMode.PLOT)
                    }
                    Text(
                        text = uiState.language.code,
                        color = CyberPalette.PlasmaAmber,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 9.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(CyberPalette.PanelElevated)
                            .border(1.dp, CyberPalette.PlasmaAmber.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
                            .clickable { onSelectLanguage(uiState.language.toggled()) }
                            .padding(horizontal = 5.dp, vertical = 4.dp),
                    )
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(CyberPalette.PanelElevated)
                            .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.75f), CircleShape)
                            .clickable(onClick = onOpenHelp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = s.helpCd,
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
                        deviceJunctionTempsC = uiState.thermalNodeTempsC,
                        componentCurrents = uiState.simulation?.componentCurrents.orEmpty(),
                        isDrawMode = uiState.isDrawMode,
                        selectedTool = uiState.selectedTool,
                        customPlacements = uiState.customPlacements,
                        customWires = uiState.customWires,
                        onProbeSelected = onProbeSelected,
                        onToggleDrawMode = onToggleDrawMode,
                        onNewEmptySchematic = onNewEmptySchematic,
                        onSelectDrawTool = onSelectDrawTool,
                        onDrawGestureFinished = onDrawGestureFinished,
                        onDrawTap = onDrawTap,
                        onMoveComponent = onMoveComponent,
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
                        onExplain = { explained = it },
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
                            deviceJunctionTempsC = uiState.thermalNodeTempsC,
                            componentCurrents = uiState.simulation?.componentCurrents.orEmpty(),
                            isDrawMode = uiState.isDrawMode,
                            selectedTool = uiState.selectedTool,
                            customPlacements = uiState.customPlacements,
                            customWires = uiState.customWires,
                            onProbeSelected = onProbeSelected,
                            onToggleDrawMode = onToggleDrawMode,
                            onNewEmptySchematic = onNewEmptySchematic,
                            onSelectDrawTool = onSelectDrawTool,
                            onDrawGestureFinished = onDrawGestureFinished,
                            onDrawTap = onDrawTap,
                            onMoveComponent = onMoveComponent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (uiState.viewportMode == ViewportMode.SPLIT) 0.46f else 1f),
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
                            onExplain = { explained = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (uiState.viewportMode == ViewportMode.SPLIT) 0.54f else 1f),
                        )
                    }
                }
            }

            // Slim bottom HUD (keyboard button opens floating popover without shrinking viewports)
            VoiceHudOverlay(
                isListening = speechState.isListening,
                isProcessing = uiState.isProcessingVoice,
                rmsDb = speechState.rmsDb,
                transcript = speechState.partialTranscript,
                feedbackMessage = speechState.errorMessage ?: uiState.feedbackMessage,
                nanoStatus = uiState.nanoStatus,
                lastTranscript = uiState.lastTranscript,
                compact = isLandscape,
                onOpenCommandPopover = onOpenCommandPopover,
                onVoiceOrbClick = onVoiceOrbClick,
                onPhotoImportClick = onPhotoImportClick,
                onUndoClick = onUndoClick,
                onQuickVoicePhrase = onQuickVoicePhrase,
            )
        }
    }

    if (uiState.showCommandPopover) {
        CommandPopoverDialog(
            commandInput = uiState.commandInput,
            lastTranscript = uiState.lastTranscript,
            probedTarget = uiState.probedTarget,
            onCommandInputChange = onCommandInputChange,
            onSubmit = onSubmitCommand,
            onUseLastTranscript = onEditLastTranscript,
            onDismiss = onDismissCommandPopover,
        )
    }

    uiState.editingComponent?.let { comp ->
        ComponentEditDialog(
            component = comp,
            availableNets = uiState.availableNets,
            canRotate = true,
            onSave = onSaveEditedComponent,
            onRotate = onRotateEditingComponent,
            onDelete = onDeleteEditingComponent,
            onDismiss = onDismissEditDialog,
        )
    }

    if (uiState.showHelpDialog) {
        HelpCommandDialog(
            coreVersion = uiState.coreVersion,
            language = uiState.language,
            onSelectLanguage = onSelectLanguage,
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
            title = { Text(s.photoDialogTitle) },
            text = {
                val draft = uiState.photoDraft
                if (draft != null) {
                    val summary = buildString {
                        if (draft.components.isEmpty()) {
                            appendLine(s.photoNoSymbols)
                        } else {
                            appendLine(s.photoDetectedParts)
                            draft.components.forEach { p ->
                                appendLine("• ${p.id} (${p.kind}) ${p.label.orEmpty()} [${p.nets.joinToString("-")}]")
                            }
                        }
                        if (draft.questions.isNotEmpty()) {
                            appendLine("\n${s.photoOpenQuestions}")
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
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) CyberPalette.NeonCyan else CyberPalette.PanelElevated)
            .border(
                1.dp,
                if (selected) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                RoundedCornerShape(7.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}
