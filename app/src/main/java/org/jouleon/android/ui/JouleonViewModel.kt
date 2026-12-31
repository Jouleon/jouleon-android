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
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.SimulationRequest
import org.jouleon.android.bridge.SimulationResponse
import org.jouleon.android.bridge.TemplateRequest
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

data class CockpitUiState(
    val circuit: CircuitSpec = CircuitSpec("Loading…", emptyList()),
    val analysis: AnalysisKind = AnalysisKind.Transient(tStop = 1e-3),
    val simulation: SimulationResponse? = null,
    val enabledTraces: Set<String> = setOf("V(IN)", "V(OUT)"),
    val probedTarget: String? = "OUT",
    val viewportMode: ViewportMode = ViewportMode.SPLIT,
    val showLossesPanel: Boolean = false,
    val showHelpDialog: Boolean = false,
    val junctionTempC: Double = 25.0,
    val feedbackMessage: String = "Sprachbefehl sprechen oder ? für Hilfe tippen",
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
            simulation?.transient?.semiconductorLosses?.thermalNodes?.forEach { n ->
                map[n.name] = n.value
            }
            deviceJunctionTempsC.forEach { (id, temp) ->
                map.putIfAbsent(id, temp)
            }
            return map
        }
}

class JouleonViewModel : ViewModel() {
    private val nanoParser = GeminiNanoParser()
    private val photoImporter = PhotoSchematicImporter()
    private val undoStack = ArrayDeque<CircuitSpec>()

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
                        engineLabel = "BOOT",
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSimulating = false,
                        feedbackMessage = "Startup error: ${t.message ?: t::class.simpleName}",
                    )
                }
            }
        }
    }

    fun onTranscriptReceived(transcript: String) {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isProcessingVoice = true) }
                val currentCircuit = _uiState.value.circuit
                val parsed = withContext(Dispatchers.Default) {
                    nanoParser.parse(transcript, currentCircuit)
                }
                _uiState.update { it.copy(isProcessingVoice = false) }
                applyVoiceCommand(parsed.command, parsed.engine)
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        feedbackMessage = "Voice error: ${t.message ?: t::class.simpleName}",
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

    fun onProbeSelected(target: String) {
        _uiState.update { st ->
            val vLabel = "V($target)"
            val iLabel = "I($target)"
            val nextTraces = when {
                st.simulation?.transient?.nodeVoltages?.any { it.target == target } == true ->
                    st.enabledTraces + vLabel
                st.simulation?.transient?.elementCurrents?.any { it.target == target } == true ->
                    st.enabledTraces + iLabel
                else -> st.enabledTraces
            }
            st.copy(
                probedTarget = target,
                enabledTraces = nextTraces,
                feedbackMessage = "Probing $target",
            )
        }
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
            _uiState.update { it.copy(isProcessingVoice = true, feedbackMessage = "Inspecting photo on-device…") }
            val result = withContext(Dispatchers.Default) {
                photoImporter.inspectSketch(bitmap)
            }
            when (result) {
                is PhotoImportResult.DraftReady -> _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        photoDraft = result.draft,
                        photoDialogMessage = null,
                        feedbackMessage = "Photo draft: ${result.draft.components.size} parts detected",
                    )
                }
                is PhotoImportResult.Unavailable -> _uiState.update {
                    it.copy(
                        isProcessingVoice = false,
                        photoDraft = null,
                        photoDialogMessage = result.reason,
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
        val previous = if (command is VoiceCommand.Undo) undoStack.removeLastOrNull() else null

        val outcome = withContext(Dispatchers.Default) {
            CommandDispatcher.apply(
                command = command,
                current = current.circuit,
                previous = previous,
                currentAnalysis = current.analysis,
                templateBuilder = { req: TemplateRequest -> JouleonNative.buildTemplate(req) },
            )
        }

        if (outcome.circuitChanged && command !is VoiceCommand.Undo && current.circuit.components.isNotEmpty()) {
            undoStack.addLast(current.circuit)
            if (undoStack.size > 20) undoStack.removeFirst()
        }

        val nextMode = when (outcome.switchView) {
            "schematic" -> ViewportMode.SCHEMATIC
            "plot" -> ViewportMode.PLOT
            "split" -> ViewportMode.SPLIT
            else -> current.viewportMode
        }

        _uiState.update { st ->
            st.copy(
                circuit = outcome.circuit,
                analysis = outcome.runAnalysis ?: st.analysis,
                viewportMode = nextMode,
                probedTarget = outcome.focusSignal ?: st.probedTarget,
                showLossesPanel = if (outcome.showLosses) true else if (outcome.circuitChanged) false else st.showLossesPanel,
                showHelpDialog = if (outcome.showHelp) true else st.showHelpDialog,
                junctionTempC = outcome.junctionTempC ?: st.junctionTempC,
                feedbackMessage = "[$engineLabel] ${outcome.message}",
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
                    val allTr = tr.nodeVoltages + tr.elementCurrents + tr.controlSignals
                    val available = allTr.map { it.label }.toSet()
                    val kept = st.enabledTraces.filter { it in available }.toMutableSet()
                    if (kept.isEmpty()) {
                        kept.addAll(tr.nodeVoltages.take(2).map { it.label })
                    }
                    if (tr.controlActive) {
                        tr.nodeVoltages.find { it.target == "OUT" }?.let { kept.add(it.label) }
                        tr.controlSignals.firstOrNull()?.let { kept.add(it.label) }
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
            )
        }
    }

    override fun onCleared() {
        nanoParser.close()
        super.onCleared()
    }
}
