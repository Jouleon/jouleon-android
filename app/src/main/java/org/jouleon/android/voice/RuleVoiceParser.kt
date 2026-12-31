package org.jouleon.android.voice

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.SiFormat
import java.util.Locale

/**
 * Deterministic German + English voice command parser.
 *
 * Runs locally with sub-millisecond latency both as the immediate fallback when Gemini Nano
 * is unavailable on a device and for unit testing on the JVM. Never computes circuit physics.
 */
object RuleVoiceParser {

    fun parse(rawTranscript: String, circuit: CircuitSpec): VoiceCommand {
        val text = rawTranscript.trim()
        if (text.isEmpty()) return VoiceCommand.Unknown(rawTranscript, "Empty transcript")
        val lower = text.lowercase(Locale.ROOT)

        // 1. Help / Losses / Junction Temperature / Ambient / Undo / Clear / View mode
        if (lower.contains("hilfe") || lower.contains("befehle") || lower == "help" || lower.contains("commands")) {
            return VoiceCommand.ShowHelp
        }
        if (lower.contains("verlust") || lower.contains("halbleiterverlust") || lower.contains("losses") || lower.contains("loss")) {
            return VoiceCommand.ShowLosses
        }
        if (lower.contains("umgebung") || lower.contains("ambient")) {
            val deg = Regex("""(-?\d+(?:[.,]\d+)?)""")
                .find(lower)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
            if (deg != null) {
                return VoiceCommand.AddComponent(
                    kind = "thermal_ambient",
                    id = "TA1",
                    value = deg.coerceIn(-40.0, 150.0),
                    nodeA = "TAMB",
                    nodeB = "GND",
                )
            }
        }
        if (lower.contains("temperatur") || lower.contains("sperrschicht") || lower.contains("junction") ||
            lower.contains("grad") || lower.contains("°c") || lower.contains("t_j")
        ) {
            val deg = Regex("""(-?\d+(?:[.,]\d+)?)\s*(?:°c|grad|c\b)?""")
                .find(lower)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
            if (deg != null) {
                return VoiceCommand.SetJunctionTemp(deg.coerceIn(-40.0, 200.0))
            }
        }
        if (lower.contains("rückgängig") || lower.contains("zurück") || lower == "undo") {
            return VoiceCommand.Undo
        }
        if (lower.contains("alles löschen") || lower.contains("leeren") || lower.contains("clear circuit")) {
            return VoiceCommand.Clear
        }
        if (lower.contains("nur schaltplan") || lower.contains("nur schema") || lower.contains("schematic only")) {
            return VoiceCommand.SwitchView("schematic")
        }
        if (lower.contains("nur plot") || lower.contains("nur oszilloskop") || lower.contains("nur signal") || lower.contains("plot only")) {
            return VoiceCommand.SwitchView("plot")
        }
        if (lower.contains("split") || lower.contains("beides") || lower.contains("geteilt")) {
            return VoiceCommand.SwitchView("split")
        }

        // 2. Circuit templates
        parseTemplate(lower, text)?.let { return it }

        // 3. Simulation triggers
        parseSimulation(lower, text)?.let { return it }

        // 4. Remove component
        if (lower.contains("lösche") || lower.contains("entferne") || lower.contains("delete") || lower.contains("remove")) {
            val id = findComponentId(lower)
            if (id != null) return VoiceCommand.RemoveComponent(id)
        }

        // 5. Connect / rewire existing component
        if (lower.contains("verbinde") || lower.contains("connect")) {
            val id = findComponentId(lower)
            val nets = extractNetPair(lower)
            if (id != null && nets != null) {
                return VoiceCommand.Connect(id, nets.first, nets.second)
            }
        }

        // 6. Add new component
        parseAddComponent(lower, text, circuit)?.let { return it }

        // 7. Set component parameter value ("Setze R1 auf 10 kOhm")
        if (lower.contains("setze") || lower.contains("ändere") || lower.contains("stelle") ||
            lower.contains("set ") || lower.contains("change ")
        ) {
            val id = findComponentId(lower)
            val parsed = SiFormat.parseValueWithUnit(text)
            if (id != null && parsed != null) {
                return VoiceCommand.SetValue(id, parsed.first, parsed.second)
            }
        }

        // 8. Focus / probe signal ("Zeige Ausgangsspannung", "Plotte I L1", "Probe OUT")
        if (lower.contains("zeige") || lower.contains("plotte") || lower.contains("probe") ||
            lower.contains("miss") || lower.contains("show ")
        ) {
            val target = extractProbeTarget(lower, circuit)
            if (target != null) return VoiceCommand.FocusSignal(target)
        }

        // Fallback: if user just says "R1 4,7 kOhm"
        val bareId = findComponentId(lower)
        val bareVal = SiFormat.parseValueWithUnit(text)
        if (bareId != null && bareVal != null) {
            return VoiceCommand.SetValue(bareId, bareVal.first, bareVal.second)
        }

        return VoiceCommand.Unknown(rawTranscript, "Unrecognized voice command")
    }

    private fun parseTemplate(lower: String, raw: String): VoiceCommand? {
        val values = SiFormat.parseAllValuesWithUnits(raw)
        val firstHz = values.firstOrNull { it.second == "Hz" }?.first
        val firstVolt = values.firstOrNull { it.second == "V" }?.first
        return when {
            lower.contains("tiefpass") || lower.contains("lowpass") || lower.contains("low-pass") || lower.contains("low pass") -> {
                VoiceCommand.LoadTemplate("rc_lowpass", paramA = firstHz)
            }
            lower.contains("hochpass") || lower.contains("highpass") || lower.contains("high-pass") || lower.contains("high pass") -> {
                VoiceCommand.LoadTemplate("rc_highpass", paramA = firstHz)
            }
            lower.contains("bandpass") || lower.contains("band-pass") || lower.contains("band pass") -> {
                VoiceCommand.LoadTemplate("rlc_bandpass", paramA = firstHz)
            }
            lower.contains("schwingkreis") || lower.contains("rlc") -> {
                VoiceCommand.LoadTemplate("rlc_step", paramA = firstHz)
            }
            (lower.contains("buck") || lower.contains("tiefsetzsteller")) &&
                (lower.contains("kühl") || lower.contains("therm") || lower.contains("heatsink")) -> {
                val volts = values.filter { it.second == "V" }.map { it.first }
                VoiceCommand.LoadTemplate(
                    template = "buck_thermal",
                    paramA = volts.getOrNull(0),
                    paramB = volts.getOrNull(1),
                    fSw = firstHz,
                )
            }
            lower.contains("buck") || lower.contains("tiefsetzsteller") || lower.contains("abwärtswandler") -> {
                val volts = values.filter { it.second == "V" }.map { it.first }
                VoiceCommand.LoadTemplate(
                    template = "buck_converter",
                    paramA = volts.getOrNull(0),
                    paramB = volts.getOrNull(1),
                    fSw = firstHz,
                )
            }
            lower.contains("gleichrichter") || lower.contains("rectifier") -> {
                VoiceCommand.LoadTemplate("half_wave_rectifier", paramA = firstHz)
            }
            lower.contains("spannungsteiler") || lower.contains("voltage divider") || lower.contains("divider") -> {
                VoiceCommand.LoadTemplate("voltage_divider", paramA = firstVolt)
            }
            lower.contains("opamp") || lower.contains("op-amp") || lower.contains("verstärker") || lower.contains("amplifier") -> {
                val gain = Regex("""(?:faktor|gain|verstärkung)\s*(-?\d+(?:[.,]\d+)?)""")
                    .find(lower)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                VoiceCommand.LoadTemplate("inverting_opamp", paramA = gain)
            }
            else -> null
        }
    }

    private fun parseSimulation(lower: String, raw: String): VoiceCommand? {
        if (lower.contains("bode") || lower.contains("frequenzgang") || lower.contains("ac analyse") ||
            lower.contains("ac-analyse") || lower.contains("ac sweep") || lower == "ac"
        ) {
            return VoiceCommand.RunSimulation(mode = "ac")
        }
        if (lower.contains("arbeitspunkt") || lower.contains("dc analyse") || lower.contains("dc-analyse") ||
            lower.contains("gleichstrom") || lower == "dc"
        ) {
            return VoiceCommand.RunSimulation(mode = "dc")
        }
        if (lower.contains("simulier") || lower.contains("transient") || lower.contains("starte") ||
            lower.contains("berechne") || lower.contains("run ")
        ) {
            val tStop = SiFormat.parseValueWithUnit(raw)?.takeIf { it.second == "s" }?.first
            return VoiceCommand.RunSimulation(mode = "transient", tStop = tStop)
        }
        return null
    }

    private fun parseAddComponent(lower: String, raw: String, circuit: CircuitSpec): VoiceCommand? {
        val kind = when {
            lower.contains("thermische kapazität") || lower.contains("wärmekapazität") ||
                lower.contains("thermal capacitor") || lower.contains("cth") -> "thermal_capacitor"
            lower.contains("kühlkörper") || lower.contains("heatsink") ||
                lower.contains("thermischer widerstand") || lower.contains("wärmewiderstand") ||
                lower.contains("thermal resistor") || lower.contains("rth") -> "thermal_resistor"
            lower.contains("widerstand") || lower.contains("resistor") -> "resistor"
            lower.contains("kondensator") || lower.contains("capacitor") -> "capacitor"
            lower.contains("spule") || lower.contains("induktivität") || lower.contains("inductor") -> "inductor"
            lower.contains("spannungsquelle") || lower.contains("voltage source") -> "voltage_source"
            lower.contains("stromquelle") || lower.contains("current source") -> "current_source"
            lower.contains("diode") -> "diode"
            lower.contains("schalter") || lower.contains("switch") -> "switch"
            lower.contains("mosfet") -> "mosfet"
            else -> return null
        }
        val isThermal = kind.startsWith("thermal_")
        val isExplicitAdd = isThermal || lower.contains("füge") || lower.contains("neu") ||
            lower.contains("add") || lower.contains("platziere") || lower.contains("baue") ||
            lower.contains("zwischen") || lower.contains("von ") || lower.contains("an ")
        if (!isExplicitAdd) return null

        val parsed = SiFormat.parseValueWithUnit(raw)
        val bareNum = Regex("""(\d+(?:[.,]\d+)?)""").find(lower)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val defaultVal = when (kind) {
            "resistor" -> 1_000.0
            "capacitor" -> 10e-6
            "inductor" -> 1e-3
            "voltage_source" -> 5.0
            "current_source" -> 0.01
            "diode" -> 0.7
            "switch", "mosfet" -> 50_000.0
            "thermal_resistor" -> 10.0
            "thermal_capacitor" -> 2.0
            else -> 1.0
        }
        val id = if (isThermal) {
            Regex("""\b(rth\d+|cth\d+|ta\d+)\b""").find(lower)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        } else {
            findComponentId(lower)
        }
        val targetDevice = if (isThermal) {
            Regex("""\b([qds]\d+)\b""").find(lower)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        } else {
            null
        }
        val nets = extractNetPair(lower)
            ?: if (isThermal && targetDevice != null) (targetDevice to "TAMB")
            else defaultNetsForNextComponent(kind, circuit)
        val waveformKind = when {
            lower.contains("sinus") || lower.contains("sine") -> "sine"
            lower.contains("sprung") || lower.contains("step") -> "step"
            lower.contains("puls") || lower.contains("pwm") -> "pulse"
            else -> "dc"
        }
        return VoiceCommand.AddComponent(
            kind = kind,
            id = id,
            value = parsed?.first ?: (if (isThermal) bareNum ?: defaultVal else defaultVal),
            nodeA = nets.first,
            nodeB = nets.second,
            waveformKind = waveformKind,
            frequencyHz = if (kind == "switch" || kind == "mosfet") (parsed?.takeIf { it.second == "Hz" }?.first ?: 50_000.0) else null,
            duty = 0.5,
        )
    }

    private fun findComponentId(lower: String): String? {
        val m = Regex("""\b(rth\d+|cth\d+|ta\d+|[rclvidqsu]\d+)\b""").find(lower) ?: return null
        return m.groupValues[1].uppercase(Locale.ROOT)
    }

    private fun extractNetPair(lower: String): Pair<String, String>? {
        val patterns = listOf(
            Regex("""zwischen\s+([a-z0-9_]+)\s+und\s+([a-z0-9_]+)"""),
            Regex("""von\s+([a-z0-9_]+)\s+(?:nach|zu|auf)\s+([a-z0-9_]+)"""),
            Regex("""between\s+([a-z0-9_]+)\s+and\s+([a-z0-9_]+)"""),
            Regex("""from\s+([a-z0-9_]+)\s+to\s+([a-z0-9_]+)"""),
        )
        for (p in patterns) {
            val m = p.find(lower)
            if (m != null) {
                return normalizeSpokenNet(m.groupValues[1]) to normalizeSpokenNet(m.groupValues[2])
            }
        }
        return null
    }

    private fun normalizeSpokenNet(token: String): String = when (token.lowercase(Locale.ROOT)) {
        "masse", "ground", "gnd", "erde", "null", "0" -> "GND"
        "eingang", "input", "in" -> "IN"
        "ausgang", "output", "out" -> "OUT"
        "knoten1", "node1" -> "N1"
        "knoten2", "node2" -> "N2"
        else -> token.uppercase(Locale.ROOT)
    }

    private fun defaultNetsForNextComponent(kind: String, circuit: CircuitSpec): Pair<String, String> {
        val existingNets = circuit.components.flatMap { listOf(it.nodeA, it.nodeB) }.toSet()
        return when (kind) {
            "voltage_source", "current_source" -> "IN" to "GND"
            "capacitor", "diode" -> (if ("OUT" in existingNets) "OUT" else "N1") to "GND"
            else -> (if ("OUT" in existingNets) "OUT" else "IN") to "GND"
        }
    }

    private fun extractProbeTarget(lower: String, circuit: CircuitSpec): String? {
        if (lower.contains("ausgang") || lower.contains("output") || lower.contains(" out")) return "OUT"
        if (lower.contains("eingang") || lower.contains("input") || lower.contains(" in")) return "IN"
        findComponentId(lower)?.let { return it }
        val nets = circuit.components.flatMap { listOf(it.nodeA, it.nodeB) }.distinct()
        return nets.firstOrNull { net -> net != "GND" && lower.contains(net.lowercase(Locale.ROOT)) }
    }
}
