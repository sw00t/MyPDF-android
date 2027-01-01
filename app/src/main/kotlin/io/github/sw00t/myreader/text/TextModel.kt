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

import io.github.sw00t.myreader.pdf.PdfRect
import io.github.sw00t.myreader.pdf.SearchMatch

/** What kind of viewer a file needs. */
enum class DocumentKind {
    Pdf, Markdown, PlainText;

    companion object {
        private val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdown", "mkd", "mkdn")
        private val MARKDOWN_TYPES = setOf("text/markdown", "text/x-markdown")
        private val TEXT_EXTENSIONS = setOf("txt", "text", "log")

        /** Says nothing about the content, so the type the sender declared may know better. */
        private val VAGUE_TYPES = setOf("application/octet-stream", "*/*")

        /**
         * Decides from the file name, the type the provider reports and the type
         * the sending app declared. The name goes first because many file
         * managers report `.md` files as plain text. Null if none of them tell.
         */
        fun of(name: String?, providerType: String?, declaredType: String? = null): DocumentKind? {
            val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
            val types = listOfNotNull(providerType, declaredType)
                .map { it.substringBefore(';').trim().lowercase() }
                .filter { it !in VAGUE_TYPES }
            return when {
                extension == "pdf" -> Pdf
                extension in MARKDOWN_EXTENSIONS -> Markdown
                extension in TEXT_EXTENSIONS -> PlainText
                "application/pdf" in types -> Pdf
                types.any { it in MARKDOWN_TYPES } -> Markdown
                types.any { it.startsWith("text/") } -> PlainText
                else -> null
            }
        }
    }
}

enum class SpanStyle { Bold, Italic, Strikethrough, Code }

/** A styled part of a [RichText], as a half-open character range. */
data class StyleSpan(val start: Int, val end: Int, val style: SpanStyle)

/** A link. [target] is exactly what the document says and is never opened. */
data class LinkSpan(val start: Int, val end: Int, val target: String)

/** Plain characters plus formatting. Search and copy work on [text]. */
data class RichText(
    val text: String,
    val styles: List<StyleSpan> = emptyList(),
    val links: List<LinkSpan> = emptyList(),
) {
    /**
     * Cuts very long text into pieces that are cheap to lay out on their own,
     * preferring to cut at a line break, then at a space.
     */
    fun chunked(max: Int = MAX_CHUNK, checkActive: () -> Unit = {}): List<Piece> {
        if (text.length <= max) return listOf(Piece(this, joined = false))
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        var from = 0
        while (from < text.length) {
            checkActive()
            starts += from
            val limit = from + max
            if (limit >= text.length) {
                ends += text.length
                break
            }
            // Look back only as far as this piece, or long lines take quadratic time.
            var space = -1
            var at = limit - 1
            while (at > from && text[at] != '\n') {
                if (space < 0 && text[at] == ' ') space = at
                at--
            }
            when {
                // The line break itself is replaced by the gap between pieces.
                at > from -> { ends += at; from = at + 1 }
                space > 0 -> { ends += space + 1; from = space + 1 }
                // Never split an emoji or other surrogate pair in half.
                else -> { from = if (text[limit - 1].isHighSurrogate()) limit - 1 else limit; ends += from }
            }
        }

        val pieceStyles = List(starts.size) { ArrayList<StyleSpan>() }
        val pieceLinks = List(starts.size) { ArrayList<LinkSpan>() }
        fun forEachPiece(start: Int, end: Int, add: (piece: Int, from: Int, to: Int) -> Unit) {
            var piece = starts.binarySearch(start).let { if (it >= 0) it else -it - 2 }
            while (piece < starts.size && starts[piece] < end) {
                val a = maxOf(start, starts[piece])
                val b = minOf(end, ends[piece])
                if (a < b) add(piece, a - starts[piece], b - starts[piece])
                piece++
            }
        }
        styles.forEach { s -> forEachPiece(s.start, s.end) { i, a, b -> pieceStyles[i] += StyleSpan(a, b, s.style) } }
        links.forEach { l -> forEachPiece(l.start, l.end) { i, a, b -> pieceLinks[i] += LinkSpan(a, b, l.target) } }
        return starts.indices.map { i ->
            Piece(
                RichText(text.substring(starts[i], ends[i]), pieceStyles[i], pieceLinks[i]),
                joined = i > 0 && ends[i - 1] == starts[i],
            )
        }
    }

    companion object {
        const val MAX_CHUNK = 2_000
        val EMPTY = RichText("")
    }
}

/** Part of a long text. [joined] if no line break separates it from the part before. */
data class Piece(val text: RichText, val joined: Boolean)

/** What comes before a list item. */
sealed interface Marker {
    data object Bullet : Marker
    data class Number(val text: String) : Marker
    data class Task(val done: Boolean) : Marker
}

enum class CellAlign { Start, Center, End }

/**
 * One piece of a text document, laid out as one row of the reader. Nested
 * lists and quotes are flattened to an [indent] and [quoteDepth], so the reader
 * can stay a simple lazy list however long the document is.
 */
data class TextBlock(
    val content: Content,
    val indent: Int = 0,
    val quoteDepth: Int = 0,
    /** Set on the first block of a list item. */
    val marker: Marker? = null,
    /** Length of the longest marker in this list, so that all its items line up. */
    val markerChars: Int = 0,
    /** True if this continues the block above (a long paragraph cut in pieces). */
    val continued: Boolean = false,
    /** Which [parts] run on from the block above without a line break. */
    val joinedParts: Set<Int> = emptySet(),
) {
    /** Every searchable text in this block: one, or one per table cell. */
    val parts: List<RichText>
        get() = when (content) {
            is Heading -> listOf(content.text)
            is Paragraph -> listOf(content.text)
            is Code -> listOf(RichText(content.text))
            is TableRow -> content.cells
            Rule -> emptyList()
        }
}

sealed interface Content
/** [anchor] is null on the later pieces of a very long heading. */
data class Heading(val level: Int, val text: RichText, val anchor: String?) : Content
data class Paragraph(val text: RichText) : Content
data class Code(val text: String) : Content
data class TableRow(
    val tableId: Int,
    val header: Boolean,
    val cells: List<RichText>,
    val alignments: List<CellAlign>,
    /** Longest cell in each column of the whole table, in characters. */
    val columnChars: List<Int>,
) : Content
data object Rule : Content

/** Where a match is inside a text document. */
data class TextSpot(val part: Int, val start: Int, val end: Int)

/** A Markdown or plain text file, fully in memory and never written anywhere. */
class TextDoc(val kind: DocumentKind, val blocks: List<TextBlock>) {

    private val anchors: Map<String, Int> by lazy {
        buildMap {
            blocks.forEachIndexed { i, block ->
                (block.content as? Heading)?.anchor?.let { putIfAbsent(it, i) }
            }
        }
    }

    /** Block a `#section` link points to, or null. */
    fun blockForAnchor(target: String): Int? {
        if (!target.startsWith("#")) return null
        val raw = target.drop(1)
        return anchors[raw] ?: anchors[raw.lowercase()] ?: anchors[percentDecode(raw).lowercase()]
    }

    /**
     * Case-insensitive search. Also finds text that runs from one piece of a long
     * paragraph into the next. [checkActive] is called often and may throw to stop.
     */
    fun search(query: String, limit: Int, checkActive: () -> Unit = {}): List<SearchMatch> {
        val out = ArrayList<SearchMatch>()
        if (query.isEmpty()) return out
        // Where to go on in each part, if a match from the block above runs into it.
        var resume = emptyMap<Int, Int>()
        blocks.forEachIndexed { index, block ->
            checkActive()
            val below = blocks.getOrNull(index + 1)
            val nextResume = HashMap<Int, Int>()
            block.parts.forEachIndexed { part, rich ->
                val text = rich.text
                var free = resume[part] ?: 0
                var at = text.indexOf(query, free, ignoreCase = true)
                while (at >= 0) {
                    free = at + query.length
                    out += SearchMatch(index, NO_BOUNDS, TextSpot(part, at, free))
                    if (out.size >= limit) return out
                    at = text.indexOf(query, free, ignoreCase = true)
                }
                if (below != null && part in below.joinedParts) {
                    // Too short on either side to hold a match, so any hit crosses the cut.
                    val tail = text.substring(maxOf(free, text.length - query.length + 1).coerceAtMost(text.length))
                    val head = below.parts[part].text.take(query.length - 1)
                    val hit = (tail + head).indexOf(query, ignoreCase = true)
                    if (hit >= 0) {
                        val rest = hit + query.length - tail.length
                        val start = text.length - tail.length + hit
                        out += SearchMatch(index, NO_BOUNDS, TextSpot(part, start, text.length), TextSpot(part, 0, rest))
                        if (out.size >= limit) return out
                        nextResume[part] = rest
                    }
                }
            }
            resume = nextResume
        }
        return out
    }

    companion object {
        private val NO_BOUNDS = emptyList<PdfRect>()

        /** For blocks with a single text. */
        internal val FIRST_PART = setOf(0)

        /** Plain text: no formatting, cut into pieces that lay out quickly. */
        fun plain(text: String, checkActive: () -> Unit = {}): TextDoc = TextDoc(
            DocumentKind.PlainText,
            if (text.isBlank()) {
                emptyList()
            } else {
                RichText(text).chunked(checkActive = checkActive).mapIndexed { i, piece ->
                    TextBlock(
                        Paragraph(piece.text),
                        continued = i > 0,
                        joinedParts = if (piece.joined) FIRST_PART else emptySet(),
                    )
                }
            },
        )
    }
}

/** Decodes `%20` style escapes. Leaves malformed ones alone. */
internal fun percentDecode(value: String): String = try {
    // URLDecoder also turns "+" into a space, which is wrong outside of forms.
    java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
} catch (_: IllegalArgumentException) {
    value
}
