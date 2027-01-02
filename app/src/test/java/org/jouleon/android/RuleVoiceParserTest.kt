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
        // Only zeros after the decimal point go: a 100 kHz switch was labelled "1 kHz".
        assertEquals("100 kHz", SiFormat.format(100e3, "Hz", 0))
        assertEquals("50 Hz", SiFormat.format(50.0, "Hz", 0))
        assertEquals("0 V", SiFormat.format(0.0, "V", 0))
        assertEquals("20 °C", SiFormat.formatTempC(20.0))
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

    @Test
    fun parsesThermalTemplateAndThermalComponents() {
        val buckTh = RuleVoiceParser.parse("Buck mit Kühlkörper", empty)
        assertTrue(buckTh is VoiceCommand.LoadTemplate)
        assertEquals("buck_thermal", (buckTh as VoiceCommand.LoadTemplate).template)

        val rth = RuleVoiceParser.parse("Füge Kühlkörper 10 K/W zwischen Q1 und TAMB ein", empty)
        assertTrue(rth is VoiceCommand.AddComponent)
        val rthAdd = rth as VoiceCommand.AddComponent
        assertEquals("thermal_resistor", rthAdd.kind)
        assertEquals(10.0, rthAdd.value, 1e-6)
        assertEquals("Q1", rthAdd.nodeA)
        assertEquals("TAMB", rthAdd.nodeB)

        val cth = RuleVoiceParser.parse("Füge thermische Kapazität 2,5 J/K zwischen HS und TAMB ein", empty)
        assertTrue(cth is VoiceCommand.AddComponent)
        val cthAdd = cth as VoiceCommand.AddComponent
        assertEquals("thermal_capacitor", cthAdd.kind)
        assertEquals(2.5, cthAdd.value, 1e-6)

        val amb = RuleVoiceParser.parse("Umgebungstemperatur 45 Grad", empty)
        assertTrue(amb is VoiceCommand.AddComponent)
        val ambAdd = amb as VoiceCommand.AddComponent
        assertEquals("thermal_ambient", ambAdd.kind)
        assertEquals(45.0, ambAdd.value, 1e-6)
    }

    @Test
    fun parsesDeviceHeatFixedTempHeatSourceAndPiController() {
        val dh = RuleVoiceParser.parse("Verluste von Q1 an HS", empty)
        assertTrue(dh is VoiceCommand.AddComponent)
        val dhAdd = dh as VoiceCommand.AddComponent
        assertEquals("device_heat", dhAdd.kind)
        assertEquals("Q1", dhAdd.targetDevice)
        assertEquals("HS", dhAdd.nodeA)

        val ofResistor = RuleVoiceParser.parse("Verluste von R1 an CASE", empty) as VoiceCommand.AddComponent
        assertEquals("device_heat", ofResistor.kind)
        assertEquals("R1", ofResistor.targetDevice)
        assertEquals("CASE", ofResistor.nodeA)
        // Without a target node the loss of a resistor is shown, unless the words ask for a new symbol.
        assertEquals(VoiceCommand.ShowLosses, RuleVoiceParser.parse("Zeige Verluste von R1", empty))
        val added = RuleVoiceParser.parse("Füge Verluste von R1 hinzu", empty) as VoiceCommand.AddComponent
        assertEquals("HS", added.nodeA)

        val tf = RuleVoiceParser.parse("Feste Temperatur 60 Grad an CP", empty)
        assertTrue(tf is VoiceCommand.AddComponent)
        val tfAdd = tf as VoiceCommand.AddComponent
        assertEquals("fixed_temperature", tfAdd.kind)
        assertEquals(60.0, tfAdd.value, 1e-6)
        assertEquals("CP", tfAdd.nodeA)

        val qh = RuleVoiceParser.parse("Wärmequelle 5 Watt an HS", empty)
        assertTrue(qh is VoiceCommand.AddComponent)
        val qhAdd = qh as VoiceCommand.AddComponent
        assertEquals("heat_source", qhAdd.kind)
        assertEquals(5.0, qhAdd.value, 1e-6)
        assertEquals("HS", qhAdd.nodeA)

        val buckReg = RuleVoiceParser.parse("Buck mit Regler 24V auf 12V", empty)
        assertTrue(buckReg is VoiceCommand.LoadTemplate)
        assertEquals("buck_regulated", (buckReg as VoiceCommand.LoadTemplate).template)

        val ctrl = RuleVoiceParser.parse("Füge Regler 15 Volt auf Q1 ein", empty)
        assertTrue(ctrl is VoiceCommand.AddComponent)
        val ctrlAdd = ctrl as VoiceCommand.AddComponent
        assertEquals("pi_controller", ctrlAdd.kind)
        assertEquals(15.0, ctrlAdd.value, 1e-6)
        assertEquals("Q1", ctrlAdd.targetDevice)
    }

    @Test
    fun parsesNewEmptySchematicPhrases() {
        assertEquals(VoiceCommand.Clear, RuleVoiceParser.parse("Neues Schema", empty))
        assertEquals(VoiceCommand.Clear, RuleVoiceParser.parse("Leeres Schema starten", empty))
        assertEquals(VoiceCommand.Clear, RuleVoiceParser.parse("Neue Schaltung", empty))
        assertEquals(VoiceCommand.Clear, RuleVoiceParser.parse("New empty schematic", empty))

        val thBare = RuleVoiceParser.parse("Thermisches Netz", empty)
        assertTrue(thBare is VoiceCommand.LoadTemplate)
        assertEquals("thermal_rc", (thBare as VoiceCommand.LoadTemplate).template)

        val th = RuleVoiceParser.parse("Thermisches Netz 15 Watt", empty)
        assertTrue(th is VoiceCommand.LoadTemplate)
        val thTpl = th as VoiceCommand.LoadTemplate
        assertEquals("thermal_rc", thTpl.template)
        assertEquals(15.0, thTpl.paramA!!, 1e-6)

        val prompt = org.jouleon.android.voice.GeminiNanoParser().buildCompactPrompt("Thermisches Netz", empty)
        assertTrue("Gemini Nano prompt must include thermal_rc", prompt.contains("thermal_rc"))
    }

    @Test
    fun allGermanAndEnglishQuickPhrasesParseWithoutUnknown() {
        val de = org.jouleon.android.ui.AppStrings.DE
        val en = org.jouleon.android.ui.AppStrings.EN

        assertEquals(org.jouleon.android.ui.AppLanguage.EN, org.jouleon.android.ui.AppLanguage.DE.toggled())
        assertEquals(org.jouleon.android.ui.AppLanguage.DE, org.jouleon.android.ui.AppLanguage.EN.toggled())
        assertEquals("de-DE", org.jouleon.android.ui.AppLanguage.DE.speechLocale)
        assertEquals("en-US", org.jouleon.android.ui.AppLanguage.EN.speechLocale)

        val phrases = de.quickPhrases + en.quickPhrases + listOf(
            "Simulate 10 ms",
            "DC operating point",
            "Junction temperature 100 C",
            "Device heat Q1 at HS",
            "Fixed temperature 60 C at CP",
            "Heat source 5 W at HS",
            "Add controller 12 V",
            "Add resistor R2 4.7 kOhm between OUT and GND",
            "Schematic only",
            "Plot only",
            "Split view",
            "Undo",
        )
        for (phrase in phrases) {
            val cmd = RuleVoiceParser.parse(phrase, empty)
            assertTrue("Phrase '$phrase' must not parse as Unknown (got $cmd)", cmd !is VoiceCommand.Unknown)
        }
    }
}
