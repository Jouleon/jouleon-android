package org.jouleon.android.voice

import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.SiFormat
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.bridge.TemplateRequest
import org.jouleon.android.bridge.TemplateResponse

data class DispatchOutcome(
    val circuit: CircuitSpec,
    val message: String,
    val runAnalysis: AnalysisKind? = null,
    val focusSignal: String? = null,
    val switchView: String? = null,
    val circuitChanged: Boolean = false,
    val showLosses: Boolean = false,
    val showHelp: Boolean = false,
    val junctionTempC: Double? = null,
)

/**
 * Pure deterministic command dispatcher. Applies typed [VoiceCommand] edits to [CircuitSpec]
 * and delegates parametric template sizing to Rust (`jouleon-android-core`).
 */
object CommandDispatcher {

    fun apply(
        command: VoiceCommand,
        current: CircuitSpec,
        previous: CircuitSpec?,
        currentAnalysis: AnalysisKind,
        templateBuilder: (TemplateRequest) -> TemplateResponse,
    ): DispatchOutcome {
        return when (command) {
        is VoiceCommand.LoadTemplate -> {
            val tpl = templateBuilder(
                TemplateRequest(
                    template = command.template,
                    paramA = command.paramA,
                    paramB = command.paramB,
                    fSw = command.fSw,
                ),
            )
            if (tpl.ok && tpl.circuit != null) {
                val curTj = (currentAnalysis as? AnalysisKind.Transient)?.tJC ?: 25.0
                val suggested = when (tpl.suggestedMode) {
                    "ac" -> AnalysisKind.Ac()
                    "dc" -> AnalysisKind.Dc
                    else -> AnalysisKind.Transient(tStop = tpl.suggestedTStop ?: 5e-3, tJC = curTj)
                }
                DispatchOutcome(
                    circuit = tpl.circuit,
                    message = "Loaded ${tpl.circuit.name}",
                    runAnalysis = suggested,
                    circuitChanged = true,
                )
            } else {
                DispatchOutcome(
                    circuit = current,
                    message = tpl.error ?: "Template not found: ${command.template}",
                )
            }
        }

        is VoiceCommand.AddComponent -> {
            val id = command.id?.uppercase() ?: nextId(command.kind, current)
            val kind = buildKind(command)
            val comp = ComponentSpec(
                id = id,
                kind = kind,
                nodeA = command.nodeA.uppercase(),
                nodeB = command.nodeB.uppercase(),
            )
            val updated = current.copy(
                components = current.components.filterNot { it.id.equals(id, ignoreCase = true) } + comp,
            )
            // Ensure closed-loop PI controller has enough transient duration to show regulation cleanly.
            val nextAnalysis = if (kind is ComponentKind.PiController) {
                val curTr = currentAnalysis as? AnalysisKind.Transient
                val stop = maxOf(curTr?.tStop ?: 0.0, 8e-3)
                AnalysisKind.Transient(tStop = stop, tJC = curTr?.tJC ?: 25.0)
            } else {
                currentAnalysis
            }
            DispatchOutcome(
                circuit = updated,
                message = "Added $id (${SiFormat.formatComponentValue(kind)}) ${comp.nodeA}–${comp.nodeB}",
                runAnalysis = nextAnalysis,
                circuitChanged = true,
            )
        }

        is VoiceCommand.SetValue -> {
            val target = current.components.find { it.id.equals(command.id, ignoreCase = true) }
                ?: return DispatchOutcome(current, "Component ${command.id} not found")
            val updatedKind = updateKindValue(target.kind, command.value, command.unitHint)
            val updated = current.copy(
                components = current.components.map {
                    if (it.id.equals(command.id, ignoreCase = true)) it.copy(kind = updatedKind) else it
                },
            )
            DispatchOutcome(
                circuit = updated,
                message = "${target.id} → ${SiFormat.formatComponentValue(updatedKind)}",
                runAnalysis = currentAnalysis,
                circuitChanged = true,
            )
        }

        is VoiceCommand.Connect -> {
            val target = current.components.find { it.id.equals(command.id, ignoreCase = true) }
                ?: return DispatchOutcome(current, "Component ${command.id} not found")
            val updated = current.copy(
                components = current.components.map {
                    if (it.id.equals(command.id, ignoreCase = true)) {
                        it.copy(nodeA = command.nodeA.uppercase(), nodeB = command.nodeB.uppercase())
                    } else {
                        it
                    }
                },
            )
            DispatchOutcome(
                circuit = updated,
                message = "${target.id} wired ${command.nodeA.uppercase()}–${command.nodeB.uppercase()}",
                runAnalysis = currentAnalysis,
                circuitChanged = true,
            )
        }

        is VoiceCommand.RemoveComponent -> {
            if (current.components.none { it.id.equals(command.id, ignoreCase = true) }) {
                return DispatchOutcome(current, "Component ${command.id} not found")
            }
            val updated = current.copy(
                components = current.components.filterNot { it.id.equals(command.id, ignoreCase = true) },
            )
            DispatchOutcome(
                circuit = updated,
                message = "Removed ${command.id}",
                runAnalysis = currentAnalysis,
                circuitChanged = true,
            )
        }

        is VoiceCommand.RunSimulation -> {
            val curTj = (currentAnalysis as? AnalysisKind.Transient)?.tJC ?: 25.0
            val nextMode = when (command.mode) {
                "ac" -> AnalysisKind.Ac(
                    fStart = command.fStart ?: 10.0,
                    fStop = command.fStop ?: 1e6,
                )
                "dc" -> AnalysisKind.Dc
                else -> {
                    val existingStop = (currentAnalysis as? AnalysisKind.Transient)?.tStop ?: 5e-3
                    AnalysisKind.Transient(tStop = command.tStop ?: existingStop, tJC = curTj)
                }
            }
            val label = when (nextMode) {
                is AnalysisKind.Ac -> "AC Bode sweep"
                is AnalysisKind.Dc -> "DC operating point"
                is AnalysisKind.Transient -> "Transient ${SiFormat.format(nextMode.tStop, "s")}"
            }
            DispatchOutcome(
                circuit = current,
                message = "Running $label via jouleon-core",
                runAnalysis = nextMode,
            )
        }

        is VoiceCommand.FocusSignal -> DispatchOutcome(
            circuit = current,
            message = "Probing ${command.target}",
            focusSignal = command.target,
        )

        is VoiceCommand.SwitchView -> DispatchOutcome(
            circuit = current,
            message = "View → ${command.view}",
            switchView = command.view,
        )

        VoiceCommand.ShowLosses -> {
            val curTr = currentAnalysis as? AnalysisKind.Transient
            val nextAnalysis = curTr ?: AnalysisKind.Transient(tStop = 1e-3, tJC = 25.0)
            DispatchOutcome(
                circuit = current,
                message = "Halbleiterverluste (jouleon-core)",
                runAnalysis = nextAnalysis,
                showLosses = true,
            )
        }

        is VoiceCommand.SetJunctionTemp -> {
            val curStop = (currentAnalysis as? AnalysisKind.Transient)?.tStop ?: 1e-3
            val tj = command.tJC.coerceIn(-40.0, 200.0)
            DispatchOutcome(
                circuit = current,
                message = "Sperrschichttemperatur T_j → ${tj.toInt()} °C",
                runAnalysis = AnalysisKind.Transient(tStop = curStop, tJC = tj),
                showLosses = true,
                junctionTempC = tj,
            )
        }

        VoiceCommand.ShowHelp -> DispatchOutcome(
            circuit = current,
            message = "Befehlsübersicht geöffnet",
            showHelp = true,
        )

        VoiceCommand.Undo -> if (previous != null) {
            DispatchOutcome(
                circuit = previous,
                message = "Undid last circuit edit",
                runAnalysis = currentAnalysis,
                circuitChanged = true,
            )
        } else {
            DispatchOutcome(current, "Nothing to undo")
        }

        VoiceCommand.Clear -> DispatchOutcome(
            circuit = CircuitSpec(name = "Empty Circuit", components = emptyList()),
            message = "Circuit cleared — speak a template or add parts",
            circuitChanged = true,
        )

        is VoiceCommand.Unknown -> DispatchOutcome(
            circuit = current,
            message = "Could not parse: \"${command.raw}\"",
        )
        }
    }

    private fun nextId(kind: String, circuit: CircuitSpec): String {
        val prefix = when (kind) {
            "resistor" -> "R"
            "capacitor" -> "C"
            "inductor" -> "L"
            "voltage_source" -> "V"
            "current_source" -> "I"
            "diode" -> "D"
            "switch" -> "S"
            "mosfet" -> "Q"
            "thermal_resistor" -> "RTH"
            "thermal_capacitor" -> "CTH"
            "thermal_ambient" -> "TA"
            "device_heat" -> "DH"
            "fixed_temperature" -> "TF"
            "heat_source" -> "QH"
            "pi_controller" -> "CTRL"
            else -> "X"
        }
        val used = circuit.components.map { it.id.uppercase() }.toSet()
        var idx = 1
        while ("$prefix$idx" in used) idx++
        return "$prefix$idx"
    }

    private fun buildKind(cmd: VoiceCommand.AddComponent): ComponentKind = when (cmd.kind) {
        "resistor" -> ComponentKind.Resistor(r = cmd.value.coerceAtLeast(1e-6))
        "capacitor" -> ComponentKind.Capacitor(c = cmd.value.coerceAtLeast(1e-15))
        "inductor" -> ComponentKind.Inductor(l = cmd.value.coerceAtLeast(1e-12))
        "voltage_source" -> ComponentKind.VoltageSource(
            waveform = when (cmd.waveformKind) {
                "step" -> SourceWaveform.Step(v0 = 0.0, v1 = cmd.value)
                "sine" -> SourceWaveform.Sine(amplitude = cmd.value, f = cmd.frequencyHz ?: 1_000.0)
                "pulse" -> SourceWaveform.Pulse(
                    vLow = 0.0,
                    vHigh = cmd.value,
                    width = 0.5 / (cmd.frequencyHz ?: 10_000.0),
                    period = 1.0 / (cmd.frequencyHz ?: 10_000.0),
                )
                else -> SourceWaveform.Dc(value = cmd.value)
            },
        )
        "current_source" -> ComponentKind.CurrentSource(SourceWaveform.Dc(value = cmd.value))
        "diode" -> ComponentKind.Diode(vF0 = cmd.value.coerceIn(0.0, 5.0))
        "switch" -> ComponentKind.Switch(
            fSw = (cmd.frequencyHz ?: cmd.value).coerceAtLeast(1.0),
            duty = (cmd.duty ?: 0.5).coerceIn(0.05, 0.95),
        )
        "mosfet" -> ComponentKind.Mosfet(
            fSw = (cmd.frequencyHz ?: cmd.value).coerceAtLeast(1.0),
            duty = (cmd.duty ?: 0.5).coerceIn(0.05, 0.95),
        )
        "thermal_resistor" -> ComponentKind.ThermalResistor(rTh = cmd.value.coerceAtLeast(0.01))
        "thermal_capacitor" -> ComponentKind.ThermalCapacitor(cTh = cmd.value.coerceAtLeast(1e-4))
        "thermal_ambient" -> ComponentKind.ThermalAmbient(tAmbC = cmd.value.coerceIn(-40.0, 150.0))
        "device_heat" -> ComponentKind.DeviceHeat(device = (cmd.targetDevice ?: "Q1").uppercase())
        "fixed_temperature" -> ComponentKind.FixedTemperature(tC = cmd.value.coerceIn(-40.0, 200.0))
        "heat_source" -> ComponentKind.HeatSource(pW = cmd.value)
        "pi_controller" -> ComponentKind.PiController(
            vRef = cmd.value.coerceAtLeast(0.1),
            targetGate = (cmd.targetDevice ?: cmd.nodeB).uppercase(),
        )
        else -> ComponentKind.Resistor(r = cmd.value.coerceAtLeast(1e-6))
    }

    private fun updateKindValue(kind: ComponentKind, value: Double, unitHint: String?): ComponentKind =
        when (kind) {
            is ComponentKind.Resistor -> kind.copy(r = value.coerceAtLeast(1e-6))
            is ComponentKind.Capacitor -> kind.copy(c = value.coerceAtLeast(1e-15))
            is ComponentKind.Inductor -> kind.copy(l = value.coerceAtLeast(1e-12))
            is ComponentKind.VoltageSource -> kind.copy(waveform = updateWaveform(kind.waveform, value, unitHint))
            is ComponentKind.CurrentSource -> kind.copy(waveform = updateWaveform(kind.waveform, value, unitHint))
            is ComponentKind.Diode -> kind.copy(vF0 = value.coerceIn(0.0, 5.0))
            is ComponentKind.Switch -> if (unitHint == "Hz" || value >= 10.0) {
                kind.copy(fSw = value.coerceAtLeast(1.0))
            } else {
                kind.copy(duty = value.coerceIn(0.05, 0.95))
            }
            is ComponentKind.Mosfet -> if (unitHint == "Hz" || value >= 10.0) {
                kind.copy(fSw = value.coerceAtLeast(1.0))
            } else {
                kind.copy(duty = value.coerceIn(0.05, 0.95))
            }
            is ComponentKind.OpAmp -> kind.copy(gbw = value.coerceAtLeast(1.0))
            is ComponentKind.ThermalResistor -> kind.copy(rTh = value.coerceAtLeast(0.01))
            is ComponentKind.ThermalCapacitor -> kind.copy(cTh = value.coerceAtLeast(1e-4))
            is ComponentKind.ThermalAmbient -> kind.copy(tAmbC = value.coerceIn(-40.0, 150.0))
            is ComponentKind.DeviceHeat -> kind
            is ComponentKind.FixedTemperature -> kind.copy(tC = value.coerceIn(-40.0, 200.0))
            is ComponentKind.HeatSource -> kind.copy(pW = value)
            is ComponentKind.PiController -> kind.copy(vRef = value.coerceAtLeast(0.1))
        }

    private fun updateWaveform(w: SourceWaveform, value: Double, unitHint: String?): SourceWaveform =
        when (w) {
            is SourceWaveform.Dc -> w.copy(value = value)
            is SourceWaveform.Step -> w.copy(v1 = value)
            is SourceWaveform.Sine -> if (unitHint == "Hz") w.copy(f = value.coerceAtLeast(0.1)) else w.copy(amplitude = value)
            is SourceWaveform.Pulse -> if (unitHint == "Hz" && value > 0.0) {
                val period = 1.0 / value
                w.copy(period = period, width = 0.5 * period)
            } else {
                w.copy(vHigh = value)
            }
        }
}
