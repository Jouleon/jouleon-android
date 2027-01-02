package org.jouleon.android

import org.jouleon.android.bridge.AcOutput
import org.jouleon.android.bridge.DcOutput
import org.jouleon.android.bridge.NamedScalar
import org.jouleon.android.bridge.SemiconductorLossOutput
import org.jouleon.android.bridge.SignalSeries
import org.jouleon.android.bridge.SimulationResponse
import org.jouleon.android.bridge.TransientOutput
import org.jouleon.android.encyclopedia.ArticleBlock
import org.jouleon.android.encyclopedia.ArticleMarkdown
import org.jouleon.android.encyclopedia.ArticleSpan
import org.jouleon.android.encyclopedia.Encyclopedia
import org.jouleon.android.encyclopedia.calculationArticles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EncyclopediaTest {
    private val book = Encyclopedia.parse(File("src/main/assets/${Encyclopedia.ASSET}").readText())

    private fun spans(block: ArticleBlock): List<ArticleSpan> = when (block) {
        is ArticleBlock.Paragraph -> block.spans
        is ArticleBlock.Item -> block.spans
        is ArticleBlock.Heading -> listOf(ArticleSpan(block.text))
        is ArticleBlock.Formula -> emptyList()
    }

    @Test
    fun everyArticleIsReadCompletely() {
        for (a in book.articles) for (language in listOf("de", "en")) {
            assertFalse(a.id, a.title[language].isNullOrBlank())
            assertFalse(a.id, a.summary[language].isNullOrBlank())
            val blocks = ArticleMarkdown.parse(a.body.getValue(language))
            assertEquals(a.id, 4, blocks.count { it is ArticleBlock.Heading })
            for (span in blocks.flatMap(::spans)) {
                // Nothing of the markup is left in the text, and every link leads somewhere.
                if (!span.code) {
                    for (mark in listOf("**", "`", "](", "<https")) {
                        assertFalse("${a.id} $language: ${span.text}", mark in span.text)
                    }
                }
                val link = span.link ?: continue
                assertTrue("${a.id}: $link", span.isWebLink || book.article(link) != null)
            }
        }
    }

    @Test
    fun markdownBlocksAndSpans() {
        val body = """
            ## Title

            A **bold** word, `code` and
            a [link](buck.md).

            ```
            x = 1
              y
            ```

            - item <https://example.org/a>
        """.trimIndent()
        assertEquals(
            listOf(
                ArticleBlock.Heading("Title"),
                ArticleBlock.Paragraph(
                    listOf(
                        ArticleSpan("A "),
                        ArticleSpan("bold", bold = true),
                        ArticleSpan(" word, "),
                        ArticleSpan("code", code = true),
                        ArticleSpan(" and a "),
                        ArticleSpan("link", link = "buck"),
                        ArticleSpan("."),
                    ),
                ),
                ArticleBlock.Formula("x = 1\n  y"),
                ArticleBlock.Item(
                    listOf(
                        ArticleSpan("item "),
                        ArticleSpan("https://example.org/a", link = "https://example.org/a"),
                    ),
                ),
            ),
            ArticleMarkdown.parse(body),
        )
    }

    @Test
    fun theArticlesFollowTheCalculation() {
        val series = SERIES
        fun transient(
            volts: Boolean = true,
            heat: Boolean = false,
            control: Boolean = false,
            losses: SemiconductorLossOutput? = null,
        ) = SimulationResponse(
            ok = true,
            transient = TransientOutput(
                nodeVoltages = if (volts) listOf(series) else emptyList(),
                elementCurrents = emptyList(),
                controlActive = control,
                thermalTraces = if (heat) listOf(series) else emptyList(),
                tStop = 1e-3,
                semiconductorLosses = losses,
            ),
        )
        val losses = SemiconductorLossOutput(
            windowS = 1e-3, tJC = 25.0, coupled = true,
            totalW = 1.0, pSourcesW = 1.0, pDissipatedW = 1.0, devices = emptyList(),
        )
        val dc = DcOutput(listOf(NamedScalar("IN", 1.0, "V")), emptyList())
        val heatOnly = DcOutput(emptyList(), emptyList(), listOf(NamedScalar("HS", 40.0, "°C")))
        val cases = mapOf(
            "transient" to calculationArticles(transient(), false),
            "digital-control" to calculationArticles(transient(control = true), false),
            "temperature-course" to calculationArticles(transient(volts = false, heat = true), false),
            "android-losses" to calculationArticles(transient(losses = losses), true),
            "ac-analysis" to calculationArticles(SimulationResponse(ok = true, ac = AC), false),
            "dc-operating-point" to calculationArticles(SimulationResponse(ok = true, dc = dc), false),
            "thermal-network" to calculationArticles(SimulationResponse(ok = true, dc = heatOnly), false),
        )
        for ((first, articles) in cases) {
            assertEquals(first, articles.first())
            for (id in articles) {
                val article = book.article(id)
                assertNotNull(id, article)
                assertTrue(id, "android" in article!!.apps)
            }
        }
        assertEquals(
            listOf("dc-operating-point", "thermal-network", "solver-equations"),
            calculationArticles(
                SimulationResponse(ok = true, dc = dc.copy(thermalNodes = heatOnly.thermalNodes)),
                false,
            ),
        )
        // A circuit with temperatures in the plot: the article of the app explains both views.
        assertEquals(
            listOf("transient", "android-losses", "temperature-course", "kernel-circuit"),
            calculationArticles(transient(heat = true, losses = losses), false),
        )
        assertEquals(emptyList<String>(), calculationArticles(null, false))
        assertEquals(emptyList<String>(), calculationArticles(SimulationResponse(ok = false, error = "x"), false))
    }

    private companion object {
        val SERIES = SignalSeries("IN", "IN", "V", listOf(0.0), listOf(1.0), 1.0, 1.0, 1.0, 1.0)
        val AC = AcOutput(listOf(1.0), "V1", emptyList())
    }
}
