package org.jouleon.android.bridge

import java.util.Locale
import kotlin.math.abs

/**
 * Formatting and voice-edge parsing helpers for SI units (Ω, F, H, V, A, s, Hz).
 * Display and input conversion only — never physics.
 */
object SiFormat {
    fun format(value: Double, unit: String, decimals: Int = 2): String {
        if (!value.isFinite()) return "— $unit"
        val mag = abs(value)
        val (scaled, prefix) = when {
            mag == 0.0 -> 0.0 to ""
            mag >= 1e9 -> (value / 1e9) to "G"
            mag >= 1e6 -> (value / 1e6) to "M"
            mag >= 1e3 -> (value / 1e3) to "k"
            mag >= 1.0 -> value to ""
            mag >= 1e-3 -> (value * 1e3) to "m"
            mag >= 1e-6 -> (value * 1e6) to "µ"
            mag >= 1e-9 -> (value * 1e9) to "n"
            mag >= 1e-12 -> (value * 1e12) to "p"
            else -> value to ""
        }
        return "${trimmed(scaled, decimals)} $prefix$unit"
    }

    /** [value] without trailing zeros after the decimal point: 50, not 50.0 and not 5. */
    private fun trimmed(value: Double, decimals: Int): String {
        val text = String.format(Locale.US, "%.${decimals}f", value)
        val short = if ('.' in text) text.trimEnd('0').trimEnd('.') else text
        return if (short == "-0") "0" else short
    }

    fun formatTempC(valueC: Double): String {
        if (!valueC.isFinite()) return "— °C"
        return "${trimmed(valueC, 1)} °C"
    }

    fun formatComponentValue(kind: ComponentKind): String = when (kind) {
        is ComponentKind.Resistor -> format(kind.r, "Ω")
        is ComponentKind.Capacitor -> format(kind.c, "F")
        is ComponentKind.Inductor -> format(kind.l, "H")
        is ComponentKind.VoltageSource -> formatWaveform(kind.waveform, "V")
        is ComponentKind.CurrentSource -> formatWaveform(kind.waveform, "A")
        is ComponentKind.Diode -> "Vf ${format(kind.vF0, "V", 1)}"
        is ComponentKind.Switch -> "${format(kind.fSw, "Hz", 0)} · ${(kind.duty * 100).toInt()}%"
        is ComponentKind.Mosfet -> "${format(kind.fSw, "Hz", 0)} · ${(kind.duty * 100).toInt()}%"
        is ComponentKind.OpAmp -> if (kind.gbw != null) "GBW ${format(kind.gbw, "Hz", 0)}" else "IDEAL"
        is ComponentKind.ThermalResistor -> format(kind.rTh, "K/W", 1)
        is ComponentKind.ThermalCapacitor -> format(kind.cTh, "J/K", 2)
        is ComponentKind.ThermalAmbient -> formatTempC(kind.tAmbC)
        is ComponentKind.DeviceHeat -> "P(${kind.device})"
        is ComponentKind.FixedTemperature -> "Fix ${formatTempC(kind.tC)}"
        is ComponentKind.HeatSource -> format(kind.pW, "W", 2)
        is ComponentKind.PiController -> "PI ${format(kind.vRef, "V", 1)}"
    }

    private fun formatWaveform(w: SourceWaveform, unit: String): String = when (w) {
        is SourceWaveform.Dc -> "${format(w.value, unit)} DC"
        is SourceWaveform.Step -> "0→${format(w.v1, unit)}"
        is SourceWaveform.Pulse -> "${format(w.vHigh, unit)} PWM"
        is SourceWaveform.Sine -> "${format(w.amplitude, unit)} @ ${format(w.f, "Hz", 0)}"
    }

    /**
     * Parses the first spoken/written German or English SI quantity.
     */
    fun parseValueWithUnit(text: String): Pair<Double, String>? =
        parseAllValuesWithUnits(text).firstOrNull()

    /**
     * Parses all spoken/written German or English SI quantities in [text], including thermal
     * units (`K/W`, `J/K`, `°C` / `Grad`, `W`).
     */
    fun parseAllValuesWithUnits(text: String): List<Pair<Double, String>> {
        val cleaned = text.lowercase(Locale.ROOT)
            .replace("kelvin pro watt", "k/w")
            .replace("kelvin per watt", "k/w")
            .replace("joule pro kelvin", "j/k")
            .replace("joule per kelvin", "j/k")
            .replace("grad celsius", "°c")
            .replace("degrees celsius", "°c")
            .replace("grad", "°c")
            .replace("milliwatt", "mw")
            .replace("kilowatt", "kw")
            .replace("watt", "w")
            .replace("mikro fahrrad", "µf")
            .replace("mikrofahrrad", "µf")
            .replace("mikro farad", "µf")
            .replace("mikrofarad", "µf")
            .replace("nano farad", "nf")
            .replace("nanofarad", "nf")
            .replace("piko farad", "pf")
            .replace("pikofarad", "pf")
            .replace("pico farad", "pf")
            .replace("picofarad", "pf")
            .replace("milli henry", "mh")
            .replace("millihenry", "mh")
            .replace("mikro henry", "µh")
            .replace("mikrohenry", "µh")
            .replace("micro henry", "µh")
            .replace("microhenry", "µh")
            .replace("kilo ohm", "kohm")
            .replace("kiloohm", "kohm")
            .replace("mega ohm", "megohm")
            .replace("megaohm", "megohm")
            .replace("milli ohm", "mohm")
            .replace("milliohm", "mohm")
            .replace("kilo hertz", "khz")
            .replace("kilohertz", "khz")
            .replace("mega hertz", "mhz")
            .replace("megahertz", "mhz")
            .replace("hertz", "hz")
            .replace("millisekunden", "ms")
            .replace("millisekunde", "ms")
            .replace("milliseconds", "ms")
            .replace("millisecond", "ms")
            .replace("mikrosekunden", "µs")
            .replace("mikrosekunde", "µs")
            .replace("microseconds", "µs")
            .replace("nanosekunden", "ns")
            .replace("sekunden", "s")
            .replace("sekunde", "s")
            .replace("seconds", "s")
            .replace("milliampere", "ma")
            .replace("ampere", "a")
            .replace("millivolt", "mv")
            .replace("volt", "v")
            .replace("farad", "f")
            .replace("henry", "h")
            .replace("ω", "ohm")

        val regex = Regex("""(-?\d+(?:[.,]\d+)?)\s*(meg|g|m|k|µ|u|n|p)?\s*(k/w|j/k|°c|ohm|hz|f|h|v|a|s|w)(?![a-z/])""")
        return regex.findAll(cleaned).mapNotNull { match ->
            val number = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
            val rawPrefix = match.groupValues[2]
            val rawUnit = match.groupValues[3]

            val multiplier = when {
                rawUnit == "k/w" || rawUnit == "j/k" || rawUnit == "°c" -> 1.0
                rawPrefix == "g" -> 1e9
                rawPrefix == "meg" -> 1e6
                rawPrefix == "m" -> if (rawUnit == "hz" || rawUnit == "ohm") {
                    if (text.contains("MΩ") || text.contains("MHz")) 1e6 else 1e-3
                } else {
                    1e-3
                }
                rawPrefix == "k" -> 1e3
                rawPrefix == "µ" || rawPrefix == "u" -> 1e-6
                rawPrefix == "n" -> 1e-9
                rawPrefix == "p" -> 1e-12
                else -> 1.0
            }

            val canonicalUnit = when (rawUnit) {
                "ohm" -> "Ω"
                "f" -> "F"
                "h" -> "H"
                "v" -> "V"
                "a" -> "A"
                "hz" -> "Hz"
                "s" -> "s"
                "w" -> "W"
                "k/w" -> "K/W"
                "j/k" -> "J/K"
                "°c" -> "°C"
                else -> rawUnit
            }
            (number * multiplier) to canonicalUnit
        }.toList()
    }
}
