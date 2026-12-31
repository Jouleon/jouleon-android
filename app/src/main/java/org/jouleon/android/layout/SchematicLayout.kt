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
    private const val THERMAL_ROW_STEP_Y = 98f
    private const val THERMAL_COL_STEP = 154f

    fun layout(circuit: CircuitSpec): SchematicScene {
        if (circuit.components.isEmpty()) {
            return SchematicScene(
                components = emptyList(),
                wires = emptyList(),
                junctions = emptyList(),
                badges = emptyList(),
                width = 520f,
                height = 380f,
            )
        }

        val electrical = circuit.components.filterNot { it.kind.isThermal() }
        val thermal = circuit.components.filter { it.kind.isThermal() }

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

        // Lay out thermal network components in a dedicated compact horizontal strip below GND
        // so adding R_th / C_th / T_amb never widens the electrical schematic in portrait mode.
        var bottomY = if (electrical.isNotEmpty()) GROUND_RAIL_Y + 72f else TOP_RAIL_Y
        if (thermal.isNotEmpty()) {
            val baseThermalY = if (electrical.isNotEmpty()) GROUND_RAIL_Y + 112f else TOP_RAIL_Y + 40f
            val maxPerRow = 3
            val thermalPins = mutableMapOf<String, MutableList<GridPoint>>()
            thermal.forEachIndexed { idx, comp ->
                val row = idx / maxPerRow
                val col = idx % maxPerRow
                val x0 = MARGIN_LEFT + col * THERMAL_COL_STEP
                val x1 = x0 + THERMAL_COL_STEP - 28f
                val y = baseThermalY + row * THERMAL_ROW_STEP_Y
                val pinA = GridPoint(x0, y)
                val pinB = GridPoint(x1, y)
                placed += PlacedComponent(
                    spec = comp,
                    pinA = pinA,
                    pinB = pinB,
                    center = GridPoint((x0 + x1) * 0.5f, y),
                    orientation = Orientation.HORIZONTAL,
                )
                val na = normalizeNet(comp.nodeA)
                val nb = normalizeNet(comp.nodeB)
                thermalPins.getOrPut(na) { mutableListOf() }.add(pinA)
                thermalPins.getOrPut(nb) { mutableListOf() }.add(pinB)
                bottomY = max(bottomY, y + 66f)
            }
            for ((tNet, pts) in thermalPins) {
                if (pts.isEmpty()) continue
                val first = pts.first()
                badges += NetBadge("TH:$tNet", first, isGround = false)
                if (pts.size >= 2) {
                    // Connect pins sharing the same thermal node on a subtle bus segment.
                    for (i in 1 until pts.size) {
                        val a = pts[i - 1]
                        val b = pts[i]
                        if (kotlin.math.abs(a.y - b.y) < 1f) {
                            wires += WireSegment("TH:$tNet", a, b)
                        }
                    }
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

    private fun normalizeNet(raw: String): String {
        val t = raw.trim().uppercase()
        return if (t == "0" || t == "GROUND") "GND" else t
    }
}
