/*
 * MyReader, a private document viewer for Android.
 * Copyright (C) 2026 MyReader contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.sw00t.myreader.text

import java.io.StringReader
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow as TableRowNode
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code as CodeNode
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading as HeadingNode
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph as ParagraphNode
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/**
 * Turns Markdown into a flat list of [TextBlock]s. Raw HTML is kept as plain
 * text and is never interpreted. Images become their description, because the
 * app has no internet access and can read only the one file it was given.
 */
class MarkdownParser(private val imageLabel: String = "Image", private val checkActive: () -> Unit = {}) {

    private val parser: Parser = Parser.builder()
        .extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                TaskListItemsExtension.create(),
            ),
        )
        // Reading the result is recursive, so a hostile file with thousands of
        // nested quotes must not be able to exhaust the stack.
        .maxOpenBlockParsers(MAX_NESTING)
        .maxInlineNesting(MAX_NESTING)
        .build()

    fun parse(source: String): TextDoc {
        // The parser pads short table rows to full width, so a tiny file can ask
        // for millions of cells. Such a file is shown as plain text.
        if (source.length > MAX_CHARS || tableCells(source) > MAX_TABLE_CELLS) return TextDoc.plain(source, checkActive)
        val reader = object : StringReader(source) {
            override fun read(buffer: CharArray, offset: Int, length: Int): Int {
                checkActive()
                return super.read(buffer, offset, length)
            }
        }
        val out = Output()
        out.children(parser.parseReader(reader), Position())
        return TextDoc(DocumentKind.Markdown, out.blocks)
    }

    private data class Position(val indent: Int = 0, val quote: Int = 0, val markerChars: Int = 0)

    private inner class Output {
        val blocks = ArrayList<TextBlock>()
        private val slugs = Slugs()
        private var tables = 0
        /** Marker of the list item just entered, waiting for its first block. */
        private var pending: Marker? = null

        fun children(parent: Node, at: Position) {
            var node = parent.firstChild
            while (node != null) {
                checkActive()
                block(node, at)
                node = node.next
            }
        }

        private fun add(content: Content, at: Position, continued: Boolean = false, joined: Set<Int> = emptySet()) {
            blocks += TextBlock(content, at.indent, at.quote, pending, at.markerChars, continued, joined)
            pending = null
        }

        private fun addPieces(text: RichText, at: Position, content: (Int, RichText) -> Content) {
            text.chunked(checkActive = checkActive).forEachIndexed { i, piece ->
                add(content(i, piece.text), at, i > 0, if (piece.joined) TextDoc.FIRST_PART else emptySet())
            }
        }

        private fun code(text: String, at: Position) {
            addPieces(RichText(text.trimEnd('\n')), at) { _, piece -> Code(piece.text) }
        }

        private fun block(node: Node, at: Position) {
            when (node) {
                is HeadingNode -> {
                    val text = inline(node)
                    val anchor = slugs.next(text.text)
                    addPieces(text, at) { i, piece -> Heading(node.level, piece, anchor.takeIf { i == 0 }) }
                }
                is ParagraphNode -> addPieces(inline(node), at) { _, piece -> Paragraph(piece) }
                is FencedCodeBlock -> code(node.literal.orEmpty(), at)
                is IndentedCodeBlock -> code(node.literal.orEmpty(), at)
                is HtmlBlock -> code(node.literal.orEmpty(), at)
                is ThematicBreak -> add(Rule, at)
                is BlockQuote -> children(node, at.copy(quote = at.quote + 1))
                is BulletList -> items(node, at, markerChars = 1) { Marker.Bullet }
                is OrderedList -> {
                    val first = node.markerStartNumber ?: 1
                    val delimiter = node.markerDelimiter ?: "."
                    val count = generateSequence(node.firstChild) { it.next }.count()
                    val longest = "${first.toLong() + count - 1}$delimiter".length
                    items(node, at, longest) { i -> Marker.Number("${first.toLong() + i}$delimiter") }
                }
                is TableBlock -> table(node, at)
                is LinkReferenceDefinition -> Unit
                else -> children(node, at)
            }
        }

        private fun items(list: Node, at: Position, markerChars: Int, marker: (Int) -> Marker) {
            val inside = at.copy(indent = at.indent + 1, markerChars = markerChars)
            var item = list.firstChild
            var index = 0
            while (item != null) {
                if (item is ListItem) {
                    val task = item.firstChild as? TaskListItemMarker
                    pending = if (task != null) Marker.Task(task.isChecked) else marker(index)
                    children(item, inside)
                    // An empty item still shows its marker.
                    if (pending != null) add(Paragraph(RichText.EMPTY), inside)
                    index++
                }
                item = item.next
            }
        }

        private fun table(table: TableBlock, at: Position) {
            val rows = ArrayList<List<TableCell>>()
            fun collect(node: Node) {
                var child = node.firstChild
                while (child != null) {
                    if (child is TableRowNode) {
                        rows += generateSequence(child.firstChild) { it.next }.filterIsInstance<TableCell>().toList()
                    } else {
                        collect(child)
                    }
                    child = child.next
                }
            }
            collect(table)
            val texts = rows.map { row -> row.map(::inline) }
            val columns = texts.maxOfOrNull { it.size } ?: return
            if (columns > MAX_COLUMNS) {
                // Too wide to lay out as a grid. Keep all of the text, one paragraph per row.
                texts.forEach { row ->
                    addPieces(RichText(row.joinToString(" | ") { it.text }), at) { _, piece -> Paragraph(piece) }
                }
                return
            }
            val widths = List(columns) { c -> texts.maxOf { it.getOrNull(c)?.text?.length ?: 0 } }
            val alignments = List(columns) { c ->
                when (rows.first().getOrNull(c)?.alignment) {
                    TableCell.Alignment.CENTER -> CellAlign.Center
                    TableCell.Alignment.RIGHT -> CellAlign.End
                    else -> CellAlign.Start
                }
            }
            val id = tables++
            rows.forEachIndexed { r, row ->
                // A very long cell goes on in extra rows below, so no row gets too tall.
                val cells = List(columns) { c -> texts[r].getOrElse(c) { RichText.EMPTY }.chunked(MAX_CELL_CHARS) }
                repeat(cells.maxOf { it.size }) { line ->
                    val content = TableRow(
                        id,
                        row.firstOrNull()?.isHeader == true,
                        cells.map { it.getOrNull(line)?.text ?: RichText.EMPTY },
                        alignments,
                        widths,
                    )
                    val joined = cells.indices.filterTo(HashSet()) { cells[it].getOrNull(line)?.joined == true }
                    add(content, at, continued = r > 0 || line > 0, joined = joined)
                }
            }
        }
    }

    private fun inline(parent: Node): RichText {
        if (parent.firstChild == null) return RichText.EMPTY
        val text = StringBuilder()
        val styles = ArrayList<StyleSpan>()
        val links = ArrayList<LinkSpan>()

        fun visit(node: Node) {
            val start = text.length
            fun inside() {
                var child = node.firstChild
                while (child != null) {
                    visit(child)
                    child = child.next
                }
            }
            fun styled(style: SpanStyle) {
                if (text.length > start) styles += StyleSpan(start, text.length, style)
            }
            when (node) {
                is Text -> text.append(node.literal)
                is CodeNode -> { text.append(node.literal); styled(SpanStyle.Code) }
                is Emphasis -> { inside(); styled(SpanStyle.Italic) }
                is StrongEmphasis -> { inside(); styled(SpanStyle.Bold) }
                is Strikethrough -> { inside(); styled(SpanStyle.Strikethrough) }
                is Link -> {
                    inside()
                    if (text.length > start) links += LinkSpan(start, text.length, node.destination)
                }
                is Image -> {
                    text.append('[').append(imageLabel)
                    val before = text.length
                    text.append(": ")
                    val description = text.length
                    inside()
                    if (text.length == description) text.setLength(before)
                    text.append(']')
                    styled(SpanStyle.Italic)
                }
                is HtmlInline -> if (LINE_BREAK_TAG.matches(node.literal)) text.append('\n') else text.append(node.literal)
                is SoftLineBreak -> text.append(' ')
                is HardLineBreak -> text.append('\n')
                is TaskListItemMarker -> Unit
                else -> inside()
            }
        }

        var child = parent.firstChild
        while (child != null) {
            visit(child)
            child = child.next
        }
        return RichText(text.toString(), styles, links)
    }

    /** Heading anchors the way GitHub makes them, so in-document links work. */
    internal class Slugs {
        private val used = HashMap<String, Int>()

        private fun isKept(c: Int): Boolean = Character.isLetterOrDigit(c) || c == '-'.code || c == '_'.code ||
            // Vowel signs in Hindi, Thai and many other scripts.
            when (Character.getType(c).toByte()) {
                Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
                else -> false
            }

        fun next(heading: String): String {
            val base = buildString {
                heading.trim().lowercase().codePoints().forEach { c ->
                    if (isKept(c)) appendCodePoint(c) else if (c == ' '.code) append('-')
                }
            }
            // "step-1" may already be taken by a heading that is really called that.
            var count = used[base] ?: 0
            var anchor = if (count == 0) base else "$base-$count"
            while (anchor in used) anchor = "$base-${++count}"
            used[base] = count
            used.putIfAbsent(anchor, 0)
            return anchor
        }
    }

    internal companion object {
        /** Longer files are shown as plain text: formatting them would need too much memory. */
        const val MAX_CHARS = 1024 * 1024
        const val MAX_TABLE_CELLS = 50_000
        const val MAX_COLUMNS = 100
        const val MAX_CELL_CHARS = 500
        private const val MAX_NESTING = 100
        private val LINE_BREAK_TAG = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

        /** Upper estimate of the cells in all tables, counting short rows at full width. */
        fun tableCells(source: String): Long {
            var total = 0L
            var columns = 0
            source.lineSequence().forEach { line ->
                val pipes = line.count { it == '|' }
                when {
                    line.all { it.isWhitespace() || it == '>' } -> columns = 0
                    pipes > 0 && '-' in line && line.all { it.isWhitespace() || it in "|:->" } ->
                        columns = maxOf(columns, pipes + 1)
                }
                total += columns
            }
            return total
        }
    }
}
