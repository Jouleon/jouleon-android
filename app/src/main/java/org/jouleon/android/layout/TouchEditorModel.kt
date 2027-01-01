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
                if (w.net.equals(victim, ignoreCase = true)) w.copy(net = mergedNet) else w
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
        val updatedWires = wires.map { if (it.net.equals(oldNet, ignoreCase = true)) it.copy(net = "GND") else it }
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
     * Moves [compId] by a grid-snapped translation, keeps any custom wire endpoints attached to
     * its pins orthogonally connected, and magnetically merges nets if a moved pin lands directly
     * onto another component's pin.
     */
    fun moveComponent(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
        rawDelta: GridPoint,
    ): TouchEditResult {
        val cur = placements[compId] ?: scene.components.find { it.spec.id == compId }?.let {
            CustomPinPlacement(it.pinA, it.pinB)
        } ?: return TouchEditResult(circuit, placements, wires, compId)

        val delta = snapMoveDelta(cur, rawDelta)
        if (abs(delta.x) < 1f && abs(delta.y) < 1f) {
            return TouchEditResult(circuit, placements, wires, compId)
        }

        val newA = GridPoint(cur.pinA.x + delta.x, cur.pinA.y + delta.y)
        val newB = GridPoint(cur.pinB.x + delta.x, cur.pinB.y + delta.y)
        val nextPlacements = placements + (compId to CustomPinPlacement(newA, newB))

        // Rubber-band any custom wire endpoints that were sitting on cur.pinA or cur.pinB
        val reroutedWires = mutableListOf<CustomWire>()
        for (w in wires) {
            val sAtA = pointsClose(w.start, cur.pinA)
            val sAtB = pointsClose(w.start, cur.pinB)
            val eAtA = pointsClose(w.end, cur.pinA)
            val eAtB = pointsClose(w.end, cur.pinB)
            val ns = when {
                sAtA -> newA
                sAtB -> newB
                else -> w.start
            }
            val ne = when {
                eAtA -> newA
                eAtB -> newB
                else -> w.end
            }
            if (hypot(ns.x - ne.x, ns.y - ne.y) < 1f) continue
            if (abs(ns.x - ne.x) < 1f || abs(ns.y - ne.y) < 1f) {
                reroutedWires += w.copy(start = ns, end = ne)
            } else {
                val corner = GridPoint(ne.x, ns.y)
                reroutedWires += w.copy(start = ns, end = corner)
                reroutedWires += w.copy(start = corner, end = ne)
            }
        }

        // Magnetic auto-connect: if either moved pin lands directly on another component's pin, merge nets
        var nextCircuit = circuit
        var nextWires: List<CustomWire> = deduplicateWires(reroutedWires)
        val otherScene = scene.copy(components = scene.components.filterNot { it.spec.id == compId })
        val movedSpec = nextCircuit.components.find { it.id == compId }
        val mergedNotes = mutableListOf<String>()

        if (movedSpec != null) {
            val snapPinA = findNearestPin(newA, otherScene, radius = 14f)
            if (snapPinA != null) {
                val curNetA = normalizeNet(nextCircuit.components.first { it.id == compId }.nodeA)
                val targetNet = snapPinA.second
                if (curNetA != targetNet) {
                    val dominant = pickDominantNet(curNetA, targetNet)
                    val victim = if (dominant == curNetA) targetNet else curNetA
                    nextCircuit = renameNetInCircuit(nextCircuit, from = victim, to = dominant)
                    nextWires = nextWires.map { w ->
                        if (w.net.equals(victim, ignoreCase = true)) w.copy(net = dominant) else w
                    }
                    mergedNotes += "$victim→$dominant"
                }
            }
            val snapPinB = findNearestPin(newB, otherScene, radius = 14f)
            if (snapPinB != null) {
                val curNetB = normalizeNet(nextCircuit.components.first { it.id == compId }.nodeB)
                val targetNet = snapPinB.second
                if (curNetB != targetNet) {
                    val dominant = pickDominantNet(curNetB, targetNet)
                    val victim = if (dominant == curNetB) targetNet else curNetB
                    nextCircuit = renameNetInCircuit(nextCircuit, from = victim, to = dominant)
                    nextWires = nextWires.map { w ->
                        if (w.net.equals(victim, ignoreCase = true)) w.copy(net = dominant) else w
                    }
                    mergedNotes += "$victim→$dominant"
                }
            }
        }

        val suffix = if (mergedNotes.isNotEmpty()) " (${mergedNotes.joinToString(", ")})" else ""
        return TouchEditResult(
            circuit = nextCircuit,
            placements = nextPlacements,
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
        val nextWires = wires.filter { normalizeNet(it.net) in activeNets }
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
