//! Translation from [`CircuitSpec`] to [`jouleon_core::circuit::Circuit`] and simulation execution.
//!
//! All electrical calculations are delegated exclusively to `jouleon-core`.

use std::collections::{BTreeSet, HashMap};

use jouleon_core::circuit::electro_thermal::CircuitThermal;
use jouleon_core::circuit::losses::{
    circuit_losses, circuit_losses_coupled, DeviceSpec, SwitchModel,
};
use jouleon_core::circuit::thermal_run::{
    heating_curve, heating_times, switching_transient_thermal, ThermalRunOptions, ThermalStart,
    ThermalTrace,
};
use jouleon_core::circuit::waveform::decimate_min_max;
use jouleon_core::circuit::{
    log_frequencies, AcSource, Circuit, Complex, Control, ControlLoop, ControlSample,
    ControlSignal, Controller, DutyOutput, ElementKind, NodeId, OpAmpModel, Pwm, SwitchingOptions,
    SwitchingResult, Waveform,
};
use jouleon_core::coupling::FixedPointOptions;
use jouleon_core::losses::{
    DiodeParams, EnergyScaling, FreewheelData, MosfetParams, ResistorParams,
};
use jouleon_core::thermal::ThermalNetwork;

/// Absolute zero in °C (`jouleon-core` refuses temperatures below this).
const T_ABS_ZERO: f64 = -273.15;

/// [`DeviceLossEntry::kind`] of a resistor that heats the thermal network. It has no junction and does not count as
/// semiconductor loss.
const RESISTOR_KIND: &str = "Resistor";

use crate::model::{
    AcOutput, AnalysisKind, BodeSeries, CircuitSpec, ComponentCurrent, ComponentKind, DcOutput,
    DeviceLossEntry, HeatingOutput, NamedScalar, SemiconductorLossOutput, SignalSeries,
    SimulationDiagnostics, SimulationRequest, SimulationResponse, SourceWaveform, TransientOutput,
    ValidationReport,
};

/// Returns true if a net name refers to ground (`GND`, `0`, `GROUND`, case-insensitive).
pub fn is_ground(name: &str) -> bool {
    let trimmed = name.trim();
    trimmed.eq_ignore_ascii_case("gnd") || trimmed.eq_ignore_ascii_case("ground") || trimmed == "0"
}

fn normalize_net(name: &str) -> String {
    let trimmed = name.trim();
    if is_ground(trimmed) {
        "GND".to_string()
    } else {
        trimmed.to_uppercase()
    }
}

fn to_waveform(w: &SourceWaveform) -> Waveform {
    match *w {
        SourceWaveform::Dc { value } => Waveform::Dc { value },
        SourceWaveform::Step { v0, v1, t0 } => Waveform::Step { v0, v1, t0 },
        SourceWaveform::Pulse {
            v_low,
            v_high,
            delay,
            width,
            period,
        } => Waveform::Pulse {
            v_low,
            v_high,
            delay,
            width,
            period,
        },
        SourceWaveform::Sine {
            offset,
            amplitude,
            f,
            phase,
        } => Waveform::Sine {
            offset,
            amplitude,
            f,
            phase,
        },
    }
}

/// Compiles a [`CircuitSpec`] into a `jouleon_core::circuit::Circuit` plus its net metadata.
pub fn build_core_circuit(spec: &CircuitSpec) -> Result<(Circuit, Vec<String>), String> {
    if spec.components.is_empty() {
        return Err("circuit has no components".to_string());
    }

    let mut circuit = Circuit::new();
    let mut node_map: HashMap<String, NodeId> = HashMap::new();
    let mut ordered_nets: Vec<String> = Vec::new();
    let mut has_ground = false;

    let mut resolve = |raw: &str, c: &mut Circuit| -> Result<NodeId, String> {
        let net = normalize_net(raw);
        if net.is_empty() {
            return Err("empty net name".to_string());
        }
        if net == "GND" {
            has_ground = true;
            return Ok(NodeId::GROUND);
        }
        if let Some(&id) = node_map.get(&net) {
            return Ok(id);
        }
        let id = c.add_node(&net);
        node_map.insert(net.clone(), id);
        ordered_nets.push(net);
        Ok(id)
    };

    for comp in &spec.components {
        let id = comp.id.trim();
        if id.is_empty() {
            return Err("component has an empty id".to_string());
        }
        // Thermal-domain and closed-loop control components live outside the electrical MNA matrix.
        match &comp.kind {
            ComponentKind::ThermalResistor { r_th } => {
                if !(r_th.is_finite() && *r_th > 0.0) {
                    return Err(format!("{id}.r_th must be finite and > 0 K/W"));
                }
                continue;
            }
            ComponentKind::ThermalCapacitor { c_th } => {
                if !(c_th.is_finite() && *c_th > 0.0) {
                    return Err(format!("{id}.c_th must be finite and > 0 J/K"));
                }
                continue;
            }
            ComponentKind::ThermalAmbient { t_amb_c } => {
                if !(t_amb_c.is_finite() && *t_amb_c > -273.15) {
                    return Err(format!("{id}.t_amb_c must be finite and > -273.15 °C"));
                }
                continue;
            }
            ComponentKind::DeviceHeat { device } => {
                check_heating_device(spec, id, device)?;
                continue;
            }
            ComponentKind::FixedTemperature { t_c } => {
                if !(t_c.is_finite() && *t_c > -273.15) {
                    return Err(format!("{id}.t_c must be finite and > -273.15 °C"));
                }
                continue;
            }
            ComponentKind::HeatSource { p_w } => {
                if !p_w.is_finite() {
                    return Err(format!("{id}.p_w must be finite (W)"));
                }
                continue;
            }
            ComponentKind::PiController {
                v_ref,
                kp,
                ki,
                duty_min,
                duty_max,
                ..
            } => {
                if !v_ref.is_finite() || !kp.is_finite() || !ki.is_finite() {
                    return Err(format!("{id}: v_ref, kp and ki must be finite"));
                }
                if !(*duty_min >= 0.0 && *duty_max <= 1.0 && *duty_min < *duty_max) {
                    return Err(format!(
                        "{id}: duty limits must satisfy 0 <= min < max <= 1"
                    ));
                }
                continue;
            }
            _ => {}
        }
        let a = resolve(&comp.node_a, &mut circuit)?;
        let b = resolve(&comp.node_b, &mut circuit)?;

        match &comp.kind {
            ComponentKind::Resistor { r } => {
                circuit.resistor(id, a, b, *r);
            }
            ComponentKind::Capacitor { c, v0 } => {
                circuit.capacitor(id, a, b, *c, *v0);
            }
            ComponentKind::Inductor { l, i0 } => {
                circuit.inductor(id, a, b, *l, *i0);
            }
            ComponentKind::VoltageSource { waveform } => {
                circuit.voltage_source(id, a, b, to_waveform(waveform));
            }
            ComponentKind::CurrentSource { waveform } => {
                circuit.current_source(id, a, b, to_waveform(waveform));
            }
            ComponentKind::Diode {
                v_f0, r_on, r_off, ..
            } => {
                circuit.diode(id, a, b, *r_on, *r_off, *v_f0);
            }
            ComponentKind::Switch {
                f_sw,
                duty,
                r_on,
                r_off,
                complementary,
                ..
            } => {
                let mut gate = Pwm::new(*f_sw, *duty);
                gate.complementary = *complementary;
                circuit.switch(id, a, b, *r_on, *r_off, gate);
            }
            ComponentKind::Mosfet {
                f_sw,
                duty,
                r_on,
                r_off,
                body_v_f0,
                complementary,
                ..
            } => {
                let mut gate = Pwm::new(*f_sw, *duty);
                gate.complementary = *complementary;
                circuit.mosfet(id, a, b, *r_on, *r_off, gate, *r_on, *body_v_f0);
            }
            ComponentKind::OpAmp {
                gain_ol,
                gbw,
                r_out,
            } => {
                let c_name = comp
                    .node_c
                    .as_deref()
                    .ok_or_else(|| format!("{id}: OpAmp requires node_c (non-inverting input)"))?;
                let d_name = comp
                    .node_d
                    .as_deref()
                    .ok_or_else(|| format!("{id}: OpAmp requires node_d (inverting input)"))?;
                let cp = resolve(c_name, &mut circuit)?;
                let cn = resolve(d_name, &mut circuit)?;
                if let (Some(a_ol), Some(gbw)) = (*gain_ol, *gbw) {
                    let model = OpAmpModel {
                        a_ol,
                        gbw,
                        r_out: r_out.unwrap_or(0.0),
                    };
                    circuit
                        .op_amp_single_pole(id, a, b, [cp, cn], &model)
                        .map_err(|e| e.to_string())?;
                } else {
                    circuit.op_amp(id, a, b, [cp, cn]);
                }
            }
            ComponentKind::ThermalResistor { .. }
            | ComponentKind::ThermalCapacitor { .. }
            | ComponentKind::ThermalAmbient { .. }
            | ComponentKind::DeviceHeat { .. }
            | ComponentKind::FixedTemperature { .. }
            | ComponentKind::HeatSource { .. }
            | ComponentKind::PiController { .. } => {}
        }
    }

    if !has_ground {
        return Err("circuit has no ground reference (GND)".to_string());
    }

    circuit.validate().map_err(|e| e.to_string())?;
    Ok((circuit, ordered_nets))
}

/// Returns true when the circuit contains thermal components and zero electrical components.
fn is_pure_thermal(spec: &CircuitSpec) -> bool {
    let has_thermal = spec.components.iter().any(|c| c.kind.is_thermal());
    let has_electrical = spec.components.iter().any(|c| !c.kind.is_non_electrical());
    has_thermal && !has_electrical
}

/// Validates a [`CircuitSpec`] without running a full time-domain integration.
pub fn validate_circuit(spec: &CircuitSpec) -> ValidationReport {
    if is_pure_thermal(spec) {
        return validate_pure_thermal(spec);
    }

    let mut nets = BTreeSet::new();
    let mut has_ground = false;
    let mut has_switched = false;
    let mut errors = Vec::new();
    let mut warnings = Vec::new();

    for c in &spec.components {
        if c.kind.is_non_electrical() {
            continue;
        }
        for raw in [&c.node_a, &c.node_b] {
            let n = normalize_net(raw);
            if n == "GND" {
                has_ground = true;
            } else if !n.is_empty() {
                nets.insert(n);
            }
        }
        if let Some(raw) = &c.node_c {
            let n = normalize_net(raw);
            if n == "GND" {
                has_ground = true;
            } else if !n.is_empty() {
                nets.insert(n);
            }
        }
        if let Some(raw) = &c.node_d {
            let n = normalize_net(raw);
            if n == "GND" {
                has_ground = true;
            } else if !n.is_empty() {
                nets.insert(n);
            }
        }
        if matches!(
            c.kind,
            ComponentKind::Diode { .. }
                | ComponentKind::Switch { .. }
                | ComponentKind::Mosfet { .. }
        ) {
            has_switched = true;
        }
    }

    if !has_ground {
        errors.push("No ground (GND) node connected.".to_string());
    }

    let has_source = spec.components.iter().any(|c| {
        matches!(
            c.kind,
            ComponentKind::VoltageSource { .. } | ComponentKind::CurrentSource { .. }
        )
    });
    if !has_source {
        warnings.push("No voltage or current source in circuit.".to_string());
    }

    if let Err(err) = build_core_circuit(spec) {
        if !errors.contains(&err) {
            errors.push(err);
        }
    }

    // Also validate any thermal sub-network attached to the electrical circuit (2-pin CTH/QH rules).
    if spec.components.iter().any(|c| c.kind.is_thermal()) {
        if let Err(err) = validate_thermal_components(spec) {
            if !errors.contains(&err) {
                errors.push(err);
            }
        }
    }

    ValidationReport {
        valid: errors.is_empty(),
        nets: nets.into_iter().collect(),
        has_ground,
        has_switched,
        errors,
        warnings,
    }
}

/// Runs DC, transient, or AC analysis exclusively inside `jouleon-core`.
pub fn run_simulation(req: &SimulationRequest) -> SimulationResponse {
    if is_pure_thermal(&req.circuit) {
        return run_pure_thermal(&req.circuit, &req.analysis);
    }

    let (circuit, visible_nets) = match build_core_circuit(&req.circuit) {
        Ok(ok) => ok,
        Err(e) => return error_response(e),
    };

    if req.circuit.components.iter().any(|c| c.kind.is_thermal()) {
        if let Err(e) = validate_thermal_components(&req.circuit) {
            return error_response(e);
        }
    }

    match &req.analysis {
        AnalysisKind::Dc => run_dc(&req.circuit, &circuit, &visible_nets),
        AnalysisKind::Transient {
            t_stop,
            max_points,
            use_dc_initial,
            t_j_c,
        } => run_transient(
            &req.circuit,
            &circuit,
            &visible_nets,
            *t_stop,
            *max_points,
            *use_dc_initial,
            *t_j_c,
        ),
        AnalysisKind::Ac {
            source,
            f_start,
            f_stop,
            points,
        } => run_ac(
            &circuit,
            &visible_nets,
            source.as_deref(),
            *f_start,
            *f_stop,
            *points,
        ),
    }
}

fn error_response(msg: String) -> SimulationResponse {
    SimulationResponse {
        ok: false,
        error: Some(msg),
        dc: None,
        transient: None,
        ac: None,
        component_currents: Vec::new(),
        diagnostics: None,
    }
}

/// Equilibrium via `switching_dc_state` and one short transient, whose first sample is at t = 0.
fn equilibrium(circuit: &Circuit) -> jouleon_core::Result<SwitchingResult> {
    let mut opts = SwitchingOptions::new(1e-9, 1e-9);
    opts.h_min = 1e-12;
    let x0 = circuit.switching_dc_state(0.0, opts.abs_tol)?;
    circuit.switching_transient(&opts, Some(&x0))
}

fn run_dc(spec: &CircuitSpec, circuit: &Circuit, visible_nets: &[String]) -> SimulationResponse {
    let has_switched = circuit.elements.iter().any(|e| e.is_switched());
    if has_switched {
        let res = match equilibrium(circuit) {
            Ok(r) => r,
            Err(e) => return error_response(e.to_string()),
        };
        let node_voltages = visible_nets
            .iter()
            .filter_map(|name| {
                let id = circuit.node(name)?;
                let idx = id.0.checked_sub(1)?;
                let val = *res.node_voltages.get(idx)?.first()?;
                Some(NamedScalar {
                    name: name.clone(),
                    value: val,
                    unit: "V".into(),
                })
            })
            .collect();
        let branch_currents = circuit
            .elements
            .iter()
            .enumerate()
            .filter(|(_, e)| !e.name.contains('.'))
            .filter_map(|(idx, e)| {
                let val = *res.element_currents.get(idx)?.first()?;
                Some(NamedScalar {
                    name: e.name.clone(),
                    value: val,
                    unit: "A".into(),
                })
            })
            .collect();
        return SimulationResponse {
            ok: true,
            error: None,
            dc: Some(DcOutput {
                node_voltages,
                branch_currents,
                thermal_nodes: Vec::new(),
            }),
            transient: None,
            ac: None,
            component_currents: component_currents(spec, circuit, |j| {
                vec![res.element_currents[j].first().copied().unwrap_or(0.0)]
            }),
            diagnostics: Some(SimulationDiagnostics {
                solver: "jouleon_core::switching_dc_state".into(),
                steps: res.steps_accepted,
                events: res.events.len(),
                matrix_dim: res.matrix_dim,
            }),
        };
    }

    let op = match circuit.dc_operating_point() {
        Ok(op) => op,
        Err(e) => return error_response(e.to_string()),
    };

    let node_voltages = visible_nets
        .iter()
        .filter_map(|name| {
            let id = circuit.node(name)?;
            Some(NamedScalar {
                name: name.clone(),
                value: op.voltage(id),
                unit: "V".into(),
            })
        })
        .collect();

    let branch_currents = op
        .branch_names
        .iter()
        .zip(&op.branch_currents)
        .filter(|(name, _)| !name.contains('.'))
        .map(|(name, &value)| NamedScalar {
            name: name.clone(),
            value,
            unit: "A".into(),
        })
        .collect();

    SimulationResponse {
        ok: true,
        error: None,
        dc: Some(DcOutput {
            node_voltages,
            branch_currents,
            thermal_nodes: Vec::new(),
        }),
        transient: None,
        ac: None,
        // The operating point has only the currents of sources and inductors; the same
        // equilibrium as the start of a transient has all of them.
        component_currents: equilibrium(circuit).map_or_else(
            |_| Vec::new(),
            |res| {
                component_currents(spec, circuit, |j| {
                    vec![res.element_currents[j].first().copied().unwrap_or(0.0)]
                })
            },
        ),
        diagnostics: Some(SimulationDiagnostics {
            solver: "jouleon_core::dc_operating_point".into(),
            steps: 1,
            events: 0,
            matrix_dim: op.node_voltages.len() + op.branch_currents.len(),
        }),
    }
}

/// Closed-loop PI voltage controller of a run.
struct PiLoop {
    control_loop: ControlLoop,
    /// Element whose duty cycle it sets.
    gate_name: String,
    /// Duty cycle at the start (dimensionless).
    init_duty: f64,
    /// Setpoint in V.
    v_ref: f64,
    /// Proportional gain in 1/V.
    kp: f64,
    /// Integral gain in 1/(V·s).
    ki: f64,
    duty_min: f64,
    duty_max: f64,
}

impl PiLoop {
    /// The controller in its state at the start of a run.
    fn controller(
        &self,
    ) -> impl FnMut(&ControlSample<'_>, &mut [f64]) -> jouleon_core::Result<()> + 'static {
        let (v_ref, kp, ki) = (self.v_ref, self.kp, self.ki);
        let (duty_min, duty_max) = (self.duty_min, self.duty_max);
        let t_sample = self.control_loop.t_sample;
        let mut integral = self.init_duty;
        move |sample, duty| {
            let v_meas = sample.inputs.first().copied().unwrap_or(0.0);
            let err = v_ref - v_meas;
            let candidate = integral + kp * err + ki * t_sample * err;
            let clamped = candidate.clamp(duty_min, duty_max);
            // Conditional integration (anti-windup) when not saturated in the error direction.
            let pushing_high = clamped >= duty_max && err > 0.0;
            let pushing_low = clamped <= duty_min && err < 0.0;
            if !pushing_high && !pushing_low {
                integral = (integral + ki * t_sample * err).clamp(duty_min, duty_max);
            }
            duty[0] = (integral + kp * err).clamp(duty_min, duty_max);
            Ok(())
        }
    }
}

/// Devices on their thermal network, solved for the steady state of the mean losses.
struct ThermalModel {
    thermal: CircuitThermal,
    devices: Vec<DeviceSpec>,
    /// Name of every node of the network.
    node_names: Vec<String>,
    /// Temperature of every node in °C in the steady state.
    steady: Vec<f64>,
    /// Mean loss of every device in W in the steady state.
    losses: Vec<f64>,
    /// Longest switching period in s, if anything switches.
    switching_period: Option<f64>,
}

/// Time in s between two updates of the on-state values with the junction temperature: the switching
/// period, or a multiple of it that gives at most 2000 updates in a run of `t_stop` (s), since each of
/// them costs time. 200 updates when nothing switches.
fn update_interval(switching_period: Option<f64>, t_stop: f64) -> f64 {
    let interval = match switching_period {
        Some(t) => t * (t_stop / (2000.0 * t)).ceil().max(1.0),
        None => t_stop / 200.0,
    };
    interval.min(t_stop)
}

/// Recorded node temperatures as plot traces `T(<node>)`.
fn node_series(trace: &ThermalTrace, names: &[String], max_points: usize) -> Vec<SignalSeries> {
    (trace.nodes.iter())
        .map(|n| {
            let name = &names[n.node];
            let label = format!("T({name})");
            build_series(label, name.clone(), "°C", &trace.times, &n.t, max_points)
        })
        .collect()
}

/// Heating of the network from ambient with the mean losses of the steady state, over five times the sum
/// of its time constants. `None` without a heat capacity: then there is no course.
fn heating_output(m: &ThermalModel, max_points: usize) -> Option<HeatingOutput> {
    let mut net = m.thermal.network.clone();
    let t_stop = 5.0 * net.time_constant_sum().ok()?;
    if t_stop <= 0.0 {
        return None;
    }
    for (&node, &p) in m.thermal.device_nodes.iter().zip(&m.losses) {
        net.add_heat_source(node, p).ok()?;
    }
    let nodes: Vec<usize> = (0..m.node_names.len()).collect();
    let trace = heating_curve(
        &net,
        m.thermal.t_ambient,
        &ThermalStart::Ambient,
        &heating_times(t_stop).ok()?,
        &nodes,
    )
    .ok()?;
    Some(HeatingOutput {
        t_stop,
        traces: node_series(&trace, &m.node_names, max_points),
    })
}

fn run_transient(
    spec: &CircuitSpec,
    circuit: &Circuit,
    visible_nets: &[String],
    t_stop: f64,
    max_points: usize,
    use_dc_initial: bool,
    t_j_c: f64,
) -> SimulationResponse {
    if !(t_stop.is_finite() && t_stop > 0.0) {
        return error_response("t_stop must be finite and > 0 s".to_string());
    }

    let max_points = max_points.clamp(64, 2_000);
    // Choose an adaptive h_max that resolves switching periods and sine periods cleanly.
    let mut h_max = t_stop / 400.0;
    for elem in &circuit.elements {
        if let Some(gate) = elem.gate() {
            if gate.f_sw > 0.0 {
                h_max = h_max.min(1.0 / (gate.f_sw * 40.0));
            }
        }
        if let ElementKind::VoltageSource(w) | ElementKind::CurrentSource(w) = &elem.kind {
            match w {
                Waveform::Sine { f, .. } if *f > 0.0 => {
                    h_max = h_max.min(1.0 / (*f * 40.0));
                }
                Waveform::Pulse { period, .. } if *period > 0.0 => {
                    h_max = h_max.min(*period / 40.0);
                }
                _ => {}
            }
        }
    }
    h_max = h_max.clamp(t_stop / 20_000.0, t_stop / 50.0);

    let opts = SwitchingOptions::new(t_stop, h_max);
    let x0 = if use_dc_initial {
        circuit.switching_dc_state(0.0, opts.abs_tol).ok()
    } else {
        None
    };

    // Detect optional closed-loop PI voltage controller component.
    let controller_spec = spec.components.iter().find_map(|c| match &c.kind {
        ComponentKind::PiController {
            v_ref,
            kp,
            ki,
            target_gate,
            f_sample,
            duty_min,
            duty_max,
        } => Some((
            c.id.as_str(),
            c.node_a.as_str(),
            c.node_b.as_str(),
            *v_ref,
            *kp,
            *ki,
            target_gate.as_str(),
            *f_sample,
            *duty_min,
            *duty_max,
        )),
        _ => None,
    });

    let pi = controller_spec.and_then(
        |(
            _,
            sense_raw,
            fallback_gate,
            v_ref,
            kp,
            ki,
            target_gate,
            f_sample,
            duty_min,
            duty_max,
        )| {
            let sense_name = normalize_net(sense_raw);
            let sense_node = circuit
                .node(&sense_name)
                .or_else(|| circuit.node("OUT"))
                .or_else(|| visible_nets.last().and_then(|n| circuit.node(n)))?;
            let requested_gate = if !target_gate.trim().is_empty() {
                target_gate.trim()
            } else {
                fallback_gate.trim()
            };
            let gate_elem = circuit
                .elements
                .iter()
                .find(|e| e.name.eq_ignore_ascii_case(requested_gate) && e.gate().is_some())
                .or_else(|| circuit.elements.iter().find(|e| e.gate().is_some()))?;
            let gate_pwm = gate_elem.gate()?;
            let f_sample = f_sample
                .filter(|f| f.is_finite() && *f > 0.0)
                .unwrap_or(gate_pwm.f_sw)
                .max(100.0);
            let init_duty = gate_pwm.duty.clamp(duty_min, duty_max);
            let mut control_loop = ControlLoop::new(1.0 / f_sample);
            control_loop.inputs = vec![ControlSignal::Voltage {
                a: sense_node,
                b: NodeId::GROUND,
            }];
            control_loop.outputs = vec![DutyOutput {
                gates: vec![gate_elem.name.clone()],
                initial: Some(init_duty),
            }];
            Some(PiLoop {
                control_loop,
                gate_name: gate_elem.name.clone(),
                init_duty,
                v_ref,
                kp,
                ki,
                duty_min,
                duty_max,
            })
        },
    );
    let control_active = pi.is_some();

    let first = match &pi {
        Some(pi) => circuit
            .switching_transient_controlled(
                &opts,
                x0.as_deref(),
                &pi.control_loop,
                &mut pi.controller(),
                &mut |_| Control::Continue,
            )
            .map(|r| (r.waveforms, Some(r.trace))),
        None => circuit
            .switching_transient(&opts, x0.as_deref())
            .map(|r| (r, None)),
    };
    let (mut res, mut control_trace) = match first {
        Ok(r) => r,
        Err(e) => return error_response(e.to_string()),
    };
    let mut solver_name = if control_active {
        "jouleon_core::switching_transient_controlled"
    } else {
        "jouleon_core::switching_transient"
    };

    let (semiconductor_losses, model) =
        compute_semiconductor_losses(spec, circuit, &res, t_stop, t_j_c).unzip();
    let model = model.flatten();

    // With a thermal network a second run follows the temperatures in time. It starts in the steady
    // state of the losses above, as the heating up takes far longer than the run; all waveforms
    // are then those of this run. Without a result of it the first run stays.
    let mut thermal_traces = Vec::new();
    let mut thermal_error = None;
    if let Some(m) = &model {
        let run = ThermalRunOptions {
            update_interval: update_interval(m.switching_period, t_stop),
            start: ThermalStart::Nodes(m.steady.clone()),
            average_from: 0.0,
            record_nodes: (0..m.node_names.len()).collect(),
        };
        let mut controller = pi.as_ref().map(PiLoop::controller);
        let control = match (&pi, &mut controller) {
            (Some(pi), Some(c)) => Some((&pi.control_loop, c as &mut dyn Controller)),
            _ => None,
        };
        match switching_transient_thermal(
            circuit,
            &m.devices,
            &m.thermal,
            &run,
            &opts,
            x0.as_deref(),
            control,
            &mut |_| Control::Continue,
        ) {
            Ok(r) => {
                thermal_traces = node_series(&r.thermal, &m.node_names, max_points);
                control_trace = control_trace.map(|_| r.control);
                res = r.waveforms;
                solver_name = "jouleon_core::switching_transient_thermal";
            }
            Err(e) => thermal_error = Some(e.to_string()),
        }
    }
    let heating = model.as_ref().and_then(|m| heating_output(m, max_points));

    let mut control_signals = Vec::new();
    if let (Some(pi), Some(trace)) = (&pi, &control_trace) {
        if let Some(duties) = trace.duties.first() {
            if !trace.times.is_empty() && trace.times.len() == duties.len() {
                let pct: Vec<f64> = duties.iter().map(|d| d * 100.0).collect();
                control_signals.push(build_series(
                    format!("D({})", pi.gate_name),
                    pi.gate_name.clone(),
                    "%",
                    &trace.times,
                    &pct,
                    max_points,
                ));
            }
        }
    }

    let times = &res.times;
    let mut node_voltages = Vec::new();
    for name in visible_nets {
        let Some(id) = circuit.node(name) else {
            continue;
        };
        let Some(idx) = id.0.checked_sub(1) else {
            continue;
        };
        let Some(vals) = res.node_voltages.get(idx) else {
            continue;
        };
        node_voltages.push(build_series(
            format!("V({name})"),
            name.clone(),
            "V",
            times,
            vals,
            max_points,
        ));
    }

    let mut element_currents = Vec::new();
    for (idx, elem) in circuit.elements.iter().enumerate() {
        if elem.name.contains('.') {
            continue;
        }
        let Some(vals) = res.element_currents.get(idx) else {
            continue;
        };
        element_currents.push(build_series(
            format!("I({})", elem.name),
            elem.name.clone(),
            "A",
            times,
            vals,
            max_points,
        ));
    }

    let thermal_nodes = semiconductor_losses
        .as_ref()
        .map(|s| s.thermal_nodes.clone())
        .unwrap_or_default();

    SimulationResponse {
        ok: true,
        error: None,
        dc: None,
        transient: Some(TransientOutput {
            node_voltages,
            element_currents,
            control_signals,
            control_active,
            thermal_traces,
            thermal_error,
            heating,
            thermal_nodes,
            t_stop,
            semiconductor_losses,
        }),
        ac: None,
        component_currents: component_currents(spec, circuit, |j| {
            slice_means(times, &res.element_currents[j], t_stop, CURRENT_SLICES)
        }),
        diagnostics: Some(SimulationDiagnostics {
            solver: solver_name.into(),
            steps: res.steps_accepted,
            events: res.events.len(),
            matrix_dim: res.matrix_dim,
        }),
    }
}

/// Longest period in s of the sine and pulse sources.
fn source_period(spec: &CircuitSpec) -> Option<f64> {
    (spec.components.iter())
        .filter_map(|c| match &c.kind {
            ComponentKind::VoltageSource { waveform }
            | ComponentKind::CurrentSource { waveform } => match waveform {
                SourceWaveform::Pulse { period, .. } => Some(*period),
                SourceWaveform::Sine { f, .. } => Some(1.0 / f),
                _ => None,
            },
            _ => None,
        })
        .filter(|t| t.is_finite() && *t > 0.0)
        .reduce(f64::max)
}

/// Evaluates conduction, switching, and reverse-recovery losses for all MOSFETs, switches, and
/// diodes in the circuit, and the losses of every resistor that heats the thermal network, exclusively via [`jouleon_core::circuit::losses::circuit_losses`].
fn compute_semiconductor_losses(
    spec: &CircuitSpec,
    circuit: &Circuit,
    res: &SwitchingResult,
    t_stop: f64,
    t_j_c: f64,
) -> Option<(SemiconductorLossOutput, Option<ThermalModel>)> {
    let mut devices: Vec<DeviceSpec> = Vec::new();
    let mut kinds: Vec<String> = Vec::new();
    let mut f_sw_min: Option<f64> = None;
    let heats = |id: &str| {
        (spec.components.iter()).any(|c| match &c.kind {
            ComponentKind::DeviceHeat { device } => device.trim().eq_ignore_ascii_case(id.trim()),
            _ => false,
        })
    };

    for comp in &spec.components {
        match &comp.kind {
            ComponentKind::Mosfet {
                f_sw,
                r_on,
                body_v_f0,
                e_on_ref,
                e_off_ref,
                ..
            } => {
                if *f_sw > 0.0 {
                    f_sw_min = Some(f_sw_min.map_or(*f_sw, |cur| cur.min(*f_sw)));
                }
                let mosfet = MosfetParams {
                    r_ds_on_25: *r_on,
                    r_ds_on_tc: 0.006,
                    e_on_ref: *e_on_ref,
                    e_off_ref: *e_off_ref,
                    e_on_tc: 0.003,
                    e_off_tc: 0.002,
                    freewheel: FreewheelData::default(),
                    i_ref: 10.0,
                    v_ref: 48.0,
                };
                let body = DiodeParams {
                    t_j_ref: 25.0,
                    v_f0_ref: *body_v_f0,
                    v_f0_tc: -2e-3,
                    r_f_ref: *r_on,
                    r_f_tc: 0.004,
                    e_rec_ref: 0.0,
                    recovery: None,
                    e_scaling: EnergyScaling::linear(10.0, 48.0, 25.0),
                };
                devices.push(DeviceSpec {
                    name: comp.id.clone(),
                    switch: Some((comp.id.clone(), SwitchModel::Mosfet(mosfet))),
                    diode: Some((format!("{}.body", comp.id), body)),
                    v_commutation: None,
                    c_oss: 0.0,
                    resistor: None,
                });
                kinds.push("MOSFET".into());
            }
            ComponentKind::Switch {
                f_sw,
                r_on,
                e_on_ref,
                e_off_ref,
                ..
            } => {
                if *f_sw > 0.0 {
                    f_sw_min = Some(f_sw_min.map_or(*f_sw, |cur| cur.min(*f_sw)));
                }
                let sw = MosfetParams {
                    r_ds_on_25: *r_on,
                    r_ds_on_tc: 0.006,
                    e_on_ref: *e_on_ref,
                    e_off_ref: *e_off_ref,
                    e_on_tc: 0.003,
                    e_off_tc: 0.002,
                    freewheel: FreewheelData::default(),
                    i_ref: 10.0,
                    v_ref: 48.0,
                };
                devices.push(DeviceSpec {
                    name: comp.id.clone(),
                    switch: Some((comp.id.clone(), SwitchModel::Mosfet(sw))),
                    diode: None,
                    v_commutation: None,
                    c_oss: 0.0,
                    resistor: None,
                });
                kinds.push("Switch".into());
            }
            ComponentKind::Diode {
                v_f0,
                r_on,
                e_rec_ref,
                ..
            } => {
                let diode = DiodeParams {
                    t_j_ref: 25.0,
                    v_f0_ref: *v_f0,
                    v_f0_tc: -2e-3,
                    r_f_ref: *r_on,
                    r_f_tc: 0.004,
                    e_rec_ref: *e_rec_ref,
                    recovery: None,
                    e_scaling: EnergyScaling::linear(10.0, 48.0, 25.0),
                };
                devices.push(DeviceSpec {
                    name: comp.id.clone(),
                    switch: None,
                    diode: Some((comp.id.clone(), diode)),
                    v_commutation: None,
                    c_oss: 0.0,
                    resistor: None,
                });
                kinds.push("Diode".into());
            }
            ComponentKind::Resistor { r } if heats(&comp.id) => {
                let params = ResistorParams::constant(*r);
                devices.push(DeviceSpec::of_resistor(&comp.id, &comp.id, params));
                kinds.push(RESISTOR_KIND.into());
            }
            _ => {}
        }
    }

    if devices.is_empty() {
        return None;
    }

    let t_j = if t_j_c.is_finite() && t_j_c > -100.0 && t_j_c < 300.0 {
        t_j_c
    } else {
        25.0
    };
    // Average over the last whole periods inside the steady-state second half: of the switches or, if nothing
    // switches, of the sources. A source whose period does not fit into that half has no steady state in the run.
    let t_end = *res.times.last()?;
    let t_start = if let Some(period) = f_sw_min
        .map(|f| 1.0 / f)
        .or_else(|| source_period(spec).filter(|t| *t <= 0.5 * t_stop))
    {
        let whole_periods = ((0.5 * t_stop) / period).floor().max(1.0);
        let span = (whole_periods * period).min(t_end);
        (t_end - span).max(0.0)
    } else {
        0.5 * t_end
    };
    if t_end <= t_start {
        return None;
    }

    let thermal_resistors: Vec<(&str, &str, f64)> = spec
        .components
        .iter()
        .filter_map(|c| match c.kind {
            ComponentKind::ThermalResistor { r_th } => {
                Some((c.node_a.as_str(), c.node_b.as_str(), r_th))
            }
            _ => None,
        })
        .collect();
    let thermal_caps: Vec<(&str, &str, f64)> = spec
        .components
        .iter()
        .filter_map(|c| match c.kind {
            ComponentKind::ThermalCapacitor { c_th } => {
                Some((c.node_a.as_str(), c.node_b.as_str(), c_th))
            }
            _ => None,
        })
        .collect();
    let ambient_opt = spec.components.iter().find_map(|c| match c.kind {
        ComponentKind::ThermalAmbient { t_amb_c } => Some(t_amb_c),
        _ => None,
    });
    let fixed_temps: HashMap<String, f64> = spec
        .components
        .iter()
        .filter_map(|c| match c.kind {
            ComponentKind::FixedTemperature { t_c } => Some((c.node_a.trim().to_uppercase(), t_c)),
            _ => None,
        })
        .collect();
    let heat_sources: Vec<(&str, &str, f64)> = spec
        .components
        .iter()
        .filter_map(|c| match c.kind {
            ComponentKind::HeatSource { p_w } => Some((c.node_a.as_str(), c.node_b.as_str(), p_w)),
            _ => None,
        })
        .collect();
    let device_heats: HashMap<String, String> = spec
        .components
        .iter()
        .filter_map(|c| match &c.kind {
            ComponentKind::DeviceHeat { device } => {
                Some((device.trim().to_uppercase(), c.node_a.trim().to_uppercase()))
            }
            _ => None,
        })
        .collect();

    let has_thermal_network = !thermal_resistors.is_empty()
        || !fixed_temps.is_empty()
        || !heat_sources.is_empty()
        || !device_heats.is_empty();

    if has_thermal_network {
        let t_amb = ambient_opt.unwrap_or(t_j);
        if let Some(coupled) = solve_coupled_thermal(
            circuit,
            res,
            (t_start, t_end),
            &devices,
            &kinds,
            &thermal_resistors,
            &thermal_caps,
            &fixed_temps,
            &heat_sources,
            &device_heats,
            t_amb,
            f_sw_min,
        ) {
            return Some(coupled);
        }
    }

    let t_js = vec![t_j; devices.len()];
    let cl = circuit_losses(circuit, res, (t_start, t_end), &devices, &t_js).ok()?;
    let entries: Vec<DeviceLossEntry> = cl
        .devices
        .iter()
        .zip(kinds)
        .map(|(d, kind)| DeviceLossEntry {
            id: d.name.clone(),
            kind,
            conduction_w: d.losses.conduction,
            switching_w: d.losses.switching,
            total_w: d.losses.total(),
            t_j_c: t_j,
        })
        .collect();

    let output = SemiconductorLossOutput {
        window_s: cl.period,
        t_j_c: t_j,
        coupled: false,
        t_ambient_c: ambient_opt,
        warning: None,
        total_w: semiconductor_total(&entries),
        p_sources_w: cl.power.p_sources,
        p_dissipated_w: cl.power.p_dissipated,
        devices: entries,
        thermal_nodes: Vec::new(),
    };
    Some((output, None))
}

/// Sum of the losses of the semiconductors in W, without the resistors.
fn semiconductor_total(entries: &[DeviceLossEntry]) -> f64 {
    (entries.iter())
        .filter(|e| e.kind != RESISTOR_KIND)
        .map(|e| e.total_w)
        .sum()
}

fn is_ambient_node(name: &str) -> bool {
    let t = name.trim();
    t.is_empty()
        || t.eq_ignore_ascii_case("tamb")
        || t.eq_ignore_ascii_case("t_amb")
        || t.eq_ignore_ascii_case("ambient")
        || t.eq_ignore_ascii_case("umgebung")
        || is_ground(t)
}

fn normalize_thermal_net(name: &str) -> String {
    if is_ambient_node(name) {
        "TAMB".to_string()
    } else {
        name.trim().to_uppercase()
    }
}

#[derive(Clone, Copy)]
enum ThermalEnd {
    Free(usize),
    Ambient,
    Fixed(f64),
}

/// Errors unless `device` names a semiconductor or a resistor of `spec` (upper and lower case are equal), whose
/// losses the symbol `id` can bring into the thermal network.
fn check_heating_device(spec: &CircuitSpec, id: &str, device: &str) -> Result<(), String> {
    let device = device.trim();
    if device.is_empty() {
        return Err(format!(
            "{id}: device must name a semiconductor or a resistor (e.g. Q1 or R1)"
        ));
    }
    let found = (spec.components.iter())
        .any(|c| c.kind.has_losses() && c.id.trim().eq_ignore_ascii_case(device));
    if found {
        Ok(())
    } else {
        Err(format!(
            "{id}: there is no semiconductor or resistor {device} in the circuit"
        ))
    }
}

/// Validates parameter ranges and 2-pin connectivity rules (`jouleon-io` v14.1.0) for all thermal
/// components in `spec`.
fn validate_thermal_components(spec: &CircuitSpec) -> Result<(), String> {
    let mut fixed_nodes: BTreeSet<String> = BTreeSet::new();
    for comp in &spec.components {
        if let ComponentKind::FixedTemperature { t_c } = comp.kind {
            if !(t_c.is_finite() && t_c > T_ABS_ZERO) {
                return Err(format!(
                    "{}: fixed temperature must be finite and > -273.15 °C",
                    comp.id
                ));
            }
            fixed_nodes.insert(normalize_thermal_net(&comp.node_a));
        }
    }

    for comp in &spec.components {
        let id = comp.id.trim();
        match &comp.kind {
            ComponentKind::ThermalResistor { r_th } => {
                if !(r_th.is_finite() && *r_th > 0.0) {
                    return Err(format!("{id}: r_th must be finite and > 0 K/W"));
                }
            }
            ComponentKind::ThermalCapacitor { c_th } => {
                if !(c_th.is_finite() && *c_th > 0.0) {
                    return Err(format!("{id}: c_th must be finite and > 0 J/K"));
                }
                let na = normalize_thermal_net(&comp.node_a);
                let nb = normalize_thermal_net(&comp.node_b);
                if na == nb {
                    return Err(format!(
                        "{id}: both pins are on the same thermal net ({na})"
                    ));
                }
                let a_ref = na == "TAMB" || fixed_nodes.contains(&na);
                let b_ref = nb == "TAMB" || fixed_nodes.contains(&nb);
                if !a_ref && !b_ref {
                    return Err(format!(
                        "{id}: thermal capacitor stores heat against ambient or a fixed temperature (connect one pin to TAMB or TF)"
                    ));
                }
            }
            ComponentKind::ThermalAmbient { t_amb_c } => {
                if !(t_amb_c.is_finite() && *t_amb_c > T_ABS_ZERO) {
                    return Err(format!(
                        "{id}: ambient temperature must be finite and > -273.15 °C"
                    ));
                }
            }
            ComponentKind::HeatSource { p_w } => {
                if !p_w.is_finite() {
                    return Err(format!("{id}: p_w must be finite (W)"));
                }
                let na = normalize_thermal_net(&comp.node_a);
                let nb = normalize_thermal_net(&comp.node_b);
                if na == nb {
                    return Err(format!(
                        "{id}: both pins are on the same thermal net ({na})"
                    ));
                }
            }
            ComponentKind::DeviceHeat { device } => {
                check_heating_device(spec, id, device)?;
            }
            ComponentKind::FixedTemperature { .. } => {}
            _ => {}
        }
    }
    Ok(())
}

struct StandaloneThermal {
    net: ThermalNetwork,
    node_names: Vec<String>,
    fixed_temps: HashMap<String, f64>,
    t_ambient: f64,
    has_capacitance: bool,
}

fn build_standalone_thermal(spec: &CircuitSpec) -> Result<StandaloneThermal, String> {
    validate_thermal_components(spec)?;

    let t_ambient = spec
        .components
        .iter()
        .find_map(|c| match c.kind {
            ComponentKind::ThermalAmbient { t_amb_c } => Some(t_amb_c),
            _ => None,
        })
        .unwrap_or(25.0);

    let fixed_temps: HashMap<String, f64> = spec
        .components
        .iter()
        .filter_map(|c| match c.kind {
            ComponentKind::FixedTemperature { t_c } => {
                let k = normalize_thermal_net(&c.node_a);
                if k == "TAMB" {
                    None
                } else {
                    Some((k, t_c))
                }
            }
            _ => None,
        })
        .collect();

    let mut node_index: HashMap<String, usize> = HashMap::new();
    let mut node_names: Vec<String> = Vec::new();
    let mut resolve_end = |raw: &str| -> ThermalEnd {
        if is_ambient_node(raw) {
            return ThermalEnd::Ambient;
        }
        let key = raw.trim().to_uppercase();
        if let Some(&t_fix) = fixed_temps.get(&key) {
            return ThermalEnd::Fixed(t_fix);
        }
        let idx = *node_index.entry(key.clone()).or_insert_with(|| {
            let i = node_names.len();
            node_names.push(key);
            i
        });
        ThermalEnd::Free(idx)
    };

    let mut edges = Vec::new();
    let mut caps = Vec::new();
    let mut sources = Vec::new();

    for comp in &spec.components {
        match comp.kind {
            ComponentKind::ThermalResistor { r_th } => {
                let ea = resolve_end(&comp.node_a);
                let eb = resolve_end(&comp.node_b);
                edges.push((ea, eb, r_th));
            }
            ComponentKind::ThermalCapacitor { c_th } => {
                let ea = resolve_end(&comp.node_a);
                let eb = resolve_end(&comp.node_b);
                match (ea, eb) {
                    (ThermalEnd::Free(n), ThermalEnd::Ambient | ThermalEnd::Fixed(_))
                    | (ThermalEnd::Ambient | ThermalEnd::Fixed(_), ThermalEnd::Free(n)) => {
                        caps.push((n, c_th));
                    }
                    _ => {}
                }
            }
            ComponentKind::HeatSource { p_w } => {
                let ea = resolve_end(&comp.node_a);
                let eb = resolve_end(&comp.node_b);
                if let ThermalEnd::Free(na) = ea {
                    sources.push((na, p_w));
                }
                if let ThermalEnd::Free(nb) = eb {
                    sources.push((nb, -p_w));
                }
            }
            _ => {}
        }
    }

    let n_nodes = node_names.len();
    if n_nodes == 0 && fixed_temps.is_empty() {
        return Err(
            "Thermal network needs at least one thermal node (e.g. QH + RTH to TAMB)".to_string(),
        );
    }

    let mut net = ThermalNetwork::new(n_nodes);
    let mut connected_to_ref = vec![false; n_nodes];
    let mut adj: Vec<Vec<usize>> = vec![Vec::new(); n_nodes];

    for (ea, eb, r_th) in edges {
        match (ea, eb) {
            (ThermalEnd::Free(a), ThermalEnd::Free(b)) if a != b => {
                net.add_resistance(Some(a), Some(b), r_th)
                    .map_err(|e| e.to_string())?;
                adj[a].push(b);
                adj[b].push(a);
            }
            (ThermalEnd::Free(n), ThermalEnd::Ambient)
            | (ThermalEnd::Ambient, ThermalEnd::Free(n)) => {
                net.add_resistance(Some(n), None, r_th)
                    .map_err(|e| e.to_string())?;
                connected_to_ref[n] = true;
            }
            (ThermalEnd::Free(n), ThermalEnd::Fixed(t_fix))
            | (ThermalEnd::Fixed(t_fix), ThermalEnd::Free(n)) => {
                net.add_resistance_to_temperature(n, r_th, t_fix)
                    .map_err(|e| e.to_string())?;
                connected_to_ref[n] = true;
            }
            _ => {}
        }
    }
    let has_capacitance = !caps.is_empty();
    for (na, c_th) in caps {
        net.add_capacitance(na, c_th).map_err(|e| e.to_string())?;
    }
    for (na, p_w) in sources {
        net.add_heat_source(na, p_w).map_err(|e| e.to_string())?;
    }

    let mut queue: Vec<usize> = (0..n_nodes).filter(|&i| connected_to_ref[i]).collect();
    while let Some(cur) = queue.pop() {
        for &next in &adj[cur] {
            if !connected_to_ref[next] {
                connected_to_ref[next] = true;
                queue.push(next);
            }
        }
    }
    for (idx, &ok) in connected_to_ref.iter().enumerate() {
        if !ok {
            return Err(format!(
                "Thermal node {} needs a thermal resistor (RTH) to TAMB or a fixed temperature (TF)",
                node_names[idx]
            ));
        }
    }

    // Verify steady-state temperatures stay above absolute zero (rule of `jouleon-core`).
    if n_nodes > 0 {
        let zeros = vec![0.0; n_nodes];
        let steady = net
            .temperatures(&zeros, t_ambient)
            .map_err(|e| e.to_string())?;
        for (name, &t) in node_names.iter().zip(&steady) {
            if t < T_ABS_ZERO {
                return Err(format!(
                    "Thermal node {name} cools below absolute zero ({t:.1} °C)"
                ));
            }
        }
    }

    Ok(StandaloneThermal {
        net,
        node_names,
        fixed_temps,
        t_ambient,
        has_capacitance,
    })
}

fn validate_pure_thermal(spec: &CircuitSpec) -> ValidationReport {
    match build_standalone_thermal(spec) {
        Ok(st) => {
            let mut nets: Vec<String> = st.node_names;
            for k in st.fixed_temps.keys() {
                if !nets.contains(k) {
                    nets.push(k.clone());
                }
            }
            nets.sort();
            ValidationReport {
                valid: true,
                nets,
                has_ground: true,
                has_switched: false,
                errors: Vec::new(),
                warnings: Vec::new(),
            }
        }
        Err(err) => ValidationReport {
            valid: false,
            nets: Vec::new(),
            has_ground: false,
            has_switched: false,
            errors: vec![err],
            warnings: Vec::new(),
        },
    }
}

/// Runs a standalone thermal network without electrical devices using `jouleon-core`
/// (`ThermalNetwork::temperatures`, `ThermalNetwork::time_constant_sum`, `heating_times`, `heating_curve`).
fn run_pure_thermal(spec: &CircuitSpec, analysis: &AnalysisKind) -> SimulationResponse {
    let st = match build_standalone_thermal(spec) {
        Ok(s) => s,
        Err(e) => return error_response(e),
    };

    let n_nodes = st.node_names.len();
    let zeros = vec![0.0; n_nodes];
    let steady = if n_nodes > 0 {
        match st.net.temperatures(&zeros, st.t_ambient) {
            Ok(t) => t,
            Err(e) => return error_response(e.to_string()),
        }
    } else {
        Vec::new()
    };

    let mut steady_scalars: Vec<NamedScalar> = st
        .node_names
        .iter()
        .zip(&steady)
        .map(|(name, &value)| NamedScalar {
            name: name.clone(),
            value,
            unit: "°C".into(),
        })
        .collect();
    for (name, &t_fix) in &st.fixed_temps {
        if !steady_scalars.iter().any(|n| n.name == *name) {
            steady_scalars.push(NamedScalar {
                name: name.clone(),
                value: t_fix,
                unit: "°C".into(),
            });
        }
    }
    steady_scalars.sort_by(|a, b| a.name.cmp(&b.name));

    match analysis {
        AnalysisKind::Dc => SimulationResponse {
            ok: true,
            error: None,
            dc: Some(DcOutput {
                node_voltages: Vec::new(),
                branch_currents: Vec::new(),
                thermal_nodes: steady_scalars,
            }),
            transient: None,
            ac: None,
            component_currents: Vec::new(),
            diagnostics: Some(SimulationDiagnostics {
                solver: "jouleon_core::ThermalNetwork::temperatures".into(),
                steps: 1,
                events: 0,
                matrix_dim: n_nodes,
            }),
        },
        AnalysisKind::Transient {
            t_stop, max_points, ..
        } => {
            let max_points = (*max_points).clamp(64, 2_000);
            let tau_sum = match st.net.time_constant_sum() {
                Ok(t) => t,
                Err(e) => return error_response(e.to_string()),
            };
            let effective_t_stop = if t_stop.is_finite() && *t_stop > 0.0 {
                *t_stop
            } else if tau_sum > 0.0 {
                5.0 * tau_sum
            } else {
                1.0
            };

            let times = match heating_times(effective_t_stop) {
                Ok(t) => t,
                Err(e) => return error_response(e.to_string()),
            };

            let mut thermal_traces = Vec::new();
            let mut final_scalars = Vec::new();

            if n_nodes > 0 {
                let record_nodes: Vec<usize> = (0..n_nodes).collect();
                let trace = match heating_curve(
                    &st.net,
                    st.t_ambient,
                    &ThermalStart::Ambient,
                    &times,
                    &record_nodes,
                ) {
                    Ok(tr) => tr,
                    Err(e) => return error_response(e.to_string()),
                };
                for node_trace in &trace.nodes {
                    let name = &st.node_names[node_trace.node];
                    thermal_traces.push(build_series(
                        format!("T({name})"),
                        name.clone(),
                        "°C",
                        &trace.times,
                        &node_trace.t,
                        max_points,
                    ));
                    if let Some(&last_t) = node_trace.t.last() {
                        final_scalars.push(NamedScalar {
                            name: name.clone(),
                            value: last_t,
                            unit: "°C".into(),
                        });
                    }
                }
            }

            for (name, &t_fix) in &st.fixed_temps {
                if !final_scalars.iter().any(|n| n.name == *name) {
                    final_scalars.push(NamedScalar {
                        name: name.clone(),
                        value: t_fix,
                        unit: "°C".into(),
                    });
                }
                if thermal_traces.is_empty() {
                    let vals = vec![t_fix; times.len()];
                    thermal_traces.push(build_series(
                        format!("T({name})"),
                        name.clone(),
                        "°C",
                        &times,
                        &vals,
                        max_points,
                    ));
                }
            }
            final_scalars.sort_by(|a, b| a.name.cmp(&b.name));

            let solver = if st.has_capacitance {
                "jouleon_core::thermal_transient::heating_curve"
            } else {
                "jouleon_core::ThermalNetwork::temperatures"
            };

            SimulationResponse {
                ok: true,
                error: None,
                dc: None,
                transient: Some(TransientOutput {
                    node_voltages: Vec::new(),
                    element_currents: Vec::new(),
                    control_signals: Vec::new(),
                    control_active: false,
                    thermal_traces,
                    thermal_error: None,
                    heating: None,
                    thermal_nodes: final_scalars,
                    t_stop: effective_t_stop,
                    semiconductor_losses: None,
                }),
                ac: None,
                component_currents: Vec::new(),
                diagnostics: Some(SimulationDiagnostics {
                    solver: solver.into(),
                    steps: times.len(),
                    events: 0,
                    matrix_dim: n_nodes,
                }),
            }
        }
        AnalysisKind::Ac { .. } => error_response(
            "AC Bode analysis requires an electrical circuit; use Transient or DC for pure thermal networks"
                .to_string(),
        ),
    }
}

#[allow(clippy::too_many_arguments)]
fn solve_coupled_thermal(
    circuit: &Circuit,
    res: &SwitchingResult,
    window: (f64, f64),
    devices: &[DeviceSpec],
    kinds: &[String],
    thermal_resistors: &[(&str, &str, f64)],
    thermal_caps: &[(&str, &str, f64)],
    fixed_temps: &HashMap<String, f64>,
    heat_sources: &[(&str, &str, f64)],
    device_heats: &HashMap<String, String>,
    t_ambient: f64,
    f_sw_min: Option<f64>,
) -> Option<(SemiconductorLossOutput, Option<ThermalModel>)> {
    let mut node_index: HashMap<String, usize> = HashMap::new();
    let mut node_names: Vec<String> = Vec::new();
    let mut resolve_end = |raw: &str| -> ThermalEnd {
        if is_ambient_node(raw) {
            return ThermalEnd::Ambient;
        }
        let key = raw.trim().to_uppercase();
        if let Some(&t_fix) = fixed_temps.get(&key) {
            return ThermalEnd::Fixed(t_fix);
        }
        let idx = *node_index.entry(key.clone()).or_insert_with(|| {
            let i = node_names.len();
            node_names.push(key);
            i
        });
        ThermalEnd::Free(idx)
    };

    // Mount every semiconductor device onto its DeviceHeat node (or its own name by default).
    let mut device_nodes = Vec::with_capacity(devices.len());
    for dev in devices {
        let mount_name = device_heats
            .get(&dev.name.trim().to_uppercase())
            .map(String::as_str)
            .unwrap_or(dev.name.as_str());
        let idx = match resolve_end(mount_name) {
            ThermalEnd::Free(i) => i,
            // If someone placed a FixedTemperature directly on a device's thermal node, create
            // a tiny 0.01 K/W junction-to-case bridge to that fixed temperature so the matrix stays valid.
            ThermalEnd::Fixed(_) | ThermalEnd::Ambient => {
                let fallback = format!("J_{}", dev.name.trim().to_uppercase());
                match resolve_end(&fallback) {
                    ThermalEnd::Free(i) => i,
                    _ => return None,
                }
            }
        };
        device_nodes.push(idx);
    }

    let mut edges: Vec<(ThermalEnd, ThermalEnd, f64)> = Vec::new();
    for &(a, b, r_th) in thermal_resistors {
        let ea = resolve_end(a);
        let eb = resolve_end(b);
        edges.push((ea, eb, r_th));
    }
    // If a device was mounted directly to a fixed-temperature node, bridge it with 0.01 K/W.
    for (i, dev) in devices.iter().enumerate() {
        let mount_name = device_heats
            .get(&dev.name.trim().to_uppercase())
            .map(String::as_str)
            .unwrap_or(dev.name.as_str());
        let key = mount_name.trim().to_uppercase();
        if let Some(&t_fix) = fixed_temps.get(&key) {
            edges.push((
                ThermalEnd::Free(device_nodes[i]),
                ThermalEnd::Fixed(t_fix),
                0.01,
            ));
        }
    }

    // 2-pin CTH: attach capacitance to whichever pin is a free thermal node (other pin is ambient or fixed).
    let mut caps = Vec::new();
    for &(a, b, c_th) in thermal_caps {
        match (resolve_end(a), resolve_end(b)) {
            (ThermalEnd::Free(n), ThermalEnd::Ambient | ThermalEnd::Fixed(_))
            | (ThermalEnd::Ambient | ThermalEnd::Fixed(_), ThermalEnd::Free(n)) => {
                caps.push((n, c_th));
            }
            _ => {}
        }
    }
    // 2-pin QH: inject +p_w into node_a and draw -p_w from node_b when node_b is a free thermal node.
    let mut sources = Vec::new();
    for &(a, b, p_w) in heat_sources {
        if let ThermalEnd::Free(na) = resolve_end(a) {
            sources.push((na, p_w));
        }
        if let ThermalEnd::Free(nb) = resolve_end(b) {
            sources.push((nb, -p_w));
        }
    }

    let n_nodes = node_names.len();
    let mut net = ThermalNetwork::new(n_nodes);
    let mut connected_to_ref = vec![false; n_nodes];
    let mut adj: Vec<Vec<usize>> = vec![Vec::new(); n_nodes];

    for (ea, eb, r_th) in edges {
        match (ea, eb) {
            (ThermalEnd::Free(a), ThermalEnd::Free(b)) if a != b => {
                net.add_resistance(Some(a), Some(b), r_th).ok()?;
                adj[a].push(b);
                adj[b].push(a);
            }
            (ThermalEnd::Free(n), ThermalEnd::Ambient)
            | (ThermalEnd::Ambient, ThermalEnd::Free(n)) => {
                net.add_resistance(Some(n), None, r_th).ok()?;
                connected_to_ref[n] = true;
            }
            (ThermalEnd::Free(n), ThermalEnd::Fixed(t_fix))
            | (ThermalEnd::Fixed(t_fix), ThermalEnd::Free(n)) => {
                net.add_resistance_to_temperature(n, r_th, t_fix).ok()?;
                connected_to_ref[n] = true;
            }
            _ => {}
        }
    }
    for (na, c_th) in caps {
        net.add_capacitance(na, c_th).ok()?;
    }
    for (na, p_w) in sources {
        net.add_heat_source(na, p_w).ok()?;
    }

    // Propagate reachability to a known temperature reference (ambient or fixed) so any floating
    // node receives a safe fallback 40 K/W path to ambient rather than producing a singular matrix.
    let mut queue: Vec<usize> = (0..n_nodes).filter(|&i| connected_to_ref[i]).collect();
    while let Some(cur) = queue.pop() {
        for &next in &adj[cur] {
            if !connected_to_ref[next] {
                connected_to_ref[next] = true;
                queue.push(next);
            }
        }
    }
    for (idx, &ok) in connected_to_ref.iter().enumerate() {
        if !ok {
            net.add_resistance(Some(idx), None, 40.0).ok()?;
        }
    }

    match circuit_losses_coupled(
        circuit,
        res,
        window,
        devices,
        &net,
        &device_nodes,
        t_ambient,
        &FixedPointOptions::default(),
    ) {
        Ok(tr) => {
            let mut p_per_node = vec![0.0; n_nodes];
            for (d, &node_idx) in tr.losses.devices.iter().zip(&device_nodes) {
                p_per_node[node_idx] += d.losses.total();
            }
            let mut thermal_nodes = Vec::new();
            let mut below_abs_zero = false;
            let steady = net.temperatures(&p_per_node, t_ambient).ok();
            if let Some(all_temps) = &steady {
                for (name, &temp) in node_names.iter().zip(all_temps) {
                    if temp < T_ABS_ZERO {
                        below_abs_zero = true;
                    }
                    thermal_nodes.push(NamedScalar {
                        name: name.clone(),
                        value: temp,
                        unit: "°C".into(),
                    });
                }
            }
            if below_abs_zero {
                return None;
            }
            for (name, &t_fix) in fixed_temps {
                if !thermal_nodes.iter().any(|n| n.name == *name) {
                    thermal_nodes.push(NamedScalar {
                        name: name.clone(),
                        value: t_fix,
                        unit: "°C".into(),
                    });
                }
            }
            thermal_nodes.sort_by(|a, b| a.name.cmp(&b.name));

            let max_tj = (tr.t_j.iter().zip(kinds))
                .filter(|(_, kind)| *kind != RESISTOR_KIND)
                .fold(t_ambient, |max, (&t, _)| max.max(t));
            let warning = if max_tj > 150.0 {
                Some(format!(
                    "Hohe Sperrschichttemperatur: max T_j = {max_tj:.1} °C"
                ))
            } else {
                None
            };
            let entries: Vec<DeviceLossEntry> = tr
                .losses
                .devices
                .iter()
                .zip(kinds)
                .zip(&tr.t_j)
                .map(|((d, kind), &tj)| DeviceLossEntry {
                    id: d.name.clone(),
                    kind: kind.clone(),
                    conduction_w: d.losses.conduction,
                    switching_w: d.losses.switching,
                    total_w: d.losses.total(),
                    t_j_c: tj,
                })
                .collect();

            let model = steady.map(|steady| ThermalModel {
                losses: tr.losses.devices.iter().map(|d| d.losses.total()).collect(),
                thermal: CircuitThermal {
                    network: net,
                    device_nodes,
                    t_ambient,
                    options: FixedPointOptions::default(),
                },
                devices: devices.to_vec(),
                node_names,
                steady,
                switching_period: f_sw_min.map(|f| 1.0 / f),
            });
            let output = SemiconductorLossOutput {
                window_s: tr.losses.period,
                t_j_c: max_tj,
                coupled: true,
                t_ambient_c: Some(t_ambient),
                warning,
                total_w: semiconductor_total(&entries),
                p_sources_w: tr.losses.power.p_sources,
                p_dissipated_w: tr.losses.power.p_dissipated,
                devices: entries,
                thermal_nodes,
            };
            Some((output, model))
        }
        Err(jouleon_core::Error::ThermalRunaway { device, t_j }) => {
            let name = devices
                .get(device)
                .map(|d| d.name.as_str())
                .unwrap_or("device");
            let t_js = vec![t_ambient; devices.len()];
            let cl = circuit_losses(circuit, res, window, devices, &t_js).ok()?;
            let entries: Vec<DeviceLossEntry> = cl
                .devices
                .iter()
                .zip(kinds)
                .map(|(d, kind)| DeviceLossEntry {
                    id: d.name.clone(),
                    kind: kind.clone(),
                    conduction_w: d.losses.conduction,
                    switching_w: d.losses.switching,
                    total_w: d.losses.total(),
                    t_j_c: t_ambient,
                })
                .collect();
            let output = SemiconductorLossOutput {
                window_s: cl.period,
                t_j_c: t_j,
                coupled: true,
                t_ambient_c: Some(t_ambient),
                warning: Some(format!("Thermal Runaway an {name} (>{t_j:.0} °C)!")),
                total_w: semiconductor_total(&entries),
                p_sources_w: cl.power.p_sources,
                p_dissipated_w: cl.power.p_dissipated,
                devices: entries,
                thermal_nodes: Vec::new(),
            };
            Some((output, None))
        }
        Err(_) => None,
    }
}

fn run_ac(
    circuit: &Circuit,
    visible_nets: &[String],
    source_opt: Option<&str>,
    f_start: f64,
    f_stop: f64,
    points: usize,
) -> SimulationResponse {
    let source_name = match source_opt {
        Some(s) if !s.trim().is_empty() => s.trim().to_string(),
        _ => match circuit.elements.iter().find(|e| {
            matches!(
                e.kind,
                ElementKind::VoltageSource(_) | ElementKind::CurrentSource(_)
            )
        }) {
            Some(e) => e.name.clone(),
            None => return error_response("AC analysis needs a voltage or current source".into()),
        },
    };

    let n = points.clamp(16, 2_000);
    let freqs = match log_frequencies(f_start, f_stop, n) {
        Ok(f) => f,
        Err(e) => return error_response(e.to_string()),
    };

    let ac_sources = [AcSource {
        element: source_name.clone(),
        value: Complex::ONE,
    }];
    let res = match circuit.ac_analysis(&ac_sources, &freqs) {
        Ok(r) => r,
        Err(e) => return error_response(e.to_string()),
    };

    let mut node_bode = Vec::new();
    for name in visible_nets {
        let Some(id) = circuit.node(name) else {
            continue;
        };
        let Some(idx) = id.0.checked_sub(1) else {
            continue;
        };
        let Some(phasors) = res.node_voltages.get(idx) else {
            continue;
        };

        let mut mag_db = Vec::with_capacity(phasors.len());
        let mut phase_deg = Vec::with_capacity(phasors.len());
        let mut peak_db = f64::NEG_INFINITY;

        for &z in phasors {
            let m = z.abs().max(1e-12);
            let db = 20.0 * m.log10();
            if db > peak_db {
                peak_db = db;
            }
            mag_db.push(db);
            phase_deg.push(z.arg().to_degrees());
        }

        // Find first -3 dB crossing relative to peak magnitude (useful display marker).
        let target = peak_db - 3.0;
        let mut f_3db = None;
        for i in 1..mag_db.len() {
            let a = mag_db[i - 1] - target;
            let b = mag_db[i] - target;
            if a * b <= 0.0 && (mag_db[i] - mag_db[i - 1]).abs() > 1e-12 {
                let frac = (target - mag_db[i - 1]) / (mag_db[i] - mag_db[i - 1]);
                let f_cross = freqs[i - 1] * (freqs[i] / freqs[i - 1]).powf(frac.clamp(0.0, 1.0));
                f_3db = Some(f_cross);
                break;
            }
        }

        node_bode.push(BodeSeries {
            label: format!("V({name})"),
            target: name.clone(),
            mag_db,
            phase_deg,
            f_minus_3db_hz: f_3db,
        });
    }

    SimulationResponse {
        ok: true,
        error: None,
        dc: None,
        transient: None,
        ac: Some(AcOutput {
            frequencies: freqs,
            source: source_name,
            node_bode,
        }),
        component_currents: Vec::new(),
        diagnostics: Some(SimulationDiagnostics {
            solver: "jouleon_core::ac_analysis".into(),
            steps: n,
            events: 0,
            matrix_dim: visible_nets.len(),
        }),
    }
}

/// Number of time slices of [`ComponentCurrent`] in a transient.
const CURRENT_SLICES: usize = 96;

/// Current of each electrical component from `node_a` through the component to `node_b` in A.
///
/// `current_of(j)` gives the slices of circuit element `j`. A component can consist of several
/// elements (`Q1` and `Q1.body`, `U1.*`): the current at its first terminal is the sum over those
/// that end there (Kirchhoff's current law at the terminal).
fn component_currents(
    spec: &CircuitSpec,
    circuit: &Circuit,
    current_of: impl Fn(usize) -> Vec<f64>,
) -> Vec<ComponentCurrent> {
    let mut out = Vec::new();
    for comp in &spec.components {
        if comp.kind.is_non_electrical() {
            continue;
        }
        let net = normalize_net(&comp.node_a);
        let terminal = if net == "GND" {
            Some(NodeId::GROUND)
        } else {
            circuit.node(&net)
        };
        let Some(terminal) = terminal else {
            continue;
        };
        let id = comp.id.trim();
        let mut slices_a: Vec<f64> = Vec::new();
        for (j, elem) in circuit.elements.iter().enumerate() {
            let part = elem.name.strip_prefix(id);
            if !part.is_some_and(|rest| rest.is_empty() || rest.starts_with('.')) {
                continue;
            }
            let sign = f64::from(elem.a == terminal) - f64::from(elem.b == terminal);
            if sign == 0.0 {
                continue;
            }
            let slices = current_of(j);
            slices_a.resize(slices.len(), 0.0);
            for (sum, i) in slices_a.iter_mut().zip(slices) {
                *sum += sign * i;
            }
        }
        if !slices_a.is_empty() {
            out.push(ComponentCurrent {
                id: id.to_string(),
                slices_a,
            });
        }
    }
    out
}

/// Time-weighted means of the piecewise linear waveform `(t, y)` in `n` slices of `[0, t_stop]`
/// (exact trapezoidal integral; `t` in s, not decreasing, a jump as two samples at one time).
fn slice_means(t: &[f64], y: &[f64], t_stop: f64, n: usize) -> Vec<f64> {
    let width = t_stop / n as f64;
    let mut means = vec![0.0; n];
    for (t, y) in t.windows(2).zip(y.windows(2)) {
        let span = t[1] - t[0];
        if span <= 0.0 {
            continue;
        }
        let at = |x: f64| y[0] + (y[1] - y[0]) * (x - t[0]) / span;
        let first = ((t[0] / width) as usize).min(n - 1);
        let last = ((t[1] / width) as usize).min(n - 1);
        for (k, mean) in means.iter_mut().enumerate().take(last + 1).skip(first) {
            let from = t[0].max(k as f64 * width);
            let to = t[1].min((k + 1) as f64 * width);
            if to > from {
                *mean += 0.5 * (at(from) + at(to)) * (to - from) / width;
            }
        }
    }
    means
}

fn build_series(
    label: String,
    target: String,
    unit: &str,
    times: &[f64],
    vals: &[f64],
    max_points: usize,
) -> SignalSeries {
    let (min, max, mean, rms) = waveform_stats(times, vals);
    let keep = decimate_min_max(times, vals, max_points);
    let mut dec_t = Vec::with_capacity(keep.len());
    let mut dec_v = Vec::with_capacity(keep.len());
    for i in keep {
        dec_t.push(times[i]);
        dec_v.push(vals[i]);
    }
    SignalSeries {
        label,
        target,
        unit: unit.to_string(),
        times: dec_t,
        values: dec_v,
        min,
        max,
        mean,
        rms,
    }
}

/// Computes exact trapezoidal time-weighted mean, RMS, min, and max over sampled waveform `(t, y)`.
fn waveform_stats(t: &[f64], y: &[f64]) -> (f64, f64, f64, f64) {
    let n = t.len().min(y.len());
    if n == 0 {
        return (0.0, 0.0, 0.0, 0.0);
    }
    let mut min_v = y[0];
    let mut max_v = y[0];
    for &v in &y[..n] {
        if v < min_v {
            min_v = v;
        }
        if v > max_v {
            max_v = v;
        }
    }
    let span = t[n - 1] - t[0];
    if n == 1 || span <= 0.0 {
        return (min_v, max_v, y[0], y[0].abs());
    }
    let mut sum = 0.0;
    let mut sum_sq = 0.0;
    for i in 1..n {
        let dt = t[i] - t[i - 1];
        if dt <= 0.0 {
            continue;
        }
        let y0 = y[i - 1];
        let y1 = y[i];
        sum += 0.5 * (y0 + y1) * dt;
        // Exact integral of linear segment squared: (y0^2 + y0*y1 + y1^2)/3 * dt.
        sum_sq += (y0 * y0 + y0 * y1 + y1 * y1) * (dt / 3.0);
    }
    let mean = sum / span;
    let rms = (sum_sq / span).max(0.0).sqrt();
    (min_v, max_v, mean, rms)
}
