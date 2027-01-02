package org.jouleon.android.voice

import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import org.jouleon.android.bridge.CircuitSpec

enum class NanoStatus {
    CHECKING,
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
}

data class ParsedVoiceResult(
    val command: VoiceCommand,
    val engine: String,
)

/**
 * On-device Gemini Nano parser using ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt`).
 *
 * Respects Gemini Nano's tight ~4k context budget by sending an ultra-compact (<150 token)
 * instruction + active component/net summary and requesting a single JSON command.
 * Never performs physics or cloud API calls; falls back to [RuleVoiceParser] whenever
 * AICore/Nano is unavailable on the device.
 */
class GeminiNanoParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private var model: GenerativeModel? = null

    private val _status = MutableStateFlow(NanoStatus.CHECKING)
    val status: StateFlow<NanoStatus> = _status.asStateFlow()

    suspend fun initialize() {
        try {
            val client = Generation.getClient()
            model = client
            when (client.checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    _status.value = NanoStatus.AVAILABLE
                    runCatching { client.warmup() }
                }
                FeatureStatus.DOWNLOADABLE -> {
                    _status.value = NanoStatus.DOWNLOADABLE
                    downloadModel(client)
                }
                FeatureStatus.DOWNLOADING -> {
                    _status.value = NanoStatus.DOWNLOADING
                }
                else -> {
                    _status.value = NanoStatus.UNAVAILABLE
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Gemini Nano unavailable on this device, using local rule engine", t)
            _status.value = NanoStatus.UNAVAILABLE
        }
    }

    private suspend fun downloadModel(client: GenerativeModel) {
        try {
            client.download().collect { state ->
                when (state) {
                    is DownloadStatus.DownloadStarted,
                    is DownloadStatus.DownloadProgress -> _status.value = NanoStatus.DOWNLOADING
                    is DownloadStatus.DownloadCompleted -> {
                        _status.value = NanoStatus.AVAILABLE
                        runCatching { client.warmup() }
                    }
                    is DownloadStatus.DownloadFailed -> {
                        Log.w(TAG, "Gemini Nano download failed: ${state.e.message}")
                        _status.value = NanoStatus.UNAVAILABLE
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Gemini Nano download error", t)
            _status.value = NanoStatus.UNAVAILABLE
        }
    }

    /**
     * Parses a German or English voice transcript into a typed [VoiceCommand].
     * Tries Gemini Nano first when available, and validates/falls back to [RuleVoiceParser].
     */
    suspend fun parse(transcript: String, circuit: CircuitSpec): ParsedVoiceResult {
        val ruleFirst = RuleVoiceParser.parse(transcript, circuit)
        val activeModel = model

        if (_status.value != NanoStatus.AVAILABLE || activeModel == null) {
            return ParsedVoiceResult(ruleFirst, "RULES")
        }

        // Fast-path unambiguous deterministic commands & templates without waking the NPU.
        // Prevents Gemini Nano from overriding exact matches (e.g. "Thermisches Netz" -> thermal_rc)
        // with a different template such as buck_thermal.
        if (ruleFirst is VoiceCommand.LoadTemplate ||
            ruleFirst is VoiceCommand.RunSimulation ||
            ruleFirst is VoiceCommand.Undo ||
            ruleFirst is VoiceCommand.Clear ||
            ruleFirst is VoiceCommand.SwitchView ||
            ruleFirst is VoiceCommand.ShowHelp ||
            ruleFirst is VoiceCommand.ShowLosses ||
            ruleFirst is VoiceCommand.SetJunctionTemp
        ) {
            return ParsedVoiceResult(ruleFirst, "RULES")
        }

        val prompt = buildCompactPrompt(transcript, circuit)
        return try {
            val request = generateContentRequest(TextPart(prompt)) {
                temperature = 0.0f
                maxOutputTokens = 160
            }
            val response = activeModel.generateContent(request)
            val rawText = response.candidates.firstOrNull()?.text.orEmpty()
            val extracted = extractJsonObject(rawText)
            if (extracted != null) {
                val dto = json.decodeFromString<NanoCommandJson>(extracted)
                val cmd = dto.toVoiceCommand(transcript)
                if (cmd !is VoiceCommand.Unknown) {
                    return ParsedVoiceResult(cmd, "GEMINI NANO")
                }
            }
            ParsedVoiceResult(ruleFirst, "RULES")
        } catch (t: Throwable) {
            Log.w(TAG, "Gemini Nano inference failed, using deterministic fallback", t)
            ParsedVoiceResult(ruleFirst, "RULES")
        }
    }

    fun close() {
        runCatching { model?.close() }
        model = null
    }

    internal fun buildCompactPrompt(transcript: String, circuit: CircuitSpec): String {
        val parts = circuit.components.joinToString(",") { it.id }
        val nets = circuit.components
            .flatMap { listOfNotNull(it.nodeA, it.nodeB, it.nodeC, it.nodeD) }
            .distinct()
            .joinToString(",")
        return """
Return ONLY one JSON object for the circuit command (SI units: Ω,F,H,V,A,W,s,Hz,K/W,J/K,°C).
Actions:
- {"action":"load_template","template":"rc_lowpass|rc_highpass|rlc_step|rlc_bandpass|buck_converter|buck_thermal|buck_regulated|thermal_rc|half_wave_rectifier|voltage_divider|inverting_opamp","param_a":number,"param_b":number}
  (Note: thermal_rc = standalone pure thermal network without electrical parts; buck_thermal = electrical buck converter with heatsink)
- {"action":"add_component","kind":"resistor|capacitor|inductor|voltage_source|current_source|diode|switch|mosfet|thermal_resistor|thermal_capacitor|thermal_ambient|device_heat|fixed_temperature|heat_source|pi_controller","id":"R2","value":1000,"node_a":"OUT","node_b":"GND","target":"Q1"}
  (Note: target of device_heat = the semiconductor or resistor whose losses heat node_a)
- {"action":"set_value","id":"R1","value":10000}
- {"action":"remove_component","id":"R2"}
- {"action":"run_simulation","mode":"transient|ac|dc","t_stop":0.01}
- {"action":"show_losses"} or {"action":"set_junction_temp","value":100}
- {"action":"focus_signal","target":"OUT"} or {"action":"switch_view","view":"split|schematic|plot"}
- {"action":"show_help"} or {"action":"undo"} or {"action":"clear"}
State: parts=[$parts] nets=[$nets]
Input: "$transcript"
JSON:
        """.trimIndent()
    }

    private fun extractJsonObject(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    companion object {
        private const val TAG = "GeminiNanoParser"
    }
}
