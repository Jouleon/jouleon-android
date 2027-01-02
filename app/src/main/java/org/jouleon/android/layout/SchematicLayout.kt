package org.jouleon.android.layout

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import kotlin.math.max

data class GridPoint(val x: Float, val y: Float)

enum class Orientation {
    HORIZONTAL,
    VERTICAL,
}

data class PlacedComponent(
    val spec: ComponentSpec,
    val pinA: GridPoint,
    val pinB: GridPoint,
    val center: GridPoint,
    val orientation: Orientation,
)

data class WireSegment(
    val net: String,
    val start: GridPoint,
    val end: GridPoint,
)

data class NetBadge(
    val net: String,
    val position: GridPoint,
    val isGround: Boolean,
)

data class SchematicScene(
    val components: List<PlacedComponent>,
    val wires: List<WireSegment>,
    val junctions: List<GridPoint>,
    val badges: List<NetBadge>,
    val width: Float,
    val height: Float,
)

/**
 * Deterministic orthogonal auto-layout for arbitrary circuits.
 *
 * Places sources on the left, cascades series elements left-to-right across topological columns,
 * places shunt-to-GND elements vertically with automatic parallel spacing (so e.g. C1 || R1 never
 * collide), and routes feedback branches cleanly above the main signal rail.
 */
object SchematicLayout {
    private const val COL_STEP = 164f
    private const val PARALLEL_SHUNT_OFFSET = 82f
    private const val TOP_RAIL_Y = 152f
    private const val GROUND_RAIL_Y = 344f
    private const val FEEDBACK_STEP_Y = 72f
    private const val MARGIN_LEFT = 86f
    private const val MARGIN_RIGHT = 136f
    private const val THERMAL_ROW_STEP_Y = 120f
    private const val THERMAL_COL_STEP = 154f

    /** Space between two parts of a row, enough for the names of both nets. */
    private const val AUX_PIN_GAP = 40f

    /**
     * Distance of the first lane of a net from its row of thermal or control parts, and of the next
     * one. At most three lanes fit in a row, and all stay more than [TouchSchematicEngine.MERGE_RADIUS]
     * from the places where a part moved by the grid ([THERMAL_ROW_STEP_Y] is a multiple of it) lands.
     * Otherwise a small move would join the net of a lane.
     */
    private const val AUX_LANE_OFFSET = 16f
    private const val AUX_LANE_STEP = 5f

    fun layout(
        circuit: CircuitSpec,
        customPlacements: Map<String, CustomPinPlacement> = emptyMap(),
        customWires: List<CustomWire> = emptyList(),
    ): SchematicScene {
        if (customPlacements.isNotEmpty() || customWires.isNotEmpty()) {
            return layoutCustomSheet(circuit, customPlacements, customWires)
        }
        if (circuit.components.isEmpty()) {
            return SchematicScene(
                components = emptyList(),
                wires = emptyList(),
                junctions = emptyList(),
                badges = emptyList(),
                width = TouchSchematicEngine.SHEET_MIN_W,
                height = TouchSchematicEngine.SHEET_MIN_H,
            )
        }

        val electrical = circuit.components.filterNot { it.kind.isNonElectrical() }
        val aux = circuit.components.filter { it.kind.isNonElectrical() }

        val orderedNets = orderNonGroundNets(electrical)
        val netColumnX = mutableMapOf<String, Float>()
        orderedNets.forEachIndexed { idx, net ->
            netColumnX[net] = MARGIN_LEFT + idx * COL_STEP
        }

        val placed = mutableListOf<PlacedComponent>()
        val wires = mutableListOf<WireSegment>()
        val netPins = mutableMapOf<String, MutableList<GridPoint>>()
        val shuntCountByNet = mutableMapOf<String, Int>()
        val seriesLaneByPair = mutableMapOf<Pair<String, String>, Int>()
        var feedbackLane = 0

        fun recordPin(net: String, pt: GridPoint) {
            netPins.getOrPut(net) { mutableListOf() }.add(pt)
        }

        for (comp in electrical) {
            val a = normalizeNet(comp.nodeA)
            val b = normalizeNet(comp.nodeB)

            val isShuntA = b == "GND" && a != "GND"
            val isShuntB = a == "GND" && b != "GND"

            when {
                isShuntA || isShuntB -> {
                    val hotNet = if (isShuntA) a else b
                    val baseX = netColumnX[hotNet] ?: MARGIN_LEFT
                    val shuntIndex = shuntCountByNet[hotNet] ?: 0
                    shuntCountByNet[hotNet] = shuntIndex + 1

                    val x = baseX + shuntIndex * PARALLEL_SHUNT_OFFSET
                    val topPt = GridPoint(x, TOP_RAIL_Y)
                    val botPt = GridPoint(x, GROUND_RAIL_Y)
                    val pinA = if (isShuntA) topPt else botPt
                    val pinB = if (isShuntA) botPt else topPt

                    placed += PlacedComponent(
                        spec = comp,
                        pinA = pinA,
                        pinB = pinB,
                        center = GridPoint(x, (TOP_RAIL_Y + GROUND_RAIL_Y) * 0.5f),
                        orientation = Orientation.VERTICAL,
                    )
                    recordPin(hotNet, topPt)
                    recordPin("GND", botPt)
                }

                a != "GND" && b != "GND" -> {
                    val xA = netColumnX[a] ?: MARGIN_LEFT
                    val xB = netColumnX[b] ?: (MARGIN_LEFT + COL_STEP)
                    val pairKey = if (xA <= xB) a to b else b to a
                    val lane = seriesLaneByPair[pairKey] ?: 0
                    seriesLaneByPair[pairKey] = lane + 1

                    val isAdjacent = kotlin.math.abs(xB - xA) <= COL_STEP * 1.05f
                    val y = if (isAdjacent && lane == 0) {
                        TOP_RAIL_Y
                    } else {
                        feedbackLane += 1
                        TOP_RAIL_Y - feedbackLane * FEEDBACK_STEP_Y
                    }

                    val pinA = GridPoint(xA, y)
                    val pinB = GridPoint(xB, y)
                    placed += PlacedComponent(
                        spec = comp,
                        pinA = pinA,
                        pinB = pinB,
                        center = GridPoint((xA + xB) * 0.5f, y),
                        orientation = Orientation.HORIZONTAL,
                    )
                    recordPin(a, pinA)
                    recordPin(b, pinB)
                }

                else -> {
                    // Degenerate GND-to-GND fallback.
                    val x = MARGIN_LEFT
                    val p1 = GridPoint(x, GROUND_RAIL_Y - 40f)
                    val p2 = GridPoint(x + 80f, GROUND_RAIL_Y - 40f)
                    placed += PlacedComponent(
                        spec = comp,
                        pinA = p1,
                        pinB = p2,
                        center = GridPoint(x + 40f, GROUND_RAIL_Y - 40f),
                        orientation = Orientation.HORIZONTAL,
                    )
                    recordPin("GND", p1)
                    recordPin("GND", p2)
                }
            }
        }

        // Route orthogonal Manhattan buses connecting all pins of each electrical net.
        val junctions = mutableListOf<GridPoint>()
        val badges = mutableListOf<NetBadge>()

        for ((net, pts) in netPins) {
            if (pts.isEmpty()) continue
            if (net == "GND") {
                val minX = pts.minOf { it.x }
                val maxX = pts.maxOf { it.x }
                if (maxX > minX) {
                    wires += WireSegment("GND", GridPoint(minX, GROUND_RAIL_Y), GridPoint(maxX, GROUND_RAIL_Y))
                }
                pts.forEach { pt ->
                    if (pt.y != GROUND_RAIL_Y) {
                        wires += WireSegment("GND", pt, GridPoint(pt.x, GROUND_RAIL_Y))
                    }
                }
                if (pts.size >= 3) {
                    pts.forEach { pt ->
                        if (pt.x > minX + 1f && pt.x < maxX - 1f) {
                            junctions += GridPoint(pt.x, GROUND_RAIL_Y)
                        }
                    }
                }
                badges += NetBadge("GND", GridPoint((minX + maxX) * 0.5f, GROUND_RAIL_Y), isGround = true)
            } else {
                val anchorX = netColumnX[net] ?: pts.first().x
                val anchor = GridPoint(anchorX, TOP_RAIL_Y)
                val distinct = pts.distinctBy { "${it.x.toInt()}_${it.y.toInt()}" }

                val sameRail = distinct.filter { kotlin.math.abs(it.y - TOP_RAIL_Y) < 1f }
                if (sameRail.size >= 2) {
                    val minX = sameRail.minOf { it.x }
                    val maxX = sameRail.maxOf { it.x }
                    wires += WireSegment(net, GridPoint(minX, TOP_RAIL_Y), GridPoint(maxX, TOP_RAIL_Y))
                }
                for (pt in distinct) {
                    if (kotlin.math.abs(pt.y - TOP_RAIL_Y) >= 1f) {
                        wires += WireSegment(net, pt, GridPoint(pt.x, TOP_RAIL_Y))
                        if (kotlin.math.abs(pt.x - anchorX) >= 1f) {
                            wires += WireSegment(net, GridPoint(pt.x, TOP_RAIL_Y), anchor)
                        }
                    }
                }
                if (pts.size >= 3) {
                    junctions += anchor
                }
                badges += NetBadge(net, anchor, isGround = false)
            }
        }

        // Lay out thermal network & closed-loop control components in a dedicated compact horizontal
        // strip below GND so adding R_th / C_th / TF / DH / QH / CTRL never widens the electrical circuit.
        var bottomY = if (electrical.isNotEmpty()) GROUND_RAIL_Y + 72f else 170f
        if (aux.isNotEmpty()) {
            val baseAuxY = if (electrical.isNotEmpty()) GROUND_RAIL_Y + 112f else 110f
            val maxPerRow = 3
            val auxPins = mutableMapOf<String, MutableList<GridPoint>>()
            aux.forEachIndexed { idx, comp ->
                val row = idx / maxPerRow
                val col = idx % maxPerRow
                val x0 = MARGIN_LEFT + col * THERMAL_COL_STEP
                val x1 = x0 + THERMAL_COL_STEP - AUX_PIN_GAP
                val y = baseAuxY + row * THERMAL_ROW_STEP_Y
                val pinA = GridPoint(x0, y)
                val pinB = GridPoint(x1, y)
                placed += PlacedComponent(
                    spec = comp,
                    pinA = pinA,
                    pinB = pinB,
                    center = GridPoint((x0 + x1) * 0.5f, y),
                    orientation = Orientation.HORIZONTAL,
                )
                val prefix = if (comp.kind.isControl()) "CTRL:" else "TH:"
                val na = "$prefix${normalizeNet(comp.nodeA)}"
                val nb = "$prefix${normalizeNet(comp.nodeB)}"
                auxPins.getOrPut(na) { mutableListOf() }.add(pinA)
                auxPins.getOrPut(nb) { mutableListOf() }.add(pinB)
                bottomY = max(bottomY, y + 66f)
            }
            // Each row names its nets once and joins their pins. A straight line through the pin of
            // another net would join the two nets, so such a net runs in a lane of its own below the row.
            for (y in auxPins.values.flatten().map { it.y }.distinct()) {
                val row = auxPins.mapValues { (_, pts) -> pts.filter { it.y == y }.sortedBy { it.x } }
                    .filterValues { it.isNotEmpty() }
                var lanes = 0
                for ((aNet, pts) in row) {
                    badges += NetBadge(aNet, pts.first(), isGround = false)
                    val crossesForeignPin = row.any { (net, others) ->
                        net != aNet && others.any { it.x > pts.first().x && it.x < pts.last().x }
                    }
                    val line = if (crossesForeignPin) {
                        val laneY = y + AUX_LANE_OFFSET + lanes++ * AUX_LANE_STEP
                        pts.map { GridPoint(it.x, laneY) }.also { lane ->
                            pts.zip(lane).forEach { (pin, corner) -> wires += WireSegment(aNet, pin, corner) }
                            // Lanes cross the pins' lines of other nets: a dot marks a real branch.
                            junctions += lane.drop(1).dropLast(1)
                        }
                    } else {
                        pts
                    }
                    line.zipWithNext { a, b -> wires += WireSegment(aNet, a, b) }
                }
            }
        }

        val rightmostPinX = placed.flatMap { listOf(it.pinA.x, it.pinB.x) }.maxOrNull() ?: 380f
        val hasVerticalOnRight = placed.any {
            it.orientation == Orientation.VERTICAL && kotlin.math.abs(it.center.x - rightmostPinX) < 40f
        }
        val rightPad = if (hasVerticalOnRight) MARGIN_RIGHT else MARGIN_LEFT
        val maxX = max(440f, rightmostPinX + rightPad)

        val minY = (placed.flatMap { listOf(it.pinA.y, it.pinB.y) }.minOrNull() ?: TOP_RAIL_Y) - 68f
        val yShift = if (minY < 56f) (56f - minY) else 0f

        return if (yShift > 0f) {
            SchematicScene(
                components = placed.map {
                    it.copy(
                        pinA = GridPoint(it.pinA.x, it.pinA.y + yShift),
                        pinB = GridPoint(it.pinB.x, it.pinB.y + yShift),
                        center = GridPoint(it.center.x, it.center.y + yShift),
                    )
                },
                wires = wires.map {
                    it.copy(
                        start = GridPoint(it.start.x, it.start.y + yShift),
                        end = GridPoint(it.end.x, it.end.y + yShift),
                    )
                },
                junctions = junctions.map { GridPoint(it.x, it.y + yShift) },
                badges = badges.map { it.copy(position = GridPoint(it.position.x, it.position.y + yShift)) },
                width = maxX,
                height = bottomY + yShift,
            )
        } else {
            SchematicScene(
                components = placed,
                wires = wires,
                junctions = junctions,
                badges = badges,
                width = maxX,
                height = bottomY,
            )
        }
    }

    private fun orderNonGroundNets(components: List<ComponentSpec>): List<String> {
        val adj = mutableMapOf<String, MutableList<String>>()
        val allNets = linkedSetOf<String>()
        val sourceNets = mutableListOf<String>()

        for (c in components) {
            val a = normalizeNet(c.nodeA)
            val b = normalizeNet(c.nodeB)
            if (a != "GND") allNets += a
            if (b != "GND") allNets += b
            if (a != "GND" && b != "GND") {
                adj.getOrPut(a) { mutableListOf() }.add(b)
                adj.getOrPut(b) { mutableListOf() }.add(a)
            }
            if (c.kind is ComponentKind.VoltageSource || c.kind is ComponentKind.CurrentSource) {
                if (a != "GND") sourceNets += a
                if (b != "GND") sourceNets += b
            }
        }

        val ordered = mutableListOf<String>()
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()

        val seeds = if (sourceNets.isNotEmpty()) sourceNets else allNets.take(1)
        for (s in seeds) {
            if (visited.add(s)) queue.add(s)
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            ordered += cur
            for (next in adj[cur].orEmpty()) {
                if (visited.add(next)) queue.add(next)
            }
        }
        for (net in allNets) {
            if (visited.add(net)) ordered += net
        }
        return ordered
    }

    private fun layoutCustomSheet(
        circuit: CircuitSpec,
        customPlacements: Map<String, CustomPinPlacement>,
        customWires: List<CustomWire>,
    ): SchematicScene {
        val placed = mutableListOf<PlacedComponent>()
        val netPins = mutableMapOf<String, MutableList<GridPoint>>()
        val pinCounts = mutableMapOf<String, Int>()

        var fallbackIdx = 0
        for (comp in circuit.components) {
            val pos = customPlacements[comp.id] ?: run {
                // Next place that no placed part has: a moved sheet stores these places as real ones.
                var slot: CustomPinPlacement
                do {
                    val x0 = 80f + (fallbackIdx % 3) * 160f
                    val y = 120f + (fallbackIdx / 3) * 100f
                    fallbackIdx++
                    slot = CustomPinPlacement(GridPoint(x0, y), GridPoint(x0 + 120f, y))
                } while (slot in customPlacements.values)
                slot
            }
            val dx = kotlin.math.abs(pos.pinB.x - pos.pinA.x)
            val dy = kotlin.math.abs(pos.pinB.y - pos.pinA.y)
            val orientation = if (dx >= dy) Orientation.HORIZONTAL else Orientation.VERTICAL
            placed += PlacedComponent(
                spec = comp,
                pinA = pos.pinA,
                pinB = pos.pinB,
                center = GridPoint((pos.pinA.x + pos.pinB.x) * 0.5f, (pos.pinA.y + pos.pinB.y) * 0.5f),
                orientation = orientation,
            )
            val prefix = when {
                comp.kind.isControl() -> "CTRL:"
                comp.kind.isThermal() -> "TH:"
                else -> ""
            }
            val netA = normalizeNet(comp.nodeA)
            val netB = normalizeNet(comp.nodeB)
            val keyA = if (netA == "GND") "GND" else "$prefix$netA"
            val keyB = if (netB == "GND") "GND" else "$prefix$netB"
            netPins.getOrPut(keyA) { mutableListOf() }.add(pos.pinA)
            netPins.getOrPut(keyB) { mutableListOf() }.add(pos.pinB)
            val pka = "${pos.pinA.x.toInt()}_${pos.pinA.y.toInt()}"
            val pkb = "${pos.pinB.x.toInt()}_${pos.pinB.y.toInt()}"
            pinCounts[pka] = (pinCounts[pka] ?: 0) + 1
            pinCounts[pkb] = (pinCounts[pkb] ?: 0) + 1
        }

        val wires = customWires.map { WireSegment(it.net, it.start, it.end) }.toMutableList()
        val badges = mutableListOf<NetBadge>()
        val junctions = mutableListOf<GridPoint>()

        // Add junction vias wherever >=3 pins or wire ends meet at the exact same grid point.
        for (w in customWires) {
            val ks = "${w.start.x.toInt()}_${w.start.y.toInt()}"
            val ke = "${w.end.x.toInt()}_${w.end.y.toInt()}"
            pinCounts[ks] = (pinCounts[ks] ?: 0) + 1
            pinCounts[ke] = (pinCounts[ke] ?: 0) + 1
        }
        val addedJunc = mutableSetOf<String>()
        for (p in placed.flatMap { listOf(it.pinA, it.pinB) }) {
            val k = "${p.x.toInt()}_${p.y.toInt()}"
            if ((pinCounts[k] ?: 0) >= 3 && addedJunc.add(k)) {
                junctions += p
            }
        }

        // The same where three wire ends of one net meet away from a pin.
        customWires.flatMap { listOf(it.net to it.start, it.net to it.end) }
            .groupBy { (net, p) -> net to "${p.x.toInt()}_${p.y.toInt()}" }
            .filterValues { it.size >= 3 }
            .forEach { (at, points) -> if (addedJunc.add(at.second)) junctions += points.first().second }

        // A pin or wire end on the middle of a wire of its net is connected there: show it.
        fun key(net: String) = net.removePrefix("CTRL:")
        val ends = netPins.flatMap { (net, pts) -> pts.map { key(net) to it } } +
            customWires.flatMap { listOf(key(it.net) to it.start, key(it.net) to it.end) }
        for ((net, pt) in ends) {
            val onWire = customWires.any {
                key(it.net) == net &&
                    WireRouter.onSegment(pt, it.start, it.end) && !isNear(pt, it.start) && !isNear(pt, it.end)
            }
            if (onWire && addedJunc.add("${pt.x.toInt()}_${pt.y.toInt()}")) junctions += pt
        }

        for ((net, pts) in netPins) {
            if (pts.isEmpty()) continue
            val distinct = pts.distinctBy { "${it.x.toInt()}_${it.y.toInt()}" }
            if (net == "GND") {
                distinct.forEach { pt ->
                    badges += NetBadge("GND", pt, isGround = true)
                }
            } else {
                badges += NetBadge(net, distinct.first(), isGround = false)
            }
        }

        val maxPinX = (placed.flatMap { listOf(it.pinA.x, it.pinB.x) } +
            wires.flatMap { listOf(it.start.x, it.end.x) }).maxOrNull() ?: 0f
        val maxPinY = (placed.flatMap { listOf(it.pinA.y, it.pinB.y) } +
            wires.flatMap { listOf(it.start.y, it.end.y) }).maxOrNull() ?: 0f

        return SchematicScene(
            components = placed,
            wires = wires,
            junctions = junctions,
            badges = badges,
            width = max(TouchSchematicEngine.SHEET_MIN_W, maxPinX + 120f),
            height = max(TouchSchematicEngine.SHEET_MIN_H, maxPinY + 100f),
        )
    }

    private fun isNear(a: GridPoint, b: GridPoint): Boolean = kotlin.math.hypot(a.x - b.x, a.y - b.y) <= 2.5f

    private fun normalizeNet(raw: String): String {
        val t = raw.trim().uppercase()
        return if (t == "0" || t == "GROUND") "GND" else t
    }
}
