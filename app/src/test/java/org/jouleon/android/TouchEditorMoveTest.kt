package org.jouleon.android

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.JouleonNative
import org.jouleon.android.bridge.TemplateRequest
import org.jouleon.android.layout.CustomPinPlacement
import org.jouleon.android.layout.CustomWire
import org.jouleon.android.layout.DrawTool
import org.jouleon.android.layout.GridPoint
import org.jouleon.android.layout.NetDomain
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.layout.SchematicScene
import org.jouleon.android.layout.TouchEditResult
import org.jouleon.android.layout.TouchSchematicEngine
import org.jouleon.android.layout.WireEdit
import org.jouleon.android.layout.WireEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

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

    private class Sheet(
        val circuit: CircuitSpec,
        val placements: Map<String, CustomPinPlacement>,
        val wires: List<CustomWire>,
    ) {
        val scene = SchematicLayout.layout(circuit, placements, wires)

        /** Domain and net of each pin. */
        val nets = circuit.components.flatMap { c ->
            val domain = if (c.kind.isThermal()) "TH:" else ""
            listOf("${c.id}.A" to domain + c.nodeA.uppercase(), "${c.id}.B" to domain + c.nodeB.uppercase())
        }.toMap()
    }

    private fun Sheet.after(r: TouchEditResult) = if (r.refused) this else Sheet(r.circuit, r.placements, r.wires)

    private fun Sheet.move(id: String, dx: Float, dy: Float) =
        TouchSchematicEngine.moveComponent(circuit, scene, placements, wires, id, GridPoint(dx, dy))

    private fun Sheet.rotate(id: String) = TouchSchematicEngine.rotateComponent(circuit, scene, placements, wires, id)

    private fun Sheet.wire(a: GridPoint, b: GridPoint) =
        TouchSchematicEngine.connectWire(circuit, scene, placements, wires, a, b)

    private fun Sheet.place(tool: DrawTool, a: GridPoint, b: GridPoint = a) =
        TouchSchematicEngine.placeComponent(circuit, scene, placements, wires, tool, a, b)

    private fun Sheet.pin(name: String): GridPoint {
        val p = requireNotNull(placements[name.substringBefore(".")]) { name }
        return if (name.endsWith(".A")) p.pinA else p.pinB
    }

    private fun sheet(templateName: String): Sheet {
        val circuit = template(templateName)
        val (placements, wires) = TouchSchematicEngine.snapshotPlacements(SchematicLayout.layout(circuit))
        return Sheet(circuit, placements, wires)
    }

    /** Pairs that the drawing joins, split by the netlist into right and wrong ones. */
    private fun Sheet.pairs(): Pair<Set<Pair<String, String>>, Set<Pair<String, String>>> {
        val (right, wrong) = drawnPairs(scene).partition { (p, q) -> nets[p] == nets[q] }
        return right.toSet() to wrong.toSet()
    }

    /** Right connections that [next] no longer shows, and wrong ones that only [next] shows. */
    private fun compare(before: Sheet, next: Sheet, acrossDomains: Boolean = true): String? {
        val (right, wrong) = before.pairs()
        val (nextRight, nextWrong) = next.pairs()
        val ids = next.circuit.components.map { it.id }.toSet()
        val lost = (right - nextRight).filter { (p, q) -> p.substringBefore(".") in ids && q.substringBefore(".") in ids }
        fun domain(pin: String) = NetDomain.of(next.circuit.components.first { it.id == pin.substringBefore(".") }.kind)
        val added = (nextWrong - wrong).filter { (p, q) -> acrossDomains || domain(p) == domain(q) }
        return if (lost.isEmpty() && added.isEmpty()) null else "lost $lost, wrongly joined $added"
    }

    @Test
    fun movingTurningAndDeletingKeepTheDrawingOfEveryTemplateRight() {
        val broken = mutableListOf<String>()
        for (name in templates) {
            val start = sheet(name)
            assertTrue("$name has drawn connections", start.pairs().first.isNotEmpty())
            for (id in start.circuit.components.map { it.id }) {
                val edits = listOf(0f to 40f, 40f to 80f, -40f to 0f, 120f to 0f, 0f to -120f)
                    .map { (dx, dy) -> "move $dx,$dy" to start.move(id, dx, dy) } +
                    ("rotate" to start.rotate(id)) +
                    ("delete" to TouchSchematicEngine.deleteComponent(start.circuit, start.placements, start.wires, id))
                for ((what, result) in edits) {
                    val next = start.after(result)
                    compare(start, next)?.let { broken += "$name $id $what: $it" }
                    if (what != "delete") {
                        compare(next, next.after(next.move(id, 40f, 40f)))?.let { broken += "$name $id $what, then move: $it" }
                    }
                }
            }
        }
        assertTrue("${broken.size} edits:\n" + broken.take(15).joinToString("\n"), broken.isEmpty())
    }

    @Test
    fun theLayoutOfATemplateJoinsNoTwoNets() {
        for (name in templates) assertEquals(name, emptySet<Pair<String, String>>(), sheet(name).pairs().second)
    }

    /** A thermal part moved a little must neither be refused nor join a net whose line it comes near. */
    @Test
    fun aSmallMoveOfAThermalPartLeavesTheNetsAlone() {
        fun rth(id: String, a: String, b: String) = ComponentSpec(id, ComponentKind.ThermalResistor(1.0), a, b)
        fun cth(id: String, a: String) = ComponentSpec(id, ComponentKind.ThermalCapacitor(1.0), a, "TAMB")
        val circuits = templates.map(::template) + listOf(
            CircuitSpec(
                "cauer",
                listOf(
                    ComponentSpec("Q1", ComponentKind.Mosfet(fSw = 50e3, duty = 0.5), "IN", "SW"),
                    rth("RTH1", "Q1", "C"), cth("CTH1", "Q1"), rth("RTH2", "C", "HS"),
                    cth("CTH2", "C"), rth("RTH3", "HS", "TAMB"),
                ),
            ),
            CircuitSpec(
                "three lanes",
                listOf(rth("RTH1", "A", "B"), rth("RTH2", "C", "A"), rth("RTH3", "B", "C"), rth("RTH4", "A", "D"), rth("RTH5", "D", "TAMB")),
            ),
        )
        val broken = mutableListOf<String>()
        for (circuit in circuits) {
            val (placements, wires) = TouchSchematicEngine.snapshotPlacements(SchematicLayout.layout(circuit))
            val start = Sheet(circuit, placements, wires)
            for (part in circuit.components.filter { it.kind.isThermal() }) {
                for (dy in listOf(-80f, -40f, 40f, 80f)) {
                    val moved = start.move(part.id, 0f, dy)
                    if (moved.refused || moved.circuit != circuit) broken += "${circuit.name} ${part.id} $dy: ${moved.message}"
                }
            }
        }
        assertTrue("${broken.size} moves:\n" + broken.joinToString("\n"), broken.isEmpty())
    }

    @Test
    fun aBranchOfAThermalNetHasADotAndACrossingHasNone() {
        val circuit = template("thermal_rc")
        val auto = SchematicLayout.layout(circuit)
        val (placements, wires) = TouchSchematicEngine.snapshotPlacements(auto)
        for (scene in listOf(auto, SchematicLayout.layout(circuit, placements, wires))) {
            // HS and TAMB each join three parts in the first row: one branch each.
            assertEquals(2, scene.junctions.size)
            val rth = scene.components.first { it.spec.id == "RTH1" }
            assertEquals(setOf(rth.pinA.x, rth.pinB.x), scene.junctions.map { it.x }.toSet())
        }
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
        // The move used to go ahead without joining the nodes. Then the pins lay on each other as if
        // they were connected, so the move is refused now.
        assertEquals(circuit, moved.circuit)
        assertEquals(placements, moved.placements)
        assertTrue(moved.message, moved.refused)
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
    fun aPinOnTheMiddleOfAWireJoinsItsNet() {
        // R1 - wire - R2 on y = 120, and a loose R3 below.
        val start = Sheet(
            CircuitSpec("t", listOf(r("R1", "IN", "OUT"), r("R2", "OUT", "N1"), r("R3", "N2", "N3"))),
            mapOf(
                "R1" to CustomPinPlacement(GridPoint(80f, 120f), GridPoint(200f, 120f)),
                "R2" to CustomPinPlacement(GridPoint(400f, 120f), GridPoint(520f, 120f)),
                "R3" to CustomPinPlacement(GridPoint(280f, 240f), GridPoint(280f, 360f)),
            ),
            listOf(CustomWire("OUT", GridPoint(200f, 120f), GridPoint(400f, 120f))),
        )
        val moved = start.after(start.move("R3", 0f, -120f))
        assertEquals("OUT", moved.circuit.components.first { it.id == "R3" }.nodeA)
        assertTrue("a dot shows the connection", GridPoint(280f, 120f) in moved.scene.junctions)
        // Away again: the wire stays and a new one leads to the pin.
        val away = moved.after(moved.move("R3", 40f, 80f))
        assertEquals(null, compare(moved, away))

        val placed = start.after(start.place(DrawTool.CAPACITOR, GridPoint(325f, 110f)))
        assertEquals("OUT", placed.circuit.components.first { it.id == "C1" }.nodeA)
        assertEquals(GridPoint(320f, 120f), placed.pin("C1.A"))
        val wired = start.after(start.wire(GridPoint(280f, 240f), GridPoint(285f, 125f)))
        assertEquals("OUT", wired.circuit.components.first { it.id == "R3" }.nodeA)
    }

    @Test
    fun fourTurnsLeadBackAndWiresFollow() {
        val start = sheet("rc_lowpass")
        var s = start.after(start.move("C1", 120f, 120f))
        val before = s.placements
        val joined = s.pairs().first
        repeat(4) {
            val turned = s.rotate("C1")
            assertTrue(turned.message, !turned.refused)
            s = s.after(turned)
            assertEquals(joined, s.pairs().first)
        }
        assertEquals(before, s.placements)
        assertEquals(start.circuit, s.circuit)
    }

    @Test
    fun aMoveNeverShortCircuitsAPart() {
        val start = sheet("rc_lowpass")
        // R1.A (IN) would land on C1.A (OUT), where R1 already ends with its other pin.
        val a = start.pin("R1.A")
        val b = start.pin("C1.A")
        val result = start.move("R1", b.x - a.x, b.y - a.y)
        assertTrue(result.refused)
        assertEquals(start.circuit, result.circuit)
        assertEquals(start.wires, result.wires)
    }

    @Test
    fun wiresAndGroundStayInTheirDomain() {
        val start = sheet("buck_regulated")
        val thermal = sheet("buck_thermal")
        assertTrue(thermal.wire(thermal.pin("RTH1.B"), thermal.pin("C1.A")).refused)
        assertTrue(thermal.wire(thermal.pin("RTH1.A"), thermal.pin("RTH2.A")).refused)
        val ground = TouchSchematicEngine.attachGround(
            thermal.circuit, thermal.scene, thermal.placements, thermal.wires, thermal.pin("RTH1.B"),
        )
        assertTrue(ground.refused)

        // A wire to the sense pin changes what the controller reads and no net.
        val ctrl = start.circuit.components.first { it.kind is ComponentKind.PiController }.id
        val sensed = start.wire(start.pin("$ctrl.A"), start.pin("L1.A"))
        assertTrue(sensed.message, !sensed.refused)
        val l1 = start.circuit.components.first { it.id == "L1" }.nodeA
        assertEquals(
            start.circuit.components.map { if (it.id == ctrl) it.copy(nodeA = l1) else it },
            sensed.circuit.components,
        )
    }

    @Test
    fun aPartDrawnFromAPinOfATemplateIsConnected() {
        // The pins of a template are not on the grid.
        for (name in listOf("rc_lowpass", "buck", "opamp", "rectifier")) {
            val start = sheet(name)
            for (id in start.circuit.components.filterNot { it.kind.isNonElectrical() }.map { it.id }) {
                for (pin in listOf("$id.A", "$id.B")) {
                    val at = start.pin(pin)
                    val net = requireNotNull(start.nets[pin])
                    val drawn = start.place(DrawTool.RESISTOR, at, GridPoint(at.x + 7f, at.y + 130f))
                    assertEquals("$name drag from $pin", net, drawn.circuit.components.last().nodeA)
                    val tapped = start.after(start.place(DrawTool.RESISTOR, GridPoint(at.x + 5f, at.y - 6f)))
                    assertEquals("$name tap on $pin", net, tapped.circuit.components.last().nodeA)
                }
            }
        }
    }

    @Test
    fun aCapacitorTappedOntoGroundIsNotShortCircuited() {
        val start = sheet("rc_lowpass")
        val placed = start.place(DrawTool.CAPACITOR, start.pin("V1.B")).circuit.components.last()
        assertEquals("GND", placed.nodeA)
        assertTrue(placed.nodeB, placed.nodeB != "GND")
    }

    private fun r(id: String, a: String, b: String) = ComponentSpec(id, ComponentKind.Resistor(1e3), a, b)
    private fun rth(id: String, a: String, b: String) = ComponentSpec(id, ComponentKind.ThermalResistor(1.0), a, b)
    private fun at(x1: Int, y1: Int, x2: Int, y2: Int) =
        CustomPinPlacement(GridPoint(x1.toFloat(), y1.toFloat()), GridPoint(x2.toFloat(), y2.toFloat()))

    @Test
    fun aSenseLineOnAnElectricalWireIsNotItsDuplicate() {
        val wire = CustomWire("OUT", GridPoint(200f, 120f), GridPoint(400f, 120f))
        val start = Sheet(
            CircuitSpec("t", listOf(r("R1", "IN", "OUT"), r("R2", "OUT", "N1"), r("R3", "N2", "N3"))),
            mapOf("R1" to at(80, 120, 200, 120), "R2" to at(400, 120, 520, 120), "R3" to at(80, 320, 200, 320)),
            listOf(wire.copy(net = "CTRL:OUT"), wire),
        )
        val moved = start.after(start.move("R3", 40f, 40f))
        assertTrue("${moved.wires}", wire in moved.wires)
    }

    @Test
    fun movingAThermalPartLeavesTheElectricalWireBelowIt() {
        val wire = CustomWire("OUT", GridPoint(200f, 120f), GridPoint(400f, 120f))
        val start = Sheet(
            CircuitSpec("t", listOf(r("R1", "IN", "OUT"), r("R2", "OUT", "N1"), rth("RTH1", "HS", "TAMB"))),
            mapOf("R1" to at(80, 120, 200, 120), "R2" to at(400, 120, 520, 120), "RTH1" to at(400, 120, 400, 240)),
            listOf(wire),
        )
        assertEquals(listOf(wire), start.after(start.move("RTH1", 0f, 120f)).wires)
        val deleted = TouchSchematicEngine.deleteComponent(start.circuit, start.placements, start.wires, "RTH1")
        assertEquals(listOf(wire), deleted.wires)
    }

    @Test
    fun aControllerThatReadsAnotherNetLosesItsOldSenseLine() {
        val ctrl = ComponentSpec("CTRL1", ComponentKind.PiController(vRef = 12.0, targetGate = "Q1"), "N9", "Q1")
        val start = Sheet(
            CircuitSpec("t", listOf(r("R1", "IN", "OUT"), ctrl)),
            mapOf("R1" to at(80, 120, 200, 120), "CTRL1" to at(200, 320, 320, 320)),
            emptyList(),
        )
        val out = start.after(start.wire(start.pin("CTRL1.A"), start.pin("R1.B")))
        assertEquals(setOf("CTRL:OUT"), out.wires.map { it.net }.toSet())
        val input = out.after(out.wire(out.pin("CTRL1.A"), out.pin("R1.A")))
        assertEquals("IN", input.circuit.components.last().nodeA)
        assertEquals(setOf("CTRL:IN"), input.wires.map { it.net }.toSet())
    }

    @Test
    fun theAmbientJoinsTheNodeItIsPlacedOn() {
        val start = Sheet(
            CircuitSpec("t", listOf(r("Q1", "IN", "OUT"), rth("RTH1", "Q1", "HS"))),
            mapOf("Q1" to at(80, 120, 200, 120), "RTH1" to at(80, 320, 200, 320)),
            emptyList(),
        )
        val placed = start.place(DrawTool.THERMAL_AMBIENT, start.pin("RTH1.B"))
        assertEquals("TAMB", placed.circuit.components.first { it.id == "RTH1" }.nodeB)
        assertEquals("TAMB", placed.circuit.components.last().nodeA)
        assertTrue("Q1 is a junction", start.place(DrawTool.THERMAL_AMBIENT, start.pin("RTH1.A")).refused)
        // A heat source between two nodes keeps both.
        val heat = start.place(DrawTool.HEAT_SOURCE, GridPoint(80f, 440f), start.pin("RTH1.B"))
        assertEquals("HS", heat.circuit.components.last().nodeB)
    }

    @Test
    fun aPartNeverCoversAnotherOne() {
        val start = sheet("rc_lowpass")
        val placed = start.place(DrawTool.RESISTOR, start.pin("C1.A"), start.pin("C1.B"))
        assertTrue(placed.refused)
        assertEquals(start.circuit, placed.circuit)
    }

    @Test
    fun aThermalPinDoesNotRestOnANodeItCannotJoin() {
        val start = Sheet(
            CircuitSpec(
                "t",
                listOf(r("Q1", "IN", "OUT"), r("Q2", "OUT", "GND"), rth("RTH1", "Q1", "HS"), rth("RTH2", "Q2", "HS2")),
            ),
            mapOf(
                "Q1" to at(80, 120, 200, 120), "Q2" to at(200, 120, 320, 120),
                "RTH1" to at(80, 320, 200, 320), "RTH2" to at(80, 440, 80, 560),
            ),
            emptyList(),
        )
        assertTrue(start.move("RTH2", 0f, -120f).refused)
    }

    @Test
    fun aLooseWireHasANetOfItsOwnAndStaysWhenAPartIsDeleted() {
        val start = sheet("rc_lowpass")
        val loose = start.after(start.wire(GridPoint(480f, 480f), GridPoint(600f, 480f)))
        val net = (loose.wires - start.wires.toSet()).single().net
        assertTrue("$net is new", net !in start.nets.values)
        val deleted = TouchSchematicEngine.deleteComponent(loose.circuit, loose.placements, loose.wires, "R1")
        assertTrue(deleted.wires.any { it.net == net })
        val joined = loose.place(DrawTool.RESISTOR, GridPoint(600f, 480f), GridPoint(600f, 600f))
        assertEquals(net, joined.circuit.components.last().nodeA)
    }

    @Test
    fun editingANodeByNameTakesItsOldWireAway() {
        val start = sheet("rc_lowpass")
        val moved = start.after(start.move("C1", 120f, 0f))
        val c1 = moved.circuit.components.first { it.id == "C1" }.copy(nodeA = "IN")
        val wires = TouchSchematicEngine.wiresAfterNodeEdit(moved.scene, c1)
        val edited = Sheet(
            moved.circuit.copy(components = moved.circuit.components.map { if (it.id == "C1") c1 else it }),
            moved.placements,
            wires,
        )
        assertEquals(emptySet<Pair<String, String>>(), edited.pairs().second)
    }

    /**
     * A random move can put a thermal or control pin on an electrical wire. That joins nothing by
     * design (see [droppingAPartOnAPinOfAnotherDomainLeavesTheNetsAlone]), so only connections drawn
     * within one domain count here. The test over all templates above is strict about the others too.
     */
    @Test
    fun manyEditsInARowKeepDrawingAndNetlistInStep() {
        val random = Random(7)
        val broken = mutableListOf<String>()
        for (name in templates) {
            repeat(4) {
                var s = sheet(name)
                repeat(25) { step ->
                    val id = s.circuit.components.random(random).id
                    val result = if (random.nextInt(4) == 0) {
                        s.rotate(id)
                    } else {
                        s.move(id, random.nextInt(-5, 6) * 40f, random.nextInt(-4, 5) * 40f)
                    }
                    val next = s.after(result)
                    compare(s, next, acrossDomains = false)?.let { broken += "$name step $step ${result.message}: $it" }
                    s = next
                }
            }
        }
        assertTrue("${broken.size} of ${templates.size * 100}:\n" + broken.take(15).joinToString("\n"), broken.isEmpty())
    }

    private fun Sheet.edit(e: WireEdit) = WireEditor.apply(circuit, scene, placements, wires, e)

    private fun middle(w: CustomWire) = GridPoint((w.start.x + w.end.x) / 2, (w.start.y + w.end.y) / 2)

    /** R1 from (80,120) to (200,120), C1 from (360,240) down: joined by a wire with one corner. */
    private fun corner(): Sheet {
        val circuit = CircuitSpec("t", listOf(r("R1", "IN", "OUT"), ComponentSpec("C1", ComponentKind.Capacitor(1e-6), "OUT", "GND")))
        val places = mapOf("R1" to at(80, 120, 200, 120), "C1" to at(360, 240, 360, 360))
        val wires = listOf(
            CustomWire("OUT", GridPoint(200f, 120f), GridPoint(360f, 120f)),
            CustomWire("OUT", GridPoint(360f, 120f), GridPoint(360f, 240f)),
        )
        return Sheet(circuit, places, wires)
    }

    private fun Sheet.corners() = wires.flatMap { listOf(it.start, it.end) }.toSet()

    @Test
    fun aTapPutsTheCornerOfAWireOnTheOtherSideAndBack() {
        val start = corner()
        val flipped = start.after(start.edit(WireEdit.Flip(GridPoint(280f, 120f))))
        assertTrue("${flipped.wires}", GridPoint(200f, 240f) in flipped.corners())
        assertTrue(GridPoint(360f, 120f) !in flipped.corners())
        assertEquals(start.circuit, flipped.circuit)
        assertEquals(start.pairs(), flipped.pairs())
        val back = flipped.after(flipped.edit(WireEdit.Flip(GridPoint(200f, 180f))))
        assertEquals(start.corners(), back.corners())
    }

    @Test
    fun aCornerDoesNotFlipOntoAnotherNet() {
        val start = corner()
        val blocked = Sheet(
            start.circuit.copy(components = start.circuit.components + r("R2", "X", "Y")),
            start.placements + ("R2" to at(200, 200, 40, 200)),
            start.wires,
        )
        val flipped = blocked.after(blocked.edit(WireEdit.Flip(GridPoint(280f, 120f))))
        assertEquals(blocked.pairs(), flipped.pairs())
        assertTrue("${flipped.wires}", GridPoint(200f, 240f) !in flipped.corners())
    }

    @Test
    fun aDraggedWirePieceStaysConnectedAtBothEnds() {
        val start = corner()
        // The left end is a pin: it gets a piece of its own. The corner on the right goes along.
        val up = start.after(start.edit(WireEdit.Move(GridPoint(280f, 120f), GridPoint(0f, -45f))))
        assertEquals(
            setOf(GridPoint(200f, 120f), GridPoint(200f, 80f), GridPoint(360f, 80f), GridPoint(360f, 240f)),
            up.corners(),
        )
        assertEquals(start.pairs(), up.pairs())
        val back = up.after(up.edit(WireEdit.Move(GridPoint(280f, 80f), GridPoint(0f, 40f))))
        assertEquals(start.corners(), back.corners())
        assertEquals(start.circuit, back.circuit)
    }

    @Test
    fun deletingAWireSplitsItsNet() {
        val start = corner()
        val cut = start.after(start.edit(WireEdit.Delete(GridPoint(360f, 180f))))
        assertEquals(emptyList<CustomWire>(), cut.wires)
        val r1 = cut.circuit.components.first { it.id == "R1" }
        val c1 = cut.circuit.components.first { it.id == "C1" }
        assertEquals("OUT", r1.nodeB)
        assertTrue(c1.nodeA, c1.nodeA !in listOf("IN", "OUT", "GND"))
        val again = cut.after(cut.wire(GridPoint(200f, 120f), GridPoint(360f, 240f)))
        assertEquals(start.pairs(), again.pairs())
    }

    @Test
    fun deletingOneOfTwoWaysKeepsTheNet() {
        val start = corner()
        val loop = Sheet(
            start.circuit, start.placements,
            start.wires + CustomWire("OUT", GridPoint(200f, 120f), GridPoint(200f, 240f)) + CustomWire("OUT", GridPoint(200f, 240f), GridPoint(360f, 240f)),
        )
        val cut = loop.after(loop.edit(WireEdit.Delete(GridPoint(280f, 120f))))
        assertEquals(loop.circuit, cut.circuit)
        assertEquals(2, cut.wires.size)
    }

    @Test
    fun deletingAGroundSymbolOrASenseLineChangesOnlyWhatItSays() {
        val start = corner()
        val open = start.after(start.edit(WireEdit.RemoveGround(GridPoint(360f, 360f))))
        assertTrue(open.circuit.components.first { it.id == "C1" }.nodeB != "GND")
        assertTrue(start.edit(WireEdit.RemoveGround(GridPoint(80f, 120f))).refused)

        val bare = sheet("buck_regulated")
        val control = bare.circuit.components.first { it.kind is ComponentKind.PiController }
        val load = bare.circuit.components.first { it.kind is ComponentKind.Resistor }
        val drawn = bare.wire(bare.pin("${control.id}.A"), bare.pin("${load.id}.A"))
        val buck = bare.after(drawn)
        val sense = buck.wires.first { it.net.startsWith("CTRL:") }
        val cut = buck.after(buck.edit(WireEdit.Delete(middle(sense))))
        assertEquals("$sense in ${buck.wires}", buck.circuit, cut.circuit)
        assertTrue("${cut.wires} of ${buck.wires}", cut.wires.none { it.net.startsWith("CTRL:") })
    }

    @Test
    fun aSenseLineAlongAWireDoesNotHoldItsNetTogether() {
        val bare = sheet("buck_regulated")
        val control = bare.circuit.components.first { it.kind is ComponentKind.PiController }.id
        val load = bare.circuit.components.first { it.kind is ComponentKind.Resistor }.id
        val drawn = bare.after(bare.wire(bare.pin("$control.A"), bare.pin("$load.A")))
        val wire = drawn.wires.first { it.net == "OUT" }
        val at = GridPoint(maxOf(wire.start.x, wire.end.x) - 15f, wire.start.y)
        var cut = drawn
        // The sense line lies on the same place; whatever goes first, the load is off in the end.
        repeat(2) { if (cut.wires.any { w -> w.net.endsWith("OUT") }) cut = cut.after(cut.edit(WireEdit.Delete(at))) }
        fun net(s: Sheet, id: String) = s.circuit.components.first { it.id == id }.nodeA
        assertEquals("OUT", net(drawn, load))
        assertTrue("${cut.circuit.components} ${cut.wires}", net(cut, load) != "OUT")
        assertEquals("OUT", net(cut, control))
    }

    @Test
    fun aMoveLeavesNoOpenEnd() {
        val circuit = CircuitSpec("t", listOf(r("R1", "IN", "OUT"), r("R2", "OUT", "GND")))
        val points = listOf(200 to 120, 280 to 120, 280 to 280, 360 to 280, 360 to 200).map { (x, y) -> GridPoint(x.toFloat(), y.toFloat()) }
        val s = Sheet(circuit, mapOf("R1" to at(80, 120, 200, 120), "R2" to at(360, 200, 480, 200)), points.zipWithNext { a, b -> CustomWire("OUT", a, b) })
        val moved = s.after(s.edit(WireEdit.Move(GridPoint(280f, 200f), GridPoint(80f, 0f))))
        assertEquals(setOf(GridPoint(200f, 120f), GridPoint(360f, 120f), GridPoint(360f, 200f)), moved.corners())
        assertEquals(s.pairs(), moved.pairs())
    }

    @Test
    fun aWireOffTheGridGetsNoSmallStep() {
        val s = sheet("rc_lowpass")
        val rail = s.wires.first { it.net == "GND" }
        for (dy in 1..60) {
            val moved = s.after(s.edit(WireEdit.Move(middle(rail), GridPoint(0f, dy.toFloat()))))
            val step = moved.wires.flatMap { listOf(it.start.y, it.end.y) }.max() - rail.start.y
            assertTrue("$dy: $step", step == 0f || step >= 20f)
        }
    }

    @Test
    fun theGroundOfAWholeRailIsNotTakenAwayByOneTap() {
        val s = sheet("rc_lowpass")
        assertTrue(s.edit(WireEdit.RemoveGround(s.pin("C1.B"))).refused)
    }

    @Test
    fun theCornerOfANewWireFollowsTheFinger() {
        val bare = Sheet(corner().circuit, corner().placements, emptyList())
        val a = GridPoint(200f, 120f)
        val b = GridPoint(360f, 240f)
        for (corner in listOf(GridPoint(360f, 120f), GridPoint(200f, 240f))) {
            val bend = (corner.x - a.x) * (b.y - a.y) - (corner.y - a.y) * (b.x - a.x)
            val r = TouchSchematicEngine.connectWire(bare.circuit, bare.scene, bare.placements, bare.wires, a, b, bend)
            assertTrue("$corner: ${r.wires}", corner in r.wires.flatMap { listOf(it.start, it.end) })
        }
    }

    /** Every wire of every template: an edit never joins foreign pins, and only a deletion takes a connection away. */
    @Test
    fun wireEditsKeepDrawingAndNetlistOfEveryTemplateInStep() {
        val broken = mutableListOf<String>()
        var applied = 0
        val random = Random(11)
        val sheets = templates.flatMap { name ->
            // Each template as it is, and with wires that were laid by moving parts.
            generateSequence(sheet(name)) { s ->
                s.after(s.move(s.circuit.components.random(random).id, random.nextInt(-4, 5) * 40f, random.nextInt(-3, 4) * 40f))
            }.take(8).filterIndexed { i, _ -> i % 2 == 0 || i == 7 }.map { name to it }.toList()
        }
        for ((name, start) in sheets) {
            for (w in start.wires) {
                val at = middle(w)
                val edits = listOf(0f to 40f, 0f to -80f, 40f to 0f, -80f to 0f).map { (dx, dy) -> WireEdit.Move(at, GridPoint(dx, dy)) } +
                    WireEdit.Flip(at) + WireEdit.Delete(at)
                for (e in edits) {
                    val result = start.edit(e)
                    if (!result.refused) applied++
                    val next = start.after(result)
                    val (right, wrong) = next.pairs()
                    val (rightBefore, wrongBefore) = start.pairs()
                    // The template thermal_rc draws two nets on one line: pins that lose their wire still lie on the other net.
                    val known = if (e is WireEdit.Delete) wrongBefore + rightBefore else wrongBefore
                    if (!known.containsAll(wrong)) broken += "$name $e joins ${wrong - wrongBefore}"
                    if (e !is WireEdit.Delete) {
                        if (next.circuit != start.circuit) broken += "$name $e changes the netlist"
                        if (right != rightBefore) broken += "$name $e loses ${rightBefore - right}, adds ${right - rightBefore}"
                    } else {
                        // Pins that the wire joined are on one net only if they are still drawn together or are ground or ambient.
                        val still = (rightBefore - right).filter { (p, q) -> next.nets[p] == next.nets[q] }
                            .filterNot { (p, q) -> next.nets[p].orEmpty().removePrefix("TH:") in listOf("GND", "TAMB") || p.startsWith("CTRL") || q.startsWith("CTRL") }
                        if (still.isNotEmpty()) broken += "$name $e leaves $still on one net"
                    }
                }
            }
        }
        assertTrue("$applied edits applied", applied > 500)
        assertTrue("${broken.size}:\n" + broken.take(15).joinToString("\n"), broken.isEmpty())
    }
}
