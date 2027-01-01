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
package io.github.sw00t.myreader.pdf

import io.github.sw00t.myreader.text.TextSpot
import java.io.IOException

/** A rectangle in PDF page coordinates (points, origin top-left, y grows down). */
data class PdfRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

/** Page size in PDF points (1/72 inch). Always positive. */
data class PageSize(val width: Int, val height: Int) {
    val aspect: Float get() = height.toFloat() / width.toFloat()

    companion object {
        /** US Letter, used when a page reports a nonsensical size. */
        val FALLBACK = PageSize(612, 792)

        fun sanitized(width: Int, height: Int): PageSize =
            if (width > 0 && height > 0) PageSize(width, height) else FALLBACK
    }
}

/**
 * One search hit. A hit can wrap across lines, so it may have several boxes.
 * In text documents [pageIndex] is the block index and [spot] says where in it.
 * [spotBelow] is the rest of a match that runs into the next block.
 */
data class SearchMatch(
    val pageIndex: Int,
    val bounds: List<PdfRect>,
    val spot: TextSpot? = null,
    val spotBelow: TextSpot? = null,
)

/**
 * A link to another page of the same document. Only the target page is kept:
 * the platform does not document the origin of the destination coordinates.
 */
data class GotoLink(val bounds: List<PdfRect>, val pageIndex: Int)

/** A link to something outside the document. MyReader never opens these. */
data class ExternalLink(val bounds: List<PdfRect>, val uri: String)

data class PageLinks(val goto: List<GotoLink>, val external: List<ExternalLink>) {
    companion object {
        val EMPTY = PageLinks(emptyList(), emptyList())
    }
}

/** The document is encrypted and needs a password (or the one given was wrong). */
class PasswordRequiredException(cause: Throwable? = null) :
    IOException("Password required", cause)

/** The document is encrypted and this phone's PDF component cannot take a password. */
class PasswordUnsupportedException(cause: Throwable? = null) : IOException("Passwords not supported", cause)

/** The bytes are not a PDF the platform renderer can parse. */
class InvalidPdfException(cause: Throwable? = null) : IOException("Not a valid PDF", cause)

/** The source is a stream that is too large to hold in memory. */
class DocumentTooLargeException(limit: Long) :
    IOException("Document exceeds the in-memory limit of $limit bytes")

/** The reader chose the open file itself as the place for a copy. */
class SaveOverOriginalException : IOException("Target is the open file")
