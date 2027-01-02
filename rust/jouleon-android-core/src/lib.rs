//! Slim JNI bridge exposing `jouleon-core` circuit simulation to Android.
//!
//! Physics lives exclusively inside `jouleon-core`; this crate only translates JSON payloads
//! between Kotlin and `jouleon-core` and decimates waveforms for mobile rendering.

pub mod model;
pub mod sim;
pub mod templates;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

use crate::model::{
    CircuitSpec, SimulationRequest, SimulationResponse, TemplateRequest, TemplateResponse,
};

/// Executes a DC, transient, or AC simulation request given as JSON and returns a JSON response.
pub fn simulate_json(request_json: &str) -> String {
    let req: SimulationRequest = match serde_json::from_str(request_json) {
        Ok(r) => r,
        Err(e) => {
            let err = SimulationResponse {
                ok: false,
                error: Some(format!("invalid simulation request JSON: {e}")),
                dc: None,
                transient: None,
                ac: None,
                component_currents: Vec::new(),
                diagnostics: None,
            };
            return serde_json::to_string(&err)
                .unwrap_or_else(|_| r#"{"ok":false,"error":"serialization failed"}"#.to_string());
        }
    };
    let resp = sim::run_simulation(&req);
    serde_json::to_string(&resp)
        .unwrap_or_else(|_| r#"{"ok":false,"error":"serialization failed"}"#.to_string())
}

/// Validates a circuit JSON payload and returns a JSON [`model::ValidationReport`].
pub fn validate_json(circuit_json: &str) -> String {
    let spec: CircuitSpec = match serde_json::from_str(circuit_json) {
        Ok(s) => s,
        Err(e) => {
            let report = model::ValidationReport {
                valid: false,
                nets: Vec::new(),
                has_ground: false,
                has_switched: false,
                errors: vec![format!("invalid circuit JSON: {e}")],
                warnings: Vec::new(),
            };
            return serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string());
        }
    };
    let report = sim::validate_circuit(&spec);
    serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string())
}

/// Builds a parametric circuit template from a JSON [`TemplateRequest`].
pub fn build_template_json(request_json: &str) -> String {
    let req: TemplateRequest = match serde_json::from_str(request_json) {
        Ok(r) => r,
        Err(e) => {
            let resp = TemplateResponse {
                ok: false,
                error: Some(format!("invalid template request JSON: {e}")),
                circuit: None,
                suggested_t_stop: None,
                suggested_mode: None,
            };
            return serde_json::to_string(&resp).unwrap_or_else(|_| "{}".to_string());
        }
    };
    let resp = templates::build_template(&req);
    serde_json::to_string(&resp).unwrap_or_else(|_| "{}".to_string())
}

/// Returns the version string of the native bridge and pinned `jouleon-core`.
pub fn bridge_version() -> String {
    format!(
        "jouleon-android-core {} (jouleon-core 6.0.0)",
        env!("CARGO_PKG_VERSION")
    )
}

fn jstring_to_rust(env: &mut JNIEnv, input: JString) -> Result<String, String> {
    env.get_string(&input)
        .map(|s| s.into())
        .map_err(|e| format!("JNI string read error: {e}"))
}

fn rust_to_jstring(env: &JNIEnv, text: &str) -> jstring {
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// JNI entry point: `org.jouleon.android.bridge.JouleonNative.simulateJson(String)`.
#[no_mangle]
pub extern "system" fn Java_org_jouleon_android_bridge_JouleonNative_simulateJson(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let out = match jstring_to_rust(&mut env, request_json) {
        Ok(json) => simulate_json(&json),
        Err(e) => serde_json::to_string(&SimulationResponse {
            ok: false,
            error: Some(e),
            dc: None,
            transient: None,
            ac: None,
            component_currents: Vec::new(),
            diagnostics: None,
        })
        .unwrap_or_default(),
    };
    rust_to_jstring(&env, &out)
}

/// JNI entry point: `org.jouleon.android.bridge.JouleonNative.validateJson(String)`.
#[no_mangle]
pub extern "system" fn Java_org_jouleon_android_bridge_JouleonNative_validateJson(
    mut env: JNIEnv,
    _class: JClass,
    circuit_json: JString,
) -> jstring {
    let out = match jstring_to_rust(&mut env, circuit_json) {
        Ok(json) => validate_json(&json),
        Err(e) => format!(
            r#"{{"valid":false,"nets":[],"has_ground":false,"has_switched":false,"errors":["{e}"],"warnings":[]}}"#
        ),
    };
    rust_to_jstring(&env, &out)
}

/// JNI entry point: `org.jouleon.android.bridge.JouleonNative.buildTemplateJson(String)`.
#[no_mangle]
pub extern "system" fn Java_org_jouleon_android_bridge_JouleonNative_buildTemplateJson(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let out = match jstring_to_rust(&mut env, request_json) {
        Ok(json) => build_template_json(&json),
        Err(e) => format!(r#"{{"ok":false,"error":"{e}"}}"#),
    };
    rust_to_jstring(&env, &out)
}

/// JNI entry point: `org.jouleon.android.bridge.JouleonNative.version()`.
#[no_mangle]
pub extern "system" fn Java_org_jouleon_android_bridge_JouleonNative_version(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    rust_to_jstring(&env, &bridge_version())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::{AnalysisKind, ComponentKind, ComponentSpec, TemplateRequest};

    /// Independent analytical verification: first-order RC step response
    /// v_out(t) = V_step * (1 - exp(-t / (R * C))).
    #[test]
    fn rc_lowpass_transient_matches_closed_form() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "rc_lowpass".into(),
            param_a: Some(1_000.0),
            param_b: None,
            f_sw: None,
        });
        assert!(tpl.ok);
        let circuit = tpl.circuit.unwrap();
        let tau = 1.0 / (2.0 * std::f64::consts::PI * 1_000.0);
        let t_stop = 3.0 * tau;

        let req = SimulationRequest {
            circuit,
            analysis: AnalysisKind::Transient {
                t_stop,
                max_points: 600,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "unexpected error: {:?}", resp.error);
        let tr = resp.transient.unwrap();
        let out = tr.node_voltages.iter().find(|s| s.target == "OUT").unwrap();

        let t_end = *out.times.last().unwrap();
        let v_end = *out.values.last().unwrap();
        let expected = 5.0 * (1.0 - (-t_end / tau).exp());
        assert!(
            (v_end - expected).abs() < 1e-2,
            "v_end={v_end} V vs analytical {expected} V"
        );
    }

    /// Independent analytical verification: RC low-pass AC magnitude at f_c is -3.0103 dB
    /// and phase is -45 deg.
    #[test]
    fn rc_lowpass_ac_bode_matches_closed_form() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "rc_lowpass".into(),
            param_a: Some(1_000.0),
            param_b: None,
            f_sw: None,
        });
        let req = SimulationRequest {
            circuit: tpl.circuit.unwrap(),
            analysis: AnalysisKind::Ac {
                source: Some("V1".into()),
                f_start: 10.0,
                f_stop: 100_000.0,
                points: 201,
            },
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "unexpected error: {:?}", resp.error);
        let ac = resp.ac.unwrap();
        let out = ac.node_bode.iter().find(|b| b.target == "OUT").unwrap();
        // Index 100 of 201 log-spaced points from 10 Hz to 100 kHz is exactly 1000 Hz.
        let idx = 100;
        assert!((ac.frequencies[idx] - 1_000.0).abs() < 1e-6);
        let expected_db = -10.0 * 2.0_f64.log10(); // -3.0103 dB
        assert!(
            (out.mag_db[idx] - expected_db).abs() < 1e-4,
            "mag_db={} vs {expected_db}",
            out.mag_db[idx]
        );
        assert!(
            (out.phase_deg[idx] - (-45.0)).abs() < 1e-4,
            "phase_deg={} vs -45",
            out.phase_deg[idx]
        );
    }

    /// Independent analytical verification: DC voltage divider V_out = V_in * R2 / (R1 + R2).
    #[test]
    fn voltage_divider_dc_matches_closed_form() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "voltage_divider".into(),
            param_a: Some(12.0),
            param_b: Some(0.25),
            f_sw: None,
        });
        let req = SimulationRequest {
            circuit: tpl.circuit.unwrap(),
            analysis: AnalysisKind::Dc,
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "unexpected error: {:?}", resp.error);
        let dc = resp.dc.unwrap();
        let v_out = dc
            .node_voltages
            .iter()
            .find(|n| n.name == "OUT")
            .unwrap()
            .value;
        assert!((v_out - 3.0).abs() < 1e-9, "v_out={v_out} V vs 3.0 V");
    }

    /// Independent check: buck converter reports positive MOSFET + diode conduction & switching
    /// losses via `jouleon-core`, and MOSFET conduction loss rises with junction temperature T_j.
    #[test]
    fn buck_converter_switching_transient_and_losses_work() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "buck_converter".into(),
            param_a: Some(24.0),
            param_b: Some(12.0),
            f_sw: Some(50_000.0),
        });
        let circuit = tpl.circuit.unwrap();
        let run_at_tj = |t_j_c: f64| {
            let req = SimulationRequest {
                circuit: circuit.clone(),
                analysis: AnalysisKind::Transient {
                    t_stop: 2e-3,
                    max_points: 500,
                    use_dc_initial: false,
                    t_j_c,
                },
            };
            sim::run_simulation(&req)
        };

        let resp25 = run_at_tj(25.0);
        assert!(resp25.ok, "buck error: {:?}", resp25.error);
        let tr25 = resp25.transient.unwrap();
        let out = tr25
            .node_voltages
            .iter()
            .find(|s| s.target == "OUT")
            .unwrap();
        let v_final = *out.values.last().unwrap();
        assert!(
            v_final > 9.0 && v_final < 13.0,
            "unexpected buck output voltage: {v_final} V"
        );
        assert!(resp25.diagnostics.unwrap().events > 10);

        let losses25 = tr25
            .semiconductor_losses
            .expect("buck must compute semiconductor losses");
        assert_eq!(losses25.devices.len(), 2);
        let q1_25 = losses25.devices.iter().find(|d| d.id == "Q1").unwrap();
        let d1_25 = losses25.devices.iter().find(|d| d.id == "D1").unwrap();
        assert!(q1_25.conduction_w > 0.0 && q1_25.switching_w > 0.0);
        assert!(d1_25.conduction_w > 0.0);

        let resp125 = run_at_tj(125.0);
        let losses125 = resp125.transient.unwrap().semiconductor_losses.unwrap();
        let q1_125 = losses125.devices.iter().find(|d| d.id == "Q1").unwrap();
        assert!(
            q1_125.conduction_w > q1_25.conduction_w,
            "MOSFET conduction loss must rise with T_j: 25C={} W vs 125C={} W",
            q1_25.conduction_w,
            q1_125.conduction_w
        );
    }

    /// Independent closed-form verification: resistive load switched at D = 0.5 has
    /// P_cond = D * I_on^2 * R_on with I_on = V / (R_load + R_on).
    #[test]
    fn switched_mosfet_conduction_loss_matches_closed_form() {
        let circuit = model::CircuitSpec {
            name: "Resistive Switch".into(),
            components: vec![
                model::ComponentSpec {
                    id: "V1".into(),
                    kind: model::ComponentKind::VoltageSource {
                        waveform: model::SourceWaveform::Dc { value: 20.0 },
                    },
                    node_a: "IN".into(),
                    node_b: "GND".into(),
                    node_c: None,
                    node_d: None,
                },
                model::ComponentSpec {
                    id: "Q1".into(),
                    kind: model::ComponentKind::Mosfet {
                        f_sw: 10_000.0,
                        duty: 0.5,
                        r_on: 0.1,
                        r_off: 1e6,
                        body_v_f0: 0.7,
                        complementary: false,
                        e_on_ref: 0.0,
                        e_off_ref: 0.0,
                    },
                    node_a: "IN".into(),
                    node_b: "OUT".into(),
                    node_c: None,
                    node_d: None,
                },
                model::ComponentSpec {
                    id: "R1".into(),
                    kind: model::ComponentKind::Resistor { r: 10.0 },
                    node_a: "OUT".into(),
                    node_b: "GND".into(),
                    node_c: None,
                    node_d: None,
                },
            ],
        };
        let req = SimulationRequest {
            circuit,
            analysis: AnalysisKind::Transient {
                t_stop: 1e-3,
                max_points: 400,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "unexpected error: {:?}", resp.error);
        let losses = resp.transient.unwrap().semiconductor_losses.unwrap();
        let q1 = &losses.devices[0];
        let i_on = 20.0 / (10.0 + 0.1);
        let expected_p_cond = 0.5 * i_on * i_on * 0.1;
        assert!(
            (q1.conduction_w - expected_p_cond).abs() < 1e-3,
            "P_cond={} W vs closed form {} W",
            q1.conduction_w,
            expected_p_cond
        );
        assert!(q1.switching_w.abs() < 1e-9);
    }

    /// Independent verification: `buck_thermal` couples Q1 and D1 on a shared heatsink
    /// (RTH1=12 K/W, RTH2=18 K/W, RTH3=6 K/W, T_amb=40 C). In steady state:
    ///   T_hs = T_amb + 6 * (P_Q1 + P_D1)
    ///   T_j,Q1 = T_hs + 12 * P_Q1
    ///   T_j,D1 = T_hs + 18 * P_D1
    #[test]
    fn buck_thermal_coupled_temperatures_satisfy_thermal_network() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "buck_thermal".into(),
            param_a: Some(24.0),
            param_b: Some(12.0),
            f_sw: Some(50_000.0),
        });
        assert!(tpl.ok);
        let req = SimulationRequest {
            circuit: tpl.circuit.unwrap(),
            analysis: AnalysisKind::Transient {
                t_stop: 2e-3,
                max_points: 400,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "buck_thermal error: {:?}", resp.error);
        let losses = resp.transient.unwrap().semiconductor_losses.unwrap();
        assert!(losses.coupled);
        assert_eq!(losses.t_ambient_c, Some(40.0));
        let q1 = losses.devices.iter().find(|d| d.id == "Q1").unwrap();
        let d1 = losses.devices.iter().find(|d| d.id == "D1").unwrap();
        let t_hs = 40.0 + 6.0 * (q1.total_w + d1.total_w);
        let expected_q1 = t_hs + 12.0 * q1.total_w;
        let expected_d1 = t_hs + 18.0 * d1.total_w;
        assert!(
            (q1.t_j_c - expected_q1).abs() < 1e-3,
            "Q1 T_j={} vs analytical {}",
            q1.t_j_c,
            expected_q1
        );
        assert!(
            (d1.t_j_c - expected_d1).abs() < 1e-3,
            "D1 T_j={} vs analytical {}",
            d1.t_j_c,
            expected_d1
        );
        // Verify all named thermal nodes (HS, Q1, D1) are reported with exact temperatures.
        let hs = losses
            .thermal_nodes
            .iter()
            .find(|n| n.name == "HS")
            .expect("HS thermal node temperature must be reported");
        assert!(
            (hs.value - t_hs).abs() < 1e-3,
            "T(HS)={} vs analytical {}",
            hs.value,
            t_hs
        );
    }

    fn template(name: &str, v_in: f64, v_out: f64) -> model::CircuitSpec {
        let tpl = templates::build_template(&TemplateRequest {
            template: name.into(),
            param_a: Some(v_in),
            param_b: Some(v_out),
            f_sw: Some(50_000.0),
        });
        tpl.circuit.unwrap()
    }

    fn run(circuit: model::CircuitSpec, t_stop: f64) -> model::TransientOutput {
        let resp = sim::run_simulation(&SimulationRequest {
            circuit,
            analysis: AnalysisKind::Transient {
                t_stop,
                max_points: 2000,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        });
        assert!(resp.ok, "{:?}", resp.error);
        resp.transient.unwrap()
    }

    /// The buck converter on a heat sink of 2.5 J/K, 6 K/W to ambient at 40 °C; the junctions of Q1
    /// (12 K/W) and D1 (18 K/W) have no heat capacity, so that their temperature has a closed form.
    fn buck_without_chip_capacity(v_in: f64, v_out: f64) -> model::CircuitSpec {
        let mut c = template("buck_thermal", v_in, v_out);
        c.components.retain(|p| p.id != "CTH2" && p.id != "CTH3");
        c
    }

    fn thermal_resistor(id: &str, a: &str, b: &str, r_th: f64) -> model::ComponentSpec {
        model::ComponentSpec {
            id: id.into(),
            kind: model::ComponentKind::ThermalResistor { r_th },
            node_a: a.into(),
            node_b: b.into(),
            node_c: None,
            node_d: None,
        }
    }

    fn trace<'a>(traces: &'a [model::SignalSeries], label: &str) -> &'a model::SignalSeries {
        traces.iter().find(|s| s.label == label).expect(label)
    }

    /// Independent verification of the heating: one heat capacity C = 2.5 J/K behind R = 6 K/W gives
    /// T_HS(t) = T_amb + R·P·(1 − exp(−t/(R·C))), and a junction without heat capacity stands
    /// R_jh·P_j above the heat sink at once.
    #[test]
    fn heating_of_a_circuit_matches_the_closed_form() {
        let tr = run(buck_without_chip_capacity(24.0, 12.0), 2e-3);
        let losses = tr.semiconductor_losses.unwrap();
        let p = |id: &str| losses.devices.iter().find(|d| d.id == id).unwrap().total_w;
        let heating = tr.heating.expect("a heat capacity gives a heating curve");
        assert!((heating.t_stop - 5.0 * 15.0).abs() < 1e-9);
        let (hs, q1) = (
            trace(&heating.traces, "T(HS)"),
            trace(&heating.traces, "T(Q1)"),
        );
        assert_eq!(hs.unit, "°C");
        assert!((hs.values[0] - 40.0).abs() < 1e-9);
        for (&t, &v) in hs.times.iter().zip(&hs.values) {
            let expected = 40.0 + 6.0 * (p("Q1") + p("D1")) * (1.0 - (-t / 15.0_f64).exp());
            assert!(
                (v - expected).abs() < 1e-6,
                "T(HS) at {t} s: {v}, {expected}"
            );
        }
        let end = |s: &model::SignalSeries| *s.values.last().unwrap();
        assert!((end(q1) - end(hs) - 12.0 * p("Q1")).abs() < 1e-6);
    }

    /// The temperatures in the run start in the steady state of the loss panel; the heat sink stores
    /// far too much to move in 2 ms. A junction without heat capacity stands R·P above it with the loss P
    /// of each switching period, so its mean over the loss window (the second half) gives the loss back.
    #[test]
    fn temperatures_of_a_run_follow_the_losses() {
        let tr = run(buck_without_chip_capacity(24.0, 12.0), 2e-3);
        let losses = tr.semiconductor_losses.as_ref().unwrap();
        let steady_hs = losses.thermal_nodes.iter().find(|n| n.name == "HS");
        let steady_hs = steady_hs.unwrap().value;
        let hs = trace(&tr.thermal_traces, "T(HS)");
        assert!((hs.values[0] - steady_hs).abs() < 1e-9);
        assert!(hs.max - hs.min < 0.05, "{} to {}", hs.min, hs.max);

        for (id, r_th) in [("Q1", 12.0), ("D1", 18.0)] {
            let t = trace(&tr.thermal_traces, &format!("T({id})"));
            assert!(t.max > t.min, "the start-up current heats {id}");
            let (mut area, mut span) = (0.0, 0.0);
            for k in 1..t.times.len() {
                if t.times[k - 1] >= 1e-3 {
                    let h = t.times[k] - t.times[k - 1];
                    area += 0.5 * h * (t.values[k] + t.values[k - 1] - 2.0 * steady_hs);
                    span += h;
                }
            }
            let p = losses.devices.iter().find(|d| d.id == id).unwrap().total_w;
            let p_trace = area / span / r_th;
            // The panel has the losses at the steady temperature, the run at the present one; the
            // rest of the oscillation at the output is the same in both.
            assert!((p_trace / p - 1.0).abs() < 0.01, "{id}: {p_trace} W, {p} W");
        }
    }

    /// 10 Ω from `waveform` whose losses heat R1 with 5 K/W to an ambient of 25 °C (jouleon/jouleon#474).
    fn heating_resistor(waveform: model::SourceWaveform, device: &str) -> model::CircuitSpec {
        let part = |id: &str, a: &str, b: &str, kind| model::ComponentSpec {
            id: id.into(),
            kind,
            node_a: a.into(),
            node_b: b.into(),
            node_c: None,
            node_d: None,
        };
        use model::ComponentKind as K;
        model::CircuitSpec {
            name: "Resistor as heat source".into(),
            components: vec![
                part("V1", "IN", "GND", K::VoltageSource { waveform }),
                part("R1", "IN", "GND", K::Resistor { r: 10.0 }),
                part(
                    "DH1",
                    "BODY",
                    "TAMB",
                    K::DeviceHeat {
                        device: device.into(),
                    },
                ),
                thermal_resistor("RTH1", "BODY", "TAMB", 5.0),
                part("TA1", "TAMB", "TAMB", K::ThermalAmbient { t_amb_c: 25.0 }),
            ],
        }
    }

    /// Closed forms: P = U²/R·D for a pulse, U²/(2R) for a sine, T = 25 °C + 5 K/W·P. The run does not hold whole
    /// periods in its second half, so the mean must be taken over whole periods.
    #[test]
    fn a_resistor_heats_the_thermal_network() {
        use model::SourceWaveform as W;
        let pulse = W::Pulse {
            v_low: 0.0,
            v_high: 10.0,
            delay: 0.0,
            width: 0.4e-3,
            period: 1e-3,
        };
        let sine = W::Sine {
            offset: 0.0,
            amplitude: 10.0,
            f: 50.0,
            phase: 0.0,
        };
        // The steps of the solver do not end on the jumps of a source, and a current linear between two points then
        // replaces each jump: up to one step of 1/57 period per jump, here 0.5 % of the power.
        for (name, waveform, t_stop, p, tol) in [
            ("DC", W::Dc { value: 10.0 }, 1e-3, 10.0, 1e-9),
            ("pulse", pulse, 7e-3, 4.0, 1e-2),
            ("sine", sine, 50e-3, 5.0, 1e-3),
        ] {
            let tr = run(heating_resistor(waveform, "r1"), t_stop);
            let losses = tr.semiconductor_losses.expect(name);
            assert!(losses.coupled, "{name}");
            let r1 = &losses.devices[0];
            assert_eq!((r1.id.as_str(), r1.kind.as_str()), ("R1", "Resistor"));
            assert!((r1.total_w / p - 1.0).abs() < tol, "{name}: {}", r1.total_w);
            let t = 25.0 + 5.0 * r1.total_w;
            assert!((r1.t_j_c - t).abs() < 1e-3, "{name}: {} °C", r1.t_j_c);
            // A resistor is no semiconductor and has no junction.
            assert_eq!((losses.total_w, losses.t_j_c), (0.0, 25.0), "{name}");
            assert!(tr.thermal_error.is_none(), "{:?}", tr.thermal_error);
            assert_eq!(trace(&tr.thermal_traces, "T(BODY)").unit, "°C");
        }
    }

    /// A source whose period does not fit into the second half of the run: the mean of that half, here
    /// 10 W·(1/2 + 1/(4·ω·12.5 ms)) = 5.637 W for a sine of 50 Hz from 12.5 to 25 ms.
    #[test]
    fn a_run_shorter_than_two_source_periods() {
        let sine = model::SourceWaveform::Sine {
            offset: 0.0,
            amplitude: 10.0,
            f: 50.0,
            phase: 0.0,
        };
        let tr = run(heating_resistor(sine, "R1"), 25e-3);
        let p = tr.semiconductor_losses.unwrap().devices[0].total_w;
        let omega = 2.0 * std::f64::consts::PI * 50.0;
        let want = 10.0 * (0.5 + 1.0 / (4.0 * omega * 12.5e-3));
        assert!((p / want - 1.0).abs() < 5e-3, "{p} instead of {want} W");
    }

    /// Heating with C = 2 J/K: T(t) = 25 + 50·(1 − exp(−t/10 s)), 56.61 °C after one time constant.
    #[test]
    fn a_resistor_heats_up_over_time() {
        let mut c = heating_resistor(model::SourceWaveform::Dc { value: 10.0 }, "R1");
        let mut cap = thermal_resistor("CTH1", "BODY", "TAMB", 1.0);
        cap.kind = model::ComponentKind::ThermalCapacitor { c_th: 2.0 };
        c.components.push(cap);
        let heating = run(c, 1e-3).heating.expect("a heat capacity");
        assert!((heating.t_stop - 50.0).abs() < 1e-9);
        let body = trace(&heating.traces, "T(BODY)");
        for (&t, &v) in body.times.iter().zip(&body.values) {
            let expected = 25.0 + 50.0 * (1.0 - (-t / 10.0_f64).exp());
            assert!((v - expected).abs() < 1e-6, "{t} s: {v}, {expected}");
        }
    }

    /// Without a symbol for its heat a resistor is no heat source, and next to a semiconductor on one heat sink it
    /// adds its power there without counting as semiconductor loss.
    #[test]
    fn a_resistor_shares_the_heat_sink() {
        let without = run(buck_without_chip_capacity(24.0, 12.0), 2e-3);
        let without = without.semiconductor_losses.unwrap();
        assert!(without.devices.iter().all(|d| d.kind != "Resistor"));

        let mut c = buck_without_chip_capacity(24.0, 12.0);
        let load = (c.components.iter())
            .find(|c| matches!(c.kind, model::ComponentKind::Resistor { .. }))
            .expect("load")
            .id
            .clone();
        let mut heat = thermal_resistor("DH9", "HS", "TAMB", 1.0);
        heat.kind = model::ComponentKind::DeviceHeat {
            device: load.clone(),
        };
        c.components.push(heat);
        let with = run(c, 2e-3).semiconductor_losses.unwrap();
        let p = |id: &str| with.devices.iter().find(|d| d.id == id).unwrap().total_w;
        let hs = with.thermal_nodes.iter().find(|n| n.name == "HS").unwrap();
        let expected = 40.0 + 6.0 * (p("Q1") + p("D1") + p(&load));
        assert!(p(&load) > 1.0, "{} W", p(&load));
        assert!(
            (hs.value - expected).abs() < 0.05,
            "{} {expected}",
            hs.value
        );
        assert!((with.total_w - p("Q1") - p("D1")).abs() < 1e-12);
    }

    #[test]
    fn a_heat_symbol_needs_a_part_with_losses() {
        for (device, text) in [
            ("R7", "no semiconductor or resistor R7"),
            ("V1", "no semiconductor or resistor V1"),
            (" ", "must name a semiconductor or a resistor"),
        ] {
            let c = heating_resistor(model::SourceWaveform::Dc { value: 10.0 }, device);
            let report = sim::validate_circuit(&c);
            assert!(!report.valid);
            assert!(
                report.errors.iter().any(|e| e.contains(text)),
                "{:?}",
                report.errors
            );
        }
    }

    /// With a second path of 1 K/W from Q1 to ambient the sink sees 6 ∥ (12 + 1) K/W, so the heating lasts
    /// 5·2.5·(6·13/19) s. Q1 comes before the sink and has no heat capacity.
    #[test]
    fn heating_lasts_five_time_constants_behind_a_massless_node() {
        let mut circuit = buck_without_chip_capacity(24.0, 12.0);
        (circuit.components).push(thermal_resistor("RTH5", "Q1", "TAMB", 1.0));
        let tr = run(circuit, 1e-3);
        let heating = tr.heating.unwrap();
        assert!((heating.t_stop - 5.0 * 2.5 * 6.0 * 13.0 / 19.0).abs() < 1e-9);
        let steady = tr.thermal_nodes.iter().find(|n| n.name == "HS");
        let rise = steady.unwrap().value - 40.0;
        let end = trace(&heating.traces, "T(HS)").values.last().unwrap() - 40.0;
        assert!((end / rise - (1.0 - (-5.0_f64).exp())).abs() < 1e-6);
    }

    /// The same for a network without a circuit: A (1 K/W, no heat capacity) comes before B (5 K/W,
    /// 4 J/K), so the time chosen by itself is 5·20 s.
    #[test]
    fn automatic_time_of_a_thermal_network_behind_a_massless_node() {
        let part = |id: &str, kind, a: &str, b: &str| model::ComponentSpec {
            id: id.into(),
            kind,
            ..thermal_resistor("", a, b, 1.0)
        };
        let circuit = model::CircuitSpec {
            name: "two nodes".into(),
            components: vec![
                thermal_resistor("RTH1", "A", "TAMB", 1.0),
                thermal_resistor("RTH2", "B", "TAMB", 5.0),
                part(
                    "CTH1",
                    model::ComponentKind::ThermalCapacitor { c_th: 4.0 },
                    "B",
                    "TAMB",
                ),
                part(
                    "QH1",
                    model::ComponentKind::HeatSource { p_w: 10.0 },
                    "B",
                    "TAMB",
                ),
            ],
        };
        assert!((run(circuit, 0.0).t_stop - 100.0).abs() < 1e-9);
    }

    /// Junctions without heat capacity follow the start-up current beyond the range of the diode model:
    /// the run keeps its waveforms and says why it has no temperatures. The template has chips with a heat
    /// capacity and runs.
    #[test]
    fn a_run_without_temperatures_says_why() {
        let tr = run(buck_without_chip_capacity(48.0, 24.0), 0.8e-3);
        assert!(tr.thermal_traces.is_empty() && !tr.node_voltages.is_empty());
        assert!(tr.thermal_error.unwrap().contains("v_f0"));

        let tr = run(template("buck_thermal", 48.0, 24.0), 0.8e-3);
        assert_eq!(tr.thermal_error, None);
        assert!(trace(&tr.thermal_traces, "T(D1)").max < 100.0);
    }

    #[test]
    fn temperatures_need_a_thermal_network() {
        let tr = run(template("buck_converter", 24.0, 12.0), 1e-3);
        assert!(tr.thermal_traces.is_empty() && tr.heating.is_none());
    }

    /// The second run with temperatures keeps the controller: it starts again from its first state.
    #[test]
    fn regulated_converter_shows_duty_cycle_and_temperatures() {
        let plain = run(template("buck_regulated", 24.0, 12.0), 8e-3);
        let mut circuit = template("buck_regulated", 24.0, 12.0);
        let parts = template("buck_thermal", 24.0, 12.0).components;
        (circuit.components).extend(parts.into_iter().filter(|p| p.kind.is_thermal()));
        let hot = run(circuit, 8e-3);
        assert!(hot.control_active && !trace(&hot.thermal_traces, "T(Q1)").values.is_empty());
        let out = |tr: &model::TransientOutput| {
            *trace(&tr.node_voltages, "V(OUT)").values.last().unwrap()
        };
        assert!((out(&hot) - 12.0).abs() < 0.2 && (out(&plain) - 12.0).abs() < 0.2);
        let duty = |tr: &model::TransientOutput| trace(&tr.control_signals, "D(Q1)").values[0];
        assert!((duty(&hot) - duty(&plain)).abs() < 0.5);
    }

    /// Independent verification: closed-loop PI controller regulates a 24 V -> 12 V buck
    /// converter starting from duty=0.25 up to V(OUT) ~= 12 V and emits the D(Q1) trace.
    #[test]
    fn buck_regulated_pi_controller_tracks_reference_voltage() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "buck_regulated".into(),
            param_a: Some(24.0),
            param_b: Some(12.0),
            f_sw: Some(50_000.0),
        });
        assert!(tpl.ok);
        let req = SimulationRequest {
            circuit: tpl.circuit.unwrap(),
            analysis: AnalysisKind::Transient {
                t_stop: 8e-3,
                max_points: 500,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "buck_regulated error: {:?}", resp.error);
        let tr = resp.transient.unwrap();
        assert!(tr.control_active, "closed-loop controller must be active");
        assert!(
            !tr.control_signals.is_empty(),
            "controller must emit D(Q1) duty cycle trace"
        );
        let out = tr.node_voltages.iter().find(|s| s.target == "OUT").unwrap();
        let v_final = *out.values.last().unwrap();
        assert!(
            (v_final - 12.0).abs() < 0.8,
            "regulated V(OUT)={v_final} V should track 12 V reference"
        );
        let duty_trace = &tr.control_signals[0];
        assert_eq!(duty_trace.label, "D(Q1)");
        let d_final = *duty_trace.values.last().unwrap();
        assert!(
            d_final > 45.0 && d_final < 65.0,
            "steady-state duty {d_final}% should settle near 52-55%"
        );
    }

    /// Independent closed-form verification: DeviceHeat + FixedTemperature (cold plate at 60 C)
    /// + HeatSource (3 W) + ThermalResistor (10 K/W) satisfy T_j = 60 + 10 * (P_Q1 + 3).
    #[test]
    fn fixed_temperature_heat_source_and_device_heat_match_closed_form() {
        use crate::model::{CircuitSpec, ComponentKind, ComponentSpec, SourceWaveform};
        let circuit = CircuitSpec {
            name: "Cold Plate Thermal Check".into(),
            components: vec![
                ComponentSpec {
                    id: "V1".into(),
                    kind: ComponentKind::VoltageSource {
                        waveform: SourceWaveform::Dc { value: 20.0 },
                    },
                    node_a: "IN".into(),
                    node_b: "GND".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "Q1".into(),
                    kind: ComponentKind::Mosfet {
                        f_sw: 20_000.0,
                        duty: 0.5,
                        r_on: 0.1,
                        r_off: 1e6,
                        body_v_f0: 0.7,
                        complementary: false,
                        e_on_ref: 0.0,
                        e_off_ref: 0.0,
                    },
                    node_a: "IN".into(),
                    node_b: "OUT".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "R1".into(),
                    kind: ComponentKind::Resistor { r: 10.0 },
                    node_a: "OUT".into(),
                    node_b: "GND".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "DH1".into(),
                    kind: ComponentKind::DeviceHeat {
                        device: "Q1".into(),
                    },
                    node_a: "CASE".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "QH1".into(),
                    kind: ComponentKind::HeatSource { p_w: 3.0 },
                    node_a: "CASE".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "RTH1".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "CASE".into(),
                    node_b: "CP".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "TF1".into(),
                    kind: ComponentKind::FixedTemperature { t_c: 60.0 },
                    node_a: "CP".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
            ],
        };
        let req = SimulationRequest {
            circuit,
            analysis: AnalysisKind::Transient {
                t_stop: 1e-3,
                max_points: 400,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        };
        let resp = sim::run_simulation(&req);
        assert!(resp.ok, "thermal check error: {:?}", resp.error);
        let losses = resp.transient.unwrap().semiconductor_losses.unwrap();
        assert!(losses.coupled);
        let q1 = &losses.devices[0];
        let expected_tj = 60.0 + 10.0 * (q1.total_w + 3.0);
        assert!(
            (q1.t_j_c - expected_tj).abs() < 1e-3,
            "Q1 T_j={} vs closed form {}",
            q1.t_j_c,
            expected_tj
        );
        assert!(losses.thermal_nodes.iter().any(|n| n.name == "CASE"));
        assert!(losses
            .thermal_nodes
            .iter()
            .any(|n| n.name == "CP" && (n.value - 60.0).abs() < 1e-6));
    }

    /// Missing ground is caught cleanly without panicking.
    #[test]
    fn missing_ground_returns_validation_error() {
        let json = r#"{
            "name": "No GND",
            "components": [
                {"id":"R1","kind":{"type":"resistor","r":1000.0},"node_a":"A","node_b":"B"}
            ]
        }"#;
        let report: model::ValidationReport = serde_json::from_str(&validate_json(json)).unwrap();
        assert!(!report.valid);
        assert!(!report.has_ground);
    }

    /// Standalone pure-thermal RC network (no electrical circuit) via `jouleon-core` `heating_curve`
    /// matches closed-form `T(t) = T_amb + P * R * (1 - exp(-t / (R * C)))`.
    #[test]
    fn pure_thermal_rc_heating_curve_matches_analytical() {
        let tpl = templates::build_template(&TemplateRequest {
            template: "thermal_rc".into(),
            param_a: Some(10.0), // 10 W
            param_b: Some(5.0),  // 5 K/W (C_th = 4 J/K -> tau = 20 s)
            f_sw: None,
        });
        assert!(tpl.ok, "thermal_rc template failed: {:?}", tpl.error);
        let circuit = tpl.circuit.unwrap();

        let report = sim::validate_circuit(&circuit);
        assert!(
            report.valid,
            "pure thermal validation failed: {:?}",
            report.errors
        );

        // 1) Exact check at t = 1 * tau = 20 s: T = 25 + 50 * (1 - e^-1) = 56.6060279 °C
        let resp_tau = sim::run_simulation(&SimulationRequest {
            circuit: circuit.clone(),
            analysis: AnalysisKind::Transient {
                t_stop: 20.0,
                max_points: 400,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        });
        assert!(
            resp_tau.ok,
            "pure thermal transient failed: {:?}",
            resp_tau.error
        );
        let tr = resp_tau.transient.unwrap();
        let t_hs = tr
            .thermal_traces
            .iter()
            .find(|s| s.label == "T(HS)")
            .unwrap();
        let expected_1tau = 25.0 + 50.0 * (1.0 - (-1.0_f64).exp());
        let actual_1tau = *t_hs.values.last().unwrap();
        assert!(
            (actual_1tau - expected_1tau).abs() < 0.05,
            "T(HS, 20s) = {actual_1tau} vs closed form {expected_1tau}"
        );

        // 2) Auto stop time (t_stop = 0.0) picks 5 * time_constant_sum() = 100 s
        let resp_auto = sim::run_simulation(&SimulationRequest {
            circuit,
            analysis: AnalysisKind::Transient {
                t_stop: 0.0,
                max_points: 400,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        });
        assert!(resp_auto.ok);
        let tr_auto = resp_auto.transient.unwrap();
        assert!((tr_auto.t_stop - 100.0).abs() < 1e-6);
        let final_hs = tr_auto
            .thermal_nodes
            .iter()
            .find(|n| n.name == "HS")
            .unwrap()
            .value;
        let expected_5tau = 25.0 + 50.0 * (1.0 - (-5.0_f64).exp());
        assert!((final_hs - expected_5tau).abs() < 0.05);
    }

    /// 2-pin HeatSource between two free thermal nodes pumps +P into node_a and -P from node_b.
    #[test]
    fn two_pin_heat_source_pumps_heat_between_nodes() {
        let circuit = CircuitSpec {
            name: "Heat Pump".into(),
            components: vec![
                ComponentSpec {
                    id: "QH1".into(),
                    kind: ComponentKind::HeatSource { p_w: 5.0 },
                    node_a: "HOT".into(),
                    node_b: "COLD".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "RTH1".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "HOT".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "RTH2".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "COLD".into(),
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
        let resp = sim::run_simulation(&SimulationRequest {
            circuit,
            analysis: AnalysisKind::Dc,
        });
        assert!(resp.ok, "heat pump DC failed: {:?}", resp.error);
        let nodes = &resp.dc.unwrap().thermal_nodes;
        let t_hot = nodes.iter().find(|n| n.name == "HOT").unwrap().value;
        let t_cold = nodes.iter().find(|n| n.name == "COLD").unwrap().value;
        assert!(
            (t_hot - 75.0).abs() < 1e-6,
            "HOT expected 75 °C, got {t_hot}"
        );
        assert!(
            (t_cold - (-25.0)).abs() < 1e-6,
            "COLD expected -25 °C, got {t_cold}"
        );
    }

    /// 2-pin ThermalCapacitor works with reversed pins (`TAMB -> HS`) and refuses two free nodes.
    #[test]
    fn two_pin_thermal_capacitor_pin_rules() {
        let valid_reversed = CircuitSpec {
            name: "Reversed CTH".into(),
            components: vec![
                ComponentSpec {
                    id: "QH1".into(),
                    kind: ComponentKind::HeatSource { p_w: 5.0 },
                    node_a: "HS".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "RTH1".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "HS".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "CTH1".into(),
                    kind: ComponentKind::ThermalCapacitor { c_th: 2.0 },
                    node_a: "TAMB".into(),
                    node_b: "HS".into(),
                    node_c: None,
                    node_d: None,
                },
            ],
        };
        assert!(sim::validate_circuit(&valid_reversed).valid);

        let invalid_floating = CircuitSpec {
            name: "Floating CTH".into(),
            components: vec![
                ComponentSpec {
                    id: "RTH1".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "N1".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "RTH2".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "N2".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "CTH1".into(),
                    kind: ComponentKind::ThermalCapacitor { c_th: 2.0 },
                    node_a: "N1".into(),
                    node_b: "N2".into(),
                    node_c: None,
                    node_d: None,
                },
            ],
        };
        let report = sim::validate_circuit(&invalid_floating);
        assert!(!report.valid);
    }

    /// Temperatures below absolute zero (-273.15 °C) are refused cleanly.
    #[test]
    fn thermal_network_refuses_below_absolute_zero() {
        let circuit = CircuitSpec {
            name: "Sub-Kelvin".into(),
            components: vec![
                ComponentSpec {
                    id: "QH1".into(),
                    kind: ComponentKind::HeatSource { p_w: -40.0 },
                    node_a: "COLD".into(),
                    node_b: "TAMB".into(),
                    node_c: None,
                    node_d: None,
                },
                ComponentSpec {
                    id: "RTH1".into(),
                    kind: ComponentKind::ThermalResistor { r_th: 10.0 },
                    node_a: "COLD".into(),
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
        let resp = sim::run_simulation(&SimulationRequest {
            circuit,
            analysis: AnalysisKind::Dc,
        });
        assert!(!resp.ok, "temperatures below -273.15 °C must be refused");
    }

    fn part(id: &str, kind: ComponentKind, a: &str, b: &str) -> ComponentSpec {
        ComponentSpec {
            id: id.into(),
            kind,
            node_a: a.into(),
            node_b: b.into(),
            node_c: None,
            node_d: None,
        }
    }

    fn slices<'a>(resp: &'a model::SimulationResponse, id: &str) -> &'a [f64] {
        &resp
            .component_currents
            .iter()
            .find(|c| c.id == id)
            .unwrap_or_else(|| panic!("no current of {id}"))
            .slices_a
    }

    /// Divider of 1 kΩ and 2 kΩ at 6 V: 2 mA through both resistors by Ohm's law, and the same
    /// current back through the source from its minus to its plus pin.
    #[test]
    fn dc_component_currents_match_ohms_law() {
        let resp = sim::run_simulation(&SimulationRequest {
            circuit: model::CircuitSpec {
                name: "divider".into(),
                components: vec![
                    part(
                        "V1",
                        ComponentKind::VoltageSource {
                            waveform: model::SourceWaveform::Dc { value: 6.0 },
                        },
                        "IN",
                        "GND",
                    ),
                    part("R1", ComponentKind::Resistor { r: 1e3 }, "IN", "OUT"),
                    part("R2", ComponentKind::Resistor { r: 2e3 }, "GND", "OUT"),
                ],
            },
            analysis: AnalysisKind::Dc,
        });
        assert!(resp.ok, "{:?}", resp.error);
        // R2 is drawn from ground to OUT, so its current counts negative.
        for (id, expected) in [("V1", -2e-3), ("R1", 2e-3), ("R2", -2e-3)] {
            let i = slices(&resp, id);
            assert_eq!(i.len(), 1);
            assert!((i[0] - expected).abs() < 1e-8, "{id}: {} A", i[0]);
        }
    }

    /// The mean of each slice is the charge in it over its length. For an RC step the charge is
    /// C·V·(exp(−t₀/RC) − exp(−t₁/RC)).
    #[test]
    fn rc_slice_currents_match_the_charge_of_the_capacitor() {
        let (r, c, v): (f64, f64, f64) = (1e3, 1e-6, 5.0);
        let (tau, t_stop) = (r * c, 3.0 * r * c);
        let resp = sim::run_simulation(&SimulationRequest {
            circuit: model::CircuitSpec {
                name: "rc".into(),
                components: vec![
                    part(
                        "V1",
                        ComponentKind::VoltageSource {
                            waveform: model::SourceWaveform::Dc { value: v },
                        },
                        "IN",
                        "GND",
                    ),
                    part("R1", ComponentKind::Resistor { r }, "IN", "OUT"),
                    part("C1", ComponentKind::Capacitor { c, v0: 0.0 }, "OUT", "GND"),
                ],
            },
            analysis: AnalysisKind::Transient {
                t_stop,
                max_points: 600,
                use_dc_initial: false,
                t_j_c: 25.0,
            },
        });
        assert!(resp.ok, "{:?}", resp.error);
        let i = slices(&resp, "C1");
        let width = t_stop / i.len() as f64;
        for (k, &mean) in i.iter().enumerate() {
            let t0 = k as f64 * width;
            let charge = c * v * ((-t0 / tau).exp() - (-(t0 + width) / tau).exp());
            let expected = charge / width;
            assert!(
                (mean - expected).abs() < 1e-3 * v / r,
                "slice {k}: {mean} A, expected {expected} A"
            );
        }
    }

    /// Kirchhoff's current law at every net of the switching and op-amp templates, with the body
    /// diode counted in its MOSFET: what the components carry to a net leaves it again.
    #[test]
    fn component_currents_balance_at_every_net() {
        for name in ["buck", "buck_regulated", "rectifier", "opamp", "rc_lowpass"] {
            let tpl = templates::build_template(&TemplateRequest {
                template: name.into(),
                param_a: None,
                param_b: None,
                f_sw: None,
            });
            assert!(tpl.ok, "{name}: {:?}", tpl.error);
            let circuit = tpl.circuit.unwrap();
            let resp = sim::run_simulation(&SimulationRequest {
                circuit: circuit.clone(),
                analysis: AnalysisKind::Transient {
                    t_stop: 2e-3,
                    max_points: 600,
                    use_dc_initial: false,
                    t_j_c: 25.0,
                },
            });
            assert!(resp.ok, "{name}: {:?}", resp.error);
            let mut nets: std::collections::BTreeMap<String, Vec<f64>> = Default::default();
            let mut largest = 0.0_f64;
            for comp in circuit
                .components
                .iter()
                .filter(|c| !c.kind.is_non_electrical())
            {
                let i = slices(&resp, &comp.id);
                assert_eq!(i.len(), 96);
                for (net, sign) in [(&comp.node_a, -1.0), (&comp.node_b, 1.0)] {
                    let sum = nets
                        .entry(net.clone())
                        .or_insert_with(|| vec![0.0; i.len()]);
                    for (s, x) in sum.iter_mut().zip(i) {
                        *s += sign * x;
                        largest = largest.max(x.abs());
                    }
                }
            }
            assert!(largest > 1e-6, "{name}: no current at all");
            for (net, sum) in nets {
                for s in sum {
                    assert!(
                        s.abs() < 1e-6 * largest,
                        "{name}, {net}: {s} A of {largest} A"
                    );
                }
            }
        }
    }
}
