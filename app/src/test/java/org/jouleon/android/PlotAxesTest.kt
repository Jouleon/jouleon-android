package org.jouleon.android

import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SignalSeries
import org.jouleon.android.ui.AxisSide
import org.jouleon.android.ui.PlotAxes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotAxesTest {
    private fun signal(label: String, unit: String, min: Double, max: Double) =
        SignalSeries(label, label, unit, listOf(0.0, 1.0), listOf(min, max), min, max, (min + max) / 2, max)

    private fun labels(series: List<SignalSeries>, maxAxes: Int = 4) =
        PlotAxes.build(series, maxAxes).map { axis -> axis.series.map { it.label } }

    private val vIn = signal("V(IN)", "V", 48.0, 48.0)
    private val vOut = signal("V(OUT)", "V", 0.0, 12.0)
    private val iL = signal("I(L1)", "A", -0.5, 3.1)
    private val duty = signal("D(Q1)", "%", 0.0, 25.0)

    @Test
    fun `signals of one unit and similar size share the left axis`() {
        val axes = PlotAxes.build(listOf(vIn, vOut))
        assertEquals(1, axes.size)
        assertEquals(AxisSide.LEFT, axes[0].side)
    }

    @Test
    fun `every unit has an axis, left and right in turn`() {
        val axes = PlotAxes.build(listOf(vIn, vOut, iL, duty))
        assertEquals(listOf("V", "A", "%"), axes.map { it.scale.unitLabel })
        assertEquals(listOf(AxisSide.LEFT, AxisSide.RIGHT, AxisSide.LEFT), axes.map { it.side })
    }

    @Test
    fun `a much smaller signal of the same unit moves to the other side`() {
        val bus = signal("V(BUS)", "V", 0.0, 400.0)
        val gate = signal("V(GATE)", "V", 0.0, 5.0)
        val axes = PlotAxes.build(listOf(gate, bus))
        assertEquals(listOf("V(GATE)", "V(BUS)"), axes.map { it.series.single().label })
        assertEquals(listOf(AxisSide.LEFT, AxisSide.RIGHT), axes.map { it.side })
        assertEquals(5.0, axes[0].scale.max, 1.0)
    }

    @Test
    fun `a chain of sizes splits at a tenth of the largest`() {
        val sizes = listOf(100.0, 20.0, 3.0, 0.1).map { signal("$it", "V", 0.0, it) }
        assertEquals(listOf(listOf("100.0", "20.0"), listOf("3.0"), listOf("0.1")), labels(sizes))
        assertEquals(listOf(listOf("100.0", "20.0"), listOf("3.0", "0.1")), labels(sizes, maxAxes = 2))
    }

    @Test
    fun `the limit never puts two units on one axis`() {
        assertEquals(3, PlotAxes.build(listOf(vIn, iL, duty), maxAxes = 2).size)
    }

    @Test
    fun `splits stop at the limit when several units are shown`() {
        val volts = listOf(400.0, 12.0, 0.5).map { signal("$it", "V", 0.0, it) }
        // The widest spread is split once; 12 V and 0.5 V then share the last free axis
        assertEquals(
            listOf(listOf("400.0"), listOf("12.0", "0.5"), listOf("I(L1)"), listOf("D(Q1)")),
            labels(volts + iL + duty),
        )
    }

    @Test
    fun `prefixes change at their limits`() {
        assertEquals(
            listOf("", "p", "m", "", "k"),
            listOf(0.0, 1e-12, 1e-3, 1.0, 1e3).map { SiFormat.prefixFor(it).second },
        )
    }

    @Test
    fun `zero and numerical noise earn no axis`() {
        val zero = signal("V(GND)", "V", 0.0, 0.0)
        val noise = signal("V(X)", "V", -1e-9, 2e-9)
        assertEquals(1, PlotAxes.build(listOf(vIn, zero, noise)).size)
    }

    @Test
    fun `temperatures share one axis, their zero means nothing`() {
        val ambient = signal("T(AMB)", "°C", 2.0, 2.0)
        val junction = signal("T(Q1)", "°C", 2.0, 150.0)
        assertEquals(1, PlotAxes.build(listOf(ambient, junction)).size)
    }

    @Test
    fun `no signal gives no axis`() {
        assertTrue(PlotAxes.build(emptyList()).isEmpty())
    }

    @Test
    fun `ticks are readable numbers with one prefix`() {
        val ma = PlotAxes.scale(-0.004, 0.011, 4, "A")
        assertEquals("mA", ma.unitLabel)
        assertEquals(listOf("-4", "0", "4", "8", "12"), (0..4).map(ma::tickLabel))
        val ripple = PlotAxes.scale(11.981, 12.018, 4, "V")
        assertEquals(listOf("11.98", "11.99", "12.00", "12.01", "12.02"), (0..4).map(ripple::tickLabel))
        // No milli-degrees and no kilo-percent
        assertEquals("%", PlotAxes.scale(0.0, 0.5, 4, "%").unitLabel)
    }

    @Test
    fun `every range fits its axis and uses most of it`() {
        val ends = listOf(-700.0, -48.7, -3.0, -1e-3, 0.0, 2e-7, 0.33, 11.98, 12.0, 399.9, 1.2e4)
        for (lo in ends) for (hi in ends.filter { it > lo }) for (n in 2..6) {
            val s = PlotAxes.scale(lo, hi, n, "V")
            val slack = 0.0021 * s.step // less than the width of a line
            assertTrue("$lo..$hi $s", s.min <= lo + slack && s.max >= hi - slack)
            assertTrue("$lo..$hi $s", s.max - s.min <= 4 * (hi - lo))
        }
    }

    @Test
    fun `a little leakage below zero costs no step`() {
        assertEquals(0.0, PlotAxes.scale(-5.6e-6, 8.9, 4, "A").min, 0.0)
    }

    @Test
    fun `constant signals stand inside the axis, also zero`() {
        for (v in listOf(0.0, 12.0, -5.0, 2e-3)) {
            val f = PlotAxes.build(listOf(signal("V", "V", v, v)))[0].scale.fraction(v)
            assertTrue("$v at $f", f > 0.1f && f < 0.9f)
        }
    }

    @Test
    fun `all axes have the same number of steps`() {
        val axes = PlotAxes.build(listOf(vIn, vOut, iL, duty), divisions = 4..6)
        assertEquals(1, axes.map { it.scale.divisions }.distinct().size)
    }

    @Test
    fun `shown signals never share a colour while there are enough`() {
        val all = ('a'..'j').map { it.toString() }
        assertEquals(mapOf("b" to 1, "c" to 2), PlotAxes.colorIndices(all, listOf("b", "c"), 8))
        // "j" is number 9 and would repeat the colour of "b"
        assertEquals(mapOf("b" to 1, "c" to 2, "j" to 3), PlotAxes.colorIndices(all, listOf("b", "c", "j"), 8))
        assertEquals(10, PlotAxes.colorIndices(all, all, 8).size)
    }
}
