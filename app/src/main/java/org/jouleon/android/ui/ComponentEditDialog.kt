package org.jouleon.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.ui.theme.CyberPalette
import java.util.Locale

private data class UnitOption(val label: String, val multiplier: Double)

/**
 * Compact touch editor dialog for modifying a component's value, SI unit prefix, waveform,
 * node connections, orientation, or deleting it without needing to speak a full sentence.
 */
@Composable
fun ComponentEditDialog(
    component: ComponentSpec,
    availableNets: List<String>,
    canRotate: Boolean,
    onSave: (ComponentSpec) -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val unitOptions = remember(component.kind) { unitOptionsFor(component.kind) }
    val (initialText, initialUnitIdx) = remember(component.kind) {
        initialDisplayValue(component.kind, unitOptions)
    }

    var valueText by remember(component.id) { mutableStateOf(initialText) }
    var selectedUnitIdx by remember(component.id) { mutableStateOf(initialUnitIdx) }
    var nodeAText by remember(component.id, component.nodeA) { mutableStateOf(component.nodeA) }
    var nodeBText by remember(component.id, component.nodeB) { mutableStateOf(component.nodeB) }
    var waveformKind by remember(component.id) {
        mutableStateOf(
            when (val k = component.kind) {
                is ComponentKind.VoltageSource -> waveformKey(k.waveform)
                is ComponentKind.CurrentSource -> waveformKey(k.waveform)
                else -> "dc"
            },
        )
    }
    var activeNetField by remember { mutableStateOf(0) } // 0 = nodeA, 1 = nodeB

    val isDeviceHeat = component.kind is ComponentKind.DeviceHeat
    val isSource = component.kind is ComponentKind.VoltageSource || component.kind is ComponentKind.CurrentSource

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = CyberPalette.NeonCyan,
        unfocusedBorderColor = CyberPalette.BorderGlow,
        focusedTextColor = CyberPalette.TextPrimary,
        unfocusedTextColor = CyberPalette.TextPrimary,
        focusedLabelColor = CyberPalette.NeonCyan,
        unfocusedLabelColor = CyberPalette.TextSecondary,
        cursorColor = CyberPalette.NeonCyan,
    )

    val quickNets = remember(availableNets, component.kind) {
        val base = if (component.kind.isThermal()) {
            listOf("Q1", "D1", "HS", "CP", "TAMB", "CASE")
        } else {
            listOf("IN", "OUT", "SW", "N1", "N2", "GND")
        }
        (base + availableNets).distinct().take(10)
    }

    val s = LocalAppStrings.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberPalette.PanelSurface,
        titleContentColor = CyberPalette.TextPrimary,
        textContentColor = CyberPalette.TextPrimary,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = s.editTitle(component.id),
                        style = MaterialTheme.typography.titleMedium,
                        color = CyberPalette.TextPrimary,
                    )
                    Text(
                        text = SiFormat.formatComponentValue(component.kind),
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 11.sp,
                        color = CyberPalette.NeonCyan,
                    )
                }
                if (canRotate) {
                    Text(
                        text = "↻ 90°",
                        color = CyberPalette.NeonCyan,
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(CyberPalette.PanelElevated)
                            .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .clickable(onClick = onRotate)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = {
                        Text(
                            when (component.kind) {
                                is ComponentKind.DeviceHeat -> s.fieldHeatingDeviceId
                                is ComponentKind.PiController -> s.fieldPiSetpoint
                                is ComponentKind.Mosfet, is ComponentKind.Switch -> s.fieldSwitchFreq
                                else -> s.fieldValue
                            },
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (isDeviceHeat) KeyboardType.Text else KeyboardType.Decimal,
                    ),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (unitOptions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        unitOptions.forEachIndexed { idx, opt ->
                            val selected = idx == selectedUnitIdx
                            Text(
                                text = opt.label,
                                color = if (selected) CyberPalette.VoidBg else CyberPalette.TextSecondary,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) CyberPalette.NeonCyan else CyberPalette.PanelElevated)
                                    .border(
                                        1.dp,
                                        if (selected) CyberPalette.NeonCyan else CyberPalette.BorderGlow,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { selectedUnitIdx = idx }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                if (isSource) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("dc" to "DC", "step" to s.waveStep, "sine" to s.waveSine, "pulse" to s.wavePulse).forEach { (key, label) ->
                            val selected = waveformKind == key
                            Text(
                                text = label,
                                color = if (selected) CyberPalette.VoidBg else CyberPalette.TextSecondary,
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) CyberPalette.PlasmaAmber else CyberPalette.PanelElevated)
                                    .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(8.dp))
                                    .clickable { waveformKind = key }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = nodeAText,
                        onValueChange = {
                            nodeAText = it.uppercase(Locale.ROOT)
                            activeNetField = 0
                        },
                        label = { Text(s.fieldNodeA) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { activeNetField = 0 },
                    )
                    OutlinedTextField(
                        value = nodeBText,
                        onValueChange = {
                            nodeBText = it.uppercase(Locale.ROOT)
                            activeNetField = 1
                        },
                        label = { Text(s.fieldNodeB) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { activeNetField = 1 },
                    )
                }

                // 1-tap quick net selector chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    quickNets.forEach { net ->
                        Text(
                            text = net,
                            color = CyberPalette.TextPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(CyberPalette.PanelElevated)
                                .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(8.dp))
                                .clickable {
                                    if (activeNetField == 0) {
                                        nodeAText = net
                                        activeNetField = 1
                                    } else {
                                        nodeBText = net
                                        activeNetField = 0
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDelete) {
                    Text(s.btnDeleteCaps, color = CyberPalette.ErrorRed)
                }
                TextButton(onClick = onDismiss) {
                    Text(s.btnCancelCaps, color = CyberPalette.TextSecondary)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val mult = unitOptions.getOrNull(selectedUnitIdx)?.multiplier ?: 1.0
                    val parsedNum = valueText.trim().replace(',', '.').toDoubleOrNull()
                    val nextKind = applyEditedValue(
                        kind = component.kind,
                        rawText = valueText.trim(),
                        siValue = parsedNum?.let { it * mult },
                        waveformKey = waveformKind,
                    )
                    val updated = component.copy(
                        kind = nextKind,
                        nodeA = nodeAText.trim().ifEmpty { component.nodeA }.uppercase(Locale.ROOT),
                        nodeB = nodeBText.trim().ifEmpty { component.nodeB }.uppercase(Locale.ROOT),
                    )
                    onSave(updated)
                },
            ) {
                Text(s.btnSaveCaps, color = CyberPalette.NeonCyan)
            }
        },
    )
}

private fun unitOptionsFor(kind: ComponentKind): List<UnitOption> = when (kind) {
    is ComponentKind.Resistor -> listOf(
        UnitOption("mΩ", 1e-3),
        UnitOption("Ω", 1.0),
        UnitOption("kΩ", 1e3),
        UnitOption("MΩ", 1e6),
    )
    is ComponentKind.Capacitor -> listOf(
        UnitOption("pF", 1e-12),
        UnitOption("nF", 1e-9),
        UnitOption("µF", 1e-6),
        UnitOption("mF", 1e-3),
    )
    is ComponentKind.Inductor -> listOf(
        UnitOption("nH", 1e-9),
        UnitOption("µH", 1e-6),
        UnitOption("mH", 1e-3),
        UnitOption("H", 1.0),
    )
    is ComponentKind.VoltageSource, is ComponentKind.Diode, is ComponentKind.PiController -> listOf(
        UnitOption("mV", 1e-3),
        UnitOption("V", 1.0),
    )
    is ComponentKind.CurrentSource -> listOf(
        UnitOption("µA", 1e-6),
        UnitOption("mA", 1e-3),
        UnitOption("A", 1.0),
    )
    is ComponentKind.Switch, is ComponentKind.Mosfet, is ComponentKind.OpAmp -> listOf(
        UnitOption("Hz", 1.0),
        UnitOption("kHz", 1e3),
        UnitOption("MHz", 1e6),
    )
    is ComponentKind.ThermalResistor -> listOf(UnitOption("K/W", 1.0))
    is ComponentKind.ThermalCapacitor -> listOf(UnitOption("J/K", 1.0))
    is ComponentKind.ThermalAmbient, is ComponentKind.FixedTemperature -> listOf(UnitOption("°C", 1.0))
    is ComponentKind.HeatSource -> listOf(UnitOption("mW", 1e-3), UnitOption("W", 1.0))
    is ComponentKind.DeviceHeat -> emptyList()
}

private fun initialDisplayValue(kind: ComponentKind, options: List<UnitOption>): Pair<String, Int> {
    if (kind is ComponentKind.DeviceHeat) return kind.device to 0
    val raw = when (kind) {
        is ComponentKind.Resistor -> kind.r
        is ComponentKind.Capacitor -> kind.c
        is ComponentKind.Inductor -> kind.l
        is ComponentKind.VoltageSource -> waveformAmplitude(kind.waveform)
        is ComponentKind.CurrentSource -> waveformAmplitude(kind.waveform)
        is ComponentKind.Diode -> kind.vF0
        is ComponentKind.Switch -> kind.fSw
        is ComponentKind.Mosfet -> kind.fSw
        is ComponentKind.OpAmp -> kind.gbw ?: 1e6
        is ComponentKind.ThermalResistor -> kind.rTh
        is ComponentKind.ThermalCapacitor -> kind.cTh
        is ComponentKind.ThermalAmbient -> kind.tAmbC
        is ComponentKind.FixedTemperature -> kind.tC
        is ComponentKind.HeatSource -> kind.pW
        is ComponentKind.PiController -> kind.vRef
        is ComponentKind.DeviceHeat -> 0.0
    }
    if (options.isEmpty()) return raw.toString() to 0
    var bestIdx = 0
    options.forEachIndexed { idx, opt ->
        val scaled = kotlin.math.abs(raw) / opt.multiplier
        if (scaled >= 1.0 && scaled < 1000.0) {
            bestIdx = idx
        }
    }
    if (raw == 0.0) bestIdx = options.indexOfFirst { it.multiplier == 1.0 }.coerceAtLeast(0)
    val scaled = raw / options[bestIdx].multiplier
    val formatted = String.format(Locale.US, "%.3f", scaled).trimEnd('0').trimEnd('.')
    return formatted to bestIdx
}

private fun waveformKey(w: SourceWaveform): String = when (w) {
    is SourceWaveform.Dc -> "dc"
    is SourceWaveform.Step -> "step"
    is SourceWaveform.Sine -> "sine"
    is SourceWaveform.Pulse -> "pulse"
}

private fun waveformAmplitude(w: SourceWaveform): Double = when (w) {
    is SourceWaveform.Dc -> w.value
    is SourceWaveform.Step -> w.v1
    is SourceWaveform.Sine -> w.amplitude
    is SourceWaveform.Pulse -> w.vHigh
}

private fun applyEditedValue(
    kind: ComponentKind,
    rawText: String,
    siValue: Double?,
    waveformKey: String,
): ComponentKind {
    if (kind is ComponentKind.DeviceHeat) {
        return kind.copy(device = rawText.ifEmpty { kind.device }.uppercase(Locale.ROOT))
    }
    val v = siValue ?: return kind
    return when (kind) {
        is ComponentKind.Resistor -> kind.copy(r = v.coerceAtLeast(1e-6))
        is ComponentKind.Capacitor -> kind.copy(c = v.coerceAtLeast(1e-15))
        is ComponentKind.Inductor -> kind.copy(l = v.coerceAtLeast(1e-12))
        is ComponentKind.VoltageSource -> kind.copy(waveform = buildEditedWaveform(waveformKey, v, kind.waveform))
        is ComponentKind.CurrentSource -> kind.copy(waveform = buildEditedWaveform(waveformKey, v, kind.waveform))
        is ComponentKind.Diode -> kind.copy(vF0 = v.coerceIn(0.0, 5.0))
        is ComponentKind.Switch -> kind.copy(fSw = v.coerceAtLeast(1.0))
        is ComponentKind.Mosfet -> kind.copy(fSw = v.coerceAtLeast(1.0))
        is ComponentKind.OpAmp -> kind.copy(gbw = v.coerceAtLeast(1.0))
        is ComponentKind.ThermalResistor -> kind.copy(rTh = v.coerceAtLeast(0.01))
        is ComponentKind.ThermalCapacitor -> kind.copy(cTh = v.coerceAtLeast(1e-4))
        is ComponentKind.ThermalAmbient -> kind.copy(tAmbC = v.coerceIn(-40.0, 150.0))
        is ComponentKind.FixedTemperature -> kind.copy(tC = v.coerceIn(-40.0, 200.0))
        is ComponentKind.HeatSource -> kind.copy(pW = v)
        is ComponentKind.PiController -> kind.copy(vRef = v.coerceAtLeast(0.1))
        is ComponentKind.DeviceHeat -> kind
    }
}

private fun buildEditedWaveform(key: String, value: Double, previous: SourceWaveform): SourceWaveform {
    val freq = when (previous) {
        is SourceWaveform.Sine -> previous.f
        is SourceWaveform.Pulse -> if (previous.period > 0.0) 1.0 / previous.period else 10_000.0
        else -> 1_000.0
    }
    return when (key) {
        "step" -> SourceWaveform.Step(v0 = 0.0, v1 = value)
        "sine" -> SourceWaveform.Sine(amplitude = value, f = freq)
        "pulse" -> SourceWaveform.Pulse(vLow = 0.0, vHigh = value, width = 0.5 / freq, period = 1.0 / freq)
        else -> SourceWaveform.Dc(value = value)
    }
}
