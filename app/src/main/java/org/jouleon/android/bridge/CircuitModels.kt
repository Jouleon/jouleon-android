package org.jouleon.android.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Strict SI-unit circuit & simulation DTOs mirroring `rust/jouleon-android-core/src/model.rs`.
 * No physics is computed in Kotlin.
 */
@Serializable
data class CircuitSpec(
    val name: String,
    val components: List<ComponentSpec>,
) {
    /** Id of the part whose losses a new [ComponentKind.DeviceHeat] takes: a semiconductor, else a resistor. */
    fun firstHeatingDevice(): String? = (
        components.firstOrNull {
            it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Diode || it.kind is ComponentKind.Switch
        } ?: components.firstOrNull { it.kind is ComponentKind.Resistor }
        )?.id
}

@Serializable
data class ComponentSpec(
    val id: String,
    val kind: ComponentKind,
    @SerialName("node_a") val nodeA: String,
    @SerialName("node_b") val nodeB: String,
    @SerialName("node_c") val nodeC: String? = null,
    @SerialName("node_d") val nodeD: String? = null,
)

@Serializable
sealed class ComponentKind {
    @Serializable
    @SerialName("resistor")
    data class Resistor(val r: Double) : ComponentKind()

    @Serializable
    @SerialName("capacitor")
    data class Capacitor(val c: Double, val v0: Double = 0.0) : ComponentKind()

    @Serializable
    @SerialName("inductor")
    data class Inductor(val l: Double, val i0: Double = 0.0) : ComponentKind()

    @Serializable
    @SerialName("voltage_source")
    data class VoltageSource(val waveform: SourceWaveform) : ComponentKind()

    @Serializable
    @SerialName("current_source")
    data class CurrentSource(val waveform: SourceWaveform) : ComponentKind()

    @Serializable
    @SerialName("diode")
    data class Diode(
        @SerialName("v_f0") val vF0: Double = 0.7,
        @SerialName("r_on") val rOn: Double = 0.05,
        @SerialName("r_off") val rOff: Double = 1e6,
        @SerialName("e_rec_ref") val eRecRef: Double = 5e-6,
    ) : ComponentKind()

    @Serializable
    @SerialName("switch")
    data class Switch(
        @SerialName("f_sw") val fSw: Double,
        val duty: Double,
        @SerialName("r_on") val rOn: Double = 0.05,
        @SerialName("r_off") val rOff: Double = 1e6,
        val complementary: Boolean = false,
        @SerialName("e_on_ref") val eOnRef: Double = 15e-6,
        @SerialName("e_off_ref") val eOffRef: Double = 10e-6,
    ) : ComponentKind()

    @Serializable
    @SerialName("mosfet")
    data class Mosfet(
        @SerialName("f_sw") val fSw: Double,
        val duty: Double,
        @SerialName("r_on") val rOn: Double = 0.05,
        @SerialName("r_off") val rOff: Double = 1e6,
        @SerialName("body_v_f0") val bodyVF0: Double = 0.7,
        val complementary: Boolean = false,
        @SerialName("e_on_ref") val eOnRef: Double = 15e-6,
        @SerialName("e_off_ref") val eOffRef: Double = 10e-6,
    ) : ComponentKind()

    @Serializable
    @SerialName("op_amp")
    data class OpAmp(
        @SerialName("gain_ol") val gainOl: Double? = null,
        val gbw: Double? = null,
        @SerialName("r_out") val rOut: Double? = null,
    ) : ComponentKind()

    @Serializable
    @SerialName("thermal_resistor")
    data class ThermalResistor(
        @SerialName("r_th") val rTh: Double,
    ) : ComponentKind()

    @Serializable
    @SerialName("thermal_capacitor")
    data class ThermalCapacitor(
        @SerialName("c_th") val cTh: Double,
    ) : ComponentKind()

    @Serializable
    @SerialName("thermal_ambient")
    data class ThermalAmbient(
        @SerialName("t_amb_c") val tAmbC: Double,
    ) : ComponentKind()

    @Serializable
    @SerialName("device_heat")
    /** Losses of the semiconductor or resistor [device] as a heat source of the thermal network. */
    data class DeviceHeat(
        val device: String,
    ) : ComponentKind()

    @Serializable
    @SerialName("fixed_temperature")
    data class FixedTemperature(
        @SerialName("t_c") val tC: Double,
    ) : ComponentKind()

    @Serializable
    @SerialName("heat_source")
    data class HeatSource(
        @SerialName("p_w") val pW: Double,
    ) : ComponentKind()

    @Serializable
    @SerialName("pi_controller")
    data class PiController(
        @SerialName("v_ref") val vRef: Double,
        val kp: Double = 0.005,
        val ki: Double = 60.0,
        @SerialName("target_gate") val targetGate: String = "",
        @SerialName("f_sample") val fSample: Double? = null,
        @SerialName("duty_min") val dutyMin: Double = 0.05,
        @SerialName("duty_max") val dutyMax: Double = 0.95,
    ) : ComponentKind()

    fun isThermal(): Boolean =
        this is ThermalResistor ||
            this is ThermalCapacitor ||
            this is ThermalAmbient ||
            this is DeviceHeat ||
            this is FixedTemperature ||
            this is HeatSource

    fun isControl(): Boolean = this is PiController

    fun isNonElectrical(): Boolean = isThermal() || isControl()
}

@Serializable
sealed class SourceWaveform {
    @Serializable
    @SerialName("dc")
    data class Dc(val value: Double) : SourceWaveform()

    @Serializable
    @SerialName("step")
    data class Step(val v0: Double, val v1: Double, val t0: Double = 0.0) : SourceWaveform()

    @Serializable
    @SerialName("pulse")
    data class Pulse(
        @SerialName("v_low") val vLow: Double,
        @SerialName("v_high") val vHigh: Double,
        val delay: Double = 0.0,
        val width: Double,
        val period: Double,
    ) : SourceWaveform()

    @Serializable
    @SerialName("sine")
    data class Sine(
        val offset: Double = 0.0,
        val amplitude: Double,
        val f: Double,
        val phase: Double = 0.0,
    ) : SourceWaveform()
}

@Serializable
data class SimulationRequest(
    val circuit: CircuitSpec,
    val analysis: AnalysisKind,
)

@Serializable
sealed class AnalysisKind {
    @Serializable
    @SerialName("dc")
    data object Dc : AnalysisKind()

    @Serializable
    @SerialName("transient")
    data class Transient(
        @SerialName("t_stop") val tStop: Double,
        @SerialName("max_points") val maxPoints: Int = 600,
        @SerialName("use_dc_initial") val useDcInitial: Boolean = false,
        @SerialName("t_j_c") val tJC: Double = 25.0,
    ) : AnalysisKind()

    @Serializable
    @SerialName("ac")
    data class Ac(
        val source: String? = null,
        @SerialName("f_start") val fStart: Double = 10.0,
        @SerialName("f_stop") val fStop: Double = 1e6,
        val points: Int = 200,
    ) : AnalysisKind()
}

@Serializable
data class SimulationResponse(
    val ok: Boolean,
    val error: String? = null,
    val dc: DcOutput? = null,
    val transient: TransientOutput? = null,
    val ac: AcOutput? = null,
    @SerialName("component_currents") val componentCurrents: List<ComponentCurrent> = emptyList(),
    val diagnostics: SimulationDiagnostics? = null,
)

/**
 * Mean current in A of a component in equally long slices of the simulated time, positive from
 * `node_a` through the component to `node_b`; one slice for a DC operating point.
 */
@Serializable
data class ComponentCurrent(
    val id: String,
    @SerialName("slices_a") val slicesA: List<Double>,
)

@Serializable
data class DcOutput(
    @SerialName("node_voltages") val nodeVoltages: List<NamedScalar>,
    @SerialName("branch_currents") val branchCurrents: List<NamedScalar>,
    @SerialName("thermal_nodes") val thermalNodes: List<NamedScalar> = emptyList(),
)

@Serializable
data class NamedScalar(
    val name: String,
    val value: Double,
    val unit: String,
)

@Serializable
data class TransientOutput(
    @SerialName("node_voltages") val nodeVoltages: List<SignalSeries>,
    @SerialName("element_currents") val elementCurrents: List<SignalSeries>,
    @SerialName("control_signals") val controlSignals: List<SignalSeries> = emptyList(),
    @SerialName("control_active") val controlActive: Boolean = false,
    @SerialName("thermal_traces") val thermalTraces: List<SignalSeries> = emptyList(),
    @SerialName("thermal_nodes") val thermalNodes: List<NamedScalar> = emptyList(),
    @SerialName("t_stop") val tStop: Double,
    @SerialName("semiconductor_losses") val semiconductorLosses: SemiconductorLossOutput? = null,
    val heating: HeatingOutput? = null,
    /** Why a circuit with a thermal network has no [thermalTraces]. */
    @SerialName("thermal_error") val thermalError: String? = null,
) {
    /** The heating from ambient as an output of its own: only temperatures, on their own time scale. */
    fun heatingOnly(): TransientOutput? = heating?.let {
        TransientOutput(
            nodeVoltages = emptyList(),
            elementCurrents = emptyList(),
            thermalTraces = it.traces,
            tStop = it.tStop,
        )
    }
}

/** Heating of the thermal network from ambient with the mean losses, over [tStop] in s. */
@Serializable
data class HeatingOutput(
    @SerialName("t_stop") val tStop: Double,
    val traces: List<SignalSeries>,
)

@Serializable
data class SemiconductorLossOutput(
    @SerialName("window_s") val windowS: Double,
    @SerialName("t_j_c") val tJC: Double,
    val coupled: Boolean = false,
    @SerialName("t_ambient_c") val tAmbientC: Double? = null,
    val warning: String? = null,
    @SerialName("total_w") val totalW: Double,
    @SerialName("p_sources_w") val pSourcesW: Double,
    @SerialName("p_dissipated_w") val pDissipatedW: Double,
    val devices: List<DeviceLossEntry>,
    @SerialName("thermal_nodes") val thermalNodes: List<NamedScalar> = emptyList(),
)

@Serializable
data class DeviceLossEntry(
    val id: String,
    val kind: String,
    @SerialName("conduction_w") val conductionW: Double,
    @SerialName("switching_w") val switchingW: Double,
    @SerialName("total_w") val totalW: Double,
    @SerialName("t_j_c") val tJC: Double = 25.0,
) {
    /** A resistor has no junction: [tJC] is the temperature of its body, and it is no semiconductor loss. */
    val isResistor: Boolean get() = kind == "Resistor"
}

@Serializable
data class SignalSeries(
    val label: String,
    val target: String,
    val unit: String,
    val times: List<Double>,
    val values: List<Double>,
    val min: Double,
    val max: Double,
    val mean: Double,
    val rms: Double,
)

@Serializable
data class AcOutput(
    val frequencies: List<Double>,
    val source: String,
    @SerialName("node_bode") val nodeBode: List<BodeSeries>,
)

@Serializable
data class BodeSeries(
    val label: String,
    val target: String,
    @SerialName("mag_db") val magDb: List<Double>,
    @SerialName("phase_deg") val phaseDeg: List<Double>,
    @SerialName("f_minus_3db_hz") val fMinus3DbHz: Double? = null,
)

@Serializable
data class SimulationDiagnostics(
    val solver: String,
    val steps: Int,
    val events: Int,
    @SerialName("matrix_dim") val matrixDim: Int,
)

@Serializable
data class ValidationReport(
    val valid: Boolean,
    val nets: List<String>,
    @SerialName("has_ground") val hasGround: Boolean,
    @SerialName("has_switched") val hasSwitched: Boolean,
    val errors: List<String>,
    val warnings: List<String>,
)

@Serializable
data class TemplateRequest(
    val template: String,
    @SerialName("param_a") val paramA: Double? = null,
    @SerialName("param_b") val paramB: Double? = null,
    @SerialName("f_sw") val fSw: Double? = null,
)

@Serializable
data class TemplateResponse(
    val ok: Boolean,
    val error: String? = null,
    val circuit: CircuitSpec? = null,
    @SerialName("suggested_t_stop") val suggestedTStop: Double? = null,
    @SerialName("suggested_mode") val suggestedMode: String? = null,
)
