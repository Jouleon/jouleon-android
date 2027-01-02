package org.jouleon.android.layout

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Routes a wire between two points of the sheet so that it does not seem to touch what it is not
 * connected to. Pure geometry, all lengths in scene units.
 *
 * It compares simple paths (straight, one corner, two corners) and takes the cheapest: a path over a
 * pin or along a wire of another net costs most, then a path through a part, then length and corners.
 */
internal class WireRouter(
    /** Pins with the key of their net. */
    private val pins: List<Pair<GridPoint, String>>,
    /** Parts, from pin to pin. */
    private val bodies: List<Pair<GridPoint, GridPoint>>,
    wires: List<Pair<CustomWire, String>>,
) {
    private val wires = wires.toMutableList()

    /**
     * Path from [a] to [b] for the net [key]; the new wires count as drawn for the next path. [bend] is
     * [bendOf] the way of the finger: a path with its corners on this side is preferred.
     */
    fun route(net: String, key: String, a: GridPoint, b: GridPoint, bend: Float = 0f): List<CustomWire> {
        if (hypot(a.x - b.x, a.y - b.y) < 1f) return emptyList()
        val best = candidates(a, b).minBy { path ->
            // A small bend is no wish, only an unsteady finger.
            val isWish = abs(bend) > MIN_BEND * abs((b.x - a.x) * (b.y - a.y))
            cost(path, key, a, b) + if (isWish && bendOf(path) * bend < 0f) OTHER_SIDE else 0f
        }
        val out = best.zipWithNext { p, q -> CustomWire(net, p, q) }
        wires += out.map { it to key }
        return out
    }

    private fun candidates(a: GridPoint, b: GridPoint): List<List<GridPoint>> {
        val step = TouchSchematicEngine.GRID_STEP
        fun stops(u: Float, v: Float): List<Float> {
            val lo = max(step * 0.5f, min(u, v) - DETOUR)
            val hi = max(u, v) + DETOUR
            // Wide spans: fewer stops, so that the preview stays fluent.
            val pitch = step * max(1f, kotlin.math.ceil((hi - lo) / step / MAX_STOPS))
            val first = u - pitch * kotlin.math.floor((u - lo) / pitch)
            return generateSequence(first) { it + pitch }.takeWhile { it <= hi }.toList() + v
        }
        val paths = mutableListOf<List<GridPoint>>()
        for (x in stops(a.x, b.x)) paths += listOf(a, GridPoint(x, a.y), GridPoint(x, b.y), b)
        for (y in stops(a.y, b.y)) paths += listOf(a, GridPoint(a.x, y), GridPoint(b.x, y), b)
        return paths.mapNotNull(::simplified)
    }

    /** Without points that are no corner; `null` if the path runs back over itself. */
    private fun simplified(path: List<GridPoint>): List<GridPoint>? {
        val out = mutableListOf<GridPoint>()
        for (p in path) {
            if (out.isNotEmpty() && hypot(out.last().x - p.x, out.last().y - p.y) < 1f) {
                if (p === path.last() && out.size > 1) out[out.size - 1] = p
                continue
            }
            if (out.size >= 2) {
                val q = out[out.size - 2]
                val r = out.last()
                val sameX = abs(q.x - r.x) < 1f && abs(r.x - p.x) < 1f
                val sameY = abs(q.y - r.y) < 1f && abs(r.y - p.y) < 1f
                if (sameX || sameY) {
                    val forward = (r.x - q.x) * (p.x - r.x) + (r.y - q.y) * (p.y - r.y) > 0f
                    if (!forward) return null
                    out.removeAt(out.size - 1)
                }
            }
            out += p
        }
        return out.takeIf { it.size >= 2 }
    }

    private fun cost(path: List<GridPoint>, key: String, a: GridPoint, b: GridPoint): Float {
        var cost = (path.size - 2) * CORNER
        path.zipWithNext { p, q ->
            cost += hypot(p.x - q.x, p.y - q.y)
            for ((pin, pinKey) in pins) {
                if (pinKey != key && !near(pin, a) && !near(pin, b) && onSegment(pin, p, q)) cost += TOUCH
            }
            for ((w, wireKey) in wires) {
                if (wireKey == key) continue
                val touches = overlap(p, q, w.start, w.end) > TOL ||
                    listOf(w.start, w.end).any { !near(it, a) && !near(it, b) && onSegment(it, p, q) } ||
                    listOf(p, q).any { !near(it, a) && !near(it, b) && onSegment(it, w.start, w.end) }
                if (touches) cost += TOUCH else if (crosses(p, q, w.start, w.end)) cost += CROSSING
            }
            for ((s, e) in bodies) {
                if (overlap(p, q, s, e) > BODY_END) cost += ALONG_PART else if (crosses(p, q, s, e)) cost += THROUGH_PART
            }
        }
        return cost
    }

    /**
     * `true` if a wire of the net [key] from [p] to [q] would touch another net or run along a part.
     * What touches at one of the points [except] does not count: the wire was there before.
     */
    fun isBlocked(p: GridPoint, q: GridPoint, key: String, except: List<GridPoint>): Boolean {
        fun touches(pt: GridPoint, s: GridPoint, e: GridPoint) = onSegment(pt, s, e) && except.none { near(it, pt) }
        return pins.any { (pin, pinKey) -> pinKey != key && touches(pin, p, q) } ||
            wires.any { (w, wireKey) ->
                wireKey != key && (
                    overlap(p, q, w.start, w.end) > TOL || touches(w.start, p, q) || touches(w.end, p, q) ||
                        touches(p, w.start, w.end) || touches(q, w.start, w.end)
                    )
            } ||
            bodies.any { (s, e) -> overlap(p, q, s, e) > BODY_END }
    }

    private fun near(p: GridPoint, q: GridPoint) = hypot(p.x - q.x, p.y - q.y) <= TOL

    /** Common length of two segments on one horizontal or vertical line, else 0. */
    private fun overlap(p: GridPoint, q: GridPoint, s: GridPoint, e: GridPoint): Float = when {
        abs(p.y - q.y) < 1f && abs(s.y - e.y) < 1f && abs(p.y - s.y) <= TOL ->
            min(max(p.x, q.x), max(s.x, e.x)) - max(min(p.x, q.x), min(s.x, e.x))
        abs(p.x - q.x) < 1f && abs(s.x - e.x) < 1f && abs(p.x - s.x) <= TOL ->
            min(max(p.y, q.y), max(s.y, e.y)) - max(min(p.y, q.y), min(s.y, e.y))
        else -> 0f
    }

    companion object {
        private const val TOL = 2.5f
        private const val MAX_STOPS = 24f

        /** How far a path may leave the rectangle of its ends. */
        private const val DETOUR = 120f
        private const val BODY_END = 5f
        private const val CORNER = 12f
        private const val CROSSING = 20f
        private const val THROUGH_PART = 200f
        private const val ALONG_PART = 500f
        private const val TOUCH = 3000f
        private const val OTHER_SIDE = 80f
        private const val MIN_BEND = 0.15f

        /**
         * Twice the area between [path] and the straight line between its ends. The sign tells on which
         * side of the line the path runs.
         */
        fun bendOf(path: List<GridPoint>): Float {
            val a = path.first()
            return path.zipWithNext { p, q -> (p.x - a.x) * (q.y - a.y) - (p.y - a.y) * (q.x - a.x) }.sum()
        }

        /** `true` if the segments cut each other away from the ends of both. */
        fun crosses(p: GridPoint, q: GridPoint, s: GridPoint, e: GridPoint): Boolean {
            fun side(o: GridPoint, d: GridPoint, t: GridPoint) = (d.x - o.x) * (t.y - o.y) - (d.y - o.y) * (t.x - o.x)
            if (listOf(s, e).any { onSegment(it, p, q) } || listOf(p, q).any { onSegment(it, s, e) }) return false
            return side(p, q, s) * side(p, q, e) < 0f && side(s, e, p) * side(s, e, q) < 0f
        }

        /** `true` if [p] lies on the segment, ends included. */
        fun onSegment(p: GridPoint, s: GridPoint, e: GridPoint, tol: Float = TOL): Boolean {
            val dx = e.x - s.x
            val dy = e.y - s.y
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq < 1e-3f) 0f else (((p.x - s.x) * dx + (p.y - s.y) * dy) / lenSq).coerceIn(0f, 1f)
            return hypot(p.x - s.x - t * dx, p.y - s.y - t * dy) <= tol
        }
    }
}
