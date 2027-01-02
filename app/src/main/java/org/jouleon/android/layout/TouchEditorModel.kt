package org.jouleon.android.layout

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.SourceWaveform
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round

/**
 * Interactive finger-drawing tools available inside the Schematic Editor.
 */
enum class DrawTool(
    val hintDe: String,
    val hintEn: String,
    val kindKey: String? = null,
    val isThermal: Boolean = false,
    val isControl: Boolean = false,
) {
    SELECT(
        "Bearbeiten: ziehen = verschieben · tippen = Wert, bei Leitungen Ecke umklappen",
        "Edit: drag = move · tap = value, on a wire flip its corner",
    ),
    WIRE("Leitung: von Pin zu Pin ziehen, die Ecke folgt dem Finger", "Wire: drag from pin to pin, the corner follows the finger"),
    GND("Masse (GND): Pin antippen · 2 Finger = Zoom", "Ground (GND): tap a pin · 2 fingers = zoom"),
    RESISTOR("Widerstand (1 kΩ): ziehen oder tippen", "Resistor (1 kΩ): drag or tap", "resistor"),
    CAPACITOR("Kondensator (10 µF): ziehen oder tippen", "Capacitor (10 µF): drag or tap", "capacitor"),
    INDUCTOR("Spule (100 µH): ziehen oder tippen", "Inductor (100 µH): drag or tap", "inductor"),
    VOLTAGE_SOURCE("Spannungsquelle (12 V): ziehen oder tippen", "Voltage source (12 V): drag or tap", "voltage_source"),
    CURRENT_SOURCE("Stromquelle (100 mA): ziehen oder tippen", "Current source (100 mA): drag or tap", "current_source"),
    DIODE("Diode (Durchlassspannung 0,7 V): ziehen oder tippen", "Diode (forward voltage 0.7 V): drag or tap", "diode"),
    MOSFET("MOSFET (50 kHz): ziehen oder tippen", "MOSFET (50 kHz): drag or tap", "mosfet"),
    PI_CONTROLLER("PI-Regler (12 V): ziehen oder tippen", "PI controller (12 V): drag or tap", "pi_controller", isControl = true),
    THERMAL_RESISTOR("Wärmewiderstand, Kühlkörper (10 K/W): ziehen oder tippen", "Thermal resistance, heat sink (10 K/W): drag or tap", "thermal_resistor", isThermal = true),
    THERMAL_CAPACITOR("Wärmekapazität (2 J/K): ziehen oder tippen", "Heat capacity (2 J/K): drag or tap", "thermal_capacitor", isThermal = true),
    THERMAL_AMBIENT("Umgebungstemperatur (25 °C): ziehen oder tippen", "Ambient temperature (25 °C): drag or tap", "thermal_ambient", isThermal = true),
    DEVICE_HEAT("Verluste des Halbleiters Q1: ziehen oder tippen", "Losses of semiconductor Q1: drag or tap", "device_heat", isThermal = true),
    FIXED_TEMP("Feste Temperatur (60 °C): ziehen oder tippen", "Fixed temperature (60 °C): drag or tap", "fixed_temperature", isThermal = true),
    HEAT_SOURCE("Wärmequelle (5 W): ziehen oder tippen", "Heat source (5 W): drag or tap", "heat_source", isThermal = true),
    DELETE("Löschen: Bauteil, Leitung oder Masse antippen", "Delete: tap a part, a wire or a ground"),
    ;

    val isComponent: Boolean get() = kindKey != null

    /** A tap places the part upright, as these parts usually lead to ground or ambient. */
    val prefersVertical: Boolean
        get() = this in listOf(VOLTAGE_SOURCE, CURRENT_SOURCE, CAPACITOR, THERMAL_CAPACITOR, HEAT_SOURCE)

    /** What the tool does, with the full name of the part. */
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
    /** `true` if nothing was changed; [message] says why. */
    val refused: Boolean = false,
)

/** Nets of the three domains never become one, whatever their names are. */
enum class NetDomain(val prefix: String) {
    ELECTRICAL(""),
    THERMAL("TH:"),
    CONTROL("CTRL:"),
    ;

    companion object {
        fun of(kind: ComponentKind): NetDomain = when {
            kind.isControl() -> CONTROL
            kind.isThermal() -> THERMAL
            else -> ELECTRICAL
        }

        /** Domain of a wire from the prefix that the layout writes before its net. */
        fun ofWire(net: String): NetDomain = when {
            net.startsWith(THERMAL.prefix) -> THERMAL
            net.startsWith(CONTROL.prefix) -> CONTROL
            else -> ELECTRICAL
        }
    }
}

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

    /** A tap this close to a pin or wire attaches the new part there, in scene units. */
    const val TAP_RADIUS = 20f

    /** Shortest part, pin to pin, in scene units. */
    private const val MIN_SPAN = 80f

    /** Smallest coordinate of a pin. */
    private const val EDGE = 20f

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
     * Place where a pin or a wire end can connect: a pin, or a point on a wire ([wire] is set).
     * [net] is the plain net name.
     */
    data class Connection(
        val point: GridPoint,
        val net: String,
        val domain: NetDomain,
        val isPinA: Boolean = true,
        val compId: String? = null,
        val wire: CustomWire? = null,
    )

    /**
     * Nearest place to connect within [radius] of [pt] that [accept] allows. Pins win over wires.
     * On a wire the point sits on the grid along the wire, unless [exact] asks for the closest one.
     */
    fun findConnection(
        scene: SchematicScene,
        pt: GridPoint,
        radius: Float,
        exact: Boolean = false,
        accept: (Connection) -> Boolean = { true },
    ): Connection? {
        val pin = pinConnections(scene).filter(accept).minByOrNull { distance(it.point, pt) }
        if (pin != null && distance(pin.point, pt) < radius) return pin
        return scene.wires.mapNotNull { w ->
            val wire = CustomWire(w.net, w.start, w.end)
            val closest = pointOnWire(wire, pt, onGrid = false)
            val hit = Connection(
                point = if (exact) closest else pointOnWire(wire, pt, onGrid = true),
                net = plainNet(w.net),
                domain = NetDomain.ofWire(w.net),
                wire = wire,
            )
            if (distance(closest, pt) < radius && accept(hit)) hit to distance(closest, pt) else null
        }.minByOrNull { it.second }?.first
    }

    internal fun pinConnections(scene: SchematicScene): List<Connection> = scene.components.flatMap { c ->
        val domain = NetDomain.of(c.spec.kind)
        listOf(
            Connection(c.pinA, normalizeNet(c.spec.nodeA), domain, true, c.spec.id),
            Connection(c.pinB, normalizeNet(c.spec.nodeB), domain, false, c.spec.id),
        )
    }

    private fun pointOnWire(w: CustomWire, pt: GridPoint, onGrid: Boolean): GridPoint {
        fun along(v: Float, a: Float, b: Float): Float {
            val stop = if (onGrid) round(v / GRID_STEP) * GRID_STEP else v
            return stop.coerceIn(minOf(a, b), maxOf(a, b))
        }
        return when {
            abs(w.start.y - w.end.y) < 1f -> GridPoint(along(pt.x, w.start.x, w.end.x), w.start.y)
            abs(w.start.x - w.end.x) < 1f -> GridPoint(w.start.x, along(pt.y, w.start.y, w.end.y))
            else -> {
                val dx = w.end.x - w.start.x
                val dy = w.end.y - w.start.y
                val t = (((pt.x - w.start.x) * dx + (pt.y - w.start.y) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
                GridPoint(w.start.x + t * dx, w.start.y + t * dy)
            }
        }
    }

    /** A point on a wire slides along it until it is in line with [other], if the wire is long enough. */
    private fun alignedWith(c: Connection, other: GridPoint): GridPoint {
        val w = c.wire ?: return c.point
        val onWire = pointOnWire(w, other, onGrid = false)
        return if (abs(onWire.x - other.x) < 1f || abs(onWire.y - other.y) < 1f) onWire else c.point
    }

    /** Domain whose nets pin A or B of a new part with [tool] can join; `null` if it joins none. */
    private fun joinDomain(tool: DrawTool, isPinA: Boolean): NetDomain? = when {
        // Their pin B is the ambient or ground by definition.
        !isPinA && tool in listOf(DrawTool.THERMAL_AMBIENT, DrawTool.FIXED_TEMP, DrawTool.DEVICE_HEAT) -> null
        tool.isThermal -> NetDomain.THERMAL
        // A controller reads the voltage at pin A. Pin B is the name of the switch it drives.
        tool.isControl -> if (isPinA) NetDomain.ELECTRICAL else null
        else -> NetDomain.ELECTRICAL
    }

    /**
     * Pins of a new part for a drag from [rawStart] to [rawEnd] or a tap (both equal). An end near a
     * pin or a wire sits exactly on it; otherwise it sits on the grid. A tap on a pin or a wire
     * attaches the part there and leads it away into free space.
     */
    fun placementFor(scene: SchematicScene, tool: DrawTool, rawStart: GridPoint, rawEnd: GridPoint): CustomPinPlacement {
        fun hit(pt: GridPoint, isPinA: Boolean, radius: Float): Connection? {
            val domain = joinDomain(tool, isPinA) ?: return null
            return findConnection(scene, pt, radius) { it.domain == domain }
        }
        val preferVertical = tool.prefersVertical
        if (distance(rawStart, rawEnd) < GRID_STEP * 0.9f) {
            val on = hit(rawStart, true, TAP_RADIUS)
                ?: return closeGaps(scene, tool, normalizeComponentSpan(rawStart, rawStart, preferVertical))
            return CustomPinPlacement(on.point, freeEnd(scene, on, preferVertical))
        }

        val start = hit(rawStart, true, SNAP_RADIUS)
        val end = hit(rawEnd, false, SNAP_RADIUS)
        if (start != null && end != null) {
            val b = alignedWith(end, start.point)
            val a = alignedWith(start, b)
            if (distance(a, b) >= GRID_STEP) return CustomPinPlacement(a, b)
        }
        val anchor = start?.point ?: end?.point
            ?: return closeGaps(scene, tool, normalizeComponentSpan(rawStart, rawEnd, preferVertical))
        // One end is given: the other one lies in line with it, on the grid in this direction.
        val free = snapToGrid(if (start != null) rawEnd else rawStart)
        val dx = free.x - anchor.x
        val dy = free.y - anchor.y
        fun span(d: Float) = if (d < 0f) minOf(d, -MIN_SPAN) else maxOf(d, MIN_SPAN)
        val other = if (abs(dx) >= abs(dy)) GridPoint(anchor.x + span(dx), anchor.y) else GridPoint(anchor.x, anchor.y + span(dy))
        val inside = GridPoint(other.x.coerceAtLeast(EDGE), other.y.coerceAtLeast(EDGE))
        return if (start != null) CustomPinPlacement(anchor, inside) else CustomPinPlacement(inside, anchor)
    }

    /** Part whose body is at [pt]; `null` near its pins, where a tap attaches a new part. */
    fun componentAt(scene: SchematicScene, pt: GridPoint): ComponentSpec? = scene.components.find { c ->
        WireRouter.onSegment(pt, c.pinA, c.pinB, TAP_RADIUS) &&
            distance(pt, c.pinA) >= TAP_RADIUS && distance(pt, c.pinB) >= TAP_RADIUS
    }?.spec

    /** Moves a part that is placed close to a pin or wire exactly onto it, so that no small gap stays. */
    private fun closeGaps(scene: SchematicScene, tool: DrawTool, span: Pair<GridPoint, GridPoint>): CustomPinPlacement {
        for ((pt, isPinA) in listOf(span.first to true, span.second to false)) {
            val domain = joinDomain(tool, isPinA) ?: continue
            val hit = findConnection(scene, pt, MERGE_RADIUS, exact = true) { it.domain == domain } ?: continue
            val rest = GridPoint(hit.point.x - pt.x, hit.point.y - pt.y)
            return CustomPinPlacement(span.first.shifted(rest), span.second.shifted(rest))
        }
        return CustomPinPlacement(span.first, span.second)
    }

    /** Other pin of a part that is attached at [on]: the first direction that is free. */
    private fun freeEnd(scene: SchematicScene, on: Connection, preferVertical: Boolean): GridPoint {
        val right = GridPoint(1f, 0f)
        val down = GridPoint(0f, 1f)
        val left = GridPoint(-1f, 0f)
        val up = GridPoint(0f, -1f)
        val comp = scene.components.find { it.spec.id == on.compId }
        val away = comp?.let {
            val from = if (on.isPinA) it.pinB else it.pinA
            when {
                abs(on.point.x - from.x) >= abs(on.point.y - from.y) -> if (on.point.x >= from.x) right else left
                else -> if (on.point.y >= from.y) down else up
            }
        }
        val across = on.wire?.let { if (abs(it.start.y - it.end.y) < 1f) listOf(down, up) else listOf(right, left) }
        val order = (across ?: (if (preferVertical) listOf(down, away, right) else listOf(away, right, down))) +
            listOf(right, down, left, up)
        val lines = scene.components.map { it.pinA to it.pinB } + scene.wires.map { it.start to it.end }
        val ends = order.filterNotNull().distinct()
            .map { GridPoint(on.point.x + it.x * DEFAULT_SPAN, on.point.y + it.y * DEFAULT_SPAN) }
            .filter { it.x >= EDGE && it.y >= EDGE }
        return ends.firstOrNull { end ->
            val probes = (1..6).map { k ->
                GridPoint(on.point.x + (end.x - on.point.x) * k / 6f, on.point.y + (end.y - on.point.y) * k / 6f)
            }
            lines.none { (s, e) -> probes.any { WireRouter.onSegment(it, s, e, tol = 10f) } }
        } ?: ends.first()
    }

    /** Net that pin A or B of a new part with [tool] joins at [pt]; `null` if nothing is there. */
    fun netAt(scene: SchematicScene, tool: DrawTool, pt: GridPoint, isPinA: Boolean): String? {
        val domain = joinDomain(tool, isPinA) ?: return null
        return findConnection(scene, pt, TOUCH_RADIUS, exact = true) { it.domain == domain }?.net
    }

    /**
     * Places a new component with finger drag or tap ([placementFor]). Its pins join the nets of the
     * pins and wires they lie on; other pins get a new net name.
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
        if (!tool.isComponent) return TouchEditResult(circuit, placements, wires, "Kein Bauteil gewählt")
        fun refused(message: String) = TouchEditResult(circuit, placements, wires, message, refused = true)
        val placement = placementFor(scene, tool, rawStart, rawEnd)
        coveredPart(scene, placement, null)?.let { return refused(coveredMessage(it)) }
        val netA = netAt(scene, tool, placement.pinA, isPinA = true)
        val netB = netAt(scene, tool, placement.pinB, isPinA = false)

        if (tool == DrawTool.THERMAL_AMBIENT && netA != null && netA !in AMBIENT_NODES) {
            // The node it is placed on becomes the ambient.
            val join = joinNets(circuit, wires, "TAMB", netA, NetDomain.THERMAL)
                ?: return refused("$netA ist eine Sperrschicht / $netA is a junction")
            val named = SchematicLayout.layout(join.circuit, placements, join.wires)
            return placeComponent(join.circuit, named, placements, join.wires, tool, rawStart, rawEnd)
        }

        val usedNets = usedNets(circuit, wires).toMutableSet()
        val id = nextComponentId(tool, circuit)
        val kind = defaultKindForTool(tool, circuit)

        val (nodeA, nodeB) = when {
            tool.isControl -> {
                val gate = circuit.components.firstOrNull {
                    it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Switch
                }?.id ?: "Q1"
                val sense = netA ?: if ("OUT" in usedNets) "OUT" else "N1"
                sense to gate
            }
            tool == DrawTool.THERMAL_AMBIENT -> "TAMB" to "GND"
            tool == DrawTool.FIXED_TEMP -> (netA ?: "CP") to "TAMB"
            tool == DrawTool.HEAT_SOURCE || tool == DrawTool.DEVICE_HEAT -> (netA ?: "HS") to (netB ?: "TAMB")
            tool == DrawTool.THERMAL_RESISTOR || tool == DrawTool.THERMAL_CAPACITOR -> {
                val a = netA ?: circuit.components.firstOrNull {
                    it.kind is ComponentKind.Mosfet || it.kind is ComponentKind.Diode
                }?.id ?: "HS"
                a to (netB ?: "TAMB")
            }
            else -> {
                val a = netA ?: allocateFreshNet(tool, isFirstPin = true, usedNets)
                usedNets += a
                // A capacitor or source ends on GND by default, but not with both pins.
                val b = netB ?: allocateFreshNet(tool, isFirstPin = false, usedNets).takeIf { it != a } ?: freshNet(usedNets)
                a to b
            }
        }

        val nextName = if (circuit.components.isEmpty() || circuit.name == "Empty Circuit") {
            "Eigenes Schema"
        } else {
            circuit.name
        }
        return TouchEditResult(
            circuit = circuit.copy(
                name = nextName,
                components = circuit.components + ComponentSpec(id = id, kind = kind, nodeA = nodeA, nodeB = nodeB),
            ),
            placements = placements + (id to placement),
            wires = wires,
            message = "$id ($nodeA–$nodeB)",
            touchedComponentId = id,
        )
    }

    /** Ends of a wire drawn from [rawStart] to [rawEnd], with what they connect to. */
    data class WireEnds(val a: GridPoint, val b: GridPoint, val from: Connection?, val to: Connection?, val refusal: String? = null)

    /**
     * Snaps the ends of a wire to pins and wires. Both ends must belong to one domain; the only wire
     * between two domains is the one from the sense pin of a controller to an electrical net.
     */
    fun wireEnds(scene: SchematicScene, rawStart: GridPoint, rawEnd: GridPoint): WireEnds {
        val from = findConnection(scene, rawStart, WIRE_SNAP_RADIUS)
        val to = findConnection(scene, rawEnd, WIRE_SNAP_RADIUS) { from == null || canWire(from, it) }
        var b = to?.let { alignedWith(it, from?.point ?: snapToGrid(rawStart)) } ?: snapToGrid(rawEnd)
        var a = from?.let { alignedWith(it, b) } ?: snapToGrid(rawStart)
        // A free end follows a pin that is not on the grid, so that no small step stays in the wire.
        if (to == null && from != null) b = inLine(b, a)
        if (from == null && to != null) a = inLine(a, b)

        val gate = listOfNotNull(from, to).any { it.domain == NetDomain.CONTROL && !it.isPinA }
        val foreign = to == null && findConnection(scene, rawEnd, WIRE_SNAP_RADIUS) != null
        val refusal = when {
            gate -> "Nur der Messpin von CTRL wird verdrahtet / Wire only the sense pin of CTRL"
            foreign -> "Elektrisch und thermisch nicht verbindbar / Electrical and thermal nets do not join"
            else -> null
        }
        return WireEnds(a, b, from, to, refusal)
    }

    private fun canWire(a: Connection, b: Connection): Boolean = when {
        a.domain != NetDomain.CONTROL && b.domain != NetDomain.CONTROL -> a.domain == b.domain
        a.domain == b.domain -> false
        else -> NetDomain.THERMAL !in listOf(a.domain, b.domain)
    }

    private fun inLine(free: GridPoint, fixed: GridPoint): GridPoint = when {
        abs(free.y - fixed.y) < GRID_STEP * 0.75f -> GridPoint(free.x, fixed.y)
        abs(free.x - fixed.x) < GRID_STEP * 0.75f -> GridPoint(fixed.x, free.y)
        else -> free
    }

    /**
     * Draws a wire from [rawStart] to [rawEnd] around foreign pins and parts, and electrically merges
     * the two endpoint nets so `jouleon-core` simulates the new connection immediately. The corner goes
     * to the side of [bend], the side on which the finger left the straight line (see [WireRouter.route]).
     */
    fun connectWire(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        rawStart: GridPoint,
        rawEnd: GridPoint,
        bend: Float = 0f,
    ): TouchEditResult {
        fun refused(message: String) = TouchEditResult(circuit, placements, wires, message, refused = true)
        val ends = wireEnds(scene, rawStart, rawEnd)
        if (ends.refusal != null) return refused(ends.refusal)
        if (distance(ends.a, ends.b) < GRID_STEP * 0.5f) return refused("Draht zu kurz / Wire too short")

        val from = ends.from
        val to = ends.to
        val control = listOfNotNull(from, to).find { it.domain == NetDomain.CONTROL && it.compId != null }
        val domain = (from ?: to)?.domain ?: NetDomain.ELECTRICAL
        var nextCircuit = circuit
        var nextWires = wires
        val message: String
        val net: String
        if (from == null || to == null) {
            net = (from ?: to)?.net ?: freshNet(usedNets(circuit, wires))
            message = "Wire → $net"
        } else if (control != null) {
            // The controller reads another net from now on; the nets themselves stay as they are.
            net = (if (control === from) to else from).net
            nextCircuit = circuit.copy(
                components = circuit.components.map { if (it.id == control.compId) it.copy(nodeA = net) else it },
            )
            // The line to the net that it read before goes, unless something else is connected to it.
            scene.components.find { it.spec.id == control.compId && normalizeNet(it.spec.nodeA) != net }?.let {
                nextWires = detach(scene, it, listOf(it.pinA))
            }
            message = "${control.compId} ← V($net)"
        } else if (from.net == to.net) {
            net = from.net
            message = "Wire → $net"
        } else {
            val join = joinNets(circuit, wires, from.net, to.net, domain)
                ?: return refused("${from.net} ↔ ${to.net}: zwei Sperrschichten / two junctions")
            nextCircuit = join.circuit
            nextWires = join.wires
            net = join.net
            message = "${from.net} ↔ ${to.net} → $net"
        }

        val prefix = if (control != null) NetDomain.CONTROL.prefix else domain.prefix
        // The scene still has the old names: after the connection both nets are the same one.
        val key = netKey(prefix + if (control != null) net else (from ?: to)?.net.orEmpty())
        val otherKey = if (control != null || to == null) key else netKey(prefix + to.net)
        val router = WireRouter(
            pins = pinConnections(scene).map { it.point to netKey(it.domain.prefix + it.net) }
                .map { (pt, k) -> pt to if (k == otherKey) key else k },
            bodies = scene.components.map { it.pinA to it.pinB },
            wires = (if (control != null) nextWires else scene.wires.map { CustomWire(it.net, it.start, it.end) })
                .map { w -> w to netKey(w.net).let { if (it == otherKey) key else it } },
        )
        val path = router.route("$prefix$net", key, ends.a, ends.b, bend)
        return TouchEditResult(nextCircuit, placements, deduplicateWires(nextWires + path), message)
    }

    /**
     * Marks the electrical net of the pin or wire nearest to [rawPt] as circuit ground (`GND`).
     */
    fun attachGround(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        rawPt: GridPoint,
    ): TouchEditResult {
        fun refused(message: String) = TouchEditResult(circuit, placements, wires, message, refused = true)
        val snap = findConnection(scene, rawPt, radius = 44f) { it.domain == NetDomain.ELECTRICAL }
            ?: return refused(
                if (findConnection(scene, rawPt, radius = 44f) != null) {
                    "GND ist elektrisch, thermisch: TA / GND is electrical, use TA for thermal nodes"
                } else {
                    "Pin antippen / Tap a pin for GND"
                },
            )
        val oldNet = snap.net
        if (oldNet == "GND") return TouchEditResult(circuit, placements, wires, "GND")
        return TouchEditResult(
            circuit = renameNetInDomain(circuit, oldNet, "GND", thermal = false),
            placements = placements,
            wires = renameWires(wires, oldNet, "GND", thermal = false),
            message = "$oldNet → GND",
        )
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
     * Pin positions of [compId] after a drag by [rawDelta]: on the grid, and exactly on a pin or wire
     * when one of its pins lands within [MERGE_RADIUS] of one it can join.
     */
    fun movedPlacement(scene: SchematicScene, compId: String, rawDelta: GridPoint): CustomPinPlacement? {
        val comp = scene.components.find { it.spec.id == compId } ?: return null
        val grid = snapMoveDelta(CustomPinPlacement(comp.pinA, comp.pinB), rawDelta)
        val a = comp.pinA.shifted(grid)
        val b = comp.pinB.shifted(grid)
        if (abs(grid.x) < 1f && abs(grid.y) < 1f) return CustomPinPlacement(a, b)
        // Parts of a template are not on the grid: close the rest of the gap, so that joined pins touch.
        for ((pt, isPinA) in listOf(a to true, b to false)) {
            val hit = landing(scene, comp, isPinA, pt, MERGE_RADIUS) ?: continue
            val rest = GridPoint(hit.point.x - pt.x, hit.point.y - pt.y)
            return CustomPinPlacement(a.shifted(rest), b.shifted(rest))
        }
        return CustomPinPlacement(a, b)
    }

    /**
     * What pin A or B of [comp] joins at [pt]: a pin or wire of another net in the same domain. A
     * controller reads its net by name, so moving it joins nothing. Two thermal nodes that both need
     * their name do not join either ([canJoinThermal]).
     */
    private fun landing(scene: SchematicScene, comp: PlacedComponent, isPinA: Boolean, pt: GridPoint, radius: Float): Connection? {
        val domain = NetDomain.of(comp.spec.kind)
        if (domain == NetDomain.CONTROL) return null
        val own = normalizeNet(if (isPinA) comp.spec.nodeA else comp.spec.nodeB)
        val specs = scene.components.map { it.spec }
        return findConnection(scene, pt, radius, exact = true) {
            it.domain == domain && it.compId != comp.spec.id && (it.wire == null || it.net != own) &&
                (domain != NetDomain.THERMAL || canJoinThermal(own, it.net, specs))
        }
    }

    /** Result of moving or turning a part, used for the preview and for the edit itself. */
    data class MovePlan(
        val placement: CustomPinPlacement,
        val circuit: CircuitSpec,
        val wires: List<CustomWire>,
        val joinsA: Boolean,
        val joinsB: Boolean,
        val notes: List<String>,
        /** Why the move is refused, e.g. because a part would have both pins on one net. */
        val refusal: String? = null,
    )

    /**
     * Puts [compId] at [target]: its drawn connections stay, and a pin that lies on a pin or wire of
     * another net of its domain joins the two nets. A move never short-circuits a part: see
     * [MovePlan.refusal].
     */
    fun planMove(circuit: CircuitSpec, scene: SchematicScene, compId: String, target: CustomPinPlacement): MovePlan? {
        val comp = scene.components.find { it.spec.id == compId } ?: return null
        val domain = NetDomain.of(comp.spec.kind)
        val (kept, added) = reroute(scene, comp, target)
        // Only what stays in place can be landed on, not the wires that follow the part.
        val landingScene = scene.copy(wires = kept.map { WireSegment(it.net, it.start, it.end) })
        var nextCircuit = circuit
        var nextWires = deduplicateWires(joinCollinear(kept + added, scene, comp, target))
        val renamed = mutableListOf<Pair<String, String>>()
        val joined = listOf(true, false).map { isPinA ->
            val pin = if (isPinA) target.pinA else target.pinB
            val hit = landing(landingScene, comp, isPinA, pin, TOUCH_RADIUS) ?: return@map false
            // Read both nets from the current netlist: the first pin may have renamed them.
            val spec = nextCircuit.components.firstOrNull { it.id == compId } ?: return@map false
            val own = normalizeNet(if (isPinA) spec.nodeA else spec.nodeB)
            val other = renamed.fold(hit.net) { net, (from, to) -> if (net == from) to else net }
            if (own == other) return@map true
            val join = joinNets(nextCircuit, nextWires, own, other, domain) ?: return@map false
            nextCircuit = join.circuit
            nextWires = join.wires
            renamed += (if (join.net == own) other else own) to join.net
            true
        }
        fun isShort(c: ComponentSpec) = normalizeNet(c.nodeA) == normalizeNet(c.nodeB)
        val before = circuit.components.filter(::isShort).map { it.id }
        val shorted = nextCircuit.components.firstOrNull { isShort(it) && it.id !in before }?.id
        val covered = coveredPart(scene, target, compId)
        val junctions = if (domain == NetDomain.THERMAL) separateNodes(landingScene, comp, target) else null
        val refusal = when {
            covered != null -> coveredMessage(covered)
            junctions != null -> "$junctions: zwei Sperrschichten / two junctions"
            shorted != null -> "$shorted: wäre kurzgeschlossen / would be short-circuited"
            else -> null
        }
        return MovePlan(target, nextCircuit, nextWires, joined[0], joined[1], renamed.map { (from, to) -> "$from→$to" }, refusal)
    }

    /** Names of two thermal nodes that would touch at [target] although they must stay apart; else `null`. */
    private fun separateNodes(scene: SchematicScene, comp: PlacedComponent, target: CustomPinPlacement): String? {
        val specs = scene.components.map { it.spec }
        return listOf(target.pinA to comp.spec.nodeA, target.pinB to comp.spec.nodeB).firstNotNullOfOrNull { (pt, raw) ->
            val own = normalizeNet(raw)
            findConnection(scene, pt, TOUCH_RADIUS, exact = true) {
                it.domain == NetDomain.THERMAL && it.compId != comp.spec.id && !canJoinThermal(own, it.net, specs)
            }?.let { "$own ↔ ${it.net}" }
        }
    }

    /** Part other than [except] that [placement] would cover from pin to pin. */
    fun coveredPart(scene: SchematicScene, placement: CustomPinPlacement, except: String?): String? = scene.components.find { c ->
        c.spec.id != except && (
            (pointsClose(c.pinA, placement.pinA) && pointsClose(c.pinB, placement.pinB)) ||
                (pointsClose(c.pinA, placement.pinB) && pointsClose(c.pinB, placement.pinA))
            )
    }?.spec?.id

    private fun coveredMessage(id: String) = "$id liegt schon hier, daneben platzieren / $id is already here, place it next to it"

    /** Applies [planMove]; refused if the part stays where it is or a part would be short-circuited. */
    private fun applyPlan(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
        target: CustomPinPlacement?,
        symbol: String,
    ): TouchEditResult {
        val unchanged = TouchEditResult(circuit, placements, wires, compId, refused = true)
        val comp = scene.components.find { it.spec.id == compId } ?: return unchanged
        if (target == null || (pointsClose(target.pinA, comp.pinA, 1f) && pointsClose(target.pinB, comp.pinB, 1f))) return unchanged
        val plan = planMove(circuit, scene, compId, target) ?: return unchanged
        if (plan.refusal != null) return unchanged.copy(message = plan.refusal)
        return TouchEditResult(
            circuit = plan.circuit,
            placements = placements + (compId to target),
            wires = plan.wires,
            message = "$symbol $compId" + if (plan.notes.isEmpty()) "" else plan.notes.joinToString(", ", " (", ")"),
            touchedComponentId = compId,
        )
    }

    /** Moves [compId] by a grid-snapped translation, see [planMove]. */
    fun moveComponent(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
        rawDelta: GridPoint,
    ): TouchEditResult =
        applyPlan(circuit, scene, placements, wires, compId, movedPlacement(scene, compId, rawDelta), "↔")

    /**
     * Turns [compId] by 90° around the grid point next to its center; its wires follow as in a move.
     * Four turns lead back to the start, except at the edge of the sheet.
     */
    fun rotateComponent(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
    ): TouchEditResult {
        val target = scene.components.find { it.spec.id == compId }?.let { rotatedPlacement(it.pinA, it.pinB) }
        return applyPlan(circuit, scene, placements, wires, compId, target, "↻")
    }

    private fun rotatedPlacement(a: GridPoint, b: GridPoint): CustomPinPlacement {
        val length = distance(a, b).coerceAtLeast(1f)
        val t = floor(length / 2f / GRID_STEP) * GRID_STEP / length
        val pivot = GridPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        fun turn(p: GridPoint) = GridPoint(pivot.x - (p.y - pivot.y), pivot.y + (p.x - pivot.x))
        val newA = turn(a)
        val newB = turn(b)
        val inside = GridPoint(
            (GRID_STEP - minOf(newA.x, newB.x)).coerceAtLeast(0f),
            (GRID_STEP - minOf(newA.y, newB.y)).coerceAtLeast(0f),
        )
        return CustomPinPlacement(newA.shifted(inside), newB.shifted(inside))
    }

    /**
     * Deletes [compId] with the wires that led only to it. Wires of nets that lose their last pin go
     * too; a wire that is not connected to anything yet stays.
     */
    fun deleteComponent(
        circuit: CircuitSpec,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        compId: String,
    ): TouchEditResult {
        val nextCircuit = circuit.copy(components = circuit.components.filterNot { it.id == compId })
        val comp = SchematicLayout.layout(circuit, placements, wires).components.find { it.spec.id == compId }
        val removed = circuit.components.find { it.id == compId }
        val lostNets = listOfNotNull(removed?.nodeA, removed?.nodeB).map(::normalizeNet).toSet() -
            nextCircuit.components.flatMap { listOf(normalizeNet(it.nodeA), normalizeNet(it.nodeB)) }.toSet()
        val kept = if (comp == null || (placements.isEmpty() && wires.isEmpty())) {
            wires
        } else {
            detach(SchematicLayout.layout(circuit, placements, wires), comp, listOf(comp.pinA, comp.pinB))
        }
        return TouchEditResult(
            circuit = nextCircuit,
            placements = placements - compId,
            wires = kept.filter { plainNet(it.net) !in lostNets },
            message = "✕ $compId",
        )
    }

    /**
     * Wires after the nodes of a part were edited by name: a pin that now has another net loses the
     * wire that led to it, so that the drawing does not show the old connection.
     */
    fun wiresAfterNodeEdit(scene: SchematicScene, updated: ComponentSpec): List<CustomWire> {
        val wires = scene.wires.map { CustomWire(it.net, it.start, it.end) }
        val comp = scene.components.find { it.spec.id == updated.id } ?: return wires
        val changed = listOfNotNull(
            comp.pinA.takeIf { normalizeNet(comp.spec.nodeA) != normalizeNet(updated.nodeA) },
            comp.pinB.takeIf { normalizeNet(comp.spec.nodeB) != normalizeNet(updated.nodeB) },
        )
        return if (changed.isEmpty()) wires else detach(scene, comp, changed)
    }

    /** `true` if the scene already shows [w] as (a part of) one of its wires. */
    fun isDrawn(scene: SchematicScene, w: CustomWire): Boolean = scene.wires.any {
        netKey(it.net) == netKey(w.net) && WireRouter.onSegment(w.start, it.start, it.end) && WireRouter.onSegment(w.end, it.start, it.end)
    }

    // --- Wires ---------------------------------------------------------------------------------

    /** Wires that stay and wires that are new when [comp] goes to [target]. */
    private fun reroute(scene: SchematicScene, comp: PlacedComponent, target: CustomPinPlacement): Pair<List<CustomWire>, List<CustomWire>> {
        val otherPins = pinConnections(scene).filter { it.compId != comp.spec.id }
        var kept = splitAtContacts(scene)
        val connections = mutableListOf<Triple<String, GridPoint, GridPoint>>()
        val prefix = NetDomain.of(comp.spec.kind).prefix
        for ((old, new, rawNet) in listOf(
            Triple(comp.pinA, target.pinA, comp.spec.nodeA),
            Triple(comp.pinB, target.pinB, comp.spec.nodeB),
        )) {
            if (pointsClose(old, new, 1f)) continue
            val key = netKey(prefix + normalizeNet(rawNet))
            val neighbour = otherPins.firstOrNull { netKey(it.domain.prefix + it.net) == key && distance(it.point, old) < MERGE_RADIUS }
            val ends = kept.filter { netKey(it.net) == key && (pointsClose(it.start, old) || pointsClose(it.end, old)) }
            // A controller that sits on an electrical wire only reads it.
            val readsWire = comp.spec.kind.isControl() && ends.any { NetDomain.ofWire(it.net) != NetDomain.CONTROL }
            if (neighbour != null || ends.size >= 2 || readsWire) {
                // Something else is connected here: it stays, and a wire leads from here to the pin.
                connections += Triple("$prefix${normalizeNet(rawNet)}", neighbour?.point ?: old, new)
            } else if (ends.size == 1) {
                val (chain, far) = chainFrom(kept, ends.single(), old, otherPins.map { it.point } + comp.pinA + comp.pinB)
                kept = kept - chain.toSet()
                val end = when {
                    pointsClose(far, comp.pinA) && !pointsClose(old, comp.pinA) -> target.pinA
                    pointsClose(far, comp.pinB) && !pointsClose(old, comp.pinB) -> target.pinB
                    else -> far
                }
                connections += Triple(ends.single().net, end, new)
            }
        }
        val parts = scene.components.filter { it.spec.id != comp.spec.id }.map { it.pinA to it.pinB } + (target.pinA to target.pinB)
        val moved = comp.copy(pinA = target.pinA, pinB = target.pinB)
        val router = router(scene.copy(components = scene.components.map { if (it.spec.id == comp.spec.id) moved else it }), parts, kept)
        return kept to connections.flatMap { (net, a, b) -> router.route(net, netKey(net), a, b) }
    }

    private fun router(scene: SchematicScene, parts: List<Pair<GridPoint, GridPoint>>, wires: List<CustomWire>) = WireRouter(
        pins = pinConnections(scene).map { it.point to netKey(it.domain.prefix + it.net) },
        bodies = parts,
        wires = wires.map { it to netKey(it.net) },
    )

    /** Wires without those that lead only to the given [pins] of [comp]. */
    private fun detach(scene: SchematicScene, comp: PlacedComponent, pins: List<GridPoint>): List<CustomWire> {
        val otherPins = pinConnections(scene).filter { it.compId != comp.spec.id }
        val prefix = NetDomain.of(comp.spec.kind).prefix
        var kept = splitAtContacts(scene)
        for (pin in pins) {
            val key = netKey(prefix + normalizeNet(if (pointsClose(pin, comp.pinA)) comp.spec.nodeA else comp.spec.nodeB))
            val ends = kept.filter { netKey(it.net) == key && (pointsClose(it.start, pin) || pointsClose(it.end, pin)) }
            if (ends.size != 1 || otherPins.any { netKey(it.domain.prefix + it.net) == key && pointsClose(it.point, pin) }) continue
            kept = kept - chainFrom(kept, ends.single(), pin, otherPins.map { it.point } + comp.pinA + comp.pinB).first.toSet()
        }
        return joinCollinear(kept, scene, comp, null)
    }

    /** Wires of the scene, cut where a pin or a wire end of the same net lies on them. */
    private fun splitAtContacts(scene: SchematicScene): List<CustomWire> =
        splitAtContacts(pinConnections(scene), scene.wires.map { CustomWire(it.net, it.start, it.end) })

    internal fun splitAtContacts(pins: List<Connection>, wires: List<CustomWire>): List<CustomWire> {
        val contacts = pins.map { it.point to netKey(it.domain.prefix + it.net) } +
            wires.flatMap { w -> listOf(w.start to netKey(w.net), w.end to netKey(w.net)) }
        val pieces = wires.flatMap { w ->
            val cuts = contacts.filter { (pt, key) -> key == netKey(w.net) && insideSegment(pt, w) }
                .map { it.first }.sortedBy { distance(it, w.start) }
            (listOf(w.start) + cuts + w.end).zipWithNext { a, b -> CustomWire(w.net, a, b) }
        }
        return deduplicateWires(pieces)
    }

    /** Puts pieces of one straight line together again, except where something is connected. */
    private fun joinCollinear(
        wires: List<CustomWire>,
        scene: SchematicScene,
        comp: PlacedComponent,
        target: CustomPinPlacement?,
    ): List<CustomWire> {
        val pins = pinConnections(scene).filter { it.compId != comp.spec.id }.map { it.point } +
            listOfNotNull(target?.pinA, target?.pinB)
        return joinCollinear(wires, pins)
    }

    internal fun joinCollinear(wires: List<CustomWire>, pins: List<GridPoint>): List<CustomWire> {
        val out = wires.toMutableList()
        var i = 0
        while (i < out.size) {
            val w = out[i]
            val next = listOf(w.start, w.end).firstNotNullOfOrNull { pt ->
                val others = out.filter { it !== w && (pointsClose(it.start, pt) || pointsClose(it.end, pt)) }
                others.singleOrNull()?.takeIf { o ->
                    val far = if (pointsClose(o.start, pt)) o.end else o.start
                    val own = if (pointsClose(w.start, pt)) w.end else w.start
                    o.net == w.net && pins.none { pointsClose(it, pt) } && insideSegment(pt, CustomWire(w.net, own, far))
                }?.let { o -> Triple(o, if (pointsClose(w.start, pt)) w.end else w.start, if (pointsClose(o.start, pt)) o.end else o.start) }
            }
            if (next == null) {
                i++
            } else {
                out[i] = CustomWire(w.net, next.second, next.third)
                val at = out.indexOfFirst { it === next.first }
                out.removeAt(at)
                if (at < i) i--
            }
        }
        return out
    }

    /**
     * Follows [first] from [start] over its corners to the next pin, branch or open end. Returns the
     * wires on the way and that point.
     */
    internal fun chainFrom(
        wires: List<CustomWire>,
        first: CustomWire,
        start: GridPoint,
        pins: List<GridPoint>,
    ): Pair<List<CustomWire>, GridPoint> {
        val chain = mutableListOf(first)
        var at = if (pointsClose(first.start, start)) first.end else first.start
        while (pins.none { pointsClose(it, at) }) {
            val next = wires.filter { w -> w !in chain && (pointsClose(w.start, at) || pointsClose(w.end, at)) }.singleOrNull() ?: break
            if (netKey(next.net) != netKey(first.net)) break
            chain += next
            at = if (pointsClose(next.start, at)) next.end else next.start
        }
        return chain to at
    }

    private class Join(val circuit: CircuitSpec, val wires: List<CustomWire>, val net: String)

    /** Makes [a] and [b] one net of [domain]; `null` if both are thermal nodes that need their name. */
    private fun joinNets(circuit: CircuitSpec, wires: List<CustomWire>, a: String, b: String, domain: NetDomain): Join? {
        val thermal = domain == NetDomain.THERMAL
        if (thermal && !canJoinThermal(a, b, circuit.components)) return null
        val net = if (thermal) pickThermalNode(a, b, circuit) else pickDominantNet(a, b)
        val victim = if (net == a) b else a
        return Join(renameNetInDomain(circuit, victim, net, thermal), renameWires(wires, victim, net, thermal), net)
    }

    private fun renameWires(wires: List<CustomWire>, from: String, to: String, thermal: Boolean): List<CustomWire> =
        wires.map { w ->
            val sameDomain = (NetDomain.ofWire(w.net) == NetDomain.THERMAL) == thermal
            if (sameDomain && plainNet(w.net) == from) w.copy(net = NetDomain.ofWire(w.net).prefix + to) else w
        }

    internal fun usedNets(circuit: CircuitSpec, wires: List<CustomWire>): Set<String> =
        circuit.components.flatMap { listOf(normalizeNet(it.nodeA), normalizeNet(it.nodeB)) }.toSet() +
            wires.map { plainNet(it.net) }

    internal fun freshNet(used: Set<String>): String = generateSequence(1) { it + 1 }.map { "N$it" }.first { it !in used }

    private fun GridPoint.shifted(d: GridPoint): GridPoint = GridPoint(x + d.x, y + d.y)

    private fun distance(a: GridPoint, b: GridPoint): Float = hypot(a.x - b.x, a.y - b.y)

    /** Net name of a wire without the prefix of its domain. */
    internal fun plainNet(wireNet: String): String =
        normalizeNet(wireNet.removePrefix("TH:").removePrefix("CTRL:"))

    /**
     * Key of a net on the sheet. A controller reads an electrical net, so both have the same key; a
     * thermal node never equals an electrical net of the same name.
     */
    internal fun netKey(wireNet: String): String =
        (if (NetDomain.ofWire(wireNet) == NetDomain.THERMAL) "TH:" else "") + plainNet(wireNet)

    /** `true` if [p] lies on [w] but not on one of its ends. */
    private fun insideSegment(p: GridPoint, w: CustomWire): Boolean =
        !pointsClose(p, w.start) && !pointsClose(p, w.end) && WireRouter.onSegment(p, w.start, w.end)

    private fun pointsClose(a: GridPoint, b: GridPoint, tol: Float = 2.5f): Boolean =
        hypot(a.x - b.x, a.y - b.y) <= tol

    private fun deduplicateWires(wires: List<CustomWire>): List<CustomWire> {
        val out = mutableListOf<CustomWire>()
        for (w in wires) {
            if (hypot(w.start.x - w.end.x, w.start.y - w.end.y) < 1f) continue
            // A sense line on top of an electrical wire is a second connection, not a duplicate.
            val dup = out.any {
                NetDomain.ofWire(it.net) == NetDomain.ofWire(w.net) &&
                    (
                        (pointsClose(it.start, w.start) && pointsClose(it.end, w.end)) ||
                            (pointsClose(it.start, w.end) && pointsClose(it.end, w.start))
                        )
            }
            if (!dup) out += w
        }
        return out
    }

    private fun renameNetInCircuit(circuit: CircuitSpec, from: String, to: String): CircuitSpec {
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
