package org.jouleon.android

import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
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
        val circuit = CircuitSpec("t", listOf(ComponentSpec("R1", ComponentKind.Resistor(1e3), "IN", "OUT")))
        val scene = SchematicLayout.layout(circuit, initial, emptyList())
        val rotated = TouchSchematicEngine.rotateComponent(circuit, scene, initial, emptyList(), "R1")
        val p = requireNotNull(rotated.placements["R1"])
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

    @Test
    fun moveComponentSnapsToGridReroutesWiresAndAutoMergesTouchingPin() {
        var circuit = CircuitSpec("Empty Circuit", emptyList())
        var placements = emptyMap<String, CustomPinPlacement>()
        var wires = emptyList<CustomWire>()
        fun scene() = SchematicLayout.layout(circuit, placements, wires)

        // 1. Place V1 at (80, 120)..(80, 240) and set to DC 12 V
        val rV = TouchSchematicEngine.placeComponent(
            circuit, scene(), placements, wires,
            DrawTool.VOLTAGE_SOURCE, GridPoint(80f, 120f), GridPoint(80f, 240f),
        )
        circuit = rV.circuit.copy(
            components = rV.circuit.components.map {
                if (it.id == "V1") it.copy(kind = ComponentKind.VoltageSource(SourceWaveform.Dc(12.0))) else it
            },
        )
        placements = rV.placements
        wires = rV.wires

        // 2. Place R1 at (200, 120)..(320, 120) and wire V1.pinA -> R1.pinA
        val rR1 = TouchSchematicEngine.placeComponent(
            circuit, scene(), placements, wires,
            DrawTool.RESISTOR, GridPoint(200f, 120f), GridPoint(320f, 120f),
        )
        circuit = rR1.circuit; placements = rR1.placements; wires = rR1.wires

        val rW = TouchSchematicEngine.connectWire(
            circuit, scene(), placements, wires,
            GridPoint(80f, 120f), GridPoint(200f, 120f),
        )
        circuit = rW.circuit; placements = rW.placements; wires = rW.wires

        // 3. Move R1 by raw delta (+38, +82) -> snaps to (+40, +80) -> (240, 200)..(360, 200)
        val rMove = TouchSchematicEngine.moveComponent(
            circuit, scene(), placements, wires, "R1", GridPoint(38f, 82f),
        )
        circuit = rMove.circuit; placements = rMove.placements; wires = rMove.wires
        val movedR1 = requireNotNull(placements["R1"])
        assertEquals(240f, movedR1.pinA.x, 1e-4f)
        assertEquals(200f, movedR1.pinA.y, 1e-4f)
        assertEquals(360f, movedR1.pinB.x, 1e-4f)
        assertEquals(200f, movedR1.pinB.y, 1e-4f)
        // Attached wire must now reach the moved pinA (240, 200) orthogonally (L-route => 2 segments)
        assertTrue(
            "Rubber-banded wire must stay attached to moved pinA (240, 200)",
            wires.any {
                (abs(it.end.x - 240f) < 1f && abs(it.end.y - 200f) < 1f) ||
                    (abs(it.start.x - 240f) < 1f && abs(it.start.y - 200f) < 1f)
            },
        )

        // 4. Place R2 detached at (440, 200)..(440, 320), ground its bottom pin, then slide R2 left by -80 onto R1.pinB (360, 200)
        val rR2 = TouchSchematicEngine.placeComponent(
            circuit, scene(), placements, wires,
            DrawTool.RESISTOR, GridPoint(440f, 200f), GridPoint(440f, 320f),
        )
        circuit = rR2.circuit; placements = rR2.placements; wires = rR2.wires
        val rGnd = TouchSchematicEngine.attachGround(
            circuit, scene(), placements, wires, GridPoint(440f, 320f),
        )
        circuit = rGnd.circuit; placements = rGnd.placements; wires = rGnd.wires

        // Before sliding, R2.nodeA != R1.nodeB
        assertTrue(circuit.components.first { it.id == "R2" }.nodeA != circuit.components.first { it.id == "R1" }.nodeB)

        val rSnapMove = TouchSchematicEngine.moveComponent(
            circuit, scene(), placements, wires, "R2", GridPoint(-80f, 0f),
        )
        circuit = rSnapMove.circuit; placements = rSnapMove.placements; wires = rSnapMove.wires
        assertEquals(
            "Sliding R2.pinA directly onto R1.pinB must magnetically merge their nets",
            circuit.components.first { it.id == "R1" }.nodeB,
            circuit.components.first { it.id == "R2" }.nodeA,
        )

        // Simulate through real jouleon-core to verify moved & merged circuit gives 6.0 V
        assertTrue(JouleonNative.isLoaded)
        val sim = JouleonNative.simulate(SimulationRequest(circuit, AnalysisKind.Dc))
        assertTrue("Moved circuit simulation failed: ${sim.error}", sim.ok)
        val outNet = circuit.components.first { it.id == "R1" }.nodeB
        assertEquals(6.0, sim.dc!!.nodeVoltages.first { it.name == outNet }.value, 1e-4)
    }

    @Test
    fun deleteComponentRemovesOrphanWires() {
        var circuit = CircuitSpec("Empty Circuit", emptyList())
        var placements = emptyMap<String, CustomPinPlacement>()
        var wires = emptyList<CustomWire>()
        fun scene() = SchematicLayout.layout(circuit, placements, wires)

        val r1 = TouchSchematicEngine.placeComponent(
            circuit, scene(), placements, wires,
            DrawTool.RESISTOR, GridPoint(80f, 120f), GridPoint(200f, 120f),
        )
        circuit = r1.circuit; placements = r1.placements; wires = r1.wires

        val rW = TouchSchematicEngine.connectWire(
            circuit, scene(), placements, wires,
            GridPoint(200f, 120f), GridPoint(320f, 120f),
        )
        circuit = rW.circuit; placements = rW.placements; wires = rW.wires
        assertTrue(wires.isNotEmpty())

        val del = TouchSchematicEngine.deleteComponent(circuit, placements, wires, "R1")
        assertTrue(del.circuit.components.isEmpty())
        assertTrue(del.placements.isEmpty())
        assertTrue("Orphan wires of deleted net must be cleaned up", del.wires.isEmpty())
    }
}
