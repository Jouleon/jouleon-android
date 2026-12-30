package org.jouleon.android.photo

import android.graphics.Bitmap
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Draft extracted from a hand-drawn or printed schematic photograph via on-device
 * Gemini Nano multimodal vision.
 *
 * Follows Jouleon's sketch rule: the model reports only what is visible; it never silently
 * fabricates missing connections or values. Unresolved items are surfaced as review questions.
 */
@Serializable
data class PhotoSchematicDraft(
    val components: List<DraftPart> = emptyList(),
    val questions: List<String> = emptyList(),
)

@Serializable
data class DraftPart(
    val id: String,
    val kind: String,
    val label: String? = null,
    val nets: List<String> = emptyList(),
)

sealed class PhotoImportResult {
    data class DraftReady(val draft: PhotoSchematicDraft) : PhotoImportResult()
    data class Unavailable(val reason: String) : PhotoImportResult()
}

/**
 * On-device multimodal entry point for future photo-to-schematic import.
 * Uses ML Kit GenAI Prompt API (`ImagePart`) with zero cloud token usage.
 */
class PhotoSchematicImporter {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun inspectSketch(bitmap: Bitmap): PhotoImportResult {
        val client = try {
            Generation.getClient()
        } catch (t: Throwable) {
            return PhotoImportResult.Unavailable("Gemini Nano vision is unavailable: ${t.message}")
        }

        return try {
            if (client.checkStatus() != FeatureStatus.AVAILABLE) {
                return PhotoImportResult.Unavailable(
                    "On-device Gemini Nano is not installed on this device yet.",
                )
            }
            val prompt = """
List only clearly visible circuit symbols from this schematic image as JSON:
{"components":[{"id":"R1","kind":"resistor|capacitor|inductor|voltage_source|diode|op_amp","label":"10k","nets":["IN","OUT"]}],"questions":["list any unclear values or connections"]}
Do not guess missing values. Return JSON only.
            """.trimIndent()
            val request = generateContentRequest(ImagePart(bitmap), TextPart(prompt)) {
                temperature = 0.0f
                maxOutputTokens = 320
            }
            val text = client.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) {
                return PhotoImportResult.Unavailable("Could not extract structured draft from photo.")
            }
            val draft = json.decodeFromString<PhotoSchematicDraft>(text.substring(start, end + 1))
            PhotoImportResult.DraftReady(draft)
        } catch (t: Throwable) {
            PhotoImportResult.Unavailable("Photo analysis error: ${t.message ?: "unknown"}")
        } finally {
            runCatching { client.close() }
        }
    }
}
