package org.jouleon.android

import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.SimulationRequest
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.bridge.TemplateRequest
import org.jouleon.android.layout.CustomPinPlacement
import org.jouleon.android.layout.CustomWire
import org.jouleon.android.layout.FlowSegment
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.layout.WireFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** The dots on the wires: direction and share of the current, checked against Kirchhoff's current law. */
class WireFlowTest {
    private fun p(x: Int, y: Int) = GridPoint(x.toFloat(), y.toFloat())

    /** V1 on the left feeds R1 and R2 in parallel, with one wire on top and one on the ground side. */
    private val circuit = CircuitSpec(
        "t",
        listOf(
            ComponentSpec("V1", ComponentKind.VoltageSource(SourceWaveform.Dc(6.0)), "IN", "GND"),
            ComponentSpec("R1", ComponentKind.Resistor(3e3), "IN", "GND"),
            ComponentSpec("R2", ComponentKind.Resistor(6e3), "GND", "IN"),
        ),
    )
    private val scene = SchematicLayout.layout(
        circuit,
        mapOf(
            "V1" to CustomPinPlacement(p(80, 80), p(80, 200)),
            "R1" to CustomPinPlacement(p(200, 80), p(200, 200)),
            "R2" to CustomPinPlacement(p(320, 200), p(320, 80)),
        ),
        listOf(CustomWire("IN", p(80, 80), p(320, 80)), CustomWire("GND", p(320, 200), p(80, 200))),
    )

    /** Relative current to the right (positive) in the wire at ([x], [y]). */
    private fun WireFlow.toTheRight(x: Int, y: Int): Float {
        val s = segments.single { s ->
            s.start.y == y.toFloat() && s.end.y == y.toFloat() && x.toFloat() in minOf(s.start.x, s.end.x)..maxOf(s.start.x, s.end.x)
        }
        return if (s.end.x > s.start.x) s.speed[0] else -s.speed[0]
    }

    @Test
    fun aBranchedWireCarriesTheSumOfItsParts() {
        // 2 mA through R1 and 1 mA through R2 (drawn from GND to IN), 3 mA back through V1.
        val flow = WireFlow.of(scene, mapOf("V1" to listOf(-3e-3), "R1" to listOf(2e-3), "R2" to listOf(-1e-3)))
        assertEquals(3e-3, flow.iRef, 1e-12)
        assertEquals(1f, flow.toTheRight(140, 80), 1e-5f)
        assertEquals(1f / 3f, flow.toTheRight(260, 80), 1e-5f)
        assertEquals(-1f / 3f, flow.toTheRight(260, 200), 1e-5f)
        assertEquals(-1f, flow.toTheRight(140, 200), 1e-5f)
        // The dots also run on the leads, from the pin down into R1.
        val lead = flow.segments.single { s -> listOf(s.start, s.end).any { it == p(200, 110) } }
        assertEquals(2f / 3f, if (lead.end == p(200, 110)) lead.speed[0] else -lead.speed[0], 1e-5f)
    }

    @Test
    fun withoutCurrentOrWithAnUnknownPartThereAreNoDots() {
        assertTrue(WireFlow.of(scene, emptyMap()).segments.isEmpty())
        val leakage = mapOf("V1" to listOf(-3e-9), "R1" to listOf(2e-9), "R2" to listOf(-1e-9))
        assertTrue(WireFlow.of(scene, leakage).segments.isEmpty())
        // R2 was just placed and is not in the result yet.
        assertTrue(WireFlow.of(scene, mapOf("V1" to listOf(-3e-3), "R1" to listOf(2e-3))).segments.isEmpty())
    }

    /** In the drawing of every template, all current that arrives at a point leaves it again. */
    @Test
    fun currentsOfEveryTemplateBalanceOnTheDrawing() {
        val names = listOf(
            "rc_lowpass", "rc_highpass", "rlc", "bandpass", "divider", "rectifier",
            "opamp", "buck", "buck_thermal", "buck_regulated",
        )
        for (name in names) {
            val circuit = requireNotNull(JouleonNative.buildTemplate(TemplateRequest(name)).circuit) { name }
            val result = JouleonNative.simulate(SimulationRequest(circuit, AnalysisKind.Transient(tStop = 2e-3)))
            assertTrue("$name: ${result.error}", result.ok)
            val currents = result.componentCurrents.associate { it.id to it.slicesA }
            val scene = SchematicLayout.layout(circuit)
            val flow = WireFlow.of(scene, currents)
            assertTrue("$name has dots", flow.segments.isNotEmpty())

            val parts = scene.components.filterNot { it.spec.kind.isNonElectrical() }
            val symbols = scene.badges.map { it.position }
            val points = flow.segments.flatMap { listOf(it.start, it.end) }.distinct()
            for (point in points) {
                fun near(q: GridPoint) = hypot(q.x - point.x, q.y - point.y) < 2.6f
                val isLeadEnd = parts.any { c ->
                    listOf(c.pinA, c.pinB).none(::near) && hypot(c.center.x - point.x, c.center.y - point.y) < 30.1f
                }
                // A net drawn in several pieces goes on at its name or ground symbol.
                if (isLeadEnd || symbols.any(::near)) continue
                val around = flow.segments.filter { near(it.start) != near(it.end) }
                if (around.any { s -> s.speed.any { abs(it) >= WireFlow.MAX_SPEED } }) continue
                for (k in 0 until flow.slices) {
                    val sum = around.sumOf { s: FlowSegment -> (if (near(s.end)) s.speed[k] else -s.speed[k]).toDouble() }
                    assertEquals("$name at $point, slice $k", 0.0, sum, 1e-3)
                }
            }
            // What the result says about a part is what runs on its lead.
            for (c in parts) {
                val i = currents.getValue(c.spec.id)
                val k = i.indices.maxBy { abs(i[it]) }
                if (abs(i[k]) < WireFlow.I_MIN) continue
                val lead = flow.segments.filter { s ->
                    hypot(s.start.x - c.center.x, s.start.y - c.center.y) < 30.1f && hypot(s.end.x - c.pinA.x, s.end.y - c.pinA.y) < 2.6f
                }
                val expected = (-i[k] / flow.iRef).toFloat().coerceIn(-WireFlow.MAX_SPEED, WireFlow.MAX_SPEED)
                assertTrue("$name ${c.spec.id}", lead.any { abs(it.speed[k] - expected) < 1e-3f })
            }
        }
    }
}
