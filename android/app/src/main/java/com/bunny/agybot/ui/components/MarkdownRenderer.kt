package com.bunny.agybot.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.bunny.agybot.ui.theme.LocalAgyColors
import kotlinx.coroutines.delay

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class BulletItem(val marker: String, val text: String, val indentLevel: Int = 0) : MdBlock
    data class InlineImage(val alt: String, val rawUrl: String) : MdBlock
    data object Divider : MdBlock
    data class Paragraph(val text: String) : MdBlock
}

private val TABLE_DIVIDER_RE = Regex("^\\|?(\\s*:?-+:?\\s*\\|)+(\\s*:?-+:?\\s*)\\|?$")
private val IMAGE_LINE_RE = Regex("^!\\[([^\\]]*)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)$")
private val HEADING_RE = Regex("^(#{1,4})\\s+(.+)$")
private val BULLET_RE = Regex("^[-*•]\\s+(.+)$")
private val ORDERED_RE = Regex("^(\\d+\\.)\\s+(.+)$")

private fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split("|").map { it.trim() }
}

private fun countLeadingIndentLevel(line: String): Int {
    var spaces = 0
    for (ch in line) {
        when (ch) {
            ' ' -> spaces += 1
            '\t' -> spaces += 2
            else -> break
        }
    }
    return (spaces / 2).coerceIn(0, 3)
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    if (raw.isBlank()) return emptyList()
    val lines = raw.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<MdBlock>()
    val paragraphBuf = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuf.isNotEmpty()) {
            blocks += MdBlock.Paragraph(paragraphBuf.joinToString("\n"))
            paragraphBuf.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            flushParagraph()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines += lines[i]
                i++
            }
            blocks += MdBlock.CodeBlock(lang, codeLines.joinToString("\n"))
            i++
            continue
        }

        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // Standalone Markdown image: ![alt](url)
        val imageMatch = IMAGE_LINE_RE.matchEntire(trimmed)
        if (imageMatch != null) {
            flushParagraph()
            blocks += MdBlock.InlineImage(
                alt = imageMatch.groupValues[1].trim(),
                rawUrl = imageMatch.groupValues[2].trim(),
            )
            i++
            continue
        }

        // Markdown table detection: header line with '|' followed by divider line
        if (trimmed.contains("|") && i + 1 < lines.size && TABLE_DIVIDER_RE.matches(lines[i + 1].trim())) {
            flushParagraph()
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size) {
                val rTrim = lines[i].trim()
                if (rTrim.isEmpty() || !rTrim.contains("|")) break
                rows += splitTableRow(rTrim)
                i++
            }
            if (headers.isNotEmpty()) {
                blocks += MdBlock.Table(headers, rows)
                continue
            }
        }

        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            flushParagraph()
            blocks += MdBlock.Divider
            i++
            continue
        }

        val headingMatch = HEADING_RE.matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            blocks += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2])
            i++
            continue
        }

        if (trimmed.startsWith(">")) {
            flushParagraph()
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines += lines[i].trim().removePrefix(">").trimStart()
                i++
            }
            blocks += MdBlock.Quote(quoteLines.joinToString("\n"))
            continue
        }

        val bulletMatch = BULLET_RE.matchEntire(trimmed)
        if (bulletMatch != null) {
            flushParagraph()
            val level = countLeadingIndentLevel(line)
            val marker = when (level) {
                0 -> "•"
                1 -> "◦"
                else -> "▪"
            }
            blocks += MdBlock.BulletItem(marker, bulletMatch.groupValues[1], indentLevel = level)
            i++
            continue
        }

        val orderedMatch = ORDERED_RE.matchEntire(trimmed)
        if (orderedMatch != null) {
            flushParagraph()
            val level = countLeadingIndentLevel(line)
            blocks += MdBlock.BulletItem(orderedMatch.groupValues[1], orderedMatch.groupValues[2], indentLevel = level)
            i++
            continue
        }

        paragraphBuf += line
        i++
    }
    flushParagraph()
    return blocks
}

private fun parseInlineMarkdown(
    text: String,
    codeBg: Color,
    codeColor: Color,
    linkColor: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val n = text.length
    while (i < n) {
        // Inline code: `...`
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                val content = text.substring(i + 1, end)
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.2.sp,
                        background = codeBg,
                        color = codeColor,
                    )
                )
                append(" $content ")
                pop()
                i = end + 1
                continue
            }
        }

        // Bold: **...**
        if (i + 1 < n && text[i] == '*' && text[i + 1] == '*') {
            val end = text.indexOf("**", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                append(text.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }

        // Strikethrough: ~~...~~
        if (i + 1 < n && text[i] == '~' && text[i + 1] == '~') {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(text.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }

        // Italic: *...*
        if (text[i] == '*' && (i + 1 < n && text[i + 1] != ' ' && text[i + 1] != '*')) {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(text.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }

        // Clickable Markdown Link: [label](https://...)
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < n && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen).trim()
                    val linkStyle = SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                    )
                    if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
                        withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(style = linkStyle),
                            )
                        ) {
                            append(label)
                        }
                    } else {
                        pushStyle(linkStyle)
                        append(label)
                        pop()
                    }
                    i = closeParen + 1
                    continue
                }
            }
        }

        append(text[i])
        i++
    }
}

private fun resolveMarkdownImageUrl(
    rawUrl: String,
    mediaUrlBuilder: ((String) -> String)?,
): String {
    val trimmed = rawUrl.trim()
    if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
        return trimmed
    }
    if (mediaUrlBuilder != null) {
        return mediaUrlBuilder(trimmed)
    }
    return trimmed
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    selectable: Boolean = true,
    trailingCursor: Boolean = false,
    mediaUrlBuilder: ((String) -> String)? = null,
    onImageClick: ((String) -> Unit)? = null,
) {
    val colors = LocalAgyColors.current

    // Throttle re-parsing at ~60ms during high-frequency streaming to eliminate frame drops
    val blocks: List<MdBlock> = if (trailingCursor) {
        var parsed by remember { mutableStateOf(parseMarkdownBlocks(markdown)) }
        var lastParsedAt by remember { mutableLongStateOf(0L) }
        LaunchedEffect(markdown) {
            val now = System.currentTimeMillis()
            val elapsed = now - lastParsedAt
            if (elapsed < 60L) {
                delay(60L - elapsed)
            }
            parsed = parseMarkdownBlocks(markdown)
            lastParsedAt = System.currentTimeMillis()
        }
        parsed
    } else {
        remember(markdown) { parseMarkdownBlocks(markdown) }
    }

    val linkColor = if (colors.isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)

    val content: @Composable () -> Unit = {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            blocks.forEachIndexed { idx, block ->
                val isLast = idx == blocks.lastIndex
                val cursorSuffix = if (trailingCursor && isLast) " ▍" else ""
                when (block) {
                    is MdBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, lineHeight = 27.sp)
                            2 -> MaterialTheme.typography.titleMedium.copy(fontSize = 17.5.sp, lineHeight = 24.sp)
                            else -> MaterialTheme.typography.titleSmall.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = parseInlineMarkdown(block.text + cursorSuffix, colors.chipBg, colors.textPrimary, linkColor),
                            style = style,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(top = if (idx == 0) 0.dp else 4.dp),
                        )
                    }

                    is MdBlock.Paragraph -> {
                        Text(
                            text = parseInlineMarkdown(block.text + cursorSuffix, colors.chipBg, colors.textPrimary, linkColor),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                        )
                    }

                    is MdBlock.BulletItem -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (block.indentLevel * 14).dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = block.marker,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textSecondary,
                                modifier = Modifier.width(if (block.marker.length > 1) 24.dp else 16.dp),
                            )
                            Text(
                                text = parseInlineMarkdown(block.text + cursorSuffix, colors.chipBg, colors.textPrimary, linkColor),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MdBlock.InlineImage -> {
                        val resolved = remember(block.rawUrl, mediaUrlBuilder) {
                            resolveMarkdownImageUrl(block.rawUrl, mediaUrlBuilder)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                                .clickable(enabled = onImageClick != null) { onImageClick?.invoke(resolved) },
                        ) {
                            AsyncImage(
                                model = resolved,
                                contentDescription = block.alt.ifBlank { "图片" },
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 340.dp),
                            )
                            if (block.alt.isNotBlank()) {
                                Text(
                                    text = block.alt,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }

                    is MdBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                                .padding(vertical = 9.dp, horizontal = 12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(colors.textMuted)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = parseInlineMarkdown(block.text + cursorSuffix, colors.chipBg, colors.textSecondary, linkColor),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        }
                    }

                    is MdBlock.Table -> {
                        MarkdownTableCard(
                            headers = block.headers,
                            rows = block.rows,
                            linkColor = linkColor,
                        )
                    }

                    MdBlock.Divider -> {
                        HorizontalDivider(
                            color = colors.borderSubtle,
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }

                    is MdBlock.CodeBlock -> {
                        CodeBlockCard(language = block.language, code = block.code)
                    }
                }
            }
        }
    }

    if (selectable) {
        SelectionContainer { content() }
    } else {
        content()
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    linkColor: Color,
) {
    val colors = LocalAgyColors.current
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
    if (colCount == 0) return

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
            .horizontalScroll(rememberScrollState()),
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Max)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.codeHeader)
                    .padding(vertical = 8.dp, horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (c in 0 until colCount) {
                    val cell = headers.getOrNull(c).orEmpty()
                    Text(
                        text = parseInlineMarkdown(cell, colors.chipBg, colors.textPrimary, linkColor),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        modifier = Modifier.widthIn(min = 84.dp, max = 210.dp),
                    )
                }
            }
            rows.forEachIndexed { rIdx, row ->
                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (rIdx % 2 == 1) colors.codeBg else Color.Transparent)
                        .padding(vertical = 8.dp, horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (c in 0 until colCount) {
                        val cell = row.getOrNull(c).orEmpty()
                        Text(
                            text = parseInlineMarkdown(cell, colors.chipBg, colors.textSecondary, linkColor),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.widthIn(min = 84.dp, max = 210.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlockCard(
    language: String,
    code: String,
) {
    val colors = LocalAgyColors.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.codeBg)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.codeHeader)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = language.ifBlank { "code" }.lowercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.textMuted,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = "复制代码",
                    tint = if (copied) colors.statusOnline else colors.textSecondary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (copied) "已复制" else "复制",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (copied) colors.statusOnline else colors.textSecondary,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                text = code,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.8.sp,
                    lineHeight = 19.sp,
                ),
                color = colors.textPrimary,
            )
        }
    }
}
