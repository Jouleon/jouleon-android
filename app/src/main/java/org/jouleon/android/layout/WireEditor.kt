package org.jouleon.android.layout

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/** Edit of one drawn wire; `at` is the place on the sheet where the finger went down. */
sealed interface WireEdit {
    val at: GridPoint

    /** Takes the wire away up to the next pin or branch on both sides. */
    data class Delete(override val at: GridPoint) : WireEdit

    /** Moves the straight piece under the finger across its direction. */
    data class Move(override val at: GridPoint, val delta: GridPoint) : WireEdit

    /** Puts the corners of the wire on the other side. */
    data class Flip(override val at: GridPoint) : WireEdit

    /** Takes the ground symbol away from the pin at [at]. */
    data class RemoveGround(override val at: GridPoint) : WireEdit
}

/**
 * Edits drawn wires. Moving and turning a corner change only the drawing. Deleting also splits the
 * net where the wire was the only drawn connection. Pure geometry and netlist, no physics.
 */
object WireEditor {
    private const val STEP = TouchSchematicEngine.GRID_STEP

    /** Pins and wires nearer than this to the finger are meant by it, in scene units. */
    private const val REACH = 60f

    /** Distance from [pt] to the nearest wire in scene units; `null` if nothing is drawn. */
    fun distanceToWire(scene: SchematicScene, pt: GridPoint): Float? =
        scene.wires.minOfOrNull { distanceTo(pt, it.start, it.end) }

    fun apply(
        circuit: CircuitSpec,
        scene: SchematicScene,
        placements: Map<String, CustomPinPlacement>,
        wires: List<CustomWire>,
        edit: WireEdit,
    ): TouchEditResult {
        val sheet = Sheet(circuit, scene, placements, wires)
        if (edit is WireEdit.RemoveGround) return sheet.removeGround(edit.at)
        val piece = sheet.pieces.minByOrNull { distanceTo(edit.at, it.start, it.end) }
            ?.takeIf { distanceTo(edit.at, it.start, it.end) < REACH }
            ?: return sheet.refused("")
        return when (edit) {
            is WireEdit.Delete -> sheet.delete(piece)
            is WireEdit.Move -> sheet.move(piece, edit.delta)
            is WireEdit.Flip -> sheet.flip(piece)
            is WireEdit.RemoveGround -> sheet.refused("")
        }
    }

    private class Sheet(
        val circuit: CircuitSpec,
        val scene: SchematicScene,
        val placements: Map<String, CustomPinPlacement>,
        val wires: List<CustomWire>,
    ) {
        val pins = TouchSchematicEngine.pinConnections(scene)

        /** Wires, cut at every pin, corner and branch. */
        val pieces = TouchSchematicEngine.splitAtContacts(pins, scene.wires.map { CustomWire(it.net, it.start, it.end) })

        fun refused(message: String) = TouchEditResult(circuit, placements, wires, message, refused = true)

        private fun key(pin: TouchSchematicEngine.Connection) = TouchSchematicEngine.netKey(pin.domain.prefix + pin.net)
        private fun key(wire: CustomWire) = TouchSchematicEngine.netKey(wire.net)

        private fun done(next: List<CustomWire>, message: String, nextCircuit: CircuitSpec = circuit): TouchEditResult {
            val split = TouchSchematicEngine.splitAtContacts(pins, next)
            return TouchEditResult(nextCircuit, placements, TouchSchematicEngine.joinCollinear(split, pins.map { it.point }), message)
        }

        /** The wire from contact to contact that [piece] belongs to, with its two ends. */
        private fun chainOf(piece: CustomWire): Triple<List<CustomWire>, GridPoint, GridPoint> {
            val stops = if (NetDomain.ofWire(piece.net) == NetDomain.CONTROL) {
                // One line from the controller to its end, also where it runs along the net that it reads.
                pins.filter { it.domain == NetDomain.CONTROL }.map { it.point }
            } else {
                // The end of a sense line on an electrical wire is a contact too.
                pins.map { it.point } +
                    pieces.filter { key(it) == key(piece) && it.net != piece.net }.flatMap { listOf(it.start, it.end) }
            }
            val same = pieces.filter { it.net == piece.net }
            val (ahead, b) = TouchSchematicEngine.chainFrom(same, piece, piece.start, stops)
            val (back, a) = TouchSchematicEngine.chainFrom(same, piece, piece.end, stops)
            return Triple((ahead + back).distinct(), a, b)
        }

        /** What [path] would touch without being connected to it; `null` if the way is free. */
        private fun obstacle(path: List<CustomWire>, rest: List<CustomWire>, ends: List<GridPoint>): String? {
            val router = WireRouter(
                pins = pins.map { it.point to key(it) },
                bodies = scene.components.map { it.pinA to it.pinB },
                wires = rest.map { it to key(it) },
            )
            val outside = path.any { minOf(it.start.x, it.end.x, it.start.y, it.end.y) < STEP * 0.5f }
            return when {
                outside -> "Rand des Blatts / Edge of the sheet"
                path.any { router.isBlocked(it.start, it.end, key(it), ends) } ->
                    "Hier liegt schon etwas anderes / Something else is in the way"
                else -> null
            }
        }

        // --- Move ------------------------------------------------------------------------------

        fun move(piece: CustomWire, delta: GridPoint): TouchEditResult {
            val horizontal = abs(piece.start.y - piece.end.y) < 1f
            if (!horizontal && abs(piece.start.x - piece.end.x) >= 1f) return refused("Schräge Leitung / Sloping wire")
            val from = if (horizontal) piece.start.y else piece.start.x
            val to = target(piece, horizontal, from + if (horizontal) delta.y else delta.x)
            if (abs(to - from) < 1f) return refused("")
            fun moved(p: GridPoint) = if (horizontal) GridPoint(p.x, to) else GridPoint(to, p.y)

            var rest = pieces.filter { it !== piece }
            val fresh = mutableListOf(CustomWire(piece.net, moved(piece.start), moved(piece.end)))
            // Ends that lead nowhere may stay; the move must not leave new ones.
            val open = pieces.flatMap { listOf(it.start, it.end) }.filter { isOpen(it, pieces) }.toMutableList()
            for (end in listOf(piece.start, piece.end)) {
                val others = rest.filter { key(it) == key(piece) && (near(it.start, end) || near(it.end, end)) }
                val onPin = pins.any { near(it.point, end) }
                if (others.isEmpty() && !onPin) {
                    open += moved(end)
                    continue
                }
                val only = others.singleOrNull()
                if (!onPin && only != null && only.net == piece.net && isHorizontal(only) != horizontal) {
                    // The next piece follows: it gets longer or shorter.
                    rest = rest - only
                    fresh += CustomWire(only.net, if (near(only.start, end)) only.end else only.start, moved(end))
                } else {
                    fresh += CustomWire(piece.net, end, moved(end))
                }
            }
            obstacle(fresh.filterNot { near(it.start, it.end) }, rest, listOf(piece.start, piece.end))?.let { return refused(it) }
            var next = TouchSchematicEngine.splitAtContacts(pins, rest + fresh)
            while (true) {
                val loose = next.filter { w -> listOf(w.start, w.end).any { end -> isOpen(end, next) && open.none { near(it, end) } } }
                if (loose.isEmpty()) break
                next = next - loose.toSet()
            }
            return done(next, "↕ Leitung / Wire")
        }

        /** `true` if only one piece and no pin is at [end]. */
        private fun isOpen(end: GridPoint, wires: List<CustomWire>) =
            pins.none { near(it.point, end) } && wires.count { near(it.start, end) || near(it.end, end) } < 2

        /**
         * Where a piece stops: on the grid or in line with a pin or corner of its net. Grid lines close to
         * such a line do not count, as they would leave a small step in the wire.
         */
        private fun target(piece: CustomWire, horizontal: Boolean, raw: Float): Float {
            fun across(p: GridPoint) = if (horizontal) p.y else p.x
            val lines = pins.filter { key(it) == key(piece) }.map { across(it.point) } +
                pieces.filter { it !== piece && key(it) == key(piece) }.flatMap { listOf(across(it.start), across(it.end)) } +
                across(piece.start)
            val grid = (-1..1).map { ((round(raw / STEP) + it) * STEP).coerceAtLeast(STEP) }
                .filter { g -> lines.none { abs(it - g) < STEP / 2 } }
            return (lines + grid).minBy { abs(it - raw) }
        }

        // --- Flip ------------------------------------------------------------------------------

        fun flip(piece: CustomWire): TouchEditResult {
            val (chain, a, b) = chainOf(piece)
            val path = pathOf(chain, a, b) ?: return refused("Geschlossene Schleife / Closed loop")
            val rest = pieces - chain.toSet()
            val bodies = scene.components.map { it.pinA to it.pinB }
            val shapes = otherShapes(path).sortedBy { s ->
                s.zipWithNext().count { (p, q) -> bodies.any { (u, v) -> WireRouter.crosses(p, q, u, v) } }
            }
            if (shapes.isEmpty()) return refused("Gerade Leitung: zum Verschieben ziehen / Straight wire: drag it to move it")
            var reason: String? = null
            for (shape in shapes) {
                val drawn = shape.zipWithNext { p, q -> CustomWire(piece.net, p, q) }
                val blocked = obstacle(drawn, rest, listOf(a, b)) ?: return done(rest + drawn, "⟲ Leitung / Wire")
                reason = reason ?: blocked
            }
            return refused(reason.orEmpty())
        }

        /** Corners of [chain] from [a] to [b]; `null` if it is a closed loop. */
        private fun pathOf(chain: List<CustomWire>, a: GridPoint, b: GridPoint): List<GridPoint>? {
            if (near(a, b)) return null
            val left = chain.toMutableList()
            val path = mutableListOf(a)
            while (left.isNotEmpty()) {
                val next = left.find { near(it.start, path.last()) || near(it.end, path.last()) } ?: return null
                left -= next
                path += if (near(next.start, path.last())) next.end else next.start
            }
            return path
        }

        /** Other ways between the ends of [path], the mirrored one first. */
        private fun otherShapes(path: List<GridPoint>): List<List<GridPoint>> {
            val a = path.first()
            val b = path.last()
            val shapes = mutableListOf(path.reversed().map { GridPoint(a.x + b.x - it.x, a.y + b.y - it.y) })
            if (abs(a.x - b.x) >= 1f && abs(a.y - b.y) >= 1f) {
                shapes += listOf(a, GridPoint(b.x, a.y), b)
                shapes += listOf(a, GridPoint(a.x, b.y), b)
                middle(a.x, b.x)?.let { shapes += listOf(a, GridPoint(it, a.y), GridPoint(it, b.y), b) }
                middle(a.y, b.y)?.let { shapes += listOf(a, GridPoint(a.x, it), GridPoint(b.x, it), b) }
            }
            return shapes.filterNot { s -> s.size == path.size && s.zip(path).all { (p, q) -> near(p, q) } }
        }

        /** Grid line next to the middle of [u] and [v], if one lies between them. */
        private fun middle(u: Float, v: Float): Float? =
            (round((u + v) / 2f / STEP) * STEP).takeIf { it > minOf(u, v) + 1f && it < maxOf(u, v) - 1f }

        // --- Delete ----------------------------------------------------------------------------

        fun delete(piece: CustomWire): TouchEditResult {
            val chain = chainOf(piece).first
            val kept = pieces - chain.toSet()
            val domain = NetDomain.ofWire(piece.net)
            val net = TouchSchematicEngine.plainNet(piece.net)
            if (domain == NetDomain.CONTROL) {
                // A controller reads its net by name, and the label at its pin shows this name.
                return done(kept, "✕ Leitung, Messung bleibt V($net) / Wire, still reads V($net)")
            }
            if (domain == NetDomain.ELECTRICAL && net == "GND") {
                return done(kept, "✕ Leitung, GND-Symbole bleiben / Wire, the ground symbols stay")
            }
            val before = groups(key(piece), pieces).first { chain.first() in it.wires }
            val parts = groups(key(piece), kept).filter { g ->
                g.pins.any { p -> before.pins.any { it === p } } || g.wires.any { it in before.wires }
            }
            // Pins that have this net by definition, and a controller that only reads it, keep the name.
            val (fixed, free) = parts.partition { g -> g.pins.any(::hasFixedNet) || g.pins.all { it.domain == NetDomain.CONTROL } && g.pins.isNotEmpty() }
            val keeper = if (fixed.any { g -> g.pins.any(::hasFixedNet) }) {
                null
            } else {
                free.filter { it.pins.isNotEmpty() }.maxWithOrNull(bySize)
            }
            val cut = free.filter { it !== keeper }
            val (nextCircuit, nextWires, names) = rename(cut, kept)
            val split = names.takeIf { it.isNotEmpty() }?.joinToString(", ", ": $net | ").orEmpty()
            return done(nextWires, "✕ Leitung / Wire$split", nextCircuit)
        }

        fun removeGround(at: GridPoint): TouchEditResult {
            // The automatic layout draws one symbol for the whole rail, which is not at a pin.
            val group = groups("GND", pieces).find { g ->
                g.pins.any { near(it.point, at) } || g.wires.any { distanceTo(at, it.start, it.end) < 2.5f }
            } ?: return refused("Dieser Anschluss ist immer GND / This pin is always GND")
            if (group.pins.any { !near(it.point, group.pins.first().point) }) {
                return refused("Mit anderen GND-Pins verbunden: zuerst die Leitung löschen / Joined to other ground pins: delete the wire first")
            }
            val (nextCircuit, nextWires, names) = rename(listOf(group), pieces)
            return done(nextWires, "GND → ${names.firstOrNull().orEmpty()}", nextCircuit)
        }

        private inner class Group(val pins: List<TouchSchematicEngine.Connection>, val wires: List<CustomWire>)

        /**
         * Pins and wires of the net [key] that the drawing joins. A sense line joins nothing: it belongs to
         * the largest group that it touches, and so does the controller.
         */
        private fun groups(key: String, wires: List<CustomWire>): List<Group> {
            val ownPins = pins.filter { key(it) == key && !(it.domain == NetDomain.CONTROL && !it.isPinA) }
            val ownWires = wires.filter { key(it) == key }
            val (sensePins, conductorPins) = ownPins.partition { it.domain == NetDomain.CONTROL }
            val (senseWires, conductors) = ownWires.partition { NetDomain.ofWire(it.net) == NetDomain.CONTROL }
            val groups = joined(conductorPins, conductors).toMutableList()
            for (sense in joined(sensePins, senseWires)) {
                val ends = sense.points()
                val reads = groups.filter { g -> g.points().any { p -> ends.any { near(p, it) } } }.maxWithOrNull(bySize)
                if (reads == null) {
                    groups += sense
                } else {
                    groups[groups.indexOf(reads)] = Group(reads.pins + sense.pins, reads.wires + sense.wires)
                }
            }
            return groups
        }

        private fun Group.points() = pins.map { it.point } + wires.flatMap { listOf(it.start, it.end) }

        /** The group with the most pins of parts, then the one with the part that was drawn first. */
        private val bySize = compareBy<Group>(
            { g -> g.pins.count { it.domain != NetDomain.CONTROL } },
            { g -> -(g.pins.minOfOrNull { p -> circuit.components.indexOfFirst { it.id == p.compId } } ?: Int.MAX_VALUE) },
        )

        private fun joined(ownPins: List<TouchSchematicEngine.Connection>, ownWires: List<CustomWire>): List<Group> {
            val points = ownPins.map { listOf(it.point) } + ownWires.map { listOf(it.start, it.end) }
            val parent = IntArray(points.size) { it }
            fun find(i: Int): Int = if (parent[i] == i) i else find(parent[i]).also { parent[i] = it }
            for (i in points.indices) for (j in 0 until i) {
                if (points[i].any { p -> points[j].any { near(p, it) } }) parent[find(i)] = find(j)
            }
            return points.indices.groupBy(::find).values.map { members ->
                Group(
                    members.filter { it < ownPins.size }.map { ownPins[it] },
                    members.filter { it >= ownPins.size }.map { ownWires[it - ownPins.size] },
                )
            }
        }

        /** A part that sets the ambient or a fixed temperature, or its reference pin, needs the name of its node. */
        private fun hasFixedNet(pin: TouchSchematicEngine.Connection): Boolean = when (scene.components.find { it.spec.id == pin.compId }?.spec?.kind) {
            is ComponentKind.ThermalAmbient -> true
            is ComponentKind.FixedTemperature, is ComponentKind.DeviceHeat -> !pin.isPinA
            else -> false
        }

        /** Gives each of [groups] a net of its own. */
        private fun rename(groups: List<Group>, wires: List<CustomWire>): Triple<CircuitSpec, List<CustomWire>, List<String>> {
            val used = TouchSchematicEngine.usedNets(circuit, wires).toMutableSet()
            var components = circuit.components
            var nextWires = wires
            val names = mutableListOf<String>()
            for (g in groups) {
                val name = TouchSchematicEngine.freshNet(used)
                used += name
                if (g.pins.isNotEmpty()) names += name
                components = components.map { c ->
                    c.copy(
                        nodeA = if (g.pins.any { it.compId == c.id && it.isPinA }) name else c.nodeA,
                        nodeB = if (g.pins.any { it.compId == c.id && !it.isPinA }) name else c.nodeB,
                    )
                }
                nextWires = nextWires.map { w -> if (w in g.wires) w.copy(net = NetDomain.ofWire(w.net).prefix + name) else w }
            }
            return Triple(circuit.copy(components = components), nextWires, names)
        }
    }

    private fun isHorizontal(w: CustomWire) = abs(w.start.y - w.end.y) < 1f

    private fun near(a: GridPoint, b: GridPoint) = hypot(a.x - b.x, a.y - b.y) <= 2.5f

    private fun distanceTo(p: GridPoint, s: GridPoint, e: GridPoint): Float {
        val dx = e.x - s.x
        val dy = e.y - s.y
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq < 1e-3f) 0f else (((p.x - s.x) * dx + (p.y - s.y) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(p.x - s.x - t * dx, p.y - s.y - t * dy)
    }
}
