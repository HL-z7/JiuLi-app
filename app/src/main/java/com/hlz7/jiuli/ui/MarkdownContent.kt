package com.hlz7.jiuli.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.hlz7.jiuli.protocol.*
import kotlinx.coroutines.CancellationException
import java.io.File
import com.hlz7.jiuli.ai.MarkdownBlock
import com.hlz7.jiuli.ai.MarkdownParser

@Composable
internal fun MarkdownContent(source: String, copy: (String) -> Unit, fontSize: Int = 15) {
    val blocks = remember(source) { MarkdownParser.parse(source) }
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp, lineHeight = (fontSize * 1.6f).sp)
    @Composable fun inline(text: String, modifier: Modifier = Modifier, bold: Boolean = false, align: TextAlign? = null) {
        val annotated = remember(text, scheme.primary, scheme.surfaceContainerHighest) {
            markdownInline(text, scheme.primary, scheme.surfaceContainerHighest.copy(alpha = .65f))
        }
        SelectionContainer { Text(annotated, modifier, style = style, fontWeight = if (bold) FontWeight.SemiBold else null, textAlign = align) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { block -> when (block) {
            is MarkdownBlock.Paragraph -> inline(block.text)
            is MarkdownBlock.Image -> MarkdownImage(block)
            is MarkdownBlock.Heading -> SelectionContainer {
                Text(markdownInline(block.text, scheme.primary, scheme.surfaceContainerHighest), Modifier.padding(top = 8.dp),
                    fontSize = when (block.level) { 1 -> (fontSize + 8).sp; 2 -> (fontSize + 5).sp; else -> (fontSize + 2).sp },
                    lineHeight = (fontSize + 14).sp, fontWeight = FontWeight.Bold)
            }
            is MarkdownBlock.Code -> Surface(shape = RoundedCornerShape(12.dp), color = scheme.surfaceContainerLow,
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = .65f)), modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh.copy(alpha = .5f)).padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(block.language.ifBlank { "代码" }, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        IconButton({ copy(block.text) }, Modifier.size(36.dp)) { Icon(Icons.Rounded.ContentCopy, "复制代码块", Modifier.size(16.dp)) }
                    }
                    val highlighted = remember(block.text, scheme.primary, scheme.tertiary) { highlightCode(block.text, scheme.primary, scheme.tertiary, scheme.onSurfaceVariant) }
                    SelectionContainer { Text(highlighted, Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
                        fontFamily = FontFamily.Monospace, fontSize = (fontSize - 1).sp, lineHeight = (fontSize + 7).sp) }
                }
            }
            is MarkdownBlock.Table -> Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, scheme.outlineVariant), color = scheme.surface.copy(alpha = .85f)) {
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    val count = block.header.size
                    (listOf(block.header) + block.rows).forEachIndexed { rowIndex, row ->
                        Row(Modifier.background(if (rowIndex == 0) scheme.primaryContainer.copy(alpha = .45f) else if (rowIndex % 2 == 0) scheme.surfaceContainerLow else Color.Transparent)) {
                            repeat(count) { column ->
                                Box(Modifier.widthIn(min = 120.dp, max = 240.dp).width(176.dp).padding(10.dp)) {
                                    inline(row.getOrNull(column).orEmpty(), bold = rowIndex == 0, align = when (block.alignment.getOrNull(column)) { 0 -> TextAlign.Center; 1 -> TextAlign.End; else -> TextAlign.Start })
                                }
                            }
                        }
                        if (rowIndex < block.rows.size) HorizontalDivider(color = scheme.outlineVariant.copy(alpha = .65f))
                    }
                }
            }
            is MarkdownBlock.Quote -> Row(Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh.copy(alpha = .35f), RoundedCornerShape(8.dp))) {
                Box(Modifier.width(3.dp).heightIn(min = 42.dp).background(scheme.primary.copy(alpha = .65f)))
                Box(Modifier.padding(10.dp)) { inline(block.text) }
            }
            is MarkdownBlock.ListRow -> Row(Modifier.fillMaxWidth().padding(start = (block.depth * 12).dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                if (block.checked != null) Icon(if (block.checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, null, Modifier.padding(top = 3.dp).size(18.dp), tint = scheme.primary)
                else Text(block.marker, Modifier.widthIn(min = 16.dp), style = style, color = scheme.primary)
                Box(Modifier.weight(1f)) { inline(block.text) }
            }
            MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 8.dp), color = scheme.outlineVariant)
        } }
    }
}

@Composable
private fun MarkdownImage(block: MarkdownBlock.Image) {
    val context = LocalContext.current
    val media = remember { ChatMedia.get(context) }
    var file by remember(block.url) { mutableStateOf<File?>(null) }
    var error by remember(block.url) { mutableStateOf<String?>(null) }
    LaunchedEffect(block.url) {
        try {
            val part = MessagePart("image", org.json.JSONObject().put("url", block.url))
            file = media.load(part, ProtocolConfig(ProtocolKind.ONEBOT_V11, "https://markdown.invalid", selfId = "1"), directImage = true)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (file != null) AsyncImage(file, block.alt, imageLoader = media.imageLoader, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp))
        else Text(if (error != null) "图片无法显示：${block.alt}" else "图片加载中…", style = MaterialTheme.typography.bodySmall)
        if (block.alt.isNotBlank()) Text(block.alt, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun markdownInline(text: String, link: Color, code: Color): AnnotatedString = buildAnnotatedString {
    fun appendPart(source: String, depth: Int) {
        if (depth > 8) { append(source); return }
        var index = 0
        while (index < source.length) {
            if (source[index] == '\\' && index + 1 < source.length) { append(source[index + 1]); index += 2; continue }
            if (source[index] == '`') {
                val count = source.substring(index).takeWhile { it == '`' }.length
                val delimiter = "`".repeat(count)
                val end = source.indexOf(delimiter, index + count)
                if (end >= 0) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = code))
                    append(source.substring(index + count, end)); pop(); index = end + count; continue
                }
            }
            val marker = when (source[index]) {
                '*' -> if (source.startsWith("***", index)) "***" else if (source.startsWith("**", index)) "**" else "*"
                '_' -> if (index > 0 && source[index - 1].isLetterOrDigit()) null else if (source.startsWith("___", index)) "___" else if (source.startsWith("__", index)) "__" else "_"
                '~' -> if (source.startsWith("~~", index)) "~~" else null
                else -> null
            }
            if (marker != null) {
                var end = source.indexOf(marker, index + marker.length)
                while (end >= 0) {
                    val boundary = marker.first() != '_' || end + marker.length >= source.length || !source[end + marker.length].isLetterOrDigit()
                    val partOfLongerRun = marker.length == 1 && (source.getOrNull(end - 1) == marker[0] || source.getOrNull(end + 1) == marker[0])
                    if (end > index + marker.length && !source[end - 1].isWhitespace() && boundary && !partOfLongerRun) break
                    end = source.indexOf(marker, end + marker.length)
                }
                if (end > index + marker.length && !source[index + marker.length].isWhitespace()) {
                    pushStyle(when (marker) { "***", "___" -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic); "**", "__" -> SpanStyle(fontWeight = FontWeight.Bold); "~~" -> SpanStyle(textDecoration = TextDecoration.LineThrough); else -> SpanStyle(fontStyle = FontStyle.Italic) })
                    appendPart(source.substring(index + marker.length, end), depth + 1); pop(); index = end + marker.length; continue
                }
            }
            if (source[index] == '[') {
                val middle = source.indexOf("](", index + 1)
                val end = if (middle >= 0) source.indexOf(')', middle + 2) else -1
                if (end >= 0) {
                    val label = source.substring(index + 1, middle)
                    val address = source.substring(middle + 2, end).substringBefore(" \"")
                    if (address.startsWith("https://") || address.startsWith("http://")) {
                        pushLink(LinkAnnotation.Url(address, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))))
                        appendPart(label, depth + 1); pop(); index = end + 1; continue
                    }
                }
            }
            append(source[index++])
        }
    }
    appendPart(text, 0)
}

private val codeTokens = Regex("""("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|//[^\n]*|#[^\n]*|\b(?:true|false|null|None|True|False|const|let|var|val|fun|def|class|return|if|else|import|from|export|async|await|function|SELECT|FROM|WHERE)\b|\b\d+(?:\.\d+)?\b)""")
private fun highlightCode(source: String, primary: Color, string: Color, comment: Color) = buildAnnotatedString {
    append(source)
    codeTokens.findAll(source).forEach { match ->
        val token = match.value
        addStyle(SpanStyle(color = when { token.startsWith("//") || token.startsWith("#") -> comment; token.startsWith('"') || token.startsWith('\'') -> string; else -> primary }), match.range.first, match.range.last + 1)
    }
}
