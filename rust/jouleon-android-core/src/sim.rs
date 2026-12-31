//! Translation from [`CircuitSpec`] to [`jouleon_core::circuit::Circuit`] and simulation execution.
//!
//! All electrical calculations are delegated exclusively to `jouleon-core`.

use std::collections::{BTreeSet, HashMap};

use jouleon_core::circuit::losses::{
    circuit_losses, circuit_losses_coupled, DeviceSpec, SwitchModel,
};
use jouleon_core::circuit::waveform::decimate_min_max;
use jouleon_core::circuit::{
    log_frequencies, AcSource, Circuit, Complex, ElementKind, NodeId, OpAmpModel, Pwm,
    SwitchingOptions, SwitchingResult, Waveform,
};
use jouleon_core::coupling::FixedPointOptions;
use jouleon_core::losses::{DiodeParams, EnergyScaling, FreewheelData, MosfetParams};
use jouleon_core::thermal::ThermalNetwork;

use crate::model::{
    AcOutput, AnalysisKind, BodeSeries, CircuitSpec, ComponentKind, DcOutput, DeviceLossEntry,
    NamedScalar, SemiconductorLossOutput, SignalSeries, SimulationDiagnostics, SimulationRequest,
    SimulationResponse, SourceWaveform, TransientOutput, ValidationReport,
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
        // Thermal-domain components live in ThermalNetwork, not in the electrical MNA matrix.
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
            | ComponentKind::ThermalAmbient { .. } => {}
        }
    }

    if !has_ground {
        return Err("circuit has no ground reference (GND)".to_string());
    }

    circuit.validate().map_err(|e| e.to_string())?;
    Ok((circuit, ordered_nets))
}

/// Validates a [`CircuitSpec`] without running a full time-domain integration.
pub fn validate_circuit(spec: &CircuitSpec) -> ValidationReport {
    let mut nets = BTreeSet::new();
    let mut has_ground = false;
    let mut has_switched = false;
    let mut errors = Vec::new();
    let mut warnings = Vec::new();

    for c in &spec.components {
        if c.kind.is_thermal() {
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
    let (circuit, visible_nets) = match build_core_circuit(&req.circuit) {
        Ok(ok) => ok,
        Err(e) => return error_response(e),
    };

    match &req.analysis {
        AnalysisKind::Dc => run_dc(&circuit, &visible_nets),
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
        diagnostics: None,
    }
}

fn run_dc(circuit: &Circuit, visible_nets: &[String]) -> SimulationResponse {
    let has_switched = circuit.elements.iter().any(|e| e.is_switched());
    if has_switched {
        // Compute equilibrium via switching_dc_state + single short transient sample at t=0.
        let mut opts = SwitchingOptions::new(1e-9, 1e-9);
        opts.h_min = 1e-12;
        let x0 = match circuit.switching_dc_state(0.0, opts.abs_tol) {
            Ok(x) => x,
            Err(e) => return error_response(e.to_string()),
        };
        let res = match circuit.switching_transient(&opts, Some(&x0)) {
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
            }),
            transient: None,
            ac: None,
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
        }),
        transient: None,
        ac: None,
        diagnostics: Some(SimulationDiagnostics {
            solver: "jouleon_core::dc_operating_point".into(),
            steps: 1,
            events: 0,
            matrix_dim: op.node_voltages.len() + op.branch_currents.len(),
        }),
    }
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

    let res = match circuit.switching_transient(&opts, x0.as_deref()) {
        Ok(r) => r,
        Err(e) => return error_response(e.to_string()),
    };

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

    let semiconductor_losses = compute_semiconductor_losses(spec, circuit, &res, t_stop, t_j_c);

    SimulationResponse {
        ok: true,
        error: None,
        dc: None,
        transient: Some(TransientOutput {
            node_voltages,
            element_currents,
            t_stop,
            semiconductor_losses,
        }),
        ac: None,
        diagnostics: Some(SimulationDiagnostics {
            solver: "jouleon_core::switching_transient".into(),
            steps: res.steps_accepted,
            events: res.events.len(),
            matrix_dim: res.matrix_dim,
        }),
    }
}

/// Evaluates conduction, switching, and reverse-recovery losses for all MOSFETs, switches, and
/// diodes in the circuit exclusively via [`jouleon_core::circuit::losses::circuit_losses`].
fn compute_semiconductor_losses(
    spec: &CircuitSpec,
    circuit: &Circuit,
    res: &SwitchingResult,
    t_stop: f64,
    t_j_c: f64,
) -> Option<SemiconductorLossOutput> {
    let mut devices: Vec<DeviceSpec> = Vec::new();
    let mut kinds: Vec<String> = Vec::new();
    let mut f_sw_min: Option<f64> = None;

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
                });
                kinds.push("Diode".into());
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
    // Average over the last whole switching periods inside the steady-state second half.
    let t_end = *res.times.last()?;
    let t_start = if let Some(f_sw) = f_sw_min {
        let period = 1.0 / f_sw;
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
    let thermal_caps: Vec<(&str, f64)> = spec
        .components
        .iter()
        .filter_map(|c| match c.kind {
            ComponentKind::ThermalCapacitor { c_th } => Some((c.node_a.as_str(), c_th)),
            _ => None,
        })
        .collect();
    let ambient_opt = spec.components.iter().find_map(|c| match c.kind {
        ComponentKind::ThermalAmbient { t_amb_c } => Some(t_amb_c),
        _ => None,
    });

    if !thermal_resistors.is_empty() {
        let t_amb = ambient_opt.unwrap_or(t_j);
        if let Some(coupled) = solve_coupled_thermal(
            circuit,
            res,
            (t_start, t_end),
            &devices,
            &kinds,
            &thermal_resistors,
            &thermal_caps,
            t_amb,
        ) {
            return Some(coupled);
        }
    }

    let t_js = vec![t_j; devices.len()];
    let cl = circuit_losses(circuit, res, (t_start, t_end), &devices, &t_js).ok()?;
    let entries = cl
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

    Some(SemiconductorLossOutput {
        window_s: cl.period,
        t_j_c: t_j,
        coupled: false,
        t_ambient_c: ambient_opt,
        warning: None,
        total_w: cl.total(),
        p_sources_w: cl.power.p_sources,
        p_dissipated_w: cl.power.p_dissipated,
        devices: entries,
    })
}

fn is_ambient_node(name: &str) -> bool {
    let t = name.trim();
    t.eq_ignore_ascii_case("tamb")
        || t.eq_ignore_ascii_case("t_amb")
        || t.eq_ignore_ascii_case("ambient")
        || t.eq_ignore_ascii_case("umgebung")
        || is_ground(t)
}

#[allow(clippy::too_many_arguments)]
fn solve_coupled_thermal(
    circuit: &Circuit,
    res: &SwitchingResult,
    window: (f64, f64),
    devices: &[DeviceSpec],
    kinds: &[String],
    thermal_resistors: &[(&str, &str, f64)],
    thermal_caps: &[(&str, f64)],
    t_ambient: f64,
) -> Option<SemiconductorLossOutput> {
    let mut node_index: HashMap<String, usize> = HashMap::new();
    let mut get_node = |raw: &str| -> Option<usize> {
        if is_ambient_node(raw) {
            return None;
        }
        let key = raw.trim().to_uppercase();
        let next = node_index.len();
        Some(*node_index.entry(key).or_insert(next))
    };

    // Ensure every semiconductor device has a thermal node.
    let mut device_nodes = Vec::with_capacity(devices.len());
    for dev in devices {
        let idx = get_node(&dev.name)?;
        device_nodes.push(idx);
    }

    let mut edges = Vec::new();
    for &(a, b, r_th) in thermal_resistors {
        let na = get_node(a);
        let nb = get_node(b);
        if na != nb {
            edges.push((na, nb, r_th));
        }
    }

    let mut caps = Vec::new();
    for &(a, c_th) in thermal_caps {
        if let Some(na) = get_node(a) {
            caps.push((na, c_th));
        }
    }

    let mut net = ThermalNetwork::new(node_index.len());
    for (na, nb, r_th) in edges {
        net.add_resistance(na, nb, r_th).ok()?;
    }
    for (na, c_th) in caps {
        net.add_capacitance(na, c_th).ok()?;
    }

    // If a semiconductor has no thermal resistor attached at all, add a gentle default R_th = 40 K/W
    // to ambient so the thermal matrix stays non-singular while connected devices use exact values.
    let mut has_path = vec![false; node_index.len()];
    for &(a, b, _) in thermal_resistors {
        if let Some(&idx) = node_index.get(&a.trim().to_uppercase()) {
            has_path[idx] = true;
        }
        if let Some(&idx) = node_index.get(&b.trim().to_uppercase()) {
            has_path[idx] = true;
        }
    }
    for &dev_node in &device_nodes {
        if !has_path[dev_node] {
            net.add_resistance(Some(dev_node), None, 40.0).ok()?;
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
            let max_tj = tr.t_j.iter().copied().fold(t_ambient, f64::max);
            let warning = if max_tj > 150.0 {
                Some(format!(
                    "Hohe Sperrschichttemperatur: max T_j = {max_tj:.1} °C"
                ))
            } else {
                None
            };
            let entries = tr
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

            Some(SemiconductorLossOutput {
                window_s: tr.losses.period,
                t_j_c: max_tj,
                coupled: true,
                t_ambient_c: Some(t_ambient),
                warning,
                total_w: tr.losses.total(),
                p_sources_w: tr.losses.power.p_sources,
                p_dissipated_w: tr.losses.power.p_dissipated,
                devices: entries,
            })
        }
        Err(jouleon_core::Error::ThermalRunaway { device, t_j }) => {
            let name = devices
                .get(device)
                .map(|d| d.name.as_str())
                .unwrap_or("device");
            let t_js = vec![t_ambient; devices.len()];
            let cl = circuit_losses(circuit, res, window, devices, &t_js).ok()?;
            let entries = cl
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
            Some(SemiconductorLossOutput {
                window_s: cl.period,
                t_j_c: t_j,
                coupled: true,
                t_ambient_c: Some(t_ambient),
                warning: Some(format!("Thermal Runaway an {name} (>{t_j:.0} °C)!")),
                total_w: cl.total(),
                p_sources_w: cl.power.p_sources,
                p_dissipated_w: cl.power.p_dissipated,
                devices: entries,
            })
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
        diagnostics: Some(SimulationDiagnostics {
            solver: "jouleon_core::ac_analysis".into(),
            steps: n,
            events: 0,
            matrix_dim: visible_nets.len(),
        }),
    }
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
