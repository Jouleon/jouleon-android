package org.jouleon.android.encyclopedia

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jouleon.android.bridge.SimulationResponse

/**
 * Articles about the calculations, in German and English. The texts live in the repository
 * jouleon/jouleon-encyclopedia; `assets/encyclopedia.json` is a copy of its bundle
 * (`scripts/encyclopedia.sh`), so that they are there without a network.
 */
@Serializable
data class Encyclopedia(
    val version: Int,
    val categories: List<Category>,
    val articles: List<Article>,
) {
    /** Name in every language, by language code (`de`, `en`). */
    @Serializable
    data class Category(val id: String, val title: Map<String, String>)

    @Serializable
    data class Article(
        val id: String,
        val category: String,
        val apps: List<String>,
        val title: Map<String, String>,
        val summary: Map<String, String>,
        val body: Map<String, String>,
    )

    fun article(id: String): Article? = articles.firstOrNull { it.id == id }

    /** Articles of [category] that describe a calculation of this app. */
    fun inCategory(category: Category): List<Article> =
        articles.filter { it.category == category.id && APP in it.apps }

    companion object {
        const val ASSET = "encyclopedia.json"

        /** Shape of the bundle that this app can read. */
        const val VERSION = 1
        private const val APP = "android"

        private val json = Json { ignoreUnknownKeys = true }

        @Volatile
        private var loaded: Encyclopedia? = null

        fun parse(text: String): Encyclopedia = json.decodeFromString<Encyclopedia>(text).also {
            require(it.version == VERSION) { "encyclopedia version ${it.version}" }
        }

        /** The encyclopedia of the app's assets, read once. Blocks; call it off the main thread. */
        fun load(context: Context): Encyclopedia = loaded ?: synchronized(this) {
            loaded ?: context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
                .also { loaded = it }
        }
    }
}

/** Text in the language [code] (`de`, `en`), English if it is missing. */
fun Map<String, String>.inLanguage(code: String): String = this[code] ?: this["en"].orEmpty()

/**
 * Ids of the articles about the calculation behind what the plotter shows, the most specific one
 * first; empty without a result.
 */
fun calculationArticles(simulation: SimulationResponse?, showLosses: Boolean): List<String> {
    if (simulation?.ok != true) return emptyList()
    val transient = simulation.transient
    val losses = transient?.semiconductorLosses
    return when {
        showLosses && losses != null -> listOfNotNull(
            "android-losses",
            "junction-temperature".takeIf { losses.coupled },
            "losses-from-waveforms",
        )
        showLosses -> emptyList()
        transient != null && transient.nodeVoltages.isEmpty() && transient.thermalTraces.isNotEmpty() ->
            listOf("temperature-course", "thermal-network")
        transient != null -> listOfNotNull(
            "digital-control".takeIf { transient.controlActive },
            "transient",
            // Explains the run with temperatures and the heating from ambient.
            "android-losses".takeIf { losses?.coupled == true },
            "temperature-course".takeIf { transient.thermalTraces.isNotEmpty() || transient.heating != null },
            "kernel-circuit",
        )
        simulation.ac != null -> listOf("ac-analysis", "solver-equations")
        simulation.dc != null ->
            if (simulation.dc.nodeVoltages.isEmpty() && simulation.dc.thermalNodes.isNotEmpty()) {
                listOf("thermal-network")
            } else {
                listOfNotNull(
                    "dc-operating-point",
                    "thermal-network".takeIf { simulation.dc.thermalNodes.isNotEmpty() },
                    "solver-equations",
                )
            }
        else -> emptyList()
    }
}
