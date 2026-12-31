package org.jouleon.android

import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.SimulationRequest
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.layout.CustomPinPlacement
import org.jouleon.android.layout.CustomWire
import org.jouleon.android.layout.DrawTool
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.layout.TouchSchematicEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Unit & end-to-end JNI tests verifying finger-drawn schematics built purely through
 * [TouchSchematicEngine] produce valid netlists that simulate accurately in `jouleon-core`.
 */
class TouchSchematicEngineTest {

    @Test
    fun snapToGridAndNormalizeSpanHandlesTapAndDrag() {
        val snappedDown = TouchSchematicEngine.snapToGrid(GridPoint(58f, 102f))
        assertEquals(40f, snappedDown.x, 1e-4f)
        assertEquals(120f, snappedDown.y, 1e-4f)

        val snappedUp = TouchSchematicEngine.snapToGrid(GridPoint(62f, 98f))
        assertEquals(80f, snappedUp.x, 1e-4f)
        assertEquals(80f, snappedUp.y, 1e-4f)

        // Single tap expands into a standard 120-unit horizontal or vertical span
        val (hA, hB) = TouchSchematicEngine.normalizeComponentSpan(
            GridPoint(200f, 160f),
            GridPoint(205f, 162f),
            preferVertical = false,
        )
        assertEquals(hA.y, hB.y, 1e-4f)
        assertEquals(TouchSchematicEngine.DEFAULT_SPAN, abs(hB.x - hA.x), 1e-4f)

        val (vA, vB) = TouchSchematicEngine.normalizeComponentSpan(
            GridPoint(200f, 160f),
            GridPoint(200f, 160f),
            preferVertical = true,
        )
        assertEquals(vA.x, vB.x, 1e-4f)
        assertEquals(TouchSchematicEngine.DEFAULT_SPAN, abs(vB.y - vA.y), 1e-4f)
    }

    @Test
    fun rotateComponentTurnsHorizontalIntoVertical() {
        val initial = mapOf(
            "R1" to CustomPinPlacement(GridPoint(160f, 120f), GridPoint(280f, 120f)),
        )
        val rotated = TouchSchematicEngine.rotateComponent(initial, "R1")
        val p = requireNotNull(rotated["R1"])
        assertEquals("Rotated pins must share X coordinate", p.pinA.x, p.pinB.x, 1e-4f)
        assertTrue("Rotated vertical span must be preserved", abs(p.pinB.y - p.pinA.y) >= 80f)
    }

    @Test
    fun fingerDrawnVoltageDividerSimulatesThroughJouleonCore() {
        var circuit = CircuitSpec("Empty Circuit", emptyList())
        var placements = emptyMap<String, CustomPinPlacement>()
        var wires = emptyList<CustomWire>()

        fun currentScene() = SchematicLayout.layout(circuit, placements, wires)

        // 1. Place V1 vertically at x=80, y=120..240 (nodeA=IN, nodeB=GND)
        val rV = TouchSchematicEngine.placeComponent(
            circuit = circuit,
            scene = currentScene(),
            placements = placements,
            wires = wires,
            tool = DrawTool.VOLTAGE_SOURCE,
            rawStart = GridPoint(80f, 120f),
            rawEnd = GridPoint(80f, 240f),
        )
        // Switch V1 from default Step(0->12V) to DC 12V for DC operating point check
        circuit = rV.circuit.copy(
            components = rV.circuit.components.map {
                if (it.id == "V1") it.copy(kind = ComponentKind.VoltageSource(SourceWaveform.Dc(12.0))) else it
            },
        )
        placements = rV.placements
        wires = rV.wires

        // 2. Place R1 (1 kOhm) horizontally from (160, 120) to (280, 120) — initially unconnected to V1
        val rR1 = TouchSchematicEngine.placeComponent(
            circuit = circuit,
            scene = currentScene(),
            placements = placements,
            wires = wires,
            tool = DrawTool.RESISTOR,
            rawStart = GridPoint(160f, 120f),
            rawEnd = GridPoint(280f, 120f),
        )
        circuit = rR1.circuit
        placements = rR1.placements
        wires = rR1.wires

        // 3. Connect V1.pinA (80, 120) to R1.pinA (160, 120) with a finger wire -> merges nets to IN
        val rWire = TouchSchematicEngine.connectWire(
            circuit = circuit,
            scene = currentScene(),
            placements = placements,
            wires = wires,
            rawStart = GridPoint(80f, 120f),
            rawEnd = GridPoint(160f, 120f),
        )
        circuit = rWire.circuit
        placements = rWire.placements
        wires = rWire.wires
        assertTrue("Wire must be stored in customWires", wires.isNotEmpty())
        assertEquals("R1.nodeA must merge with V1.nodeA (IN)", "IN", circuit.components.first { it.id == "R1" }.nodeA)

        // 4. Place R2 (1 kOhm) vertically starting directly on R1.pinB (280, 120) down to (280, 240)
        val rR2 = TouchSchematicEngine.placeComponent(
            circuit = circuit,
            scene = currentScene(),
            placements = placements,
            wires = wires,
            tool = DrawTool.RESISTOR,
            rawStart = GridPoint(280f, 120f),
            rawEnd = GridPoint(280f, 240f),
        )
        circuit = rR2.circuit
        placements = rR2.placements
        wires = rR2.wires

        // 5. Tap GND tool onto R2.pinB (280, 240)
        val rGnd = TouchSchematicEngine.attachGround(
            circuit = circuit,
            scene = currentScene(),
            placements = placements,
            wires = wires,
            rawPt = GridPoint(280f, 240f),
        )
        circuit = rGnd.circuit
        placements = rGnd.placements
        wires = rGnd.wires
        assertEquals("R2.nodeB must become GND", "GND", circuit.components.first { it.id == "R2" }.nodeB)

        // Verify layout renders custom sheet cleanly
        val scene = currentScene()
        assertEquals(3, scene.components.size)
        assertTrue(scene.wires.isNotEmpty())
        assertTrue(scene.badges.any { it.isGround })

        // Verify real jouleon-core DC operating point: 12 V across equal 1 kOhm / 1 kOhm divider = 6.0 V
        assertTrue("Host JNI library must be loaded", JouleonNative.isLoaded)
        val sim = JouleonNative.simulate(SimulationRequest(circuit, AnalysisKind.Dc))
        assertTrue("Finger-drawn circuit simulation failed: ${sim.error}", sim.ok)
        val outNet = circuit.components.first { it.id == "R1" }.nodeB
        val vOut = sim.dc!!.nodeVoltages.first { it.name == outNet }.value
        assertEquals(6.0, vOut, 1e-4)
    }
}
