package org.jouleon.android

import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.SimulationRequest
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.bridge.TemplateRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end JNI integration tests exercising the exact Kotlin <-> Rust `jouleon-core` JSON
 * serialization contract across all templates and analysis modes (DC, Transient, AC).
 */
class JouleonJniIntegrationTest {

    @Test
    fun nativeLibraryLoadsAndReportsVersion() {
        assertTrue(
            "Host libjouleon_android_core.so must load in unit tests (run cargo build first)",
            JouleonNative.isLoaded,
        )
        assertTrue(JouleonNative.version().contains("jouleon-core"))
    }

    @Test
    fun allTemplatesRoundTripAndSimulateThroughRealJni() {
        val templates = listOf(
            TemplateRequest("rc_lowpass", paramA = 1_000.0),
            TemplateRequest("rc_highpass", paramA = 1_000.0),
            TemplateRequest("rlc_step", paramA = 5_000.0),
            TemplateRequest("rlc_bandpass", paramA = 10_000.0),
            TemplateRequest("buck_converter", paramA = 24.0, paramB = 12.0, fSw = 50_000.0),
            TemplateRequest("buck_thermal", paramA = 24.0, paramB = 12.0, fSw = 50_000.0),
            TemplateRequest("half_wave_rectifier", paramA = 50.0),
            TemplateRequest("voltage_divider", paramA = 12.0, paramB = 0.25),
            TemplateRequest("inverting_opamp", paramA = 5.0),
        )

        for (req in templates) {
            val tpl = JouleonNative.buildTemplate(req)
            assertTrue("Template ${req.template} failed: ${tpl.error}", tpl.ok)
            val circuit = requireNotNull(tpl.circuit)

            val report = JouleonNative.validate(circuit)
            assertTrue("Validation failed for ${req.template}: ${report.errors}", report.valid)

            val analysis = when (tpl.suggestedMode) {
                "ac" -> AnalysisKind.Ac()
                "dc" -> AnalysisKind.Dc
                else -> AnalysisKind.Transient(tStop = tpl.suggestedTStop ?: 1e-3)
            }
            val sim = JouleonNative.simulate(SimulationRequest(circuit, analysis))
            assertTrue("Simulation failed for ${req.template}: ${sim.error}", sim.ok)
        }
    }

    @Test
    fun rcLowPassAcAndTransientMatchPhysicsOverJni() {
        val tpl = JouleonNative.buildTemplate(TemplateRequest("rc_lowpass", paramA = 1_000.0))
        val circuit = requireNotNull(tpl.circuit)

        val tr = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Transient(tStop = 1e-3)),
        )
        assertTrue(tr.ok)
        val vOut = tr.transient!!.nodeVoltages.first { it.target == "OUT" }
        assertTrue("RC step output should approach 5V, got ${vOut.max}", vOut.max > 4.9)

        val ac = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Ac(fStart = 10.0, fStop = 100_000.0, points = 201)),
        )
        assertTrue(ac.ok)
        val bode = ac.ac!!.nodeBode.first { it.target == "OUT" }
        assertNotNull(bode.fMinus3DbHz)
        assertEquals(1_000.0, bode.fMinus3DbHz!!, 25.0)
    }

    @Test
    fun buckSemiconductorLossesRoundTripOverJni() {
        val tpl = JouleonNative.buildTemplate(
            TemplateRequest("buck_converter", paramA = 24.0, paramB = 12.0, fSw = 50_000.0),
        )
        val circuit = requireNotNull(tpl.circuit)

        val sim25 = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Transient(tStop = 2e-3, tJC = 25.0)),
        )
        assertTrue(sim25.ok)
        val losses25 = requireNotNull(sim25.transient?.semiconductorLosses)
        assertEquals(2, losses25.devices.size)
        val q1At25 = losses25.devices.first { it.id == "Q1" }
        assertTrue("Q1 total loss must be positive", q1At25.totalW > 0.0)
        assertTrue("Q1 switching loss must be positive", q1At25.switchingW > 0.0)

        val sim125 = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Transient(tStop = 2e-3, tJC = 125.0)),
        )
        val q1At125 = sim125.transient!!.semiconductorLosses!!.devices.first { it.id == "Q1" }
        assertTrue("Q1 conduction loss rises at 125C", q1At125.conductionW > q1At25.conductionW)
    }

    @Test
    fun buckThermalCoupledTemperaturesRoundTripOverJni() {
        val tpl = JouleonNative.buildTemplate(
            TemplateRequest("buck_thermal", paramA = 24.0, paramB = 12.0, fSw = 50_000.0),
        )
        assertTrue("buck_thermal template failed: ${tpl.error}", tpl.ok)
        val circuit = requireNotNull(tpl.circuit)

        val sim = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Transient(tStop = 2e-3)),
        )
        assertTrue("buck_thermal sim failed: ${sim.error}", sim.ok)
        val losses = requireNotNull(sim.transient?.semiconductorLosses)
        assertTrue("buck_thermal must use coupled electro-thermal solver", losses.coupled)
        assertEquals(40.0, requireNotNull(losses.tAmbientC), 1e-6)
        val q1 = losses.devices.first { it.id == "Q1" }
        val d1 = losses.devices.first { it.id == "D1" }
        assertNotNull("Q1 must report solved T_j", q1.tJC)
        assertNotNull("D1 must report solved T_j", d1.tJC)
        assertTrue("Q1 T_j (${q1.tJC}) must exceed ambient 40 C", q1.tJC > 40.0)
        assertTrue("D1 T_j (${d1.tJC}) must exceed ambient 40 C", d1.tJC > 40.0)
        assertTrue("HS node temperature must be reported", losses.thermalNodes.any { it.name == "HS" && it.value > 40.0 })

        val tr = requireNotNull(sim.transient)
        assertEquals(setOf("T(Q1)", "T(D1)", "T(HS)"), tr.thermalTraces.map { it.label }.toSet())
        assertTrue("Volts and temperatures in one run", tr.nodeVoltages.isNotEmpty())
        val heating = requireNotNull(tr.heatingOnly())
        assertTrue("Heating has its own, longer time", heating.tStop > 1.0 && heating.nodeVoltages.isEmpty())
        val hs = heating.thermalTraces.first { it.label == "T(HS)" }
        assertEquals("Heating starts at ambient", 40.0, hs.values.first(), 1e-6)
    }

    /** 10 V at 10 Ω are 10 W, over 5 K/W to 25 °C: 75 °C (jouleon/jouleon#474). */
    @Test
    fun resistorHeatsTheThermalNetworkOverJni() {
        fun circuit(device: String) = CircuitSpec(
            name = "Resistor as heat source",
            components = listOf(
                ComponentSpec("V1", ComponentKind.VoltageSource(SourceWaveform.Dc(10.0)), "IN", "GND"),
                ComponentSpec("R1", ComponentKind.Resistor(10.0), "IN", "GND"),
                ComponentSpec("DH1", ComponentKind.DeviceHeat(device), "BODY", "TAMB"),
                ComponentSpec("RTH1", ComponentKind.ThermalResistor(5.0), "BODY", "TAMB"),
                ComponentSpec("CTH1", ComponentKind.ThermalCapacitor(2.0), "BODY", "TAMB"),
                ComponentSpec("TA1", ComponentKind.ThermalAmbient(25.0), "TAMB", "TAMB"),
            ),
        )
        assertEquals("R1", circuit("R1").firstHeatingDevice())
        val sim = JouleonNative.simulate(SimulationRequest(circuit("R1"), AnalysisKind.Transient(tStop = 1e-3)))
        assertTrue("simulation failed: ${sim.error}", sim.ok)
        val tr = requireNotNull(sim.transient)
        val losses = requireNotNull(tr.semiconductorLosses)
        val r1 = losses.devices.single()
        assertTrue(r1.isResistor)
        assertEquals(10.0, r1.totalW, 1e-6)
        assertEquals(75.0, r1.tJC, 1e-4)
        assertEquals("no semiconductor loss", 0.0, losses.totalW, 0.0)
        assertEquals(listOf("T(BODY)"), tr.thermalTraces.map { it.label })
        assertEquals(listOf("T(BODY)"), requireNotNull(tr.heating).traces.map { it.label })

        val wrong = JouleonNative.simulate(SimulationRequest(circuit("R7"), AnalysisKind.Transient(tStop = 1e-3)))
        assertTrue("${wrong.error}", !wrong.ok && wrong.error.orEmpty().contains("no semiconductor or resistor R7"))
    }

    @Test
    fun buckRegulatedPiControllerRoundTripOverJni() {
        val tpl = JouleonNative.buildTemplate(
            TemplateRequest("buck_regulated", paramA = 24.0, paramB = 12.0, fSw = 50_000.0),
        )
        assertTrue("buck_regulated template failed: ${tpl.error}", tpl.ok)
        val circuit = requireNotNull(tpl.circuit)

        val sim = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Transient(tStop = 8e-3)),
        )
        assertTrue("buck_regulated sim failed: ${sim.error}", sim.ok)
        val tr = requireNotNull(sim.transient)
        assertTrue("closed-loop controller must be active", tr.controlActive)
        assertTrue("controller must emit D(Q1) trace", tr.controlSignals.any { it.label == "D(Q1)" })
        val vOut = tr.nodeVoltages.first { it.target == "OUT" }.values.last()
        assertEquals(12.0, vOut, 0.8)
    }

    @Test
    fun thermalRcStandaloneHeatingCurveOverJni() {
        val tpl = JouleonNative.buildTemplate(
            TemplateRequest("thermal_rc", paramA = 10.0, paramB = 5.0),
        )
        assertTrue("thermal_rc template failed: ${tpl.error}", tpl.ok)
        val circuit = requireNotNull(tpl.circuit)

        val report = JouleonNative.validate(circuit)
        assertTrue("standalone thermal network must validate without electrical GND: ${report.errors}", report.valid)

        val sim = JouleonNative.simulate(
            SimulationRequest(circuit, AnalysisKind.Transient(tStop = 20.0)),
        )
        assertTrue("standalone thermal transient failed: ${sim.error}", sim.ok)
        val tr = requireNotNull(sim.transient)
        val trace = tr.thermalTraces.first { it.label == "T(HS)" }
        assertEquals("°C", trace.unit)
        val expected1Tau = 25.0 + 50.0 * (1.0 - kotlin.math.exp(-1.0))
        assertEquals(expected1Tau, trace.values.last(), 0.1)
    }
}
