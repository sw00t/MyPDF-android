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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    private fun parse(source: String) = MarkdownParser().parse(source.trimIndent()).blocks

    @Test
    fun headingsParagraphsAndRules() {
        val b = parse("# Title\n\nHello\nworld\n\n---")
        assertEquals(Heading(1, RichText("Title"), "title"), b[0].content)
        assertEquals(Paragraph(RichText("Hello world")), b[1].content)
        assertEquals(Rule, b[2].content)
        assertEquals(3, b.size)
    }

    @Test
    fun inlineStylesUseOffsetsInThePlainText() {
        val text = parse("a **bold** and *it* ~~no~~ `x<y`").single().parts.single()
        assertEquals("a bold and it no x<y", text.text)
        fun styled(style: SpanStyle) = text.styles.single { it.style == style }.let { text.text.substring(it.start, it.end) }
        assertEquals("bold", styled(SpanStyle.Bold))
        assertEquals("it", styled(SpanStyle.Italic))
        assertEquals("no", styled(SpanStyle.Strikethrough))
        assertEquals("x<y", styled(SpanStyle.Code))
    }

    @Test
    fun nestedListsAreFlattened() {
        val b = parse("- one\n  - two\n\n    more\n- [x] done\n- [ ] open\n\n3. three\n4. four")
        assertEquals(listOf("one", "two", "more", "done", "open", "three", "four"), b.map { it.parts.single().text })
        assertEquals(listOf(1, 2, 2, 1, 1, 1, 1), b.map { it.indent })
        assertEquals(
            listOf(
                Marker.Bullet, Marker.Bullet, null, Marker.Task(true), Marker.Task(false),
                Marker.Number("3."), Marker.Number("4."),
            ),
            b.map { it.marker },
        )
    }

    @Test
    fun emptyListItemKeepsItsMarker() {
        val b = parse("-\n- x")
        assertEquals(listOf(Marker.Bullet, Marker.Bullet), b.map { it.marker })
    }

    @Test
    fun quotesTrackDepth() {
        assertEquals(listOf(1, 2), parse("> a\n>\n> > b").map { it.quoteDepth })
    }

    @Test
    fun tablesBecomeRows() {
        val rows = parse("| a | b |\n|:-:|--:|\n| long cell | 2 |\n| 3 |").map { it.content as TableRow }
        assertEquals(listOf(true, false, false), rows.map { it.header })
        assertEquals(listOf(CellAlign.Center, CellAlign.End), rows[0].alignments)
        assertEquals(listOf(9, 1), rows[0].columnChars)
        // Short rows are padded so that every row has every column.
        assertTrue(rows.all { it.cells.size == 2 && it.tableId == 0 })
    }

    @Test
    fun rawHtmlStaysText() {
        val b = parse("<script>alert(1)</script>\n\na <b>c</b><br>d")
        assertEquals(Code("<script>alert(1)</script>"), b[0].content)
        assertEquals("a <b>c</b>\nd", b[1].parts.single().text)
    }

    @Test
    fun imagesBecomeDescriptions() {
        val text = parse("![A cat](https://example.com/cat.png) ![](x.png)").single().parts.single()
        assertEquals("[Image: A cat] [Image]", text.text)
        // The address is not even kept, let alone loaded.
        assertTrue(text.links.isEmpty())
    }

    @Test
    fun linksAndAnchors() {
        val doc = MarkdownParser().parse("[go](#my-part-1) [out](https://example.com)\n\n## My Part\n\n## My Part\n\n## \u00dcber uns!")
        assertEquals(listOf("#my-part-1", "https://example.com"), doc.blocks[0].parts[0].links.map { it.target })
        assertEquals(1, doc.blockForAnchor("#my-part"))
        assertEquals(2, doc.blockForAnchor("#my-part-1"))
        assertEquals(3, doc.blockForAnchor("#%C3%BCber-uns"))
        assertNull(doc.blockForAnchor("#missing"))
        assertNull(doc.blockForAnchor("https://example.com"))
        assertNull(doc.blockForAnchor("#%zz"))
    }

    @Test
    fun anchorsWorkInAnyScriptAndStayUnique() {
        val doc = MarkdownParser().parse("# \u0939\u093F\u0928\u094D\u0926\u0940\n\n# \u0E17\u0E35\u0E48\n\n# Step\n\n# Step\n\n# Step 1")
        assertEquals(0, doc.blockForAnchor("#\u0939\u093F\u0928\u094D\u0926\u0940"))
        assertEquals(1, doc.blockForAnchor("#\u0E17\u0E35\u0E48"))
        val anchors = doc.blocks.map { (it.content as Heading).anchor }
        assertEquals(listOf("step", "step-1", "step-1-1"), anchors.drop(2))
    }

    @Test
    fun listItemsKnowTheLongestNumber() {
        val b = parse((8..11).joinToString("\n") { "$it. x" })
        assertEquals(listOf(3, 3, 3, 3), b.map { it.markerChars })
    }

    @Test
    fun hugeTablesAreShownAsPlainText() {
        val table = "|a".repeat(1_000) + "|\n" + "|-".repeat(1_000) + "|\n" + "|a\n".repeat(990) + "\n"
        val doc = TextSource.parse(table.repeat(4), DocumentKind.Markdown)
        assertEquals(DocumentKind.PlainText, doc.kind)
        // Quoted tables count as well, and ordinary ones do not.
        assertTrue(MarkdownParser.tableCells("> " + table.replace("\n", "\n> ")) > MarkdownParser.MAX_TABLE_CELLS)
        assertTrue(MarkdownParser.tableCells("| a | b |\n|---|---|\n| 1 | 2 |\n\n- text\n") < 20)
    }

    @Test
    fun veryWideTablesKeepTheirText() {
        val columns = MarkdownParser.MAX_COLUMNS + 1
        val b = parse((1..columns).joinToString("|", "|", "|") { "c$it" } + "\n" + "|-".repeat(columns) + "|")
        assertTrue(b.all { it.content is Paragraph })
        assertTrue(b.first().parts.single().text.startsWith("c1 | c2 | c3"))
    }

    @Test
    fun tallCellsContinueInExtraRows() {
        val b = parse("|a|b|\n|-|-|\n|" + "<br>".repeat(6_000) + "end|x|")
        assertTrue(b.all { row -> row.parts.all { it.text.length <= MarkdownParser.MAX_CELL_CHARS } })
        assertEquals("x", b[1].parts[1].text)
        assertEquals("", b[2].parts[1].text)
        assertTrue(b.last().parts[0].text.endsWith("end"))
        // A phrase is found even if it is cut between two of those rows.
        val doc = MarkdownParser().parse("|a|\n|-|\n|" + "w".repeat(492) + " needle word " + "w".repeat(50) + "|")
        assertEquals(1, doc.search("needle word", 10).size)
    }

    @Test
    fun longHeadingsAreCut() {
        val b = parse("# " + "<br>".repeat(20_000) + "x")
        assertTrue(b.size > 5)
        assertTrue(b.all { it.content is Heading && it.parts.single().text.length <= RichText.MAX_CHUNK })
        assertEquals(1, b.count { (it.content as Heading).anchor != null })
    }

    @Test
    fun veryLongMarkdownFallsBackToPlainText() {
        assertEquals(DocumentKind.PlainText, TextSource.parse("# a\n".repeat(300_000), DocumentKind.Markdown).kind)
    }

    @Test
    fun hostileNestingDoesNotCrash() {
        listOf(
            ">".repeat(100_000) + "a",
            "*a ".repeat(20_000) + "b*".repeat(20_000),
            "[".repeat(50_000),
            (0 until 2_000).joinToString("\n") { "  ".repeat(it) + "- x" },
        ).forEach { TextSource.parse(it, DocumentKind.Markdown) }
    }

    @Test
    fun longParagraphsAreCutWithoutLosingWords() {
        val words = (1..2_000).joinToString(" ") { "word$it" }
        val blocks = parse(words)
        assertTrue(blocks.size > 1)
        assertTrue(blocks.all { it.parts.single().text.length <= RichText.MAX_CHUNK })
        assertEquals(words, blocks.joinToString("") { it.parts.single().text })
        assertEquals(listOf(false) + List(blocks.size - 1) { true }, blocks.map { it.continued })
    }
}
