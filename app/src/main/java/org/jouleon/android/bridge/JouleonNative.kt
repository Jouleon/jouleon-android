package org.jouleon.android.bridge

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * JNI bridge to `rust/jouleon-android-core`, which delegates all physics and circuit
 * simulation exclusively to `jouleon-core`.
 */
object JouleonNative {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Volatile
    private var loaded: Boolean = false

    init {
        try {
            System.loadLibrary("jouleon_android_core")
            loaded = true
        } catch (_: UnsatisfiedLinkError) {
            // Host JVM unit tests run without the Android .so binary.
            loaded = false
        }
    }

    val isLoaded: Boolean get() = loaded

    @JvmStatic
    external fun simulateJson(requestJson: String): String

    @JvmStatic
    external fun validateJson(circuitJson: String): String

    @JvmStatic
    external fun buildTemplateJson(requestJson: String): String

    @JvmStatic
    external fun version(): String

    fun simulate(request: SimulationRequest): SimulationResponse {
        val raw = simulateJson(json.encodeToString(request))
        return json.decodeFromString(raw)
    }

    fun validate(circuit: CircuitSpec): ValidationReport {
        val raw = validateJson(json.encodeToString(circuit))
        return json.decodeFromString(raw)
    }

    fun buildTemplate(request: TemplateRequest): TemplateResponse {
        val raw = buildTemplateJson(json.encodeToString(request))
        return json.decodeFromString(raw)
    }
}
