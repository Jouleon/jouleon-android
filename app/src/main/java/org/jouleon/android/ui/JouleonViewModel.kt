package org.jouleon.android.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SimulationRequest
import org.jouleon.android.bridge.SimulationResponse
import org.jouleon.android.bridge.TemplateRequest
import org.jouleon.android.layout.CustomPinPlacement
import org.jouleon.android.layout.CustomWire
import org.jouleon.android.layout.DrawTool
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.layout.TouchSchematicEngine
import org.jouleon.android.layout.WireEdit
import org.jouleon.android.layout.WireEditor
import org.jouleon.android.photo.PhotoImportResult
import org.jouleon.android.photo.PhotoSchematicDraft
import org.jouleon.android.photo.PhotoSchematicImporter
import org.jouleon.android.voice.CommandDispatcher
import org.jouleon.android.voice.GeminiNanoParser
import org.jouleon.android.voice.NanoStatus
import org.jouleon.android.voice.VoiceCommand

enum class ViewportMode {
    SPLIT,
    SCHEMATIC,
    PLOT,
}

private data class EditorSnapshot(
    val circuit: CircuitSpec,
    val placements: Map<String, CustomPinPlacement>,
    val wires: List<CustomWire>,
)

data class CockpitUiState(
    val circuit: CircuitSpec = CircuitSpec("Loading…", emptyList()),
    val analysis: AnalysisKind = AnalysisKind.Transient(tStop = 1e-3),
    val simulation: SimulationResponse? = null,
    val enabledTraces: Set<String> = setOf("V(IN)", "V(OUT)"),
    /** A temperature was already chosen for the plot; it is not chosen again until the circuit has none. */
    val temperatureOffered: Boolean = false,
    val probedTarget: String? = "OUT",
    val viewportMode: ViewportMode = ViewportMode.SPLIT,
    val isDrawMode: Boolean = false,
    val selectedTool: DrawTool = DrawTool.RESISTOR,
    val customPlacements: Map<String, CustomPinPlacement> = emptyMap(),
    val customWires: List<CustomWire> = emptyList(),
    val editingComponent: ComponentSpec? = null,
    val language: AppLanguage = AppLanguage.fromSystem(),
    val showLossesPanel: Boolean = false,
    val showHelpDialog: Boolean = false,
    val showCommandPopover: Boolean = false,
    val junctionTempC: Double = 25.0,
    val commandInput: String = "",
    val lastTranscript: String = "",
    val feedbackMessage: String = AppStrings.forLanguage(AppLanguage.fromSystem()).initialFeedback,
    /** Goes up with each new message, also when its text is the same as before. */
    val feedbackCount: Int = 0,
    val isProcessingVoice: Boolean = false,
    val isSimulating: Boolean = false,
    val nanoStatus: NanoStatus = NanoStatus.CHECKING,
    val coreVersion: String = "jouleon-core",
    val photoDraft: PhotoSchematicDraft? = null,
    val photoDialogMessage: String? = null,
) {
    /** Steady-state or final voltage per net (from jouleon-core output) for schematic badges. */
    val nodeTelemetryVolts: Map<String, Double>
        get() {
            val map = mutableMapOf<String, Double>()
            simulation?.dc?.nodeVoltages?.forEach { map[it.name] = it.value }
            simulation?.transient?.nodeVoltages?.forEach { s ->
                s.values.lastOrNull()?.let { map[s.target] = it }
            }
            return map
        }

    /** Total semiconductor loss in W per component id (from jouleon-core output). */
    val deviceLossWatts: Map<String, Double>
        get() = simulation?.transient?.semiconductorLosses?.devices
            ?.associate { it.id to it.totalW }
            .orEmpty()

    /** Solved junction temperature in °C per component id (from coupled thermal network in jouleon-core). */
    val deviceJunctionTempsC: Map<String, Double>
        get() = simulation?.transient?.semiconductorLosses?.devices
            ?.mapNotNull { dev -> dev.tJC.let { dev.id to it } }
            ?.toMap()
            .orEmpty()

    /** Solved temperatures in °C for all thermal nodes (e.g. HS, CP, CASE, Q1, D1). */
    val thermalNodeTempsC: Map<String, Double>
        get() {
            val map = mutableMapOf<String, Double>()
            simulation?.dc?.thermalNodes?.forEach { n ->
                map[n.name] = n.value
            }
            simulation?.transient?.thermalNodes?.forEach { n ->
                map[n.name] = n.value
            }
            simulation?.transient?.semiconductorLosses?.thermalNodes?.forEach { n ->
                map[n.name] = n.value
            }
            deviceJunctionTempsC.forEach { (id, temp) ->
                map.putIfAbsent(id, temp)
            }
            return map
        }

    /** All non-empty net names currently in the circuit (for quick selection in ComponentEditDialog). */
    val availableNets: List<String>
        get() = circuit.components
            .flatMap { listOf(it.nodeA, it.nodeB) }
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .distinct()
}

/** Marks the circuit that is loaded at the start of the app. */
private const val BOOT = "BOOT"

class JouleonViewModel : ViewModel() {
    private val nanoParser = GeminiNanoParser()
    private val photoImporter = PhotoSchematicImporter()
    private val undoStack = ArrayDeque<EditorSnapshot>()

    private val _uiState = MutableStateFlow(CockpitUiState())
    val uiState: StateFlow<CockpitUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            nanoParser.status.collect { st ->
                _uiState.update { it.copy(nanoStatus = st) }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { nanoParser.initialize() }
        }
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val ver = if (JouleonNative.isLoaded) {
                    JouleonNative.version()
                } else {
                    "jouleon-core (native unavailable)"
                }
                _uiState.update { it.copy(coreVersion = ver) }
                // Boot directly into a live RC low-pass simulated by jouleon-core.
                if (JouleonNative.isLoaded) {
                    applyVoiceCommand(
                        VoiceCommand.LoadTemplate("rc_lowpass", paramA = 1_000.0),
                        engineLabel = BOOT,
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSimulating = false,
                        feedbackCount = it.feedbackCount + 1,
                        feedbackMessage = "Startup error: ${t.message ?: t::class.simpleName}",
                    )
                }
            }
        }
    }

    fun onOpenCommandPopover(prefillLast: Boolean = false) {
        _uiState.update { st ->
            st.copy(
                showCommandPopover = true,
                commandInput = if (prefillLast && st.lastTranscript.isNotBlank()) st.lastTranscript else st.commandInput,
            )
        }
    }

    fun onDismissCommandPopover() {
        _uiState.update { it.copy(showCommandPopover = false) }
    }

    fun onCommandInputChange(text: String) {
        _uiState.update { it.copy(commandInput = text) }
    }

    fun onSubmitCommandInput() {
        val text = _uiState.value.commandInput.trim()
        if (text.isEmpty()) return
        _uiState.update { it.copy(showCommandPopover = false) }
        onTranscriptReceived(text)
    }

    fun onEditLastTranscript() {
        _uiState.update { st ->
            if (st.lastTranscript.isBlank()) st else st.copy(commandInput = st.lastTranscript)
        }
    }

    fun onTranscriptReceived(transcript: String) {
        val trimmed = transcript.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isProcessingVoice = true, lastTranscript = trimmed) }
                val state = _uiState.value
                val parsed = withContext(Dispatchers.Default) {
                    val primary = nanoParser.parse(trimmed, state.circuit)
                    // Touch + Voice/Text synergy: if a component is probed (e.g. R1) and the user
                    // enters only a value ("4,7 kΩ"), apply it directly to that probed component.
                    if (primary.command is VoiceCommand.Unknown && state.probedTarget != null) {
                        val comp = state.circuit.components.find {
                            it.id.equals(state.probedTarget, ignoreCase = true)
                        }
                        val valWithUnit = SiFormat.parseValueWithUnit(trimmed)
                        if (comp != null && valWithUnit != null) {
                            return@withContext primary.copy(
                                command = VoiceCommand.SetValue(comp.id, valWithUnit.first, valWithUnit.second),
                                engine = "TOUCH+CMD",
                            )
                        }
                    }
                    primary
                }
                _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        // If a spoken/typed command was not understood, keep it in the text box for 1-tap fixing.
                        commandInput = if (parsed.command is VoiceCommand.Unknown) trimmed else "",
                    )
                }
                applyVoiceCommand(parsed.command, parsed.engine)
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        feedbackCount = it.feedbackCount + 1,
                        feedbackMessage = "Befehlsfehler: ${t.message ?: t::class.simpleName}",
                    )
                }
            }
        }
    }

    fun onUndo() {
        viewModelScope.launch {
            applyVoiceCommand(VoiceCommand.Undo, "UNDO")
        }
    }

    fun onToggleTrace(label: String) {
        _uiState.update { st ->
            val next = if (label in st.enabledTraces) {
                (st.enabledTraces - label).ifEmpty { st.enabledTraces }
            } else {
                st.enabledTraces + label
            }
            st.copy(enabledTraces = next)
        }
    }

    /** Shows why the speech input failed, in the same place as every other answer. */
    fun onSpeechError(message: String) {
        _uiState.update { it.copy(feedbackCount = it.feedbackCount + 1, feedbackMessage = message) }
    }

    fun onProbeSelected(target: String) {
        _uiState.update { st ->
            val vLabel = "V($target)"
            val iLabel = "I($target)"
            val tLabel = "T($target)"
            val nextTraces = when {
                st.simulation?.transient?.nodeVoltages?.any { it.target == target } == true ->
                    st.enabledTraces + vLabel
                st.simulation?.transient?.elementCurrents?.any { it.target == target } == true ->
                    st.enabledTraces + iLabel
                st.simulation?.transient?.thermalTraces?.any { it.target == target } == true ->
                    st.enabledTraces + tLabel
                else -> st.enabledTraces
            }
            st.copy(
                probedTarget = target,
                enabledTraces = nextTraces,
            )
        }
    }

    fun onSelectLanguage(language: AppLanguage, announce: Boolean = true) {
        val s = AppStrings.forLanguage(language)
        _uiState.update { st ->
            st.copy(
                language = language,
                feedbackCount = if (announce) st.feedbackCount + 1 else st.feedbackCount,
                feedbackMessage = if (announce) {
                    if (language == AppLanguage.EN) "Language: English (Speech: en-US)" else "Sprache: Deutsch (Spracheingabe: de-DE)"
                } else {
                    s.initialFeedback
                },
            )
        }
    }

    fun onToggleDrawMode() {
        _uiState.update { st ->
            val entering = !st.isDrawMode
            val s = AppStrings.forLanguage(st.language)
            val isEn = st.language == AppLanguage.EN
            if (entering && st.circuit.components.isNotEmpty() && st.customPlacements.isEmpty()) {
                val scene = SchematicLayout.layout(st.circuit)
                val (placements, wires) = TouchSchematicEngine.snapshotPlacements(scene)
                st.copy(
                    isDrawMode = true,
                    customPlacements = placements,
                    customWires = wires,
                    viewportMode = if (st.viewportMode == ViewportMode.PLOT) ViewportMode.SPLIT else st.viewportMode,
                    feedbackCount = st.feedbackCount + 1,
                    feedbackMessage = s.drawModeActive(st.selectedTool.hint(isEn)),
                )
            } else {
                st.copy(
                    isDrawMode = entering,
                    viewportMode = if (entering && st.viewportMode == ViewportMode.PLOT) ViewportMode.SPLIT else st.viewportMode,
                    feedbackCount = st.feedbackCount + 1,
                    feedbackMessage = if (entering) {
                        s.drawModeActive(st.selectedTool.hint(isEn))
                    } else {
                        s.drawModeDone
                    },
                )
            }
        }
    }

    fun onNewEmptySchematic() {
        val st = _uiState.value
        val s = AppStrings.forLanguage(st.language)
        if (st.circuit.components.isNotEmpty()) {
            pushUndoSnapshot(st)
        }
        _uiState.update {
            it.copy(
                circuit = CircuitSpec(if (st.language == AppLanguage.EN) "New Schematic" else "Neues Schema", emptyList()),
                simulation = null,
                showLossesPanel = false,
                probedTarget = null,
                customPlacements = emptyMap(),
                customWires = emptyList(),
                isDrawMode = true,
                selectedTool = DrawTool.VOLTAGE_SOURCE,
                viewportMode = if (it.viewportMode == ViewportMode.PLOT) ViewportMode.SPLIT else it.viewportMode,
                feedbackCount = it.feedbackCount + 1,
                feedbackMessage = s.newEmptyFeedback,
            )
        }
    }

    fun onSelectDrawTool(tool: DrawTool) {
        // The line below the sheet says what the tool does, so this needs no message.
        _uiState.update { it.copy(isDrawMode = true, selectedTool = tool) }
    }

    /** [bend] tells on which side of the straight line the finger went, see `WireRouter.bendOf`. */
    fun onCanvasDrawGesture(startPt: GridPoint, endPt: GridPoint, bend: Float = 0f) {
        viewModelScope.launch {
            val st = _uiState.value
            val scene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
            val result = when {
                st.selectedTool == DrawTool.WIRE -> TouchSchematicEngine.connectWire(
                    circuit = st.circuit,
                    scene = scene,
                    placements = st.customPlacements,
                    wires = st.customWires,
                    rawStart = startPt,
                    rawEnd = endPt,
                    bend = bend,
                )
                st.selectedTool.isComponent -> TouchSchematicEngine.placeComponent(
                    circuit = st.circuit,
                    scene = scene,
                    placements = st.customPlacements,
                    wires = st.customWires,
                    tool = st.selectedTool,
                    rawStart = startPt,
                    rawEnd = endPt,
                )
                else -> return@launch
            }
            if (result.circuit != st.circuit || result.wires != st.customWires || result.placements != st.customPlacements) {
                pushUndoSnapshot(st)
            }
            _uiState.update {
                it.copy(
                    circuit = result.circuit,
                    customPlacements = result.placements,
                    customWires = result.wires,
                    probedTarget = result.touchedComponentId ?: it.probedTarget,
                    feedbackCount = it.feedbackCount + 1,
                    feedbackMessage = "[TOUCH] ${result.message}",
                )
            }
            if (!result.refused) simulateIfReady(result.circuit, st.analysis)
        }
    }

    fun onCanvasDrawTap(scenePt: GridPoint, hitCompId: String?) {
        val st = _uiState.value
        when {
            st.selectedTool == DrawTool.SELECT -> {
                if (hitCompId != null) {
                    val comp = st.circuit.components.find { it.id == hitCompId }
                    if (comp != null) {
                        _uiState.update { it.copy(editingComponent = comp, probedTarget = comp.id) }
                    }
                }
            }
            st.selectedTool == DrawTool.DELETE -> {
                if (hitCompId != null) {
                    deleteComponentById(hitCompId)
                }
            }
            st.selectedTool == DrawTool.GND -> {
                viewModelScope.launch {
                    val scene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
                    val res = TouchSchematicEngine.attachGround(
                        st.circuit,
                        scene,
                        st.customPlacements,
                        st.customWires,
                        scenePt,
                    )
                    if (res.circuit != st.circuit) {
                        pushUndoSnapshot(st)
                        _uiState.update {
                            it.copy(
                                circuit = res.circuit,
                                customPlacements = res.placements,
                                customWires = res.wires,
                                feedbackCount = it.feedbackCount + 1,
                                feedbackMessage = "[TOUCH] ${res.message}",
                            )
                        }
                        simulateIfReady(res.circuit, st.analysis)
                    } else {
                        _uiState.update { it.copy(feedbackCount = it.feedbackCount + 1, feedbackMessage = "[TOUCH] ${res.message}") }
                    }
                }
            }
            st.selectedTool.isComponent -> {
                // On the body of a part a tap means this part; a new one would only cover it.
                val scene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
                val comp = TouchSchematicEngine.componentAt(scene, scenePt)
                if (comp != null) {
                    _uiState.update { it.copy(editingComponent = comp, probedTarget = comp.id) }
                } else {
                    onCanvasDrawGesture(scenePt, scenePt)
                }
            }
        }
    }

    fun onCanvasWireEdit(edit: WireEdit) {
        viewModelScope.launch {
            val st = _uiState.value
            val scene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
            val (basePlacements, baseWires) = TouchSchematicEngine.snapshotPlacements(scene)
            val result = WireEditor.apply(st.circuit, scene, basePlacements, baseWires, edit)
            if (!result.refused) pushUndoSnapshot(st)
            if (result.message.isBlank()) return@launch
            _uiState.update {
                if (result.refused) {
                    it.copy(feedbackCount = it.feedbackCount + 1, feedbackMessage = "[TOUCH] ${result.message}")
                } else {
                    it.copy(
                        circuit = result.circuit,
                        customPlacements = result.placements,
                        customWires = result.wires,
                        feedbackCount = it.feedbackCount + 1,
                        feedbackMessage = "[TOUCH] ${result.message}",
                    )
                }
            }
            if (result.circuit != st.circuit) simulateIfReady(result.circuit, st.analysis)
        }
    }

    fun onCanvasMoveComponent(compId: String, rawDelta: GridPoint) {
        viewModelScope.launch {
            val st = _uiState.value
            val initialScene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
            // Every part as drawn: parts added by voice have no placement of their own yet and would
            // otherwise change their place when this one gets one.
            val (basePlacements, baseWires) = TouchSchematicEngine.snapshotPlacements(initialScene)
            val result = TouchSchematicEngine.moveComponent(
                circuit = st.circuit,
                scene = initialScene,
                placements = basePlacements,
                wires = baseWires,
                compId = compId,
                rawDelta = rawDelta,
            )
            if (result.refused) {
                if (result.message != compId) _uiState.update { it.copy(feedbackCount = it.feedbackCount + 1, feedbackMessage = "[TOUCH] ${result.message}") }
                return@launch
            }
            pushUndoSnapshot(st)
            _uiState.update {
                it.copy(
                    circuit = result.circuit,
                    customPlacements = result.placements,
                    customWires = result.wires,
                    probedTarget = result.touchedComponentId ?: it.probedTarget,
                    feedbackCount = it.feedbackCount + 1,
                    feedbackMessage = "[TOUCH] ${result.message}",
                )
            }
            if (result.circuit != st.circuit) {
                simulateIfReady(result.circuit, st.analysis)
            }
        }
    }

    fun onSaveEditedComponent(updated: ComponentSpec) {
        viewModelScope.launch {
            val st = _uiState.value
            pushUndoSnapshot(st)
            val nextCircuit = st.circuit.copy(
                components = st.circuit.components.map { if (it.id == updated.id) updated else it },
            )
            val scene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
            val nextWires = if (st.customPlacements.isEmpty()) {
                st.customWires
            } else {
                TouchSchematicEngine.wiresAfterNodeEdit(scene, updated)
            }
            _uiState.update {
                it.copy(
                    circuit = nextCircuit,
                    customWires = nextWires,
                    editingComponent = null,
                    probedTarget = updated.id,
                    feedbackCount = it.feedbackCount + 1,
                    feedbackMessage = "${updated.id} → ${SiFormat.formatComponentValue(updated.kind)} (${updated.nodeA}–${updated.nodeB})",
                )
            }
            simulateIfReady(nextCircuit, st.analysis)
        }
    }

    fun onRotateEditingComponent() {
        val st = _uiState.value
        val comp = st.editingComponent ?: return
        val s = AppStrings.forLanguage(st.language)
        val scene = SchematicLayout.layout(st.circuit, st.customPlacements, st.customWires)
        val (basePlacements, baseWires) = TouchSchematicEngine.snapshotPlacements(scene)
        val result = TouchSchematicEngine.rotateComponent(st.circuit, scene, basePlacements, baseWires, comp.id)
        if (result.refused) {
            _uiState.update { it.copy(feedbackCount = it.feedbackCount + 1, feedbackMessage = "[TOUCH] ${result.message}") }
            return
        }
        pushUndoSnapshot(st)
        _uiState.update {
            it.copy(
                circuit = result.circuit,
                customPlacements = result.placements,
                customWires = result.wires,
                // The dialog stays open: it must not write back the net names from before the turn.
                editingComponent = result.circuit.components.find { c -> c.id == comp.id },
                // Nets that were joined by the turn are named in the message.
                feedbackCount = it.feedbackCount + 1,
                feedbackMessage = if (result.circuit != st.circuit) "[TOUCH] ${result.message}" else s.componentRotated(comp.id),
            )
        }
        if (result.circuit != st.circuit) {
            viewModelScope.launch { simulateIfReady(result.circuit, st.analysis) }
        }
    }

    fun onDeleteEditingComponent() {
        val comp = _uiState.value.editingComponent ?: return
        _uiState.update { it.copy(editingComponent = null) }
        deleteComponentById(comp.id)
    }

    fun onDismissEditDialog() {
        _uiState.update { it.copy(editingComponent = null) }
    }

    private fun deleteComponentById(compId: String) {
        viewModelScope.launch {
            val st = _uiState.value
            val s = AppStrings.forLanguage(st.language)
            pushUndoSnapshot(st)
            val res = TouchSchematicEngine.deleteComponent(
                circuit = st.circuit,
                placements = st.customPlacements,
                wires = st.customWires,
                compId = compId,
            )
            _uiState.update {
                it.copy(
                    circuit = res.circuit,
                    customPlacements = res.placements,
                    customWires = res.wires,
                    feedbackCount = it.feedbackCount + 1,
                    feedbackMessage = s.componentDeleted(compId),
                )
            }
            if (res.circuit.components.isEmpty()) {
                _uiState.update { it.copy(simulation = null, showLossesPanel = false) }
            } else {
                simulateIfReady(res.circuit, st.analysis)
            }
        }
    }

    private suspend fun simulateIfReady(circuit: CircuitSpec, analysis: AnalysisKind) {
        if (!JouleonNative.isLoaded || circuit.components.isEmpty()) return
        val report = withContext(Dispatchers.Default) { JouleonNative.validate(circuit) }
        if (report.valid) {
            val isPureThermal = circuit.components.any { it.kind.isThermal() } &&
                circuit.components.none { !it.kind.isNonElectrical() }
            val effectiveAnalysis = if (isPureThermal && analysis is AnalysisKind.Transient && analysis.tStop < 0.05) {
                AnalysisKind.Transient(tStop = 0.0)
            } else {
                analysis
            }
            runSimulation(circuit, effectiveAnalysis)
        } else {
            val hint = report.errors.firstOrNull() ?: "Noch unvollständig (Quelle + GND nötig)"
            _uiState.update {
                it.copy(
                    simulation = null,
                    feedbackCount = it.feedbackCount + 1,
                    feedbackMessage = "${it.feedbackMessage} · $hint",
                )
            }
        }
    }

    private fun pushUndoSnapshot(st: CockpitUiState) {
        undoStack.addLast(EditorSnapshot(st.circuit, st.customPlacements, st.customWires))
        if (undoStack.size > 25) undoStack.removeFirst()
    }

    fun onViewportToggle(mode: ViewportMode) {
        _uiState.update { it.copy(viewportMode = mode) }
    }

    fun onToggleLossesPanel() {
        _uiState.update { it.copy(showLossesPanel = !it.showLossesPanel) }
    }

    fun onSelectJunctionTemp(tempC: Double) {
        viewModelScope.launch {
            applyVoiceCommand(VoiceCommand.SetJunctionTemp(tempC), "T_j")
        }
    }

    fun onShowHelp(show: Boolean) {
        _uiState.update { it.copy(showHelpDialog = show) }
    }

    fun onPhotoSelected(bitmap: Bitmap) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessingVoice = true, feedbackCount = it.feedbackCount + 1, feedbackMessage = "Inspecting photo on-device…") }
            val result = withContext(Dispatchers.Default) {
                photoImporter.inspectSketch(bitmap)
            }
            when (result) {
                is PhotoImportResult.DraftReady -> _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        photoDraft = result.draft,
                        photoDialogMessage = null,
                        feedbackCount = it.feedbackCount + 1,
                        feedbackMessage = "Photo draft: ${result.draft.components.size} parts detected",
                    )
                }
                is PhotoImportResult.Unavailable -> _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        photoDraft = null,
                        photoDialogMessage = result.reason,
                        feedbackCount = it.feedbackCount + 1,
                        feedbackMessage = result.reason,
                    )
                }
            }
        }
    }

    fun dismissPhotoDialog() {
        _uiState.update { it.copy(photoDraft = null, photoDialogMessage = null) }
    }

    private suspend fun applyVoiceCommand(command: VoiceCommand, engineLabel: String) {
        val current = _uiState.value
        val previousSnapshot = if (command is VoiceCommand.Undo) undoStack.removeLastOrNull() else null

        val outcome = withContext(Dispatchers.Default) {
            CommandDispatcher.apply(
                command = command,
                current = current.circuit,
                previous = previousSnapshot?.circuit,
                currentAnalysis = current.analysis,
                templateBuilder = { req: TemplateRequest -> JouleonNative.buildTemplate(req) },
            )
        }

        if (outcome.circuitChanged && command !is VoiceCommand.Undo && current.circuit.components.isNotEmpty()) {
            pushUndoSnapshot(current)
        }

        val nextMode = when (outcome.switchView) {
            "schematic" -> ViewportMode.SCHEMATIC
            "plot" -> ViewportMode.PLOT
            "split" -> ViewportMode.SPLIT
            else -> if (command is VoiceCommand.Clear && current.viewportMode == ViewportMode.PLOT) {
                ViewportMode.SPLIT
            } else {
                current.viewportMode
            }
        }

        val nextPlacements = when (command) {
            is VoiceCommand.Undo -> previousSnapshot?.placements ?: current.customPlacements
            is VoiceCommand.LoadTemplate, is VoiceCommand.Clear -> emptyMap()
            is VoiceCommand.RemoveComponent -> current.customPlacements - command.id.uppercase()
            else -> current.customPlacements
        }
        val nextWires = when (command) {
            is VoiceCommand.Undo -> previousSnapshot?.wires ?: current.customWires
            is VoiceCommand.LoadTemplate, is VoiceCommand.Clear -> emptyList()
            else -> current.customWires
        }
        val nextDrawMode = when (command) {
            is VoiceCommand.Clear -> true
            is VoiceCommand.LoadTemplate -> false
            else -> current.isDrawMode
        }

        _uiState.update { st ->
            st.copy(
                circuit = outcome.circuit,
                analysis = outcome.runAnalysis ?: st.analysis,
                viewportMode = nextMode,
                isDrawMode = nextDrawMode,
                customPlacements = nextPlacements,
                customWires = nextWires,
                probedTarget = outcome.focusSignal ?: st.probedTarget,
                showLossesPanel = if (outcome.showLosses) true else if (outcome.circuitChanged) false else st.showLossesPanel,
                showHelpDialog = if (outcome.showHelp) true else st.showHelpDialog,
                junctionTempC = outcome.junctionTempC ?: st.junctionTempC,
                // The circuit at the start of the app is no answer: the hint how to begin stays.
                feedbackMessage = if (engineLabel == BOOT) st.feedbackMessage else "[$engineLabel] ${outcome.message}",
                feedbackCount = if (engineLabel == BOOT) st.feedbackCount else st.feedbackCount + 1,
            )
        }

        if (outcome.focusSignal != null) {
            onProbeSelected(outcome.focusSignal)
        }

        if (outcome.runAnalysis != null && outcome.circuit.components.isNotEmpty() && JouleonNative.isLoaded) {
            runSimulation(outcome.circuit, outcome.runAnalysis)
        } else if (outcome.circuit.components.isEmpty()) {
            _uiState.update { it.copy(simulation = null, showLossesPanel = false) }
        }
    }

    private suspend fun runSimulation(circuit: CircuitSpec, analysis: AnalysisKind) {
        _uiState.update { it.copy(isSimulating = true) }
        val response = withContext(Dispatchers.Default) {
            JouleonNative.simulate(SimulationRequest(circuit = circuit, analysis = analysis))
        }
        _uiState.update { st ->
            val autoTraces = when {
                response.transient != null -> {
                    val tr = response.transient
                    val allTr = tr.nodeVoltages + tr.elementCurrents + tr.controlSignals + tr.thermalTraces
                    val available = allTr.map { it.label }.toSet()
                    val kept = st.enabledTraces.filter { it in available }.toMutableSet()
                    if (kept.isEmpty()) {
                        kept.addAll(tr.nodeVoltages.take(2).map { it.label })
                    }
                    if (tr.controlActive) {
                        tr.nodeVoltages.find { it.target == "OUT" }?.let { kept.add(it.label) }
                        tr.controlSignals.firstOrNull()?.let { kept.add(it.label) }
                    }
                    // A circuit that has just got a thermal network shows its hottest node once.
                    if (tr.nodeVoltages.isNotEmpty() && !st.temperatureOffered) {
                        tr.thermalTraces.maxByOrNull { it.max }?.let { kept.add(it.label) }
                    }
                    kept
                }
                response.ac != null -> {
                    val out = response.ac.nodeBode.find { it.target == "OUT" }?.label
                    setOfNotNull(out ?: response.ac.nodeBode.firstOrNull()?.label)
                }
                else -> st.enabledTraces
            }
            st.copy(
                isSimulating = false,
                simulation = response,
                enabledTraces = autoTraces,
                temperatureOffered = when (val tr = response.transient) {
                    null -> st.temperatureOffered
                    else -> tr.nodeVoltages.isNotEmpty() && (
                        tr.thermalTraces.isNotEmpty() ||
                            st.temperatureOffered && tr.semiconductorLosses?.coupled == true
                        )
                },
            )
        }
    }

    override fun onCleared() {
        nanoParser.close()
        super.onCleared()
    }
}
