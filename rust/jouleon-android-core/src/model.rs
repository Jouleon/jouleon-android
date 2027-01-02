//! JSON data contract between the Android Kotlin layer and `jouleon-core`.
//!
//! All physical quantities use strict SI units: V, A, W, Ω, H, F, s, Hz, rad.

use serde::{Deserialize, Serialize};

/// Complete editable circuit specification sent from Android to `jouleon-core`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CircuitSpec {
    /// Human-readable title of the circuit.
    pub name: String,
    /// Ordered list of circuit components.
    pub components: Vec<ComponentSpec>,
}

/// One component in the schematic/netlist.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ComponentSpec {
    /// Unique identifier such as `"R1"`, `"C1"`, `"V1"`, `"Q1"`.
    pub id: String,
    /// Component kind and SI parameters.
    pub kind: ComponentKind,
    /// First terminal net name (e.g. `"IN"`, `"GND"`, `"N1"`, `"OUT"`).
    /// `"GND"`, `"0"`, and `"GROUND"` (case-insensitive) map to [`jouleon_core::circuit::NodeId::GROUND`].
    pub node_a: String,
    /// Second terminal net name.
    pub node_b: String,
    /// Optional non-inverting control/input net (used by [`ComponentKind::OpAmp`]).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub node_c: Option<String>,
    /// Optional inverting control/input net (used by [`ComponentKind::OpAmp`]).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub node_d: Option<String>,
}

/// Supported component kinds, mapped directly to [`jouleon_core::circuit::ElementKind`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ComponentKind {
    /// Linear resistor with resistance `r` in Ω (> 0).
    Resistor { r: f64 },
    /// Linear capacitor with capacitance `c` in F (> 0) and initial voltage `v0` in V.
    Capacitor {
        c: f64,
        #[serde(default)]
        v0: f64,
    },
    /// Linear inductor with inductance `l` in H (> 0) and initial current `i0` in A.
    Inductor {
        l: f64,
        #[serde(default)]
        i0: f64,
    },
    /// Independent voltage source (V).
    VoltageSource { waveform: SourceWaveform },
    /// Independent current source (A).
    CurrentSource { waveform: SourceWaveform },
    /// Piecewise-linear diode from anode (`node_a`) to cathode (`node_b`).
    Diode {
        /// Forward threshold voltage in V (default 0.7 V).
        #[serde(default = "default_vf0")]
        v_f0: f64,
        /// On-state slope resistance in Ω (default 0.05 Ω).
        #[serde(default = "default_r_on")]
        r_on: f64,
        /// Off-state resistance in Ω (default 1e6 Ω).
        #[serde(default = "default_r_off")]
        r_off: f64,
        /// Reverse-recovery energy E_rec at reference test point in J (default 5e-6 J).
        #[serde(default = "default_e_rec")]
        e_rec_ref: f64,
    },
    /// PWM-controlled switch between `node_a` and `node_b`.
    Switch {
        /// Switching frequency in Hz (> 0).
        f_sw: f64,
        /// Duty cycle in (0, 1).
        duty: f64,
        /// On-state resistance in Ω (default 0.05 Ω).
        #[serde(default = "default_r_on")]
        r_on: f64,
        /// Off-state resistance in Ω (default 1e6 Ω).
        #[serde(default = "default_r_off")]
        r_off: f64,
        /// Whether the gate signal is inverted (low-side complementary switch).
        #[serde(default)]
        complementary: bool,
        /// Turn-on energy at reference point in J (default 15e-6 J).
        #[serde(default = "default_e_on")]
        e_on_ref: f64,
        /// Turn-off energy at reference point in J (default 10e-6 J).
        #[serde(default = "default_e_off")]
        e_off_ref: f64,
    },
    /// MOSFET (switch + antiparallel body diode) from drain (`node_a`) to source (`node_b`).
    Mosfet {
        /// Switching frequency in Hz (> 0).
        f_sw: f64,
        /// Duty cycle in (0, 1).
        duty: f64,
        /// Channel on-state resistance at 25 °C in Ω (default 0.05 Ω).
        #[serde(default = "default_r_on")]
        r_on: f64,
        /// Off-state resistance in Ω (default 1e6 Ω).
        #[serde(default = "default_r_off")]
        r_off: f64,
        /// Body diode threshold voltage in V (default 0.7 V).
        #[serde(default = "default_vf0")]
        body_v_f0: f64,
        /// Whether the gate signal is inverted.
        #[serde(default)]
        complementary: bool,
        /// Turn-on energy at reference point (10 A, 48 V, 25 °C) in J (default 15e-6 J).
        #[serde(default = "default_e_on")]
        e_on_ref: f64,
        /// Turn-off energy at reference point (10 A, 48 V, 25 °C) in J (default 10e-6 J).
        #[serde(default = "default_e_off")]
        e_off_ref: f64,
    },
    /// Operational amplifier: output `node_a`, reference `node_b`, non-inverting `node_c`,
    /// inverting `node_d`. Ideal when `gain_ol` and `gbw` are omitted; single-pole otherwise.
    OpAmp {
        /// DC open-loop gain (dimensionless, V/V).
        #[serde(default, skip_serializing_if = "Option::is_none")]
        gain_ol: Option<f64>,
        /// Gain-bandwidth product in Hz.
        #[serde(default, skip_serializing_if = "Option::is_none")]
        gbw: Option<f64>,
        /// Output resistance in Ω (default 0 Ω).
        #[serde(default, skip_serializing_if = "Option::is_none")]
        r_out: Option<f64>,
    },
    /// Thermal resistance (e.g. junction-to-heatsink or heatsink-to-ambient) in K/W (> 0).
    /// Connects thermal nodes `node_a` (e.g. `"Q1"`, `"HS"`) and `node_b` (e.g. `"HS"`, `"TAMB"`).
    ThermalResistor { r_th: f64 },
    /// Thermal heat capacity (thermal mass) in J/K (> 0) at thermal node `node_a` to ambient `node_b`.
    ThermalCapacitor { c_th: f64 },
    /// Ambient temperature reference in °C (connected to `"TAMB"` / `"AMBIENT"`).
    ThermalAmbient { t_amb_c: f64 },
    /// Loss coupling ("Verluste des Bauteils"): injects the losses of the semiconductor or resistor
    /// `device` (e.g. `"Q1"`, `"D1"`, `"R1"`) into thermal node `node_a`. An unknown name is an error.
    DeviceHeat { device: String },
    /// Fixed temperature boundary condition in °C (e.g. cold plate / coolant) at thermal node `node_a`.
    FixedTemperature { t_c: f64 },
    /// Constant thermal heat source in W (e.g. inductor/core loss) injected into thermal node `node_a`.
    HeatSource { p_w: f64 },
    /// Closed-loop digital PI voltage controller executed by `jouleon_core::circuit::Circuit::switching_transient_controlled`.
    /// Reads voltage `V(node_a)` relative to GND and drives PWM duty of `target_gate` (or `node_b`).
    PiController {
        /// Reference output voltage in V.
        v_ref: f64,
        /// Proportional gain in 1/V (default 0.03).
        #[serde(default = "default_kp")]
        kp: f64,
        /// Integral gain in 1/(V·s) (default 180.0).
        #[serde(default = "default_ki")]
        ki: f64,
        /// Controlled MOSFET or switch identifier (e.g. `"Q1"`); empty auto-selects first PWM gate.
        #[serde(default)]
        target_gate: String,
        /// Optional sampling frequency in Hz (default = switching frequency of target gate).
        #[serde(default, skip_serializing_if = "Option::is_none")]
        f_sample: Option<f64>,
        /// Minimum duty cycle (dimensionless, default 0.05).
        #[serde(default = "default_duty_min")]
        duty_min: f64,
        /// Maximum duty cycle (dimensionless, default 0.95).
        #[serde(default = "default_duty_max")]
        duty_max: f64,
    },
}

impl ComponentKind {
    /// True for thermal-domain components (solved via `jouleon_core::thermal::ThermalNetwork`).
    pub fn is_thermal(&self) -> bool {
        matches!(
            self,
            ComponentKind::ThermalResistor { .. }
                | ComponentKind::ThermalCapacitor { .. }
                | ComponentKind::ThermalAmbient { .. }
                | ComponentKind::DeviceHeat { .. }
                | ComponentKind::FixedTemperature { .. }
                | ComponentKind::HeatSource { .. }
        )
    }

    /// True for the components whose losses a [`ComponentKind::DeviceHeat`] can bring into the thermal network.
    pub fn has_losses(&self) -> bool {
        matches!(
            self,
            ComponentKind::Mosfet { .. }
                | ComponentKind::Switch { .. }
                | ComponentKind::Diode { .. }
                | ComponentKind::Resistor { .. }
        )
    }

    /// True for closed-loop control components (solved via `switching_transient_controlled`).
    pub fn is_control(&self) -> bool {
        matches!(self, ComponentKind::PiController { .. })
    }

    /// True for components that are not stamped into the electrical MNA matrix.
    pub fn is_non_electrical(&self) -> bool {
        self.is_thermal() || self.is_control()
    }
}

fn default_kp() -> f64 {
    0.005
}

fn default_ki() -> f64 {
    60.0
}

fn default_duty_min() -> f64 {
    0.05
}

fn default_duty_max() -> f64 {
    0.95
}

fn default_vf0() -> f64 {
    0.7
}

fn default_r_on() -> f64 {
    0.05
}

fn default_r_off() -> f64 {
    1e6
}

fn default_e_on() -> f64 {
    15e-6
}

fn default_e_off() -> f64 {
    10e-6
}

fn default_e_rec() -> f64 {
    5e-6
}

fn default_t_j_c() -> f64 {
    25.0
}

/// Time-domain source waveform in SI units (V or A; times in s; frequency in Hz; phase in rad).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum SourceWaveform {
    /// Constant value (V or A).
    Dc { value: f64 },
    /// Step from `v0` to `v1` at `t0` (s).
    Step {
        v0: f64,
        v1: f64,
        #[serde(default)]
        t0: f64,
    },
    /// Rectangular pulse train (PWM).
    Pulse {
        v_low: f64,
        v_high: f64,
        #[serde(default)]
        delay: f64,
        /// Pulse width in s.
        width: f64,
        /// Period in s.
        period: f64,
    },
    /// Sinusoid `offset + amplitude * sin(2*pi*f*t + phase)`.
    Sine {
        #[serde(default)]
        offset: f64,
        amplitude: f64,
        /// Frequency in Hz.
        f: f64,
        /// Phase in rad.
        #[serde(default)]
        phase: f64,
    },
}

/// Request payload sent to [`crate::simulate_json`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SimulationRequest {
    /// Circuit to simulate.
    pub circuit: CircuitSpec,
    /// Analysis mode and parameters.
    pub analysis: AnalysisKind,
}

/// Analysis mode for [`SimulationRequest`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum AnalysisKind {
    /// DC operating point at t = 0 s.
    Dc,
    /// Time-domain transient analysis from t = 0 to `t_stop` (s).
    Transient {
        /// Stop time in s (> 0).
        t_stop: f64,
        /// Maximum decimated plot points per trace (default 600).
        #[serde(default = "default_max_points")]
        max_points: usize,
        /// Start from DC operating point instead of element initial conditions (default false).
        #[serde(default)]
        use_dc_initial: bool,
        /// Junction temperature T_j in °C for semiconductor loss evaluation (default 25 °C).
        #[serde(default = "default_t_j_c")]
        t_j_c: f64,
    },
    /// Small-signal AC frequency sweep (Bode plot) on linear circuits.
    Ac {
        /// Name of the exciting independent voltage or current source (optional: defaults to first source).
        #[serde(default, skip_serializing_if = "Option::is_none")]
        source: Option<String>,
        /// Start frequency in Hz (> 0, default 10 Hz).
        #[serde(default = "default_f_start")]
        f_start: f64,
        /// Stop frequency in Hz (> f_start, default 1e6 Hz).
        #[serde(default = "default_f_stop")]
        f_stop: f64,
        /// Total logarithmically spaced points (default 200).
        #[serde(default = "default_ac_points")]
        points: usize,
    },
}

fn default_max_points() -> usize {
    600
}

fn default_f_start() -> f64 {
    10.0
}

fn default_f_stop() -> f64 {
    1e6
}

fn default_ac_points() -> usize {
    200
}

/// Response returned by [`crate::simulate_json`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SimulationResponse {
    /// True when the simulation succeeded.
    pub ok: bool,
    /// Error message from `jouleon-core` or netlist validation when `ok == false`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    /// DC operating point result (present for `Dc` mode).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub dc: Option<DcOutput>,
    /// Transient waveforms (present for `Transient` mode).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub transient: Option<TransientOutput>,
    /// AC frequency sweep result (present for `Ac` mode).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ac: Option<AcOutput>,
    /// Current of each electrical component over the simulated time, for the moving dots on the
    /// schematic. Empty for an AC sweep and a purely thermal circuit.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub component_currents: Vec<ComponentCurrent>,
    /// Solver diagnostics.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub diagnostics: Option<SimulationDiagnostics>,
}

/// Current of one component in equally long slices of the simulated time.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ComponentCurrent {
    /// Component id.
    pub id: String,
    /// Mean current in A of each slice, positive from `node_a` through the component to `node_b`,
    /// including the body diode of a MOSFET. One slice for a DC operating point.
    pub slices_a: Vec<f64>,
}

/// DC operating point values in SI units.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DcOutput {
    /// Node voltages in V keyed by node name.
    pub node_voltages: Vec<NamedScalar>,
    /// Branch currents in A keyed by element id.
    pub branch_currents: Vec<NamedScalar>,
    /// Steady-state thermal node temperatures in °C (for standalone or coupled thermal networks).
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub thermal_nodes: Vec<NamedScalar>,
}

/// Named scalar measurement (e.g. DC voltage in V, current in A, or temperature in °C).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct NamedScalar {
    /// Node or element name.
    pub name: String,
    /// Value in SI units (`unit`).
    pub value: f64,
    /// SI unit string (`"V"`, `"A"`, or `"°C"`).
    pub unit: String,
}

/// Transient waveform bundle, decimated with `jouleon-core`'s M4 min/max decimator.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct TransientOutput {
    /// Node voltage traces (V).
    pub node_voltages: Vec<SignalSeries>,
    /// Element current traces (A).
    pub element_currents: Vec<SignalSeries>,
    /// Optional closed-loop controller traces (e.g. PWM duty cycle `"D(Q1)"` in `%`).
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub control_signals: Vec<SignalSeries>,
    /// True when closed-loop control (`switching_transient_controlled`) was active.
    #[serde(default)]
    pub control_active: bool,
    /// Temperatures of the thermal nodes in °C. In a circuit: over the time of the run, from the steady
    /// state on (`jouleon_core::circuit::thermal_run::switching_transient_thermal`). Of a thermal
    /// network alone: from ambient on (`heating_curve`).
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub thermal_traces: Vec<SignalSeries>,
    /// Why a circuit with a thermal network has no `thermal_traces`, e.g. a junction without heat
    /// capacity that the start-up current heats beyond its model. The waveforms are then those without
    /// feedback of the temperature.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub thermal_error: Option<String>,
    /// Heating of the thermal network of a circuit from ambient, on a time scale of its own.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub heating: Option<HeatingOutput>,
    /// Final or steady-state thermal node temperatures in °C.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub thermal_nodes: Vec<NamedScalar>,
    /// Duration of the simulation in s.
    pub t_stop: f64,
    /// Semiconductor loss breakdown computed by `jouleon_core::circuit::losses::circuit_losses`
    /// when switches, MOSFETs, or diodes are present in the circuit.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub semiconductor_losses: Option<SemiconductorLossOutput>,
}

/// Heating of a thermal network from ambient with constant mean losses of its devices, computed by
/// `jouleon_core::circuit::thermal_run::heating_curve`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct HeatingOutput {
    /// Duration in s: five times the sum of the thermal time constants.
    pub t_stop: f64,
    /// Temperature of every thermal node in °C.
    pub traces: Vec<SignalSeries>,
}

/// Semiconductor loss summary for the switching transient, computed exclusively by `jouleon-core`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SemiconductorLossOutput {
    /// Averaging window length in s.
    pub window_s: f64,
    /// Reference/default junction temperature T_j in °C (or max T_j when coupled).
    pub t_j_c: f64,
    /// True when solved via coupled electro-thermal fixed point (`circuit_losses_coupled`).
    #[serde(default)]
    pub coupled: bool,
    /// Ambient temperature in °C when a thermal network is active.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub t_ambient_c: Option<f64>,
    /// Optional thermal warning (e.g. runaway or high T_j).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub warning: Option<String>,
    /// Total semiconductor loss (conduction + switching + recovery) in W, without the resistors of `devices`.
    pub total_w: f64,
    /// Net average power delivered by all sources over the window in W.
    pub p_sources_w: f64,
    /// Total average power dissipated in the circuit over the window in W.
    pub p_dissipated_w: f64,
    /// Per-device loss breakdown.
    pub devices: Vec<DeviceLossEntry>,
    /// Steady-state temperatures in °C of all named thermal nodes (e.g. `"HS"`, `"Q1"`, `"D1"`, `"CP"`).
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub thermal_nodes: Vec<NamedScalar>,
}

/// Period-average losses in W of one semiconductor device (MOSFET, switch, or diode) or of a resistor that heats
/// the thermal network.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DeviceLossEntry {
    /// Component identifier (e.g. `"Q1"`, `"D1"`).
    pub id: String,
    /// Device category label (`"MOSFET"`, `"Switch"`, `"Diode"`, `"Resistor"`).
    pub kind: String,
    /// Conduction loss in W.
    pub conduction_w: f64,
    /// Switching + reverse-recovery loss in W.
    pub switching_w: f64,
    /// Total device loss in W (`conduction_w + switching_w`).
    pub total_w: f64,
    /// Junction temperature T_j of this device in °C (coupled or fixed); temperature of the body of a resistor.
    #[serde(default = "default_t_j_c")]
    pub t_j_c: f64,
}

/// One time-domain signal trace ready for interactive plotting.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SignalSeries {
    /// Display name (e.g. `"V(OUT)"` or `"I(L1)"`).
    pub label: String,
    /// Raw node or element identifier.
    pub target: String,
    /// SI unit (`"V"` or `"A"`).
    pub unit: String,
    /// Decimated sample times in s.
    pub times: Vec<f64>,
    /// Decimated sample values in `unit`.
    pub values: Vec<f64>,
    /// Minimum sample value across the full un-decimated waveform in `unit`.
    pub min: f64,
    /// Maximum sample value across the full un-decimated waveform in `unit`.
    pub max: f64,
    /// Time-weighted mean value across the full waveform in `unit`.
    pub mean: f64,
    /// Time-weighted RMS value across the full waveform in `unit`.
    pub rms: f64,
}

/// AC frequency sweep output (Bode magnitude in dB and phase in degrees).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AcOutput {
    /// Frequencies in Hz.
    pub frequencies: Vec<f64>,
    /// Exciting source name.
    pub source: String,
    /// Node voltage Bode responses.
    pub node_bode: Vec<BodeSeries>,
}

/// Bode trace for one circuit node.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct BodeSeries {
    /// Display label (e.g. `"V(OUT)"`).
    pub label: String,
    /// Node name.
    pub target: String,
    /// Magnitude in dB (`20 * log10(|V|)`).
    pub mag_db: Vec<f64>,
    /// Phase in degrees (`-180 .. +180`).
    pub phase_deg: Vec<f64>,
    /// Approximate -3 dB cutoff frequency in Hz relative to peak magnitude, if crossed.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub f_minus_3db_hz: Option<f64>,
}

/// Solver diagnostic counters from `jouleon-core`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SimulationDiagnostics {
    /// Name of the `jouleon-core` solver path used.
    pub solver: String,
    /// Number of accepted time steps or frequency points.
    pub steps: usize,
    /// Number of switching events detected (0 for linear runs).
    pub events: usize,
    /// MNA matrix dimension (nodes + branch currents).
    pub matrix_dim: usize,
}

/// Validation result for a circuit specification before simulation.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ValidationReport {
    /// True when the netlist is valid and ready for `jouleon-core`.
    pub valid: bool,
    /// All non-ground net names found in the circuit.
    pub nets: Vec<String>,
    /// True when a ground connection (`GND` / `0`) exists.
    pub has_ground: bool,
    /// True when switching elements (switch, diode, MOSFET) are present.
    pub has_switched: bool,
    /// Blocking errors that prevent simulation.
    pub errors: Vec<String>,
    /// Non-blocking hints for the user.
    pub warnings: Vec<String>,
}

/// Request payload for [`crate::build_template_json`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct TemplateRequest {
    /// Template key: `"rc_lowpass"`, `"rc_highpass"`, `"rlc_bandpass"`, `"rlc_step"`,
    /// `"buck_converter"`, `"half_wave_rectifier"`, `"voltage_divider"`, `"inverting_opamp"`.
    pub template: String,
    /// Optional primary parameter in SI units (e.g. cutoff frequency in Hz, or input voltage in V).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub param_a: Option<f64>,
    /// Optional secondary parameter in SI units (e.g. output voltage in V or gain).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub param_b: Option<f64>,
    /// Optional switching frequency in Hz (for buck converter).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub f_sw: Option<f64>,
}

/// Response from [`crate::build_template_json`].
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct TemplateResponse {
    pub ok: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub circuit: Option<CircuitSpec>,
    /// Recommended default transient stop time in s.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub suggested_t_stop: Option<f64>,
    /// Recommended default analysis mode (`"transient"` or `"ac"`).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub suggested_mode: Option<String>,
}
