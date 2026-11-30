package com.hlz7.jiuli.ai

sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val text: String, val level: Int) : MarkdownBlock
    data class Code(val text: String, val language: String) : MarkdownBlock
    data class Image(val url: String, val alt: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class ListRow(val text: String, val marker: String, val depth: Int, val checked: Boolean? = null) : MarkdownBlock
    data class Table(val header: List<String>, val rows: List<List<String>>, val alignment: List<Int>) : MarkdownBlock
    data object Rule : MarkdownBlock
}

object MarkdownParser {
    private val fence = Regex("^\\s{0,3}(`{3,}|~{3,})(.*)$")
    private val heading = Regex("^\\s{0,3}(#{1,6})\\s+(.+?)(?:\\s+#+)?$")
    private val item = Regex("^(\\s*)([-+*]|\\d+[.)])\\s+(.+)$")
    private val task = Regex("^\\[([ xX])]\\s+(.*)$")
    private val image = Regex("^\\s*!\\[([^]]*)]\\((https://[^\\s)]+)(?:\\s+\"[^\"]*\")?\\)\\s*$")
    fun cells(line: String): List<String> {
        val content = line.trim().removePrefix("|").removeSuffix("|")
        val result = mutableListOf<String>()
        val cell = StringBuilder()
        var escaped = false
        var code = false
        content.forEach { char ->
            when {
                escaped -> { cell.append('\\').append(char); escaped = false }
                char == '\\' -> escaped = true
                char == '`' -> { code = !code; cell.append(char) }
                char == '|' && !code -> { result.add(cell.toString().trim()); cell.clear() }
                else -> cell.append(char)
            }
        }
        if (escaped) cell.append('\\')
        result.add(cell.toString().trim())
        return result
    }
    private fun divider(line: String) = line.contains('|') && cells(line).all { it.matches(Regex(":?-{2,}:?")) }
    fun parse(source: String): List<MarkdownBlock> {
        val lines = source.replace("\r\n", "\n").lines()
        val result = mutableListOf<MarkdownBlock>()
        var index = 0
        fun special(at: Int): Boolean {
            val line = lines[at]
            return line.isBlank() || fence.matches(line) || heading.matches(line) || item.matches(line) || image.matches(line) ||
                line.trimStart().startsWith(">") || line.trim().matches(Regex("(?:\\*\\s*){3,}|(?:-\\s*){3,}|(?:_\\s*){3,}")) ||
                (at + 1 < lines.size && line.contains('|') && divider(lines[at + 1]))
        }
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) { index++; continue }
            val picture = image.matchEntire(line)
            if (picture != null) { result.add(MarkdownBlock.Image(picture.groupValues[2], picture.groupValues[1])); index++; continue }
            val start = fence.matchEntire(line)
            if (start != null) {
                val delimiter = start.groupValues[1]
                val language = start.groupValues[2].trim().substringBefore(' ')
                val content = mutableListOf<String>(); index++
                while (index < lines.size && !lines[index].trim().matches(Regex("${Regex.escape(delimiter.first().toString())}{${delimiter.length},}\\s*"))) content.add(lines[index++])
                if (index < lines.size) index++
                result.add(MarkdownBlock.Code(content.joinToString("\n"), language)); continue
            }
            val title = heading.matchEntire(line)
            if (title != null) { result.add(MarkdownBlock.Heading(title.groupValues[2], title.groupValues[1].length)); index++; continue }
            if (index + 1 < lines.size && line.contains('|') && divider(lines[index + 1])) {
                val header = cells(line)
                val alignment = cells(lines[index + 1]).map { when { it.startsWith(":") && it.endsWith(":") -> 0; it.endsWith(":") -> 1; else -> -1 } }
                index += 2
                val rows = mutableListOf<List<String>>()
                while (index < lines.size && lines[index].contains('|') && lines[index].isNotBlank()) rows.add(cells(lines[index++]))
                result.add(MarkdownBlock.Table(header, rows, alignment)); continue
            }
            if (line.trim().matches(Regex("(?:\\*\\s*){3,}|(?:-\\s*){3,}|(?:_\\s*){3,}"))) { result.add(MarkdownBlock.Rule); index++; continue }
            if (index + 1 < lines.size && lines[index + 1].trim().matches(Regex("={3,}|-{3,}"))) {
                result.add(MarkdownBlock.Heading(line, if (lines[index + 1].trim().startsWith('=')) 1 else 2)); index += 2; continue
            }
            if (line.trimStart().startsWith(">")) {
                val quote = mutableListOf<String>()
                while (index < lines.size && lines[index].trimStart().startsWith(">"))
                    quote.add(lines[index++].trimStart().removePrefix(">").removePrefix(" "))
                result.add(MarkdownBlock.Quote(quote.joinToString("\n"))); continue
            }
            val list = item.matchEntire(line)
            if (list != null) {
                val content = list.groupValues[3]
                val checked = task.matchEntire(content)
                result.add(MarkdownBlock.ListRow(checked?.groupValues?.get(2) ?: content,
                    list.groupValues[2].takeIf { it.first().isDigit() } ?: "•", (list.groupValues[1].replace("\t", "    ").length / 2).coerceAtMost(10),
                    checked?.groupValues?.get(1)?.let { it != " " }))
                index++; continue
            }
            val paragraph = mutableListOf(line); index++
            while (index < lines.size && !special(index)) paragraph.add(lines[index++])
            result.add(MarkdownBlock.Paragraph(paragraph.joinToString("\n")))
        }
        return result
    }
}
