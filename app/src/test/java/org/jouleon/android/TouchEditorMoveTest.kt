package org.jouleon.android

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.TemplateRequest
import org.jouleon.android.layout.CustomPinPlacement
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.layout.SchematicScene
import org.jouleon.android.layout.TouchSchematicEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * Moving and deleting parts must keep the drawing and the netlist in step: pins that were joined by
 * a drawn line stay joined, and nets of different domains never become one.
 */
class TouchEditorMoveTest {

    private val templates = listOf(
        "rc_lowpass", "rc_highpass", "rlc_step", "rlc_bandpass", "buck", "buck_thermal",
        "buck_regulated", "rectifier", "divider", "opamp", "thermal_rc",
    )

    private fun template(name: String): CircuitSpec =
        requireNotNull(JouleonNative.buildTemplate(TemplateRequest(name)).circuit) { name }

    private fun distToSegment(p: GridPoint, a: GridPoint, b: GridPoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq < 1e-4f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
    }

    /** Pairs of pins ("R1.A") joined by drawn wires or by lying on each other. */
    private fun drawnPairs(scene: SchematicScene): Set<Pair<String, String>> {
        val pins = scene.components.flatMap { listOf("${it.spec.id}.A" to it.pinA, "${it.spec.id}.B" to it.pinB) }
        val parent = IntArray(pins.size + scene.wires.size) { it }
        fun find(i: Int): Int = if (parent[i] == i) i else find(parent[i]).also { parent[i] = it }
        fun join(i: Int, j: Int) { parent[find(i)] = find(j) }
        for (i in pins.indices) {
            for (j in 0 until i) {
                if (distToSegment(pins[i].second, pins[j].second, pins[j].second) < 2.5f) join(i, j)
            }
            scene.wires.forEachIndexed { k, w ->
                if (distToSegment(pins[i].second, w.start, w.end) < 2.5f) join(i, pins.size + k)
            }
        }
        scene.wires.forEachIndexed { k, w ->
            scene.wires.forEachIndexed { m, v ->
                if (distToSegment(w.start, v.start, v.end) < 2.5f || distToSegment(w.end, v.start, v.end) < 2.5f) {
                    join(pins.size + k, pins.size + m)
                }
            }
        }
        val out = mutableSetOf<Pair<String, String>>()
        for (i in pins.indices) for (j in 0 until i) if (find(i) == find(j)) out += pins[j].first to pins[i].first
        return out
    }

    @Test
    fun movingAnyPartOfAnyTemplateKeepsItsDrawnConnections() {
        val broken = mutableListOf<String>()
        for (name in templates) {
            val circuit = template(name)
            val auto = SchematicLayout.layout(circuit)
            val (placements, wires) = TouchSchematicEngine.snapshotPlacements(auto)
            // Only real connections: the automatic layout also leads a thermal wire past foreign pins.
            val nets = circuit.components.flatMap { listOf("${it.id}.A" to it.nodeA, "${it.id}.B" to it.nodeB) }.toMap()
            val before = drawnPairs(SchematicLayout.layout(circuit, placements, wires))
                .filter { (p, q) -> nets[p].equals(nets[q], ignoreCase = true) }
            assertTrue("$name has drawn connections", before.isNotEmpty())
            for (comp in circuit.components) {
                for (delta in listOf(GridPoint(0f, 40f), GridPoint(40f, 80f), GridPoint(-40f, 0f))) {
                    val scene = SchematicLayout.layout(circuit, placements, wires)
                    val first = TouchSchematicEngine.moveComponent(circuit, scene, placements, wires, comp.id, delta)
                    val scene1 = SchematicLayout.layout(first.circuit, first.placements, first.wires)
                    val second = TouchSchematicEngine.moveComponent(
                        first.circuit, scene1, first.placements, first.wires, comp.id, GridPoint(40f, 40f),
                    )
                    val scene2 = SchematicLayout.layout(second.circuit, second.placements, second.wires)
                    for ((step, s) in listOf(1 to scene1, 2 to scene2)) {
                        val lost = before - drawnPairs(s)
                        if (lost.isNotEmpty()) broken += "$name ${comp.id} $delta step $step: $lost"
                    }
                }
            }
        }
        assertTrue("${broken.size} moves lost a drawn connection:\n" + broken.take(12).joinToString("\n"), broken.isEmpty())
    }

    @Test
    fun movingAPartOffATouchingPinDrawsTheConnection() {
        val circuit = CircuitSpec(
            "t",
            listOf(
                ComponentSpec("R1", ComponentKind.Resistor(1e3), "IN", "OUT"),
                ComponentSpec("R2", ComponentKind.Resistor(1e3), "OUT", "GND"),
            ),
        )
        val placements = mapOf(
            "R1" to CustomPinPlacement(GridPoint(80f, 120f), GridPoint(200f, 120f)),
            "R2" to CustomPinPlacement(GridPoint(200f, 120f), GridPoint(200f, 240f)),
        )
        val scene = SchematicLayout.layout(circuit, placements, emptyList())
        val moved = TouchSchematicEngine.moveComponent(circuit, scene, placements, emptyList(), "R2", GridPoint(80f, 40f))
        assertEquals(circuit, moved.circuit)
        val after = drawnPairs(SchematicLayout.layout(moved.circuit, moved.placements, moved.wires))
        assertTrue("R1.B and R2.A share the net OUT and must stay joined: $after", ("R1.B" to "R2.A") in after)
    }

    @Test
    fun droppingAPartOnAPinOfAnotherDomainLeavesTheNetsAlone() {
        val circuit = CircuitSpec(
            "t",
            listOf(
                ComponentSpec("R1", ComponentKind.Resistor(1e3), "IN", "OUT"),
                ComponentSpec("RTH1", ComponentKind.ThermalResistor(10.0), "Q1", "TAMB"),
                ComponentSpec("CTRL1", ComponentKind.PiController(vRef = 12.0, targetGate = "Q1"), "N1", "Q1"),
            ),
        )
        val placements = mapOf(
            "R1" to CustomPinPlacement(GridPoint(80f, 120f), GridPoint(200f, 120f)),
            "RTH1" to CustomPinPlacement(GridPoint(80f, 240f), GridPoint(200f, 240f)),
            "CTRL1" to CustomPinPlacement(GridPoint(80f, 360f), GridPoint(200f, 360f)),
        )
        val scene = SchematicLayout.layout(circuit, placements, emptyList())
        for ((id, delta) in listOf("RTH1" to GridPoint(0f, -120f), "CTRL1" to GridPoint(0f, -240f), "R1" to GridPoint(0f, 120f))) {
            val moved = TouchSchematicEngine.moveComponent(circuit, scene, placements, emptyList(), id, delta)
            assertEquals("$id must only move", circuit, moved.circuit)
        }
    }

    @Test
    fun joiningAThermalNodeKeepsTheJunctionOfTheDevice() {
        val circuit = CircuitSpec(
            "t",
            listOf(
                ComponentSpec("Q1", ComponentKind.Mosfet(fSw = 50e3, duty = 0.5), "IN", "SW"),
                ComponentSpec("RTH1", ComponentKind.ThermalResistor(1.0), "Q1", "TAMB"),
                ComponentSpec("RTH2", ComponentKind.ThermalResistor(10.0), "HS", "TAMB"),
            ),
        )
        val placements = mapOf(
            "Q1" to CustomPinPlacement(GridPoint(80f, 120f), GridPoint(200f, 120f)),
            "RTH1" to CustomPinPlacement(GridPoint(80f, 240f), GridPoint(200f, 240f)),
            "RTH2" to CustomPinPlacement(GridPoint(80f, 360f), GridPoint(160f, 360f)),
        )
        val scene = SchematicLayout.layout(circuit, placements, emptyList())
        val moved = TouchSchematicEngine.moveComponent(circuit, scene, placements, emptyList(), "RTH2", GridPoint(0f, -120f))
        assertEquals("Q1", moved.circuit.components.first { it.id == "RTH1" }.nodeA)
        assertEquals("Q1", moved.circuit.components.first { it.id == "RTH2" }.nodeA)
    }

    @Test
    fun theJunctionsOfTwoDevicesDoNotBecomeOneNode() {
        val circuit = template("buck_thermal")
        val (placements, wires) = TouchSchematicEngine.snapshotPlacements(SchematicLayout.layout(circuit))
        val scene = SchematicLayout.layout(circuit, placements, wires)
        // The left pin of RTH2 (junction D1) lands on the left pin of RTH1 (junction Q1).
        val rth1 = requireNotNull(placements["RTH1"]).pinA
        val rth2 = requireNotNull(placements["RTH2"]).pinA
        val moved = TouchSchematicEngine.moveComponent(
            circuit, scene, placements, wires, "RTH2", GridPoint(rth1.x - rth2.x, rth1.y - rth2.y),
        )
        assertEquals(circuit, moved.circuit)
        assertTrue(moved.placements != placements)
    }

    @Test
    fun aPartWithoutAPlacementNeverCoversAPlacedOne() {
        fun r(id: String) = ComponentSpec(id, ComponentKind.Resistor(1e3), "A$id", "B$id")
        val placed = mapOf("R1" to CustomPinPlacement(GridPoint(400f, 400f), GridPoint(520f, 400f)))
        // R2 comes by voice, a move stores its place, then R3 comes by voice.
        val first = SchematicLayout.layout(CircuitSpec("t", listOf(r("R1"), r("R2"))), placed, emptyList())
        val (stored, _) = TouchSchematicEngine.snapshotPlacements(first)
        val second = SchematicLayout.layout(CircuitSpec("t", listOf(r("R1"), r("R2"), r("R3"))), stored, emptyList())
        assertEquals(3, second.components.map { it.pinA }.toSet().size)
    }

    @Test
    fun deletingAPartKeepsThermalWiresAfterGroundOrWire() {
        val circuit = template("buck_thermal")
        val (placements, wires) = TouchSchematicEngine.snapshotPlacements(SchematicLayout.layout(circuit))
        val scene = SchematicLayout.layout(circuit, placements, wires)
        val hs = requireNotNull(placements["RTH1"]).pinB
        val thermal = wires.count { it.net.startsWith("TH:") }
        val grounded = TouchSchematicEngine.attachGround(circuit, scene, placements, wires, hs)
        val wired = TouchSchematicEngine.connectWire(
            circuit, scene, placements, wires, hs, requireNotNull(placements["RTH1"]).pinA,
        )
        for (edit in listOf(grounded, wired)) {
            assertTrue(edit.circuit != circuit)
            val res = TouchSchematicEngine.deleteComponent(edit.circuit, edit.placements, edit.wires, "C1")
            assertEquals(edit.message, thermal, res.wires.count { it.net.startsWith("TH:") })
        }
    }

    @Test
    fun deletingAPartKeepsTheThermalAndControlWires() {
        for (name in listOf("buck_thermal", "thermal_rc", "buck_regulated")) {
            val circuit = template(name)
            val (placements, wires) = TouchSchematicEngine.snapshotPlacements(SchematicLayout.layout(circuit))
            val victim = circuit.components.last().id
            val res = TouchSchematicEngine.deleteComponent(circuit, placements, wires, victim)
            val nets = res.circuit.components.flatMap { listOf(it.nodeA.uppercase(), it.nodeB.uppercase()) }.toSet()
            val lost = (wires - res.wires.toSet()).filter { it.net.substringAfter(":") in nets }
            assertTrue("$name without $victim lost wires of nets in use: $lost", lost.isEmpty())
        }
    }
}
