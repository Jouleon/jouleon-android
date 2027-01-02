//! Parametric circuit templates built in Rust so the Android layer never computes component values.
//!
//! All quantities are SI units (V, A, Ω, H, F, s, Hz).

use std::f64::consts::PI;

use crate::model::{
    CircuitSpec, ComponentKind, ComponentSpec, SourceWaveform, TemplateRequest, TemplateResponse,
};

/// Builds a parametric circuit template in pure SI units.
pub fn build_template(req: &TemplateRequest) -> TemplateResponse {
    let key = req.template.trim().to_lowercase();
    match key.as_str() {
        "rc_lowpass" | "lowpass" | "tiefpass" => build_rc_lowpass(req.param_a),
        "rc_highpass" | "highpass" | "hochpass" => build_rc_highpass(req.param_a),
        "rlc_step" | "rlc" | "schwingkreis" => build_rlc_step(req.param_a),
        "rlc_bandpass" | "bandpass" => build_rlc_bandpass(req.param_a),
        "buck" | "buck_converter" | "tiefsetzsteller" => {
            build_buck_converter(req.param_a, req.param_b, req.f_sw)
        }
        "buck_thermal" | "kuehlkoerper" | "thermal_buck" => {
            build_buck_thermal(req.param_a, req.param_b, req.f_sw)
        }
        "buck_regulated" | "buck_controller" | "geregelter_buck" | "buck_regler" => {
            build_buck_regulated(req.param_a, req.param_b, req.f_sw)
        }
        "rectifier" | "half_wave_rectifier" | "gleichrichter" => {
            build_half_wave_rectifier(req.param_a)
        }
        "divider" | "voltage_divider" | "spannungsteiler" => {
            build_voltage_divider(req.param_a, req.param_b)
        }
        "opamp" | "inverting_opamp" | "verstaerker" => build_inverting_opamp(req.param_a),
        "thermal_rc" | "thermal_network" | "thermisches_netz" | "aufheizkurve"
        | "heatsink_test" | "kuehlkoerper_test" => build_thermal_rc(req.param_a, req.param_b),
        other => TemplateResponse {
            ok: false,
            error: Some(format!("unknown circuit template: '{other}'")),
            circuit: None,
            suggested_t_stop: None,
            suggested_mode: None,
        },
    }
}

/// First-order RC low-pass filter: f_c = 1 / (2 * pi * R * C) with R = 1 kΩ.
fn build_rc_lowpass(fc_opt: Option<f64>) -> TemplateResponse {
    let f_c = fc_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(1_000.0);
    let r = 1_000.0;
    let c = 1.0 / (2.0 * PI * r * f_c);
    let tau = r * c;
    let circuit = CircuitSpec {
        name: format!("RC Low-Pass ({})", format_hz(f_c)),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Step {
                        v0: 0.0,
                        v1: 5.0,
                        t0: 0.0,
                    },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r },
                node_a: "IN".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "C1".into(),
                kind: ComponentKind::Capacitor { c, v0: 0.0 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(5.0 * tau),
        suggested_mode: Some("transient".into()),
    }
}

/// First-order RC high-pass filter: f_c = 1 / (2 * pi * R * C) with R = 1 kΩ.
fn build_rc_highpass(fc_opt: Option<f64>) -> TemplateResponse {
    let f_c = fc_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(1_000.0);
    let r = 1_000.0;
    let c = 1.0 / (2.0 * PI * r * f_c);
    let tau = r * c;
    let circuit = CircuitSpec {
        name: format!("RC High-Pass ({})", format_hz(f_c)),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Step {
                        v0: 0.0,
                        v1: 5.0,
                        t0: 0.0,
                    },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "C1".into(),
                kind: ComponentKind::Capacitor { c, v0: 0.0 },
                node_a: "IN".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(5.0 * tau),
        suggested_mode: Some("transient".into()),
    }
}

/// Underdamped series RLC step circuit (f_0 = 1 / (2 * pi * sqrt(L * C))).
fn build_rlc_step(f0_opt: Option<f64>) -> TemplateResponse {
    let f0 = f0_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(5_000.0);
    let l = 1e-3;
    let c = 1.0 / ((2.0 * PI * f0).powi(2) * l);
    let z0 = (l / c).sqrt();
    // Damping ratio zeta = 0.2 -> clearly visible ringing.
    let r = (2.0 * 0.2 * z0).max(1.0);
    let period = 1.0 / f0;
    let circuit = CircuitSpec {
        name: format!("RLC Resonator ({})", format_hz(f0)),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Step {
                        v0: 0.0,
                        v1: 10.0,
                        t0: 0.0,
                    },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r },
                node_a: "IN".into(),
                node_b: "N1".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "L1".into(),
                kind: ComponentKind::Inductor { l, i0: 0.0 },
                node_a: "N1".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "C1".into(),
                kind: ComponentKind::Capacitor { c, v0: 0.0 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(8.0 * period),
        suggested_mode: Some("transient".into()),
    }
}

/// Series RLC band-pass filter with output across the resistor.
fn build_rlc_bandpass(f0_opt: Option<f64>) -> TemplateResponse {
    let f0 = f0_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(10_000.0);
    let l = 1e-3;
    let c = 1.0 / ((2.0 * PI * f0).powi(2) * l);
    let r = ((l / c).sqrt() / 2.5).max(5.0);
    let circuit = CircuitSpec {
        name: format!("RLC Band-Pass ({})", format_hz(f0)),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Sine {
                        offset: 0.0,
                        amplitude: 1.0,
                        f: f0,
                        phase: 0.0,
                    },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "L1".into(),
                kind: ComponentKind::Inductor { l, i0: 0.0 },
                node_a: "IN".into(),
                node_b: "N1".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "C1".into(),
                kind: ComponentKind::Capacitor { c, v0: 0.0 },
                node_a: "N1".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(6.0 / f0),
        suggested_mode: Some("ac".into()),
    }
}

/// Asynchronous buck converter (V_in -> Q1 + D1 -> L1 -> C1 || R_load).
fn build_buck_converter(
    v_in_opt: Option<f64>,
    v_out_opt: Option<f64>,
    f_sw_opt: Option<f64>,
) -> TemplateResponse {
    let v_in = v_in_opt
        .filter(|v| v.is_finite() && *v > 1.0)
        .unwrap_or(24.0);
    let v_out = v_out_opt
        .filter(|v| v.is_finite() && *v > 0.1 && *v < v_in * 0.95)
        .unwrap_or((v_in * 0.5).min(12.0));
    let f_sw = f_sw_opt
        .filter(|v| v.is_finite() && *v >= 1_000.0)
        .unwrap_or(50_000.0);
    let duty = (v_out / v_in).clamp(0.05, 0.95);
    let circuit = CircuitSpec {
        name: format!("Buck {v_in:.0}V -> {v_out:.0}V"),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Dc { value: v_in },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "Q1".into(),
                kind: ComponentKind::Mosfet {
                    f_sw,
                    duty,
                    r_on: 0.035,
                    r_off: 1e6,
                    body_v_f0: 0.7,
                    complementary: false,
                    e_on_ref: 15e-6,
                    e_off_ref: 10e-6,
                },
                node_a: "IN".into(),
                node_b: "SW".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "D1".into(),
                kind: ComponentKind::Diode {
                    v_f0: 0.5,
                    r_on: 0.05,
                    r_off: 1e6,
                    e_rec_ref: 4e-6,
                },
                node_a: "GND".into(),
                node_b: "SW".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "L1".into(),
                kind: ComponentKind::Inductor { l: 100e-6, i0: 0.0 },
                node_a: "SW".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "C1".into(),
                kind: ComponentKind::Capacitor { c: 47e-6, v0: 0.0 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r: 6.0 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(40.0 / f_sw),
        suggested_mode: Some("transient".into()),
    }
}

/// Buck converter with a shared heatsink thermal network (R_th, C_th, T_amb) solved by
/// `jouleon_core::circuit::losses::circuit_losses_coupled`.
fn build_buck_thermal(
    v_in_opt: Option<f64>,
    v_out_opt: Option<f64>,
    f_sw_opt: Option<f64>,
) -> TemplateResponse {
    let mut base = build_buck_converter(v_in_opt, v_out_opt, f_sw_opt);
    if let Some(ref mut c) = base.circuit {
        c.name = format!("{} + Thermal", c.name);
        c.components.push(ComponentSpec {
            id: "RTH1".into(),
            kind: ComponentKind::ThermalResistor { r_th: 12.0 },
            node_a: "Q1".into(),
            node_b: "HS".into(),
            node_c: None,
            node_d: None,
        });
        c.components.push(ComponentSpec {
            id: "RTH2".into(),
            kind: ComponentKind::ThermalResistor { r_th: 18.0 },
            node_a: "D1".into(),
            node_b: "HS".into(),
            node_c: None,
            node_d: None,
        });
        c.components.push(ComponentSpec {
            id: "RTH3".into(),
            kind: ComponentKind::ThermalResistor { r_th: 6.0 },
            node_a: "HS".into(),
            node_b: "TAMB".into(),
            node_c: None,
            node_d: None,
        });
        c.components.push(ComponentSpec {
            id: "CTH1".into(),
            kind: ComponentKind::ThermalCapacitor { c_th: 2.5 },
            node_a: "HS".into(),
            node_b: "TAMB".into(),
            node_c: None,
            node_d: None,
        });
        // Generic heat capacities of the chips: without them the start-up current heats the junctions
        // at once.
        for (id, node) in [("CTH2", "Q1"), ("CTH3", "D1")] {
            c.components.push(ComponentSpec {
                id: id.into(),
                kind: ComponentKind::ThermalCapacitor { c_th: 0.01 },
                node_a: node.into(),
                node_b: "TAMB".into(),
                node_c: None,
                node_d: None,
            });
        }
        c.components.push(ComponentSpec {
            id: "TA1".into(),
            kind: ComponentKind::ThermalAmbient { t_amb_c: 40.0 },
            node_a: "TAMB".into(),
            node_b: "GND".into(),
            node_c: None,
            node_d: None,
        });
    }
    base
}

/// Closed-loop PI-regulated buck converter solved via
/// `jouleon_core::circuit::Circuit::switching_transient_controlled`.
fn build_buck_regulated(
    v_in_opt: Option<f64>,
    v_out_opt: Option<f64>,
    f_sw_opt: Option<f64>,
) -> TemplateResponse {
    let v_in = v_in_opt
        .filter(|v| v.is_finite() && *v > 1.0)
        .unwrap_or(24.0);
    let v_ref = v_out_opt
        .filter(|v| v.is_finite() && *v > 0.5 && *v < v_in * 0.9)
        .unwrap_or((v_in * 0.5).min(12.0));
    let f_sw = f_sw_opt
        .filter(|v| v.is_finite() && *v >= 1_000.0)
        .unwrap_or(50_000.0);

    let mut base = build_buck_converter(Some(v_in), Some(v_ref), Some(f_sw));
    if let Some(ref mut c) = base.circuit {
        c.name = format!("Buck {v_in:.0}V -> {v_ref:.0}V (PI-Regler)");
        // Start slightly away from nominal duty so closed-loop regulation is clearly visible.
        if let Some(q1) = c.components.iter_mut().find(|x| x.id == "Q1") {
            if let ComponentKind::Mosfet { ref mut duty, .. } = q1.kind {
                *duty = 0.25;
            }
        }
        c.components.push(ComponentSpec {
            id: "CTRL1".into(),
            kind: ComponentKind::PiController {
                v_ref,
                kp: 0.005,
                ki: 60.0,
                target_gate: "Q1".into(),
                f_sample: Some(f_sw),
                duty_min: 0.05,
                duty_max: 0.95,
            },
            node_a: "OUT".into(),
            node_b: "Q1".into(),
            node_c: None,
            node_d: None,
        });
    }
    base.suggested_t_stop = Some((400.0 / f_sw).max(8e-3));
    base
}

/// Half-wave diode rectifier with smoothing capacitor.
fn build_half_wave_rectifier(f_opt: Option<f64>) -> TemplateResponse {
    let f = f_opt.filter(|v| v.is_finite() && *v > 0.0).unwrap_or(50.0);
    let circuit = CircuitSpec {
        name: format!("Half-Wave Rectifier ({})", format_hz(f)),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Sine {
                        offset: 0.0,
                        amplitude: 12.0,
                        f,
                        phase: 0.0,
                    },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "D1".into(),
                kind: ComponentKind::Diode {
                    v_f0: 0.7,
                    r_on: 0.1,
                    r_off: 1e6,
                    e_rec_ref: 2e-6,
                },
                node_a: "IN".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "C1".into(),
                kind: ComponentKind::Capacitor { c: 470e-6, v0: 0.0 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r: 100.0 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(4.0 / f),
        suggested_mode: Some("transient".into()),
    }
}

/// Resistive voltage divider (V_in -> R1 -> OUT -> R2 -> GND).
fn build_voltage_divider(v_in_opt: Option<f64>, ratio_opt: Option<f64>) -> TemplateResponse {
    let v_in = v_in_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(12.0);
    let ratio = ratio_opt
        .filter(|v| v.is_finite() && *v > 0.05 && *v < 0.95)
        .unwrap_or(0.5);
    let r_total = 10_000.0;
    let r2 = r_total * ratio;
    let r1 = r_total - r2;
    let circuit = CircuitSpec {
        name: format!("Voltage Divider ({v_in:.1}V)"),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Dc { value: v_in },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r: r1 },
                node_a: "IN".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R2".into(),
                kind: ComponentKind::Resistor { r: r2 },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(1e-3),
        suggested_mode: Some("dc".into()),
    }
}

/// Inverting operational amplifier with closed-loop gain `-gain`.
fn build_inverting_opamp(gain_opt: Option<f64>) -> TemplateResponse {
    let gain = gain_opt
        .map(f64::abs)
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(5.0);
    let r_in = 10_000.0;
    let r_f = r_in * gain;
    let circuit = CircuitSpec {
        name: format!("Inverting Op-Amp (x-{gain:.1})"),
        components: vec![
            ComponentSpec {
                id: "V1".into(),
                kind: ComponentKind::VoltageSource {
                    waveform: SourceWaveform::Sine {
                        offset: 0.0,
                        amplitude: 1.0,
                        f: 1_000.0,
                        phase: 0.0,
                    },
                },
                node_a: "IN".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R1".into(),
                kind: ComponentKind::Resistor { r: r_in },
                node_a: "IN".into(),
                node_b: "INV".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "R2".into(),
                kind: ComponentKind::Resistor { r: r_f },
                node_a: "INV".into(),
                node_b: "OUT".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "U1".into(),
                kind: ComponentKind::OpAmp {
                    gain_ol: Some(1e5),
                    gbw: Some(1e6),
                    r_out: Some(50.0),
                },
                node_a: "OUT".into(),
                node_b: "GND".into(),
                node_c: Some("GND".into()),
                node_d: Some("INV".into()),
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(3e-3),
        suggested_mode: Some("transient".into()),
    }
}

/// Standalone RC thermal network without electrical devices (`jouleon-core` v5.1.0 `heating_curve`).
/// Default: 10 W heat source into a 5 K/W, 4 J/K heatsink at 25 °C ambient
/// (steady state 75 °C, time constant τ = 20 s, suggested stop time 5τ = 100 s).
fn build_thermal_rc(p_w_opt: Option<f64>, r_th_opt: Option<f64>) -> TemplateResponse {
    let p_w = p_w_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(10.0);
    let r_th = r_th_opt
        .filter(|v| v.is_finite() && *v > 0.0)
        .unwrap_or(5.0);
    let c_th = 4.0;
    let tau = r_th * c_th;
    let circuit = CircuitSpec {
        name: format!("Thermal RC ({p_w:.0} W, {r_th:.1} K/W)"),
        components: vec![
            ComponentSpec {
                id: "QH1".into(),
                kind: ComponentKind::HeatSource { p_w },
                node_a: "HS".into(),
                node_b: "TAMB".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "RTH1".into(),
                kind: ComponentKind::ThermalResistor { r_th },
                node_a: "HS".into(),
                node_b: "TAMB".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "CTH1".into(),
                kind: ComponentKind::ThermalCapacitor { c_th },
                node_a: "HS".into(),
                node_b: "TAMB".into(),
                node_c: None,
                node_d: None,
            },
            ComponentSpec {
                id: "TA1".into(),
                kind: ComponentKind::ThermalAmbient { t_amb_c: 25.0 },
                node_a: "TAMB".into(),
                node_b: "GND".into(),
                node_c: None,
                node_d: None,
            },
        ],
    };
    TemplateResponse {
        ok: true,
        error: None,
        circuit: Some(circuit),
        suggested_t_stop: Some(5.0 * tau),
        suggested_mode: Some("transient".into()),
    }
}

fn format_hz(f: f64) -> String {
    if f >= 1e6 {
        format!("{:.2} MHz", f / 1e6)
    } else if f >= 1e3 {
        format!("{:.2} kHz", f / 1e3)
    } else {
        format!("{f:.0} Hz")
    }
}
