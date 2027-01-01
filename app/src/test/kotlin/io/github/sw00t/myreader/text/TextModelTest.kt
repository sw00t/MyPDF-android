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

import io.github.sw00t.myreader.pdf.DocumentTooLargeException
import io.github.sw00t.myreader.ui.columnWidths
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TextModelTest {

    @Test
    fun kindComesFromNameThenType() {
        assertEquals(DocumentKind.Markdown, DocumentKind.of("notes.md", "text/plain"))
        assertEquals(DocumentKind.Markdown, DocumentKind.of("README.MARKDOWN", null))
        assertEquals(DocumentKind.Markdown, DocumentKind.of("notes", "text/markdown; charset=utf-8"))
        assertEquals(DocumentKind.PlainText, DocumentKind.of("notes.txt", "application/octet-stream"))
        assertEquals(DocumentKind.PlainText, DocumentKind.of(null, "text/plain"))
        assertEquals(DocumentKind.Pdf, DocumentKind.of("paper.pdf", "text/plain"))
        assertEquals(DocumentKind.Pdf, DocumentKind.of("paper", "application/pdf"))
        assertEquals(null, DocumentKind.of(null, null))
    }

    @Test
    fun declaredTypeHelpsWhenTheProviderIsVague() {
        val vague = "application/octet-stream"
        assertEquals(DocumentKind.PlainText, DocumentKind.of("LICENSE", vague, "text/plain"))
        assertEquals(DocumentKind.Markdown, DocumentKind.of(null, null, "text/markdown"))
        assertEquals(DocumentKind.Pdf, DocumentKind.of("paper", "text/plain", "application/pdf"))
        assertEquals(null, DocumentKind.of("LICENSE", vague, "*/*"))
    }

    @Test
    fun unknownFilesAreRecognizedByContent() {
        assertEquals(DocumentKind.Pdf, TextSource.kindOf("%PDF-1.7\n".toByteArray()))
        assertEquals(DocumentKind.PlainText, TextSource.kindOf("Hello".toByteArray()))
        assertEquals(DocumentKind.Pdf, TextSource.kindOf(byteArrayOf(0x50, 0x4B, 0, 0)))
        assertEquals(DocumentKind.Pdf, TextSource.kindOf(ByteArray(0)))
    }

    @Test
    fun searchFindsPhrasesAcrossPieces() {
        // The phrase crosses a cut, at every possible distance from it.
        for (shift in 0..16) {
            val text = "x".repeat(RichText.MAX_CHUNK - 30 + shift) + " hello brave world " + "y ".repeat(600)
            val doc = TextDoc.plain(text)
            val hit = doc.search("hello brave world", 10).single()
            val found = listOfNotNull(hit.spot, hit.spotBelow).mapIndexed { i, s ->
                doc.blocks[hit.pageIndex + i].parts[s.part].text.substring(s.start, s.end)
            }.joinToString("")
            assertEquals("hello brave world", found)
        }
        // Without spaces the cut falls inside a word. Overlapping hits count once.
        assertEquals(1_500, TextDoc.plain("ab".repeat(1_500)).search("ab", 5_000).size)
        // A line break really does separate.
        val broken = "x".repeat(1_990) + " one\ntwo " + "y ".repeat(600)
        assertEquals(0, TextDoc.plain(broken).search("one two", 10).size)
    }

    @Test
    fun oneLongLineIsCutInLinearTime() {
        fun millis(size: Int): Long {
            val text = RichText("a".repeat(size))
            val start = System.nanoTime()
            text.chunked()
            return (System.nanoTime() - start) / 1_000_000
        }
        millis(TextSource.MAX_BYTES)
        // It took over two seconds when every piece looked back to the start.
        assertTrue(millis(TextSource.MAX_BYTES) < 1_000)
    }

    @Test
    fun parsingStopsWhenTheReaderMovesOn() {
        class Stopped : CancellationException()
        listOf(DocumentKind.Markdown, DocumentKind.PlainText).forEach { kind ->
            var calls = 0
            assertThrows(Stopped::class.java) {
                TextSource.parse("word ".repeat(10_000), kind) { if (++calls > 2) throw Stopped() }
            }
        }
    }

    @Test
    fun decodesCommonEncodings() {
        assertEquals("caf\u00e9", TextSource.decode("caf\u00e9".toByteArray()))
        assertEquals("caf\u00e9", TextSource.decode("\uFEFFcaf\u00e9".toByteArray()))
        assertEquals("caf\u00e9", TextSource.decode(byteArrayOf(-1, -2) + "caf\u00e9".toByteArray(Charsets.UTF_16LE)))
        assertEquals("caf\u00e9", TextSource.decode(byteArrayOf(-2, -1) + "caf\u00e9".toByteArray(Charsets.UTF_16BE)))
        assertEquals("caf\u00e9", TextSource.decode("caf\u00e9".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("a\nb\nc", TextSource.decode("a\r\nb\rc".toByteArray()))
    }

    @Test
    fun refusesBinaryAndOversizedFiles() {
        assertThrows(NotTextException::class.java) { TextSource.decode(byteArrayOf(1, 0, 2)) }
        val data = ByteArray(100) { it.toByte() }
        assertArrayEquals(data, TextSource.read(data.inputStream(), 100))
        assertThrows(DocumentTooLargeException::class.java) { TextSource.read(data.inputStream(), 99) }
    }

    @Test
    fun searchFindsEveryMatchInTableCellsToo() {
        val doc = MarkdownParser().parse("Cat cat\n\n| a | b |\n|---|---|\n| x | a CAT |")
        val hits = doc.search("cat", 10)
        assertEquals(listOf(0, 0, 2), hits.map { it.pageIndex })
        assertEquals(listOf(TextSpot(0, 0, 3), TextSpot(0, 4, 7), TextSpot(1, 2, 5)), hits.map { it.spot })
        assertEquals(2, doc.search("cat", 2).size)
    }

    @Test
    fun plainTextIsNotInterpreted() {
        val doc = TextSource.parse("# not a heading\n  *x*", DocumentKind.PlainText)
        assertEquals("# not a heading\n  *x*", doc.blocks.single().parts.single().text)
        assertTrue(TextDoc.plain(" \n").blocks.isEmpty())
    }

    @Test
    fun cuttingKeepsFormattingAndEmoji() {
        val text = RichText("ab cd ef", listOf(StyleSpan(1, 7, SpanStyle.Bold)), listOf(LinkSpan(3, 5, "t")))
        val pieces = text.chunked(5)
        assertEquals(listOf("ab ", "cd ef"), pieces.map { it.text.text })
        assertEquals(listOf(StyleSpan(1, 3, SpanStyle.Bold)), pieces[0].text.styles)
        assertEquals(listOf(StyleSpan(0, 4, SpanStyle.Bold)), pieces[1].text.styles)
        assertEquals(listOf(LinkSpan(0, 2, "t")), pieces[1].text.links)
        val emoji = "\uD83D\uDE00".repeat(5)
        assertEquals(emoji, RichText(emoji).chunked(3).also { p -> assertTrue(p.all { it.text.text.length == 2 }) }.joinToString("") { it.text.text })
    }

    @Test
    fun tableWidthsStayWithinAndroidLimits() {
        val widths = columnWidths(List(5_000) { 100 }, 3f)
        assertTrue(widths.sumOf { it.value.toDouble() } <= 12_001)
        assertEquals(280f, columnWidths(listOf(1_000), 1f).single().value, 0f)
        assertEquals(56f, columnWidths(listOf(1), 1f).single().value, 0f)
    }
}
