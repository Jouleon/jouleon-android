package org.jouleon.android.voice

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Typed voice commands produced either by on-device Gemini Nano or the deterministic offline
 * fallback parser. Every numeric field uses strict SI units (Ω, F, H, V, A, s, Hz).
 */
@Serializable
sealed class VoiceCommand {
    @Serializable
    @SerialName("load_template")
    data class LoadTemplate(
        val template: String,
        @SerialName("param_a") val paramA: Double? = null,
        @SerialName("param_b") val paramB: Double? = null,
        @SerialName("f_sw") val fSw: Double? = null,
    ) : VoiceCommand()

    @Serializable
    @SerialName("add_component")
    data class AddComponent(
        /** Electrical, thermal, or control component kind key. */
        val kind: String,
        val id: String? = null,
        val value: Double,
        @SerialName("node_a") val nodeA: String,
        @SerialName("node_b") val nodeB: String,
        @SerialName("waveform_kind") val waveformKind: String? = null,
        @SerialName("frequency_hz") val frequencyHz: Double? = null,
        val duty: Double? = null,
        @SerialName("target_device") val targetDevice: String? = null,
    ) : VoiceCommand()

    @Serializable
    @SerialName("set_value")
    data class SetValue(
        val id: String,
        val value: Double,
        @SerialName("unit_hint") val unitHint: String? = null,
    ) : VoiceCommand()

    @Serializable
    @SerialName("connect")
    data class Connect(
        val id: String,
        @SerialName("node_a") val nodeA: String,
        @SerialName("node_b") val nodeB: String,
    ) : VoiceCommand()

    @Serializable
    @SerialName("remove_component")
    data class RemoveComponent(val id: String) : VoiceCommand()

    @Serializable
    @SerialName("run_simulation")
    data class RunSimulation(
        /** One of: transient, ac, dc */
        val mode: String,
        @SerialName("t_stop") val tStop: Double? = null,
        @SerialName("f_start") val fStart: Double? = null,
        @SerialName("f_stop") val fStop: Double? = null,
    ) : VoiceCommand()

    @Serializable
    @SerialName("focus_signal")
    data class FocusSignal(val target: String) : VoiceCommand()

    @Serializable
    @SerialName("switch_view")
    data class SwitchView(
        /** One of: split, schematic, plot */
        val view: String,
    ) : VoiceCommand()

    @Serializable
    @SerialName("show_losses")
    data object ShowLosses : VoiceCommand()

    @Serializable
    @SerialName("set_junction_temp")
    data class SetJunctionTemp(@SerialName("t_j_c") val tJC: Double) : VoiceCommand()

    @Serializable
    @SerialName("show_help")
    data object ShowHelp : VoiceCommand()

    @Serializable
    @SerialName("undo")
    data object Undo : VoiceCommand()

    @Serializable
    @SerialName("clear")
    data object Clear : VoiceCommand()

    @Serializable
    @SerialName("unknown")
    data class Unknown(val raw: String, val reason: String = "") : VoiceCommand()
}

/**
 * Compact JSON envelope requested from Gemini Nano to keep output tokens tiny and predictable.
 */
@Serializable
data class NanoCommandJson(
    val action: String,
    val template: String? = null,
    val kind: String? = null,
    val id: String? = null,
    val value: Double? = null,
    @SerialName("param_a") val paramA: Double? = null,
    @SerialName("param_b") val paramB: Double? = null,
    @SerialName("f_sw") val fSw: Double? = null,
    @SerialName("node_a") val nodeA: String? = null,
    @SerialName("node_b") val nodeB: String? = null,
    val mode: String? = null,
    @SerialName("t_stop") val tStop: Double? = null,
    val target: String? = null,
    val view: String? = null,
) {
    fun toVoiceCommand(raw: String): VoiceCommand = when (action.lowercase()) {
        "load_template" -> template?.let {
            VoiceCommand.LoadTemplate(it, paramA, paramB, fSw)
        } ?: VoiceCommand.Unknown(raw, "Missing template name")

        "add_component" -> if (kind != null && value != null && nodeA != null && nodeB != null) {
            VoiceCommand.AddComponent(
                kind = kind.lowercase(),
                id = id?.uppercase(),
                value = value,
                nodeA = nodeA.uppercase(),
                nodeB = nodeB.uppercase(),
                frequencyHz = fSw,
                targetDevice = target?.uppercase(),
            )
        } else {
            VoiceCommand.Unknown(raw, "Incomplete add_component fields")
        }

        "set_value" -> if (id != null && value != null) {
            VoiceCommand.SetValue(id.uppercase(), value)
        } else {
            VoiceCommand.Unknown(raw, "Missing component id or value")
        }

        "connect" -> if (id != null && nodeA != null && nodeB != null) {
            VoiceCommand.Connect(id.uppercase(), nodeA.uppercase(), nodeB.uppercase())
        } else {
            VoiceCommand.Unknown(raw, "Missing connection targets")
        }

        "remove_component" -> id?.let { VoiceCommand.RemoveComponent(it.uppercase()) }
            ?: VoiceCommand.Unknown(raw, "Missing component id")

        "run_simulation" -> VoiceCommand.RunSimulation(
            mode = (mode ?: "transient").lowercase(),
            tStop = tStop,
        )

        "focus_signal" -> target?.let { VoiceCommand.FocusSignal(it.uppercase()) }
            ?: VoiceCommand.Unknown(raw, "Missing signal target")

        "switch_view" -> view?.let { VoiceCommand.SwitchView(it.lowercase()) }
            ?: VoiceCommand.Unknown(raw, "Missing view name")

        "show_losses" -> VoiceCommand.ShowLosses
        "set_junction_temp" -> value?.let { VoiceCommand.SetJunctionTemp(it) }
            ?: VoiceCommand.Unknown(raw, "Missing temperature in °C")
        "show_help" -> VoiceCommand.ShowHelp
        "undo" -> VoiceCommand.Undo
        "clear" -> VoiceCommand.Clear
        else -> VoiceCommand.Unknown(raw, "Unrecognized action '$action'")
    }
}
