package org.jouleon.android.layout

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Straight piece of a drawn wire or of the lead of a part, with the current for the moving dots.
 *
 * @property speed current from [start] to [end] in each time slice, relative to [WireFlow.iRef]
 * (dimensionless, limited to ±[WireFlow.MAX_SPEED]).
 * @property distance distance in scene units from [end] along the wires to the root of its tree, so
 * that the dots run on around a corner without a jump.
 */
class FlowSegment(val start: GridPoint, val end: GridPoint, val distance: Float, val speed: FloatArray) {
    val length: Float get() = hypot(end.x - start.x, end.y - start.y)

    /** Way of the dots up to the end of each slice in "slices at relative speed 1". */
    val way: FloatArray = FloatArray(speed.size).also { way ->
        var sum = 0f
        for (k in speed.indices) {
            sum += speed[k]
            way[k] = sum
        }
    }
}

/**
 * Spreads the currents of the parts, which `jouleon-core` calculated, over the drawn wires: what the
 * pins on one side of a piece of wire feed in flows through it. Only for the picture, no value from
 * here is shown as a number or used in a calculation.
 *
 * Where drawn wires form a loop, the share of each way is not defined by the circuit (wires have no
 * resistance); the current is drawn on the shortest way to the root and the closing piece stays without dots.
 */
class WireFlow private constructor(val segments: List<FlowSegment>, val slices: Int, val iRef: Double) {

    companion object {
        /** Currents below this (A) count as no current, e.g. the leakage of an open switch. */
        const val I_MIN = 1e-6

        /** Limit of the relative speed, so that a short current peak does not turn into a flicker. */
        const val MAX_SPEED = 2.5f

        /** Free length of a lead from the pin to the symbol, in scene units. */
        private const val SYMBOL_HALF = 30f
        private const val TOUCH = 2.6f
        val EMPTY = WireFlow(emptyList(), 0, 0.0)

        /** [currents]: part id to current from pin A through the part to pin B in A, per time slice. */
        fun of(scene: SchematicScene, currents: Map<String, List<Double>>): WireFlow {
            val slices = currents.values.maxOfOrNull { it.size } ?: 0
            val parts = scene.components.filterNot { it.spec.kind.isNonElectrical() }
            val iRef = parts.mapNotNull { currents[it.spec.id] }.maxOfOrNull { i ->
                sqrt(i.sumOf { it * it } / i.size.coerceAtLeast(1))
            } ?: 0.0
            if (slices == 0 || iRef < I_MIN) return EMPTY

            val pinsByNet = parts.flatMap { c ->
                listOf(
                    netOf(c.spec.nodeA) to Pin(c.pinA, c, -1.0),
                    netOf(c.spec.nodeB) to Pin(c.pinB, c, 1.0),
                )
            }.groupBy({ it.first }, { it.second })
            val segments = pinsByNet.flatMap { (net, pins) ->
                // A part that the result does not know yet: the sums of its nets would be wrong.
                if (pins.any { currents[it.part.spec.id]?.size != slices }) return@flatMap emptyList()
                val wires = scene.wires.filter { netOf(it.net) == net }
                val badges = scene.badges.filter { netOf(it.net) == net }.map { it.position }
                Net(pins, wires, badges, currents, slices, iRef).segments()
            }
            return WireFlow(segments, slices, iRef)
        }

        private fun netOf(raw: String): String {
            val t = raw.trim().uppercase()
            return if (t == "0" || t == "GROUND") "GND" else t
        }
    }

    /** Pin of [part]; its current times [sign] flows from the part into the net. */
    private class Pin(val at: GridPoint, val part: PlacedComponent, val sign: Double)

    private class Net(
        private val pins: List<Pin>,
        wires: List<WireSegment>,
        badges: List<GridPoint>,
        currents: Map<String, List<Double>>,
        private val slices: Int,
        private val iRef: Double,
    ) {
        private val points = mutableListOf<GridPoint>()
        private val edges = mutableListOf<MutableList<Int>>()
        private val feed = mutableListOf<DoubleArray>()
        private val roots: List<Int>

        init {
            pins.forEach { vertex(it.at) }
            wires.forEach { vertex(it.start); vertex(it.end) }
            for (w in wires) {
                // Pins and other wires can join in the middle.
                points.indices.filter { onWire(points[it], w) }
                    .sortedBy { dist(points[it], w.start) }
                    .zipWithNext { a, b -> join(a, b) }
            }
            // What does not add up to zero in a drawn piece of the net leaves it at its name or GND symbol.
            val named = badges.mapNotNull { b -> points.indices.firstOrNull { dist(points[it], b) <= TOUCH } }
            roots = named + points.indices
            for (pin in pins) {
                val lead = (dist(pin.part.pinA, pin.part.pinB) / 2f - SYMBOL_HALF).coerceAtLeast(0f)
                val at = vertex(pin.at)
                val from = if (lead < 1f) at else {
                    val c = pin.part.center
                    val t = lead / dist(pin.at, c)
                    // Always a vertex of its own, also where it touches a wire.
                    add(GridPoint(pin.at.x + (c.x - pin.at.x) * t, pin.at.y + (c.y - pin.at.y) * t)).also { join(it, at) }
                }
                currents.getValue(pin.part.spec.id).forEachIndexed { k, i -> feed[from][k] += pin.sign * i }
            }
        }

        private fun add(p: GridPoint): Int {
            points += p
            edges += mutableListOf<Int>()
            feed += DoubleArray(slices)
            return points.lastIndex
        }

        private fun vertex(p: GridPoint): Int = points.indices.firstOrNull { dist(points[it], p) <= TOUCH } ?: add(p)

        private fun join(a: Int, b: Int) {
            if (a != b && b !in edges[a]) {
                edges[a] += b
                edges[b] += a
            }
        }

        fun segments(): List<FlowSegment> {
            val out = mutableListOf<FlowSegment>()
            val seen = BooleanArray(points.size)
            for (root in roots) {
                if (seen[root]) continue
                // Shortest ways from the root (Dijkstra), then sum up from the far ends.
                val distance = FloatArray(points.size) { Float.MAX_VALUE }
                val parent = IntArray(points.size) { -1 }
                val order = mutableListOf<Int>()
                distance[root] = 0f
                while (true) {
                    val v = points.indices.filter { !seen[it] && distance[it] < Float.MAX_VALUE }.minByOrNull { distance[it] } ?: break
                    seen[v] = true
                    order += v
                    for (n in edges[v]) {
                        val d = distance[v] + dist(points[v], points[n])
                        if (!seen[n] && d < distance[n]) {
                            distance[n] = d
                            parent[n] = v
                        }
                    }
                }
                for (v in order.reversed()) {
                    val p = parent[v].takeIf { it >= 0 } ?: continue
                    val i = feed[v]
                    for (k in 0 until slices) feed[p][k] += i[k]
                    if (i.any { abs(it) >= I_MIN }) {
                        val speed = FloatArray(slices) { k -> (i[k] / iRef).toFloat().coerceIn(-MAX_SPEED, MAX_SPEED) }
                        out += FlowSegment(points[v], points[p], distance[p], speed)
                    }
                }
            }
            return out
        }

        private fun onWire(p: GridPoint, w: WireSegment) = WireRouter.onSegment(p, w.start, w.end, TOUCH)
        private fun dist(a: GridPoint, b: GridPoint) = hypot(a.x - b.x, a.y - b.y)
    }
}
