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

private val HELP_GROUPS = listOf(
    CommandGroup(
        title = "1. Schaltungen (Templates)",
        description = "Komplette parametrische Schaltungen direkt aus jouleon-core laden:",
        examples = listOf(
            "Tiefpass 1 kHz",
            "Hochpass 500 Hz",
            "Buck 24V auf 12V",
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
        description = "Widerstand (R), Kondensator (C), Spule (L), Quelle (V/I), Diode (D), MOSFET (Q):",
        examples = listOf(
            "Füge Widerstand R2 4,7 kΩ zwischen OUT und Masse ein",
            "Neuer Kondensator 100 µF von OUT nach Masse",
            "Setze R1 auf 10 kΩ",
            "Setze C1 auf 47 µF",
            "Lösche R2",
            "Rückgängig",
        ),
    ),
    CommandGroup(
        title = "3. Simulation & Halbleiterverluste",
        description = "Alle Berechnungen (Transiente, AC-Bode, DC & Leitungs-/Schaltverluste) laufen lokal in jouleon-core:",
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
 * Interactive Voice Command & Gesture Help Dialog.
 * Every example command chip can be tapped directly to execute it immediately.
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
                        text = "Hilfe & Sprachbefehle",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyberPalette.TextPrimary,
                    )
                    Text(
                        text = "Tippe einen Beispielbefehl zum direkten Ausprobieren",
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
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HELP_GROUPS.forEachIndexed { idx, group ->
                    if (idx > 0) {
                        HorizontalDivider(color = CyberPalette.BorderGlow.copy(alpha = 0.5f))
                    }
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
