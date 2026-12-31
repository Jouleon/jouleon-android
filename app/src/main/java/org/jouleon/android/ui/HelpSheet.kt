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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

private data class ComponentCatalogEntry(
    val prefix: String,
    val name: String,
    val unit: String,
    val thermal: Boolean,
    val exampleCommand: String,
)

private val COMPONENT_CATALOG = listOf(
    ComponentCatalogEntry("R", "Widerstand", "Ω, kΩ, MΩ", false, "Füge Widerstand R2 4,7 kΩ zwischen OUT und Masse ein"),
    ComponentCatalogEntry("C", "Kondensator", "pF, nF, µF, mF", false, "Füge Kondensator 100 µF zwischen OUT und Masse ein"),
    ComponentCatalogEntry("L", "Spule / Induktivität", "nH, µH, mH, H", false, "Füge Spule 47 µH zwischen IN und OUT ein"),
    ComponentCatalogEntry("V", "Spannungsquelle", "V, mV (DC/Sinus/Puls)", false, "Füge Spannungsquelle 24 Volt zwischen IN und Masse ein"),
    ComponentCatalogEntry("I", "Stromquelle", "A, mA, µA", false, "Füge Stromquelle 100 mA zwischen IN und Masse ein"),
    ComponentCatalogEntry("D", "Diode", "V_f (z. B. 0,7 V)", false, "Füge Diode zwischen SW und Masse ein"),
    ComponentCatalogEntry("S", "Idealer Schalter", "R_on (Ω / mΩ)", false, "Füge Schalter zwischen IN und SW ein"),
    ComponentCatalogEntry("Q", "MOSFET (Verluste)", "R_ds(on) (mΩ / Ω)", false, "Füge MOSFET 20 mΩ zwischen IN und SW ein"),
    ComponentCatalogEntry("U", "OpAmp / Verstärker", "Gain / Faktor", false, "Verstärker Faktor 5"),
    ComponentCatalogEntry("RTH", "Therm. Widerstand / Kühlkörper", "K/W", true, "Füge Kühlkörper 10 K/W zwischen Q1 und TAMB ein"),
    ComponentCatalogEntry("CTH", "Thermische Kapazität", "J/K", true, "Füge thermische Kapazität 2,5 J/K zwischen HS und TAMB ein"),
    ComponentCatalogEntry("TA", "Umgebungstemperatur", "°C (Grad)", true, "Umgebungstemperatur 40 Grad"),
)

private val HELP_GROUPS = listOf(
    CommandGroup(
        title = "1. Schaltungen (Templates)",
        description = "Komplette parametrische Schaltungen direkt aus jouleon-core laden:",
        examples = listOf(
            "Tiefpass 1 kHz",
            "Hochpass 500 Hz",
            "Buck 24V auf 12V",
            "Buck mit Kühlkörper",
            "Tiefsetzsteller 48V auf 12V 100 kHz",
            "RLC Schwingkreis 5 kHz",
            "Bandpass 10 kHz",
            "Gleichrichter",
            "Spannungsteiler 12 Volt",
            "Verstärker Faktor 5",
        ),
    ),
    CommandGroup(
        title = "2. Bauteile bauen & ändern",
        description = "Alle 12 Bauteiltypen (elektrisch + thermisch) lassen sich per Sprache hinzufügen, ändern oder löschen:",
        examples = listOf(
            "Füge Widerstand R2 4,7 kΩ zwischen OUT und Masse ein",
            "Neuer Kondensator 100 µF von OUT nach Masse",
            "Füge Kühlkörper 10 K/W zwischen Q1 und TAMB ein",
            "Umgebungstemperatur 45 Grad",
            "Setze R1 auf 10 kΩ",
            "Setze RTH1 auf 8 K/W",
            "Lösche R2",
            "Rückgängig",
        ),
    ),
    CommandGroup(
        title = "3. Simulation, Verluste & Temperatur",
        description = "Alle Berechnungen (Transiente, AC-Bode, DC, Halbleiterverluste & gekoppelte Sperrschichttemperatur T_j) laufen lokal in jouleon-core:",
        examples = listOf(
            "Simuliere 10 Millisekunden",
            "Zeige Bode-Diagramm",
            "DC Arbeitspunkt",
            "Zeige Verluste",
            "Temperatur auf 100 Grad",
        ),
    ),
    CommandGroup(
        title = "4. Ansicht & Bedienung",
        description = "Tippe im Schaltplan auf Knoten oder Bauteile zum Proben, oder ziehe den Finger im Oszilloskop als Cursor:",
        examples = listOf(
            "Nur Plot",
            "Nur Schaltplan",
            "Split Ansicht",
            "Zeige Ausgangsspannung",
        ),
    ),
)

/**
 * Interactive Voice Command, Component Catalog & Gesture Help Dialog.
 * Every example command chip or component card can be tapped directly to execute it immediately.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HelpCommandDialog(
    coreVersion: String,
    onSelectExample: (String) -> Unit,
    onDismiss: () -> Unit,
) {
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
                        text = "Hilfe & alle Bauteile",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyberPalette.TextPrimary,
                    )
                    Text(
                        text = "Tippe ein Bauteil oder einen Befehl zum Ausprobieren",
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
                // Complete catalog of all 12 voice-controllable electrical & thermal components
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Verfügbare Bauteile (${COMPONENT_CATALOG.size} Typen)",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyberPalette.NeonCyan,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = "Elektrisch (Gold) & Thermisch (Orange) — zum Einfügen antippen:",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyberPalette.TextSecondary,
                        fontSize = 11.sp,
                    )
                    COMPONENT_CATALOG.forEach { entry ->
                        val accent = if (entry.thermal) CyberPalette.NeonMagenta else CyberPalette.NeonCyan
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

                HELP_GROUPS.forEach { group ->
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
                    text = "Engine: $coreVersion · Sprachsteuerung lokal (Gemini Nano / Offline-Regeln) · Querformat: Schaltplan links, Plot rechts.",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyberPalette.TextMuted,
                    fontSize = 10.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("SCHLIESSEN", color = CyberPalette.NeonCyan)
            }
        },
    )
}
