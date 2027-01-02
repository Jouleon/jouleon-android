package org.jouleon.android.ui

import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SignalSeries
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round

/** Side of the plot on which a Y axis stands. */
enum class AxisSide { LEFT, RIGHT }

/**
 * Scale of one Y axis: [divisions] equal steps of [step], the lowest tick at [firstTick] steps.
 * Every tick is a multiple of [step], so a zero inside the range always has a tick.
 */
data class AxisScale(val firstTick: Long, val step: Double, val divisions: Int, val unit: String) {
    /** Lowest and highest value of the axis in the SI unit of its signals. */
    val min: Double get() = tick(0)
    val max: Double get() = tick(divisions)

    /** One SI prefix for the whole axis, so that the tick labels can do without a unit. */
    private val prefix: Pair<Double, String> =
        if (unit in UNITS_WITHOUT_PREFIX) 1.0 to "" else SiFormat.prefixFor(max(abs(min), abs(max)))

    private val decimals: Int = (0 until MAX_DECIMALS).firstOrNull { d ->
        val scaled = step / prefix.first * 10.0.pow(d)
        abs(scaled - round(scaled)) < 1e-6 * scaled
    } ?: MAX_DECIMALS

    /** Unit with prefix, for the head of the axis, e.g. `mA`. */
    val unitLabel: String get() = prefix.second + unit

    /** Value of tick [i], counted from the lowest one. */
    fun tick(i: Int): Double = (firstTick + i) * step

    /** Number at tick [i] in [unitLabel]. */
    fun tickLabel(i: Int): String = String.format(Locale.US, "%.${decimals}f", tick(i) / prefix.first)

    /** Height of [value] on the axis: 0 at the lowest tick, 1 at the highest. */
    fun fraction(value: Double): Float = ((value - min) / (max - min)).toFloat().coerceIn(0f, 1f)

    private companion object {
        const val MAX_DECIMALS = 7
        val UNITS_WITHOUT_PREFIX = setOf("%", "°C")
    }
}

/** One Y axis of the transient plot with the signals that are read on it. */
data class PlotAxis(val series: List<SignalSeries>, val side: AxisSide, val scale: AxisScale)

/**
 * Spreads signals over Y axes. Display only: no value of a signal is changed.
 *
 * - Every unit has an axis of its own.
 * - Signals of one unit share an axis as long as each of them reaches at least a tenth of the
 *   largest one. A smaller one would be a flat line, so it moves to a further axis.
 * - The axes stand left and right in turn, in the order of the signals.
 */
object PlotAxes {
    /** A signal that stays below this part of the largest one on its axis gets another axis. */
    private const val SPLIT_RATIO = 0.1

    /** Below this part of the largest signal a value is numerical noise and earns no axis. */
    private const val NOISE_RATIO = 1e-6

    /** Below this magnitude (SI unit) a signal counts as zero. */
    private const val ZERO = 1e-12

    /**
     * Part of a step by which a signal may pass the end of the axis, less than the width of its
     * line. Without it, -5 µA of leakage would cost a 9 A current a whole step below zero.
     */
    private const val EDGE = 0.002

    /** Step sizes that are easy to read, times a power of ten. */
    private val NICE_STEPS = doubleArrayOf(1.0, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0)

    /**
     * Axes for [series]. At most [maxAxes] of them come from the split by size; the units always
     * have their own. All axes get the same number of steps out of [divisions], so that one grid
     * fits all.
     */
    fun build(series: List<SignalSeries>, maxAxes: Int = 4, divisions: IntRange = 4..4): List<PlotAxis> {
        val groups = series.groupBy { it.unit }.values.toMutableList()
        while (groups.size < maxAxes) {
            val widest = groups.filter { smallPart(it) < SPLIT_RATIO }.minByOrNull { smallPart(it) } ?: break
            val largest = widest.maxOf(::magnitude)
            val (small, rest) = widest.partition {
                magnitude(it) < SPLIT_RATIO * largest && !isNoise(it, largest)
            }
            groups.remove(widest)
            groups += rest
            groups += small
        }
        groups.sortBy { group -> series.indexOf(group.first()) }

        val best = divisions.maxByOrNull { n -> groups.sumOf { usedPart(it, n) } } ?: divisions.first
        return groups.mapIndexed { i, group ->
            val (lo, hi) = range(group)
            PlotAxis(
                series = group,
                side = if (i % 2 == 0) AxisSide.LEFT else AxisSide.RIGHT,
                scale = scale(lo, hi, best, group.first().unit),
            )
        }
    }

    /** Scale with [divisions] readable steps that holds [lo] to [hi], except for [EDGE] of a step. */
    fun scale(lo: Double, hi: Double, divisions: Int, unit: String): AxisScale {
        val decade = 10.0.pow(floor(log10((hi - lo) / divisions)))
        for (factor in doubleArrayOf(1.0, 10.0, 100.0)) {
            for (nice in NICE_STEPS) {
                val step = nice * decade * factor
                val first = floor(lo / step + EDGE)
                if (first + divisions >= hi / step - EDGE) {
                    return AxisScale(first.toLong(), step, divisions, unit)
                }
            }
        }
        error("no step for $lo to $hi")
    }

    /**
     * Index into a palette of [count] colours for each signal in [active], a part of [all]. A
     * signal keeps the colour of its place in [all] unless a signal before it already shows that
     * colour; then it takes the next free one, since the colour tells which axis belongs to it.
     */
    fun colorIndices(all: List<String>, active: List<String>, count: Int): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        for (label in active) {
            val own = all.indexOf(label).coerceAtLeast(0)
            val free = (own until own + count).firstOrNull { it % count !in result.values }
            result[label] = (free ?: own) % count
        }
        return result
    }

    private fun magnitude(s: SignalSeries): Double = max(abs(s.min), abs(s.max))

    private fun isNoise(s: SignalSeries, largest: Double): Boolean =
        magnitude(s) < ZERO || magnitude(s) < NOISE_RATIO * largest

    /** Size of the smallest signal as a part of the largest. Zero on °C means nothing, so 1 there. */
    private fun smallPart(group: List<SignalSeries>): Double {
        if (group.first().unit == "°C") return 1.0
        val largest = group.maxOf(::magnitude)
        return group.filterNot { isNoise(it, largest) }.minOfOrNull { magnitude(it) / largest } ?: 1.0
    }

    /** Range to show; a constant signal gets some room above and below. */
    private fun range(group: List<SignalSeries>): Pair<Double, Double> {
        val lo = group.minOf { it.min }
        val hi = group.maxOf { it.max }
        val size = max(abs(lo), abs(hi))
        return when {
            size < ZERO -> -1.0 to 1.0
            hi - lo > 1e-5 * size -> lo to hi
            else -> lo - 0.1 * size to hi + 0.1 * size
        }
    }

    private fun usedPart(group: List<SignalSeries>, divisions: Int): Double {
        val (lo, hi) = range(group)
        return (hi - lo) / (divisions * scale(lo, hi, divisions, "").step)
    }
}
