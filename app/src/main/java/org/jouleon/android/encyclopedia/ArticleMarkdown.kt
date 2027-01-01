package org.jouleon.android.encyclopedia

/** A part of an article that stands on its own lines. */
sealed interface ArticleBlock {
    data class Heading(val text: String) : ArticleBlock
    data class Paragraph(val spans: List<ArticleSpan>) : ArticleBlock
    data class Item(val spans: List<ArticleSpan>) : ArticleBlock

    /** Formula or listing, shown as it is in a fixed-width font. */
    data class Formula(val text: String) : ArticleBlock
}

/** A piece of a line. [link]: id of an article or a web address. */
data class ArticleSpan(
    val text: String,
    val bold: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
) {
    val isWebLink: Boolean get() = link?.startsWith("https://") == true
}

/**
 * Reads the part of Markdown that the articles use (README of jouleon-encyclopedia): sections, paragraphs,
 * lists, formula blocks, bold, code and links.
 */
object ArticleMarkdown {
    private val INLINE = Regex("""`([^`]+)`|\*\*(.+?)\*\*|\[([^\]]+)]\(([^)]+)\)|<(https://[^>]+)>""")

    fun parse(body: String): List<ArticleBlock> {
        val blocks = mutableListOf<ArticleBlock>()
        val paragraph = mutableListOf<String>()
        var formula: MutableList<String>? = null
        fun endParagraph() {
            if (paragraph.isNotEmpty()) blocks += ArticleBlock.Paragraph(spans(paragraph.joinToString(" ")))
            paragraph.clear()
        }
        for (line in body.lines()) {
            val open = formula
            when {
                line == "```" -> {
                    endParagraph()
                    if (open != null) blocks += ArticleBlock.Formula(open.joinToString("\n"))
                    formula = if (open == null) mutableListOf() else null
                }
                open != null -> open += line
                line.isBlank() -> endParagraph()
                line.startsWith("## ") -> {
                    endParagraph()
                    blocks += ArticleBlock.Heading(line.removePrefix("## "))
                }
                line.startsWith("- ") -> {
                    endParagraph()
                    blocks += ArticleBlock.Item(spans(line.removePrefix("- ")))
                }
                else -> paragraph += line
            }
        }
        endParagraph()
        return blocks
    }

    private fun spans(text: String, bold: Boolean = false): List<ArticleSpan> = buildList {
        var end = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > end) add(ArticleSpan(text.substring(end, m.range.first), bold))
            val (code, strong, label, target, address) = m.destructured
            when {
                code.isNotEmpty() -> add(ArticleSpan(code, bold, code = true))
                strong.isNotEmpty() -> addAll(spans(strong, bold = true))
                label.isNotEmpty() -> add(ArticleSpan(label, bold, link = target.removeSuffix(".md")))
                else -> add(ArticleSpan(address, bold, link = address))
            }
            end = m.range.last + 1
        }
        if (end < text.length) add(ArticleSpan(text.substring(end), bold))
    }
}
