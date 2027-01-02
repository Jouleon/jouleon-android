package org.jouleon.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.ui.theme.CyberPalette

private data class CommandGroup(
    val title: String,
    val description: String,
    val examples: List<String>,
)

private enum class CatalogDomain {
    ELECTRICAL,
    CONTROL,
    THERMAL,
}

private data class ComponentCatalogEntry(
    val prefix: String,
    val name: String,
    val unit: String,
    val domain: CatalogDomain,
    val exampleCommand: String,
)

private val COMPONENT_CATALOG_DE = listOf(
    ComponentCatalogEntry("R", "Widerstand", "Ω, kΩ, MΩ", CatalogDomain.ELECTRICAL, "Füge Widerstand R2 4,7 kΩ zwischen OUT und Masse ein"),
    ComponentCatalogEntry("C", "Kondensator", "pF, nF, µF, mF", CatalogDomain.ELECTRICAL, "Füge Kondensator 100 µF zwischen OUT und Masse ein"),
    ComponentCatalogEntry("L", "Spule / Induktivität", "nH, µH, mH, H", CatalogDomain.ELECTRICAL, "Füge Spule 47 µH zwischen IN und OUT ein"),
    ComponentCatalogEntry("V", "Spannungsquelle", "V, mV (DC/Sinus/Puls)", CatalogDomain.ELECTRICAL, "Füge Spannungsquelle 24 Volt zwischen IN und Masse ein"),
    ComponentCatalogEntry("I", "Stromquelle", "A, mA, µA", CatalogDomain.ELECTRICAL, "Füge Stromquelle 100 mA zwischen IN und Masse ein"),
    ComponentCatalogEntry("D", "Diode", "V_f (z. B. 0,7 V)", CatalogDomain.ELECTRICAL, "Füge Diode zwischen SW und Masse ein"),
    ComponentCatalogEntry("S", "Idealer Schalter", "R_on (Ω / mΩ)", CatalogDomain.ELECTRICAL, "Füge Schalter zwischen IN und SW ein"),
    ComponentCatalogEntry("Q", "MOSFET (Verluste)", "R_ds(on) (mΩ / Ω)", CatalogDomain.ELECTRICAL, "Füge MOSFET 20 mΩ zwischen IN und SW ein"),
    ComponentCatalogEntry("U", "OpAmp / Verstärker", "Gain / Faktor", CatalogDomain.ELECTRICAL, "Verstärker Faktor 5"),
    ComponentCatalogEntry("CTRL", "PI-Regler (Closed-Loop)", "V_ref (V) → D(Q1) %", CatalogDomain.CONTROL, "Füge Regler 12 Volt ein"),
    ComponentCatalogEntry("RTH", "Wärmewiderstand / Kühlkörper", "K/W", CatalogDomain.THERMAL, "Füge Kühlkörper 10 K/W zwischen Q1 und TAMB ein"),
    ComponentCatalogEntry("CTH", "Wärmekapazität (2-Pin)", "J/K", CatalogDomain.THERMAL, "Füge thermische Kapazität 2,5 J/K zwischen HS und TAMB ein"),
    ComponentCatalogEntry("TA", "Umgebungstemperatur", "°C (Grad)", CatalogDomain.THERMAL, "Umgebungstemperatur 40 Grad"),
    ComponentCatalogEntry("DH", "Verluste des Halbleiters", "P(Q1 / D1) → Knoten", CatalogDomain.THERMAL, "Verluste von Q1 an HS"),
    ComponentCatalogEntry("TF", "Feste Temperatur / Kühlplatte", "°C (T_fix)", CatalogDomain.THERMAL, "Feste Temperatur 60 Grad an CP"),
    ComponentCatalogEntry("QH", "Wärmequelle (2-Pin)", "W (Watt)", CatalogDomain.THERMAL, "Wärmequelle 5 Watt an HS"),
)

private val COMPONENT_CATALOG_EN = listOf(
    ComponentCatalogEntry("R", "Resistor", "Ω, kΩ, MΩ", CatalogDomain.ELECTRICAL, "Add resistor R2 4.7 kOhm between OUT and GND"),
    ComponentCatalogEntry("C", "Capacitor", "pF, nF, µF, mF", CatalogDomain.ELECTRICAL, "Add capacitor 100 uF between OUT and GND"),
    ComponentCatalogEntry("L", "Inductor", "nH, µH, mH, H", CatalogDomain.ELECTRICAL, "Add inductor 47 uH between IN and OUT"),
    ComponentCatalogEntry("V", "Voltage Source", "V, mV (DC/Sine/Pulse)", CatalogDomain.ELECTRICAL, "Add voltage source 24 V between IN and GND"),
    ComponentCatalogEntry("I", "Current Source", "A, mA, µA", CatalogDomain.ELECTRICAL, "Add current source 100 mA between IN and GND"),
    ComponentCatalogEntry("D", "Diode", "V_f (e.g. 0.7 V)", CatalogDomain.ELECTRICAL, "Add diode between SW and GND"),
    ComponentCatalogEntry("S", "Ideal Switch", "R_on (Ω / mΩ)", CatalogDomain.ELECTRICAL, "Add switch between IN and SW"),
    ComponentCatalogEntry("Q", "MOSFET (Losses)", "R_ds(on) (mΩ / Ω)", CatalogDomain.ELECTRICAL, "Add mosfet 20 mOhm between IN and SW"),
    ComponentCatalogEntry("U", "Op-Amp / Amplifier", "Gain", CatalogDomain.ELECTRICAL, "Amplifier gain 5"),
    ComponentCatalogEntry("CTRL", "PI Controller (Closed-Loop)", "V_ref (V) → D(Q1) %", CatalogDomain.CONTROL, "Add controller 12 V"),
    ComponentCatalogEntry("RTH", "Thermal Resistor / Heatsink", "K/W", CatalogDomain.THERMAL, "Add thermal resistor 10 K/W between Q1 and TAMB"),
    ComponentCatalogEntry("CTH", "Heat Capacity (2-Pin)", "J/K", CatalogDomain.THERMAL, "Add thermal capacitor 2.5 J/K between HS and TAMB"),
    ComponentCatalogEntry("TA", "Ambient Temperature", "°C", CatalogDomain.THERMAL, "Ambient temperature 40 C"),
    ComponentCatalogEntry("DH", "Semiconductor Losses", "P(Q1 / D1) → Node", CatalogDomain.THERMAL, "Device heat Q1 at HS"),
    ComponentCatalogEntry("TF", "Fixed Temperature / Cold Plate", "°C (T_fix)", CatalogDomain.THERMAL, "Fixed temperature 60 C at CP"),
    ComponentCatalogEntry("QH", "Heat Source (2-Pin)", "W (Watt)", CatalogDomain.THERMAL, "Heat source 5 W at HS"),
)

private val HELP_GROUPS_DE = listOf(
    CommandGroup(
        title = "1. Schaltungen (Templates)",
        description = "Komplette parametrische Schaltungen direkt aus jouleon-core laden:",
        examples = listOf(
            "Tiefpass 1 kHz",
            "Hochpass 500 Hz",
            "Buck 24V auf 12V",
            "Buck mit Regler",
            "Buck mit Kühlkörper",
            "Thermisches Netz",
            "RLC Schwingkreis 5 kHz",
            "Bandpass 10 kHz",
            "Gleichrichter",
            "Spannungsteiler 12 Volt",
            "Verstärker Faktor 5",
        ),
    ),
    CommandGroup(
        title = "2. Regler & thermisches Netz",
        description = "Geschlossener PI-Regler & thermische Netze (auch eigenständig als Aufheizkurve via jouleon-core v5.1.0):",
        examples = listOf(
            "Thermisches Netz",
            "Buck mit Regler",
            "Füge Regler 12 Volt ein",
            "Setze CTRL1 auf 15 Volt",
            "Verluste von Q1 an HS",
            "Feste Temperatur 60 Grad an CP",
            "Wärmequelle 5 Watt an HS",
            "Füge Kühlkörper 10 K/W zwischen Q1 und TAMB ein",
            "Umgebungstemperatur 45 Grad",
        ),
    ),
    CommandGroup(
        title = "3. Simulation, Verluste & Temperatur",
        description = "Alle Berechnungen (Transiente, PI-Regelung, AC-Bode, DC, Verluste & Temperaturen) laufen lokal in jouleon-core. Die Punkte auf den Leitungen zeigen den berechneten Strom (technische Richtung, Plus nach Minus): je größer der Strom, desto schneller. Ein Durchlauf spielt die simulierte Zeit in 8 Sekunden ab, sehr kleine Ströme (unter etwa 1 % des größten) werden nicht gezeigt:",
        examples = listOf(
            "Simuliere 10 Millisekunden",
            "Zeige Bode-Diagramm",
            "DC Arbeitspunkt",
            "Zeige Verluste",
            "Temperatur auf 100 Grad",
        ),
    ),
    CommandGroup(
        title = "4. Finger-Zeichnen, Bubble & Neu",
        description = "Tippe oben auf „ZEICHNEN“ und wähle ein Symbol (die Zeile unten nennt es). Leitungen kannst du wie Bauteile ziehen und löschen, Antippen mit dem Finger-Symbol klappt ihre Ecke um. „NEU“ öffnet ein leeres Schema. Antippen der Bubble startet die Eingabe mit dem Stern, ••• oder langes Drücken zeigt alle Eingaben, Ziehen verschiebt sie:",
        examples = listOf(
            "Neues Schema",
            "Nur Schaltplan",
            "Nur Plot",
            "Split Ansicht",
            "Zeige Ausgangsspannung",
            "Rückgängig",
        ),
    ),
)

private val HELP_GROUPS_EN = listOf(
    CommandGroup(
        title = "1. Circuit Templates",
        description = "Load complete parametric circuits directly from jouleon-core:",
        examples = listOf(
            "Low-pass 1 kHz",
            "High-pass 500 Hz",
            "Buck 24V to 12V",
            "Buck regulated",
            "Buck thermal",
            "Thermal network",
            "RLC 5 kHz",
            "Bandpass 10 kHz",
            "Rectifier",
            "Voltage divider 12 V",
            "Amplifier gain 5",
        ),
    ),
    CommandGroup(
        title = "2. Controller & Thermal Network",
        description = "Closed-loop PI controller & thermal networks (including standalone heating curves via jouleon-core v5.1.0):",
        examples = listOf(
            "Thermal network",
            "Buck regulated",
            "Add controller 12 V",
            "Set CTRL1 to 15 V",
            "Device heat Q1 at HS",
            "Fixed temperature 60 C at CP",
            "Heat source 5 W at HS",
            "Add thermal resistor 10 K/W between Q1 and TAMB",
            "Ambient temperature 45 C",
        ),
    ),
    CommandGroup(
        title = "3. Simulation, Losses & Temperature",
        description = "All physics (transient, PI control, AC Bode, DC, losses & temperatures) runs locally inside jouleon-core. The dots on the wires show the calculated current (conventional direction, plus to minus): the larger the current, the faster they run. One pass plays the simulated time in 8 seconds, and very small currents (below about 1 % of the largest) are not shown:",
        examples = listOf(
            "Simulate 10 ms",
            "Bode plot",
            "DC operating point",
            "Show losses",
            "Junction temperature 100 C",
        ),
    ),
    CommandGroup(
        title = "4. Finger Drawing, Bubble & New",
        description = "Tap “DRAW” above and choose a symbol (the line below names it). Wires can be dragged and deleted like parts, and a tap with the finger symbol flips their corner. “NEW” opens a blank canvas. A tap on the bubble starts the input with the star, ••• or a long press shows all inputs, and a drag moves it:",
        examples = listOf(
            "New schematic",
            "Schematic only",
            "Plot only",
            "Split view",
            "Show OUT",
            "Undo",
        ),
    ),
)

/**
 * Interactive Bilingual Voice Command, Component Catalog & Language Settings Help Dialog.
 * Every example command chip or component card can be tapped directly to execute it immediately.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HelpCommandDialog(
    coreVersion: String,
    language: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectExample: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    val catalog = if (language == AppLanguage.EN) COMPONENT_CATALOG_EN else COMPONENT_CATALOG_DE
    val groups = if (language == AppLanguage.EN) HELP_GROUPS_EN else HELP_GROUPS_DE
    var showArticles by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberPalette.PanelSurface,
        titleContentColor = CyberPalette.TextPrimary,
        textContentColor = CyberPalette.TextPrimary,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                JouleonLogoMark(modifier = Modifier.size(30.dp))
                Column {
                    Text(
                        text = "Jouleon Simple Schematic",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyberPalette.TextPrimary,
                    )
                    Text(
                        text = s.helpSubtitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 10.sp,
                        color = CyberPalette.TextSecondary,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Language selector (Deutsch / English) — applies immediately to UI & Speech Recognition
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyberPalette.PanelElevated)
                        .border(1.dp, CyberPalette.PlasmaAmber.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = s.helpLanguageLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 11.sp,
                        color = CyberPalette.TextPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            val selected = lang == language
                            Text(
                                text = lang.displayName,
                                color = if (selected) CyberPalette.VoidBg else CyberPalette.TextSecondary,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (selected) CyberPalette.NeonCyan else CyberPalette.VoidBg)
                                    .border(
                                        1.dp,
                                        if (selected) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                                        RoundedCornerShape(7.dp),
                                    )
                                    .clickable { onSelectLanguage(lang) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyberPalette.PanelElevated)
                        .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .clickable { showArticles = true }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                        contentDescription = null,
                        tint = CyberPalette.NeonCyan,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = s.encyclopediaTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = CyberPalette.TextPrimary,
                    )
                }

                // Complete catalog of all 16 electrical, control & thermal components
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = s.helpCatalogTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = CyberPalette.NeonCyan,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = s.helpCatalogSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = CyberPalette.TextSecondary,
                        fontSize = 11.sp,
                    )
                    catalog.forEach { entry ->
                        val accent = when (entry.domain) {
                            CatalogDomain.ELECTRICAL -> CyberPalette.NeonCyan
                            CatalogDomain.CONTROL -> CyberPalette.MatrixEmerald
                            CatalogDomain.THERMAL -> CyberPalette.NeonMagenta
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(CyberPalette.PanelElevated)
                                .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
                                .clickable {
                                    onDismiss()
                                    onSelectExample(entry.exampleCommand)
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = entry.prefix,
                                color = CyberPalette.VoidBg,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(accent)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = entry.name,
                                        color = CyberPalette.TextPrimary,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontSize = 11.sp,
                                    )
                                    Text(
                                        text = entry.unit,
                                        color = accent,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontSize = 10.sp,
                                    )
                                }
                                Text(
                                    text = "“${entry.exampleCommand}”",
                                    color = CyberPalette.TextSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }
                }

                groups.forEach { group ->
                    HorizontalDivider(color = CyberPalette.BorderGlow.copy(alpha = 0.5f))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = CyberPalette.NeonCyan,
                            fontSize = 12.sp,
                        )
                        Text(
                            text = group.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = CyberPalette.TextSecondary,
                            fontSize = 11.sp,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            group.examples.forEach { cmd ->
                                Text(
                                    text = "“$cmd”",
                                    color = CyberPalette.TextPrimary,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontSize = 10.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(CyberPalette.PanelElevated)
                                        .border(
                                            1.dp,
                                            CyberPalette.NeonCyan.copy(alpha = 0.45f),
                                            RoundedCornerShape(10.dp),
                                        )
                                        .clickable {
                                            onDismiss()
                                            onSelectExample(cmd)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                HorizontalDivider(color = CyberPalette.BorderGlow.copy(alpha = 0.5f))
                Text(
                    text = if (language == AppLanguage.EN) {
                        "Engine: $coreVersion · On-device voice (Gemini Nano / Offline Rules) · Landscape: schematic left, plot right."
                    } else {
                        "Engine: $coreVersion · Sprachsteuerung lokal (Gemini Nano / Offline-Regeln) · Querformat: Schaltplan links, Plot rechts."
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = CyberPalette.TextMuted,
                    fontSize = 10.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(s.helpClose.uppercase(), color = CyberPalette.NeonCyan)
            }
        },
    )

    // After the help dialog, so that it is on top of it also after the activity was created again.
    if (showArticles) {
        EncyclopediaDialog(steps = emptyList(), onDismiss = { showArticles = false })
    }
}
