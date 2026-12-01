/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.news

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/** One block of a Markdown text. Only what announcements use; anything else shows as written. */
sealed interface MarkdownBlock {
    data class Heading(
        val level: Int,
        val text: String,
    ) : MarkdownBlock

    /** [mark] is a bullet or the number written. */
    data class ListItem(
        val mark: String,
        val text: String,
    ) : MarkdownBlock

    data class Paragraph(
        val text: String,
    ) : MarkdownBlock

    data class Picture(
        val url: String,
        val description: String,
    ) : MarkdownBlock

    data class Code(
        val text: String,
    ) : MarkdownBlock

    data object Rule : MarkdownBlock
}

private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
private val BULLET = Regex("""^\s*[-*+]\s+(.*)$""")
private val NUMBERED = Regex("""^\s*(\d{1,3})[.)]\s+(.*)$""")
private val PICTURE = Regex("""^!\[([^\]]*)]\(\s*(\S+?)\s*\)$""")
private val RULE = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")

fun markdownBlocks(markdown: String): List<MarkdownBlock> {
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraph = StringBuilder()
    var code: StringBuilder? = null

    fun endParagraph() {
        if (paragraph.isNotEmpty()) blocks += MarkdownBlock.Paragraph(paragraph.toString())
        paragraph.clear()
    }
    for (raw in markdown.lines()) {
        val line = raw.trimEnd()
        val open = code
        if (line.trimStart().startsWith("```")) {
            if (open == null) {
                endParagraph()
                code = StringBuilder()
            } else {
                blocks += MarkdownBlock.Code(open.toString().trimEnd('\n'))
                code = null
            }
            continue
        }
        if (open != null) {
            open.append(line).append('\n')
            continue
        }
        val special =
            when {
                line.isBlank() -> null
                RULE.matches(line) -> MarkdownBlock.Rule
                else ->
                    HEADING.find(line)?.let { MarkdownBlock.Heading(it.groupValues[1].length, it.groupValues[2]) }
                        ?: PICTURE.find(line.trim())?.let { MarkdownBlock.Picture(it.groupValues[2], it.groupValues[1]) }
                        ?: BULLET.find(line)?.let { MarkdownBlock.ListItem("•", it.groupValues[1]) }
                        ?: NUMBERED.find(line)?.let { MarkdownBlock.ListItem("${it.groupValues[1]}.", it.groupValues[2]) }
            }
        when {
            line.isBlank() -> endParagraph()
            special != null -> {
                endParagraph()
                blocks += special
            }
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(line.trim())
            }
        }
    }
    code?.let { blocks += MarkdownBlock.Code(it.toString().trimEnd('\n')) }
    endParagraph()
    return blocks
}

/** Only web addresses become links or pictures: never files or other programs. */
fun isWebAddress(url: String): Boolean = url.startsWith("https://", true) || url.startsWith("http://", true)

private val INLINE =
    Regex(
        """\[([^\]]+)]\(\s*([^)\s]+)\s*\)""" + // [text](address)
            """|\*\*(.+?)\*\*|__(.+?)__""" + // bold
            """|`([^`]+)`""" + // code
            """|(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])|(?<![\w_])_(?!\s)(.+?)(?<!\s)_(?![\w_])""" + // italic
            """|(https?://[^\s<>()]+[^\s<>().,;:!?])""", // a bare address
    )

/** Bold, italic, code and links inside one block. */
fun inlineMarkdown(
    text: String,
    link: SpanStyle,
): AnnotatedString =
    buildAnnotatedString {
        var from = 0
        for (match in INLINE.findAll(text)) {
            append(text.substring(from, match.range.first))
            from = match.range.last + 1
            val (label, address, bold, bold2, code, italic, italic2, bare) = match.destructured
            when {
                label.isNotEmpty() && isWebAddress(address) ->
                    withLink(LinkAnnotation.Url(address, TextLinkStyles(link))) { append(inlineMarkdown(label, link)) }
                label.isNotEmpty() -> append(label)
                bold.isNotEmpty() || bold2.isNotEmpty() ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inlineMarkdown(bold + bold2, link)) }
                code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(code) }
                italic.isNotEmpty() || italic2.isNotEmpty() ->
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inlineMarkdown(italic + italic2, link)) }
                else -> withLink(LinkAnnotation.Url(bare, TextLinkStyles(link))) { append(bare) }
            }
        }
        append(text.substring(from))
    }

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { markdownBlocks(markdown) }
    val colors = MaterialTheme.colorScheme
    val link = SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)
    val body = MaterialTheme.typography.bodyLarge
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (block in blocks) {
            when (block) {
                is MarkdownBlock.Heading ->
                    Text(
                        inlineMarkdown(block.text, link),
                        style =
                            when (block.level) {
                                1 -> MaterialTheme.typography.headlineSmall
                                2 -> MaterialTheme.typography.titleLarge
                                else -> MaterialTheme.typography.titleMedium
                            },
                    )
                is MarkdownBlock.ListItem ->
                    Row(Modifier.padding(start = 8.dp)) {
                        Text(block.mark, style = body, color = colors.onSurfaceVariant, modifier = Modifier.width(24.dp))
                        Text(inlineMarkdown(block.text, link), style = body, color = colors.onSurfaceVariant)
                    }
                is MarkdownBlock.Paragraph -> Text(inlineMarkdown(block.text, link), style = body, color = colors.onSurfaceVariant)
                is MarkdownBlock.Picture ->
                    if (isWebAddress(block.url)) {
                        AsyncImage(
                            block.url,
                            block.description,
                            Modifier.fillMaxWidth().heightIn(max = 420.dp),
                            contentScale = ContentScale.Fit,
                        )
                    }
                is MarkdownBlock.Code -> Text(block.text, style = body.copy(fontFamily = FontFamily.Monospace))
                MarkdownBlock.Rule -> HorizontalDivider()
            }
        }
    }
}
