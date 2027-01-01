package org.jouleon.android.layout

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.SourceWaveform
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/**
 * Interactive finger-drawing tools available inside the Schematic Editor.
 */
enum class DrawTool(
    val shortLabel: String,
    val shortLabelEn: String,
    val hintDe: String,
    val hintEn: String,
    val kindKey: String? = null,
    val isThermal: Boolean = false,
    val isControl: Boolean = false,
) {
    SELECT(
        "WERT",
        "MOVE",
        "Bauteil ziehen = verschieben · tippen = Wert · 2 Finger = Zoom",
        "Drag part = move · tap = edit · 2 fingers = zoom/pan",
    ),
    WIRE("DRAHT", "WIRE", "Von Pin zu Pin ziehen (2 Finger = Zoom/Pan)", "Drag pin to pin to wire (2 fingers = zoom/pan)"),
    GND("GND", "GND", "Pin antippen für Masse (GND) · 2 Finger = Zoom", "Tap a pin to attach GND · 2 fingers = zoom"),
    RESISTOR("R", "R", "Ziehen oder tippen: Widerstand (1 kΩ) platzieren", "Drag or tap: place Resistor (1 kΩ)", "resistor"),
    CAPACITOR("C", "C", "Ziehen oder tippen: Kondensator (10 µF) platzieren", "Drag or tap: place Capacitor (10 µF)", "capacitor"),
    INDUCTOR("L", "L", "Ziehen oder tippen: Spule (100 µH) platzieren", "Drag or tap: place Inductor (100 µH)", "inductor"),
    VOLTAGE_SOURCE("V", "V", "Ziehen oder tippen: Spannungsquelle (12 V) platzieren", "Drag or tap: place Voltage Source (12 V)", "voltage_source"),
    CURRENT_SOURCE("I", "I", "Ziehen oder tippen: Stromquelle (100 mA) platzieren", "Drag or tap: place Current Source (100 mA)", "current_source"),
    DIODE("D", "D", "Ziehen oder tippen: Diode (Vf 0.7 V) platzieren", "Drag or tap: place Diode (Vf 0.7 V)", "diode"),
    MOSFET("Q", "Q", "Ziehen oder tippen: MOSFET (50 kHz) platzieren", "Drag or tap: place MOSFET (50 kHz)", "mosfet"),
    PI_CONTROLLER("CTRL", "CTRL", "Ziehen oder tippen: PI-Regler (12 V) platzieren", "Drag or tap: place PI Controller (12 V)", "pi_controller", isControl = true),
    THERMAL_RESISTOR("RTH", "RTH", "Ziehen oder tippen: Kühlkörper / R_th (10 K/W)", "Drag or tap: place Thermal Resistor (10 K/W)", "thermal_resistor", isThermal = true),
    THERMAL_CAPACITOR("CTH", "CTH", "Ziehen oder tippen: Wärmekapazität (2 J/K)", "Drag or tap: place Heat Capacity (2 J/K)", "thermal_capacitor", isThermal = true),
    THERMAL_AMBIENT("TA", "TA", "Ziehen oder tippen: Umgebungstemperatur (25 °C)", "Drag or tap: place Ambient Temp (25 °C)", "thermal_ambient", isThermal = true),
    DEVICE_HEAT("DH", "DH", "Ziehen oder tippen: Halbleiterverluste P(Q1)", "Drag or tap: place Device Heat P(Q1)", "device_heat", isThermal = true),
    FIXED_TEMP("TF", "TF", "Ziehen oder tippen: Feste Temperatur (60 °C)", "Drag or tap: place Fixed Temp (60 °C)", "fixed_temperature", isThermal = true),
    HEAT_SOURCE("QH", "QH", "Ziehen oder tippen: Wärmequelle (5 W)", "Drag or tap: place Heat Source (5 W)", "heat_source", isThermal = true),
    DELETE("LÖSCH", "DEL", "Bauteil antippen zum Löschen · 2 Finger = Zoom", "Tap a component to delete · 2 fingers = zoom"),
    ;

    val isComponent: Boolean get() = kindKey != null

    fun label(isEnglish: Boolean): String = if (isEnglish) shortLabelEn else shortLabel
    fun hint(isEnglish: Boolean): String = if (isEnglish) hintEn else hintDe
}

data class CustomPinPlacement(
    val pinA: GridPoint,
    val pinB: GridPoint,
)

data class CustomWire(
    val net: String,
    val start: GridPoint,
    val end: GridPoint,
)

data class TouchEditResult(
    val circuit: CircuitSpec,
    val placements: Map<String, CustomPinPlacement>,
    val wires: List<CustomWire>,
    val message: String,
    val touchedComponentId: String? = null,
)

/**
 * Pure deterministic geometry & netlist editing engine for finger-drawn schematics.
 * No Android UI dependencies — fully unit-testable on the JVM and strictly delegates all physics
 * to `jouleon-core`.
 */
object TouchSchematicEngine {
    const val GRID_STEP = 40f
    const val DEFAULT_SPAN = 120f
    const val SNAP_RADIUS = 32f
    const val WIRE_SNAP_RADIUS = 36f

    /** A moved pin this close to another pin joins it, in scene units. */
    const val MERGE_RADIUS = 14f

    /** Two pins closer than this lie on each other, in scene units. */
    const val TOUCH_RADIUS = 2.6f
    const val SHEET_MIN_W = 600f
    const val SHEET_MIN_H = 420f

    fun snapToGrid(pt: GridPoint, step: Float = GRID_STEP): GridPoint =
        GridPoint(
            x = (round(pt.x / step) * step).coerceAtLeast(step),
            y = (round(pt.y / step) * step).coerceAtLeast(step),
        )

    /**
     * Snaps a raw drag vector to a crisp horizontal or vertical Manhattan span with at least
     * 2 grid units (`80f`) of length so symbols never collapse to zero length on tap.
     */
    fun normalizeComponentSpan(rawStart: GridPoint, rawEnd: GridPoint, preferVertical: Boolean = false): Pair<GridPoint, GridPoint> {
        val start = snapToGrid(rawStart)
        val endSnapped = snapToGrid(rawEnd)
        val dx = endSnapped.x - start.x
        val dy = endSnapped.y - start.y
        val dist = hypot(dx, dy)
        if (dist < GRID_STEP * 0.9f) {
            // Single tap: drop a crisp standard-span component centered on the tap point.
            return if (preferVertical) {
                val top = snapToGrid(GridPoint(start.x, (start.y - DEFAULT_SPAN * 0.5f).coerceAtLeast(GRID_STEP)))
                top to GridPoint(top.x, top.y + DEFAULT_SPAN)
            } else {
                val left = snapToGrid(GridPoint((start.x - DEFAULT_SPAN * 0.5f).coerceAtLeast(GRID_STEP), start.y))
                left to GridPoint(left.x + DEFAULT_SPAN, left.y)
            }
        }
        return if (abs(dx) >= abs(dy)) {
            val dir = if (dx >= 0f) 1f else -1f
            val span = abs(dx).coerceAtLeast(GRID_STEP * 2f)
            start to GridPoint(start.x + dir * span, start.y)
        } else {
            val dir = if (dy >= 0f) 1f else -1f
            val span = abs(dy).coerceAtLeast(GRID_STEP * 2f)
            start to GridPoint(start.x, start.y + dir * span)
        }
    }

    /**
     * Finds the closest existing pin in [scene] within [radius] scene units, returning its
     * exact grid point and canonical net name.
     */
    fun findNearestPin(
        pt: GridPoint,
        scene: SchematicScene,
        radius: Float = SNAP_RADIUS,
    ): Pair<GridPoint, String>? {
        var best: Pair<GridPoint, String>? = null
        var bestDist = radius
        for (comp in scene.components) {
            val da = hypot(comp.pinA.x - pt.x, comp.pinA.y - pt.y)
            if (da < bestDist) {
                bestDist = da
                best = comp.pinA to normalizeNet(comp.spec.nodeA)
            }
            val db = hypot(comp.pinB.x - pt.x, comp.pinB.y - pt.y)
            if (db < bestDist) {
                bestDist = db
                best = comp.pinB to normalizeNet(comp.spec.nodeB)
            }
        }
        return best
    }

    /**
     * Captures the current rendered [SchematicScene] coordinates as editable [CustomPinPlacement]s
     * so entering draw mode on an existing template preserves its exact visual layout.
     */
    fun snapshotPlacements(scene: SchematicScene): Pair<Map<String, CustomPinPlacement>, List<CustomWire>> {
        val placements = scene.components.associate { comp ->
            comp.spec.id to CustomPinPlacement(comp.pinA, comp.pinB)
        }
        val wires = scene.wires.map { w -> CustomWire(w.net, w.start, w.end) }
        return placements to wires
    }

    /**
     * Places a new component with finger drag or tap, automatically snapping endpoints to existing
     * pins/nets when nearby and allocating clean net names otherwise.
     */
    fun placeComponent(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        tool: DrawTool,
        rawStart: GridPoint,
        rawEnd: GridPoint,
    ): TouchEditResult {
        val kindKey = tool.kindKey ?: return TouchEditResult(circuit, placements, wires, "Kein Bauteil gewählt")
        val snapStart = findNearestPin(rawStart, scene)
        val snapEnd = findNearestPin(rawEnd, scene)

        val preferVertical = tool == DrawTool.VOLTAGE_SOURCE ||
            tool == DrawTool.CURRENT_SOURCE ||
            tool == DrawTool.CAPACITOR ||
            tool == DrawTool.THERMAL_CAPACITOR ||
            tool == DrawTool.HEAT_SOURCE

        val (pinA, pinB) = if (snapStart != null && snapEnd != null &&
            hypot(snapStart.first.x - snapEnd.first.x, snapStart.first.y - snapEnd.first.y) >= GRID_STEP
        ) {
            snapStart.first to snapEnd.first
        } else {
            normalizeComponentSpan(snapStart?.first ?: rawStart, snapEnd?.first ?: rawEnd, preferVertical)
        }

        val finalSnapA = findNearestPin(pinA, scene, radius = 14f)
        val finalSnapB = findNearestPin(pinB, scene, radius = 14f)

        val usedNets = circuit.components.flatMap { listOf(normalizeNet(it.nodeA), normalizeNet(it.nodeB)) }.toMutableSet()
        val id = nextComponentId(tool, circuit)
        val kind = defaultKindForTool(tool, circuit)

        val (nodeA, nodeB) = when {
            tool.isControl -> {
                val gate = circuit.components.firstOrNull {
                    it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Switch
                }?.id ?: "Q1"
                val sense = if ("OUT" in usedNets) "OUT" else "N1"
                sense to gate
            }
            tool == DrawTool.THERMAL_AMBIENT -> "TAMB" to "GND"
            tool == DrawTool.FIXED_TEMP -> (finalSnapA?.second ?: "CP") to "TAMB"
            tool == DrawTool.HEAT_SOURCE || tool == DrawTool.DEVICE_HEAT ->
                (finalSnapA?.second ?: "HS") to "TAMB"
            tool == DrawTool.THERMAL_RESISTOR || tool == DrawTool.THERMAL_CAPACITOR -> {
                val a = finalSnapA?.second ?: circuit.components.firstOrNull {
                    it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Diode
                }?.id ?: "HS"
                val b = finalSnapB?.second ?: "TAMB"
                a to b
            }
            else -> {
                val a = finalSnapA?.second ?: allocateFreshNet(tool, isFirstPin = true, usedNets)
                usedNets += a
                val b = finalSnapB?.second ?: allocateFreshNet(tool, isFirstPin = false, usedNets)
                a to b
            }
        }

        val spec = ComponentSpec(
            id = id,
            kind = kind,
            nodeA = nodeA,
            nodeB = nodeB,
        )
        val nextName = if (circuit.components.isEmpty() || circuit.name == "Empty Circuit") {
            "Eigenes Schema"
        } else {
            circuit.name
        }
        val nextCircuit = circuit.copy(
            name = nextName,
            components = circuit.components + spec,
        )
        val nextPlacements = placements + (id to CustomPinPlacement(pinA, pinB))
        return TouchEditResult(
            circuit = nextCircuit,
            placements = nextPlacements,
            wires = wires,
            message = "$id ($nodeA–$nodeB)",
            touchedComponentId = id,
        )
    }

    /**
     * Draws an orthogonal Manhattan wire from [rawStart] to [rawEnd] and electrically merges
     * the two endpoint nets so `jouleon-core` simulates the new connection immediately.
     */
    fun connectWire(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        rawStart: GridPoint,
        rawEnd: GridPoint,
    ): TouchEditResult {
        val snapA = findNearestPin(rawStart, scene, radius = WIRE_SNAP_RADIUS)
        val snapB = findNearestPin(rawEnd, scene, radius = WIRE_SNAP_RADIUS)
        val ptA = snapA?.first ?: snapToGrid(rawStart)
        val ptB = snapB?.first ?: snapToGrid(rawEnd)

        if (hypot(ptA.x - ptB.x, ptA.y - ptB.y) < GRID_STEP * 0.5f) {
            return TouchEditResult(circuit, placements, wires, "Draht zu kurz / Wire too short")
        }

        val netA = snapA?.second
        val netB = snapB?.second
        val mergedNet = pickDominantNet(netA, netB)

        val updatedCircuit = if (netA != null && netB != null && netA != netB) {
            val victim = if (mergedNet == netA) netB else netA
            renameNetInCircuit(circuit, from = victim, to = mergedNet)
        } else {
            circuit
        }

        val updatedWires = wires.map { w ->
            if (netA != null && netB != null && netA != netB) {
                val victim = if (mergedNet == netA) netB else netA
                renameWire(w, victim, mergedNet)
            } else {
                w
            }
        }.toMutableList()

        // Orthogonal L-route between ptA and ptB
        if (abs(ptA.x - ptB.x) < 1f || abs(ptA.y - ptB.y) < 1f) {
            updatedWires += CustomWire(mergedNet, ptA, ptB)
        } else {
            val corner = GridPoint(ptB.x, ptA.y)
            updatedWires += CustomWire(mergedNet, ptA, corner)
            updatedWires += CustomWire(mergedNet, corner, ptB)
        }

        val cleanWires = deduplicateWires(updatedWires)
        val msg = if (netA != null && netB != null && netA != netB) {
            "$netA ↔ $netB → $mergedNet"
        } else {
            "Wire → $mergedNet"
        }
        return TouchEditResult(updatedCircuit, placements, cleanWires, msg)
    }

    /**
     * Marks the pin/net nearest to [rawPt] as circuit ground (`GND`).
     */
    fun attachGround(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        rawPt: GridPoint,
    ): TouchEditResult {
        val snap = findNearestPin(rawPt, scene, radius = 44f)
            ?: return TouchEditResult(circuit, placements, wires, "Pin antippen / Tap a pin for GND")
        val oldNet = snap.second
        if (oldNet == "GND") {
            return TouchEditResult(circuit, placements, wires, "GND")
        }
        val updatedCircuit = renameNetInCircuit(circuit, from = oldNet, to = "GND")
        val updatedWires = wires.map { renameWire(it, oldNet, "GND") }
        return TouchEditResult(updatedCircuit, placements, updatedWires, "$oldNet → GND")
    }

    /**
     * Snaps a raw drag translation [rawDelta] to the 40-unit CAD grid while clamping both pins
     * inside the positive sheet (`>= GRID_STEP`).
     */
    fun snapMoveDelta(cur: CustomPinPlacement, rawDelta: GridPoint): GridPoint {
        val rawDx = round(rawDelta.x / GRID_STEP) * GRID_STEP
        val rawDy = round(rawDelta.y / GRID_STEP) * GRID_STEP
        val minX = minOf(cur.pinA.x, cur.pinB.x)
        val minY = minOf(cur.pinA.y, cur.pinB.y)
        val dx = if (minX + rawDx < GRID_STEP) GRID_STEP - minX else rawDx
        val dy = if (minY + rawDy < GRID_STEP) GRID_STEP - minY else rawDy
        return GridPoint(dx, dy)
    }

    /**
     * Pin positions of [compId] after a drag by [rawDelta]: on the grid, and exactly on the pin of
     * another component when one of its pins lands within [MERGE_RADIUS] of a pin it can join.
     */
    fun movedPlacement(scene: SchematicScene, compId: String, rawDelta: GridPoint): CustomPinPlacement? {
        val comp = scene.components.find { it.spec.id == compId } ?: return null
        val grid = snapMoveDelta(CustomPinPlacement(comp.pinA, comp.pinB), rawDelta)
        val a = comp.pinA.shifted(grid)
        val b = comp.pinB.shifted(grid)
        if (abs(grid.x) < 1f && abs(grid.y) < 1f) return CustomPinPlacement(a, b)
        // Parts of a template are not on the grid: close the rest of the gap, so that joined pins touch.
        val rest = mergeTarget(scene, compId, true, a)?.let { GridPoint(it.first.x - a.x, it.first.y - a.y) }
            ?: mergeTarget(scene, compId, false, b)?.let { GridPoint(it.first.x - b.x, it.first.y - b.y) }
            ?: GridPoint(0f, 0f)
        return CustomPinPlacement(a.shifted(rest), b.shifted(rest))
    }

    /**
     * Pin of another component that pin A or B of [compId] joins at [pt], with its net name. Only pins
     * of the same domain join: a thermal node never becomes an electrical net, and a controller reads
     * its nets by name, so moving it changes no net. Two thermal nodes that both need their name do
     * not join either ([canJoinThermal]).
     */
    fun mergeTarget(
        scene: SchematicScene,
        compId: String,
        isPinA: Boolean,
        pt: GridPoint,
        radius: Float = MERGE_RADIUS,
    ): Pair<GridPoint, String>? {
        val comp = scene.components.find { it.spec.id == compId } ?: return null
        if (comp.spec.kind.isControl()) return null
        val candidates = scene.components.filter {
            it.spec.id != compId && !it.spec.kind.isControl() &&
                it.spec.kind.isThermal() == comp.spec.kind.isThermal()
        }
        val hit = findNearestPin(pt, scene.copy(components = candidates), radius) ?: return null
        val own = normalizeNet(if (isPinA) comp.spec.nodeA else comp.spec.nodeB)
        val joins = !comp.spec.kind.isThermal() || canJoinThermal(own, hit.second, scene.components.map { it.spec })
        return hit.takeIf { joins }
    }

    /**
     * Wires of [scene] after [compId] moved to [target]. Wire ends on its pins follow. Where the old
     * position of a pin still carries something else (a pin of another component or a rail passing
     * through), the wires stay and a new wire leads from there to the moved pin.
     */
    fun rerouteWires(scene: SchematicScene, compId: String, target: CustomPinPlacement): List<CustomWire> {
        val wires = scene.wires.map { CustomWire(it.net, it.start, it.end) }
        val comp = scene.components.find { it.spec.id == compId } ?: return wires
        val others = scene.components.filter { it.spec.id != compId }.flatMap { o ->
            listOf(
                Triple(o.pinA, normalizeNet(o.spec.nodeA), domainPrefix(o.spec.kind)),
                Triple(o.pinB, normalizeNet(o.spec.nodeB), domainPrefix(o.spec.kind)),
            )
        }
        val prefix = domainPrefix(comp.spec.kind)

        val following = mutableListOf<Pair<GridPoint, GridPoint>>()
        val bridges = mutableListOf<CustomWire>()
        for ((old, new, rawNet) in listOf(
            Triple(comp.pinA, target.pinA, comp.spec.nodeA),
            Triple(comp.pinB, target.pinB, comp.spec.nodeB),
        )) {
            val net = normalizeNet(rawNet)
            val touchingPin = others.firstOrNull { (pt, otherNet, otherPrefix) ->
                otherNet == net && otherPrefix == prefix && hypot(pt.x - old.x, pt.y - old.y) < MERGE_RADIUS
            }?.first
            val sameNet = wires.filter { plainNet(it.net) == net }
            val onRail = sameNet.any { insideSegment(old, it) }
            val ownWireIsRail = sameNet.any { w ->
                (pointsClose(w.start, old) || pointsClose(w.end, old)) &&
                    (
                        others.any { it.second == net && insideSegment(it.first, w) } ||
                            sameNet.any { it !== w && (insideSegment(it.start, w) || insideSegment(it.end, w)) }
                        )
            }
            if (touchingPin != null || onRail || ownWireIsRail) {
                val name = sameNet.firstOrNull()?.net ?: if (net == "GND") net else "$prefix$net"
                bridges += orthogonalWires(name, touchingPin ?: old, new)
            } else {
                following += old to new
            }
        }

        val out = mutableListOf<CustomWire>()
        for (w in wires) {
            val start = following.firstOrNull { pointsClose(w.start, it.first) }?.second ?: w.start
            val end = following.firstOrNull { pointsClose(w.end, it.first) }?.second ?: w.end
            if (start == w.start && end == w.end) out += w else out += orthogonalWires(w.net, start, end)
        }
        return deduplicateWires(out + bridges)
    }

    /**
     * Moves [compId] by a grid-snapped translation. Its drawn connections stay ([rerouteWires]), and
     * a pin that lands on a pin of another component joins the two nets ([mergeTarget]).
     */
    fun moveComponent(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
        rawDelta: GridPoint,
    ): TouchEditResult {
        val unchanged = TouchEditResult(circuit, placements, wires, compId)
        val comp = scene.components.find { it.spec.id == compId } ?: return unchanged
        val target = movedPlacement(scene, compId, rawDelta) ?: return unchanged
        if (pointsClose(target.pinA, comp.pinA, 1f) && pointsClose(target.pinB, comp.pinB, 1f)) return unchanged

        var nextCircuit = circuit
        var nextWires = rerouteWires(scene, compId, target)
        val renamed = mutableListOf<Pair<String, String>>()
        val isThermal = comp.spec.kind.isThermal()
        for (isPinA in listOf(true, false)) {
            val pin = if (isPinA) target.pinA else target.pinB
            val hit = mergeTarget(scene, compId, isPinA, pin, TOUCH_RADIUS) ?: continue
            // Read both nets from the current netlist: the first pin may have renamed them.
            val spec = nextCircuit.components.firstOrNull { it.id == compId } ?: continue
            val own = normalizeNet(if (isPinA) spec.nodeA else spec.nodeB)
            val other = renamed.fold(hit.second) { net, (from, to) -> if (net == from) to else net }
            if (own == other || (isThermal && !canJoinThermal(own, other, nextCircuit.components))) continue
            val dominant = if (isThermal) pickThermalNode(own, other, nextCircuit) else pickDominantNet(own, other)
            val victim = if (dominant == own) other else own
            nextCircuit = renameNetInDomain(nextCircuit, victim, dominant, isThermal)
            val electricalNets = nextCircuit.components.filterNot { it.kind.isThermal() }
                .flatMap { listOf(normalizeNet(it.nodeA), normalizeNet(it.nodeB)) }
            nextWires = nextWires.map { w ->
                val inDomain = if (isThermal) {
                    w.net.startsWith("TH:") || victim !in electricalNets
                } else {
                    !w.net.startsWith("TH:")
                }
                if (inDomain) renameWire(w, victim, dominant) else w
            }
            renamed += victim to dominant
        }

        val suffix = if (renamed.isEmpty()) "" else renamed.joinToString(", ", " (", ")") { (from, to) -> "$from→$to" }
        return TouchEditResult(
            circuit = nextCircuit,
            placements = placements + (compId to target),
            wires = nextWires,
            message = "↔ $compId$suffix",
            touchedComponentId = compId,
        )
    }

    /**
     * Deletes [compId] and removes any custom wire segments belonging to nets that no longer
     * have any pins on the remaining components.
     */
    fun deleteComponent(
        circuit: CircuitSpec,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
    ): TouchEditResult {
        val nextCircuit = circuit.copy(
            components = circuit.components.filterNot { it.id == compId },
        )
        val nextPlacements = placements - compId
        val activeNets = nextCircuit.components
            .flatMap { listOf(normalizeNet(it.nodeA), normalizeNet(it.nodeB)) }
            .toSet()
        val nextWires = wires.filter { plainNet(it.net) in activeNets }
        return TouchEditResult(
            circuit = nextCircuit,
            placements = nextPlacements,
            wires = nextWires,
            message = "✕ $compId",
        )
    }

    /**
     * Rotates a finger-placed component by 90° around its center.
     */
    fun rotateComponent(
        placements: Map<String, CustomPinPlacement>,
        compId: String,
    ): Map<String, CustomPinPlacement> {
        val cur = placements[compId] ?: return placements
        val cx = (cur.pinA.x + cur.pinB.x) * 0.5f
        val cy = (cur.pinA.y + cur.pinB.y) * 0.5f
        val dx = cur.pinB.x - cur.pinA.x
        val dy = cur.pinB.y - cur.pinA.y
        val newA = snapToGrid(GridPoint(cx + dy * 0.5f, cy - dx * 0.5f))
        val newB = snapToGrid(GridPoint(cx - dy * 0.5f, cy + dx * 0.5f))
        return placements + (compId to CustomPinPlacement(newA, newB))
    }

    private fun GridPoint.shifted(d: GridPoint): GridPoint = GridPoint(x + d.x, y + d.y)

    /** Prefix of a net in a scene, as `SchematicLayout` writes it. */
    private fun domainPrefix(kind: ComponentKind): String = when {
        kind.isControl() -> "CTRL:"
        kind.isThermal() -> "TH:"
        else -> ""
    }

    /** Net name of a wire without the prefix of its domain. */
    private fun plainNet(wireNet: String): String =
        normalizeNet(wireNet.removePrefix("TH:").removePrefix("CTRL:"))

    /** `true` if [p] lies on [w] but not on one of its ends. */
    private fun insideSegment(p: GridPoint, w: CustomWire, tol: Float = 2.5f): Boolean {
        if (pointsClose(p, w.start, tol) || pointsClose(p, w.end, tol)) return false
        val dx = w.end.x - w.start.x
        val dy = w.end.y - w.start.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1f) return false
        val t = ((p.x - w.start.x) * dx + (p.y - w.start.y) * dy) / lenSq
        return t in 0f..1f && hypot(p.x - w.start.x - t * dx, p.y - w.start.y - t * dy) <= tol
    }

    /** One wire, or two with a corner when [a] and [b] are not in line. */
    private fun orthogonalWires(net: String, a: GridPoint, b: GridPoint): List<CustomWire> {
        if (hypot(a.x - b.x, a.y - b.y) < 1f) return emptyList()
        if (abs(a.x - b.x) < 1f || abs(a.y - b.y) < 1f) return listOf(CustomWire(net, a, b))
        val corner = GridPoint(b.x, a.y)
        return listOf(CustomWire(net, a, corner), CustomWire(net, corner, b))
    }

    private fun pointsClose(a: GridPoint, b: GridPoint, tol: Float = 2.5f): Boolean =
        hypot(a.x - b.x, a.y - b.y) <= tol

    private fun deduplicateWires(wires: List<CustomWire>): List<CustomWire> {
        val out = mutableListOf<CustomWire>()
        for (w in wires) {
            if (hypot(w.start.x - w.end.x, w.start.y - w.end.y) < 1f) continue
            val dup = out.any {
                (pointsClose(it.start, w.start) && pointsClose(it.end, w.end)) ||
                    (pointsClose(it.start, w.end) && pointsClose(it.end, w.start))
            }
            if (!dup) out += w
        }
        return out
    }

    fun renameNetInCircuit(circuit: CircuitSpec, from: String, to: String): CircuitSpec {
        val normFrom = normalizeNet(from)
        val normTo = normalizeNet(to)
        return circuit.copy(
            components = circuit.components.map { c ->
                c.copy(
                    nodeA = if (normalizeNet(c.nodeA) == normFrom) normTo else c.nodeA,
                    nodeB = if (normalizeNet(c.nodeB) == normFrom) normTo else c.nodeB,
                    nodeC = c.nodeC?.let { if (normalizeNet(it) == normFrom) normTo else it },
                    nodeD = c.nodeD?.let { if (normalizeNet(it) == normFrom) normTo else it },
                )
            },
        )
    }

    /** Renames a net of one domain only: a thermal node and an electrical net may have the same name. */
    private fun renameNetInDomain(circuit: CircuitSpec, from: String, to: String, thermal: Boolean): CircuitSpec {
        val inside = circuit.components.filter { it.kind.isThermal() == thermal }
        val renamed = renameNetInCircuit(circuit.copy(components = inside), from, to)
            .components.associateBy { it.id }
        return circuit.copy(components = circuit.components.map { renamed[it.id] ?: it })
    }

    private val AMBIENT_NODES = listOf("TAMB", "GND")

    private fun deviceIds(components: List<ComponentSpec>): Set<String> =
        components.filterNot { it.kind.isNonElectrical() }.map { it.id.uppercase() }.toSet()

    /**
     * `false` if joining [a] and [b] would take away the junction node of a device: `jouleon-core`
     * finds the heat path of a device by the name of this node.
     */
    private fun canJoinThermal(a: String, b: String, components: List<ComponentSpec>): Boolean {
        val devices = deviceIds(components)
        fun needsName(net: String) = net in devices || net in AMBIENT_NODES
        return a == b || !needsName(a) || !needsName(b) || (a !in devices && b !in devices)
    }

    /** Renames the net of a wire and keeps the prefix of its domain. */
    private fun renameWire(w: CustomWire, from: String, to: String): CustomWire =
        if (plainNet(w.net) == normalizeNet(from)) {
            w.copy(net = w.net.substring(0, w.net.indexOf(':') + 1) + normalizeNet(to))
        } else {
            w
        }

    /** Ambient wins, then the junction of a device (its losses are found by this name), then [a]. */
    private fun pickThermalNode(a: String, b: String, circuit: CircuitSpec): String {
        for (fixed in AMBIENT_NODES) if (a == fixed || b == fixed) return fixed
        val devices = deviceIds(circuit.components)
        return if (b in devices && a !in devices) b else a
    }

    private fun pickDominantNet(a: String?, b: String?): String {
        val list = listOfNotNull(a, b)
        if ("GND" in list) return "GND"
        if ("IN" in list) return "IN"
        if ("OUT" in list) return "OUT"
        if ("SW" in list) return "SW"
        return list.firstOrNull() ?: "N1"
    }

    private fun allocateFreshNet(tool: DrawTool, isFirstPin: Boolean, used: Set<String>): String {
        if ((tool == DrawTool.VOLTAGE_SOURCE || tool == DrawTool.CURRENT_SOURCE) && !isFirstPin) {
            return "GND"
        }
        if ((tool == DrawTool.VOLTAGE_SOURCE || tool == DrawTool.CURRENT_SOURCE) && isFirstPin && "IN" !in used) {
            return "IN"
        }
        if (tool == DrawTool.CAPACITOR && !isFirstPin) {
            return "GND"
        }
        if (!isFirstPin && "OUT" !in used && used.isNotEmpty()) {
            return "OUT"
        }
        var idx = 1
        while ("N$idx" in used) idx++
        return "N$idx"
    }

    private fun nextComponentId(tool: DrawTool, circuit: CircuitSpec): String {
        val prefix = when (tool) {
            DrawTool.RESISTOR -> "R"
            DrawTool.CAPACITOR -> "C"
            DrawTool.INDUCTOR -> "L"
            DrawTool.VOLTAGE_SOURCE -> "V"
            DrawTool.CURRENT_SOURCE -> "I"
            DrawTool.DIODE -> "D"
            DrawTool.MOSFET -> "Q"
            DrawTool.PI_CONTROLLER -> "CTRL"
            DrawTool.THERMAL_RESISTOR -> "RTH"
            DrawTool.THERMAL_CAPACITOR -> "CTH"
            DrawTool.THERMAL_AMBIENT -> "TA"
            DrawTool.DEVICE_HEAT -> "DH"
            DrawTool.FIXED_TEMP -> "TF"
            DrawTool.HEAT_SOURCE -> "QH"
            else -> "X"
        }
        val used = circuit.components.map { it.id.uppercase() }.toSet()
        var idx = 1
        while ("$prefix$idx" in used) idx++
        return "$prefix$idx"
    }

    private fun defaultKindForTool(tool: DrawTool, circuit: CircuitSpec): ComponentKind = when (tool) {
        DrawTool.RESISTOR -> ComponentKind.Resistor(r = 1_000.0)
        DrawTool.CAPACITOR -> ComponentKind.Capacitor(c = 10e-6)
        DrawTool.INDUCTOR -> ComponentKind.Inductor(l = 100e-6)
        DrawTool.VOLTAGE_SOURCE -> ComponentKind.VoltageSource(SourceWaveform.Step(v0 = 0.0, v1 = 12.0))
        DrawTool.CURRENT_SOURCE -> ComponentKind.CurrentSource(SourceWaveform.Dc(value = 0.1))
        DrawTool.DIODE -> ComponentKind.Diode(vF0 = 0.7)
        DrawTool.MOSFET -> ComponentKind.Mosfet(fSw = 50_000.0, duty = 0.5)
        DrawTool.PI_CONTROLLER -> {
            val gate = circuit.components.firstOrNull {
                it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Switch
            }?.id ?: "Q1"
            ComponentKind.PiController(vRef = 12.0, targetGate = gate)
        }
        DrawTool.THERMAL_RESISTOR -> ComponentKind.ThermalResistor(rTh = 10.0)
        DrawTool.THERMAL_CAPACITOR -> ComponentKind.ThermalCapacitor(cTh = 2.0)
        DrawTool.THERMAL_AMBIENT -> ComponentKind.ThermalAmbient(tAmbC = 25.0)
        DrawTool.DEVICE_HEAT -> {
            val dev = circuit.components.firstOrNull {
                it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Diode || it.kind is ComponentKind.Switch
            }?.id ?: "Q1"
            ComponentKind.DeviceHeat(device = dev)
        }
        DrawTool.FIXED_TEMP -> ComponentKind.FixedTemperature(tC = 60.0)
        DrawTool.HEAT_SOURCE -> ComponentKind.HeatSource(pW = 5.0)
        else -> ComponentKind.Resistor(r = 1_000.0)
    }

    private fun normalizeNet(raw: String): String {
        val t = raw.trim().uppercase()
        return if (t == "0" || t == "GROUND") "GND" else t
    }
}
