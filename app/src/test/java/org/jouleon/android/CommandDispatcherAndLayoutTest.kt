package org.jouleon.android

import org.jouleon.android.bridge.AnalysisKind
import org.jouleon.android.bridge.CircuitSpec
import org.jouleon.android.bridge.ComponentKind
import org.jouleon.android.bridge.ComponentSpec
import org.jouleon.android.bridge.SourceWaveform
import org.jouleon.android.bridge.TemplateResponse
import org.jouleon.android.layout.SchematicLayout
import org.jouleon.android.voice.CommandDispatcher
import org.jouleon.android.voice.VoiceCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandDispatcherAndLayoutTest {
    private val sampleRc = CircuitSpec(
        name = "RC",
        components = listOf(
            ComponentSpec("V1", ComponentKind.VoltageSource(SourceWaveform.Step(0.0, 5.0)), "IN", "GND"),
            ComponentSpec("R1", ComponentKind.Resistor(1_000.0), "IN", "OUT"),
            ComponentSpec("C1", ComponentKind.Capacitor(1e-6), "OUT", "GND"),
        ),
    )

    @Test
    fun addAndModifyAndUndoCircuit() {
        val addRes = CommandDispatcher.apply(
            command = VoiceCommand.AddComponent("resistor", null, 2_200.0, "OUT", "GND"),
            current = sampleRc,
            previous = null,
            currentAnalysis = AnalysisKind.Transient(1e-3),
            templateBuilder = { TemplateResponse(ok = false) },
        )
        assertTrue(addRes.circuitChanged)
        assertEquals(4, addRes.circuit.components.size)
        val added = addRes.circuit.components.last()
        assertEquals("R2", added.id)

        val undoRes = CommandDispatcher.apply(
            command = VoiceCommand.Undo,
            current = addRes.circuit,
            previous = sampleRc,
            currentAnalysis = AnalysisKind.Transient(1e-3),
            templateBuilder = { TemplateResponse(ok = false) },
        )
        assertEquals(3, undoRes.circuit.components.size)
    }

    @Test
    fun parallelShuntComponentsDoNotOverlapInLayout() {
        val circuitWithParallel = sampleRc.copy(
            components = sampleRc.components + ComponentSpec("R2", ComponentKind.Resistor(4_700.0), "OUT", "GND"),
        )
        val scene = SchematicLayout.layout(circuitWithParallel)
        val c1 = scene.components.first { it.spec.id == "C1" }
        val r2 = scene.components.first { it.spec.id == "R2" }
        assertNotEquals("Parallel shunts C1 and R2 must be offset horizontally", c1.center.x, r2.center.x)
        assertTrue(scene.wires.isNotEmpty())
        assertTrue(scene.badges.any { it.isGround })
    }
}
