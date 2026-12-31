package org.jouleon.android

import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.voice.RuleVoiceParser
import org.jouleon.android.voice.VoiceCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleVoiceParserTest {
    private val empty = CircuitSpec("Test", emptyList())

    @Test
    fun parsesGermanLowPassTemplateWithCutoff() {
        val cmd = RuleVoiceParser.parse("Baue einen Tiefpass mit 2,5 Kilohertz", empty)
        assertTrue(cmd is VoiceCommand.LoadTemplate)
        val tpl = cmd as VoiceCommand.LoadTemplate
        assertEquals("rc_lowpass", tpl.template)
        assertEquals(2500.0, tpl.paramA!!, 1e-6)
    }

    @Test
    fun parsesBuckConverterWithTwoVoltages() {
        val cmd = RuleVoiceParser.parse("Tiefsetzsteller 48 Volt auf 12 Volt mit 100 kHz", empty)
        assertTrue(cmd is VoiceCommand.LoadTemplate)
        val tpl = cmd as VoiceCommand.LoadTemplate
        assertEquals("buck_converter", tpl.template)
        assertEquals(48.0, tpl.paramA!!, 1e-6)
        assertEquals(12.0, tpl.paramB!!, 1e-6)
        assertEquals(100_000.0, tpl.fSw!!, 1e-3)
    }

    @Test
    fun parsesAddCapacitorWithSttErrorMikroFahrrad() {
        val cmd = RuleVoiceParser.parse("Füge Kondensator C2 4,7 Mikro Fahrrad zwischen OUT und Masse ein", empty)
        assertTrue(cmd is VoiceCommand.AddComponent)
        val add = cmd as VoiceCommand.AddComponent
        assertEquals("capacitor", add.kind)
        assertEquals("C2", add.id)
        assertEquals(4.7e-6, add.value, 1e-12)
        assertEquals("OUT", add.nodeA)
        assertEquals("GND", add.nodeB)
    }

    @Test
    fun parsesSetResistorValue() {
        val cmd = RuleVoiceParser.parse("Setze R1 auf 10 Kiloohm", empty)
        assertTrue(cmd is VoiceCommand.SetValue)
        val set = cmd as VoiceCommand.SetValue
        assertEquals("R1", set.id)
        assertEquals(10_000.0, set.value, 1e-6)
    }

    @Test
    fun parsesSimulationModes() {
        val tr = RuleVoiceParser.parse("Simuliere 10 Millisekunden", empty)
        assertTrue(tr is VoiceCommand.RunSimulation)
        assertEquals("transient", (tr as VoiceCommand.RunSimulation).mode)
        assertEquals(0.01, tr.tStop!!, 1e-9)

        val ac = RuleVoiceParser.parse("Zeige Bode-Diagramm", empty)
        assertTrue(ac is VoiceCommand.RunSimulation)
        assertEquals("ac", (ac as VoiceCommand.RunSimulation).mode)

        val dc = RuleVoiceParser.parse("DC Arbeitspunkt", empty)
        assertTrue(dc is VoiceCommand.RunSimulation)
        assertEquals("dc", (dc as VoiceCommand.RunSimulation).mode)
    }

    @Test
    fun formatsSiUnitsCleanly() {
        assertEquals("4.7 kΩ", SiFormat.format(4_700.0, "Ω"))
        assertEquals("100 µF", SiFormat.format(100e-6, "F"))
        assertEquals("10 ms", SiFormat.format(0.01, "s"))
    }

    @Test
    fun normalizesRegionalSpeechLocalesToPreventError12() {
        assertEquals(
            "de-DE",
            org.jouleon.android.voice.VoiceRecognizerController.normalizeSpeechLocale(
                java.util.Locale.forLanguageTag("de-LI"),
            ),
        )
        assertEquals(
            "de-DE",
            org.jouleon.android.voice.VoiceRecognizerController.normalizeSpeechLocale(
                java.util.Locale.forLanguageTag("de-CH"),
            ),
        )
        assertEquals(
            "en-US",
            org.jouleon.android.voice.VoiceRecognizerController.normalizeSpeechLocale(
                java.util.Locale.forLanguageTag("en-GB"),
            ),
        )
    }

    @Test
    fun parsesHelpLossesAndJunctionTemperatureCommands() {
        assertEquals(VoiceCommand.ShowHelp, RuleVoiceParser.parse("Hilfe", empty))
        assertEquals(VoiceCommand.ShowLosses, RuleVoiceParser.parse("Zeige Halbleiterverluste", empty))
        val tj = RuleVoiceParser.parse("Temperatur auf 100 Grad", empty)
        assertTrue(tj is VoiceCommand.SetJunctionTemp)
        assertEquals(100.0, (tj as VoiceCommand.SetJunctionTemp).tJC, 1e-6)
    }
}
