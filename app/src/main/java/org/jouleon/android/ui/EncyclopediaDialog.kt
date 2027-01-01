package org.jouleon.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jouleon.android.encyclopedia.ArticleBlock
import org.jouleon.android.encyclopedia.ArticleMarkdown
import org.jouleon.android.encyclopedia.ArticleSpan
import org.jouleon.android.encyclopedia.Encyclopedia
import org.jouleon.android.encyclopedia.inLanguage
import org.jouleon.android.ui.theme.CyberPalette

/**
 * Explains how a result was calculated. [steps] are the article ids of the calculation that was made; the
 * first one opens, the others are chips above it. Empty: the list of all articles.
 */
@Composable
fun EncyclopediaDialog(steps: List<String>, onDismiss: () -> Unit) {
    val s = LocalAppStrings.current
    val context = LocalContext.current.applicationContext
    val language = s.language.code.lowercase()
    val loaded by produceState<Result<Encyclopedia>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { Encyclopedia.load(context) } }
    }
    // The pages shown so far, the current one last; null is the list of all articles.
    var pages by rememberSaveable { mutableStateOf(listOf(steps.firstOrNull())) }
    val page = pages.last()
    val go = { id: String? -> if (id != page) pages = pages + id }
    val back = { if (pages.size > 1) pages = pages.dropLast(1) else onDismiss() }

    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val book = loaded?.getOrNull()
        val article = page?.let { book?.article(it) }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CyberPalette.PanelSurface)
                .safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pages.size > 1) {
                    BarButton(Icons.AutoMirrored.Rounded.ArrowBack, s.encyclopediaBack, back)
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                        contentDescription = null,
                        tint = CyberPalette.NeonCyan,
                        modifier = Modifier.padding(12.dp).size(24.dp),
                    )
                }
                Text(
                    text = article?.title?.inLanguage(language) ?: s.encyclopediaTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = CyberPalette.TextPrimary,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (page != null) {
                    BarButton(Icons.AutoMirrored.Rounded.List, s.encyclopediaContents) { go(null) }
                }
                BarButton(Icons.Rounded.Close, s.helpClose, onDismiss)
            }
            HorizontalDivider(color = CyberPalette.BorderGlow)
            when {
                book == null -> Text(
                    text = if (loaded == null) "…" else s.encyclopediaUnavailable,
                    color = CyberPalette.TextSecondary,
                    modifier = Modifier.padding(24.dp),
                )
                // Every page starts at its top.
                else -> key(pages.size, page) {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Column(
                                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                when {
                                    page == null -> Contents(book, language, go)
                                    article == null -> Text(
                                        s.encyclopediaUnavailable,
                                        color = CyberPalette.TextSecondary,
                                    )
                                    else -> {
                                        if (page in steps && steps.size > 1) {
                                            Steps(book, steps, page, language, go)
                                        }
                                        ArticleText(article, language, go)
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(imageVector = icon, contentDescription = label, tint = CyberPalette.NeonCyan)
    }
}

/** The steps of the calculation that was made, as chips. */
@Composable
private fun Steps(
    book: Encyclopedia,
    steps: List<String>,
    current: String,
    language: String,
    onArticle: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = LocalAppStrings.current.encyclopediaSteps,
            style = MaterialTheme.typography.labelMedium,
            color = CyberPalette.TextSecondary,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            steps.mapNotNull(book::article).forEach { a ->
                val shown = a.id == current
                Text(
                    text = a.title.inLanguage(language),
                    color = if (shown) CyberPalette.VoidBg else CyberPalette.NeonCyan,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (shown) CyberPalette.NeonCyan else CyberPalette.PanelElevated)
                        .border(1.dp, CyberPalette.NeonCyan.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .clickable { onArticle(a.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun Contents(book: Encyclopedia, language: String, onArticle: (String) -> Unit) {
    Text(LocalAppStrings.current.encyclopediaIntro, color = CyberPalette.TextPrimary)
    book.categories.forEach { category ->
        val articles = book.inCategory(category)
        if (articles.isEmpty()) return@forEach
        Column {
            SectionTitle(category.title.inLanguage(language))
            articles.forEach { a ->
                Text(
                    text = a.title.inLanguage(language),
                    color = CyberPalette.TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onArticle(a.id) }
                        .padding(vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = CyberPalette.NeonCyan,
        modifier = Modifier.padding(top = 6.dp).semantics { heading() },
    )
}

@Composable
private fun ArticleText(article: Encyclopedia.Article, language: String, onArticle: (String) -> Unit) {
    val blocks = remember(article, language) { ArticleMarkdown.parse(article.body.inLanguage(language)) }
    Text(
        text = article.summary.inLanguage(language),
        style = MaterialTheme.typography.bodyLarge,
        color = CyberPalette.TextPrimary,
    )
    blocks.forEach { block ->
        when (block) {
            is ArticleBlock.Heading -> SectionTitle(block.text)
            is ArticleBlock.Paragraph -> Line(block.spans, onArticle)
            is ArticleBlock.Item -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•", color = CyberPalette.NeonCyan)
                Line(block.spans, onArticle)
            }
            is ArticleBlock.Formula -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CyberPalette.VoidBg)
                    .border(1.dp, CyberPalette.BorderGlow, RoundedCornerShape(8.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp),
            ) {
                Text(
                    text = block.text,
                    color = CyberPalette.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun Line(spans: List<ArticleSpan>, onArticle: (String) -> Unit) {
    Text(
        text = annotated(spans, onArticle),
        style = MaterialTheme.typography.bodyMedium,
        color = CyberPalette.TextPrimary,
    )
}

private fun annotated(spans: List<ArticleSpan>, onArticle: (String) -> Unit): AnnotatedString =
    buildAnnotatedString {
        val linkStyle = TextLinkStyles(
            SpanStyle(color = CyberPalette.NeonCyan, textDecoration = TextDecoration.Underline),
        )
        for (span in spans) {
            val style = SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontFamily = if (span.code) FontFamily.Monospace else null,
            )
            val link = span.link
            withStyle(style) {
                when {
                    link == null -> append(span.text)
                    span.isWebLink -> withLink(LinkAnnotation.Url(link, linkStyle)) { append(span.text) }
                    else -> withLink(
                        LinkAnnotation.Clickable(link, linkStyle) { onArticle(link) },
                    ) { append(span.text) }
                }
            }
        }
    }
