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

import android.content.ContentResolver
import android.net.Uri
import io.github.sw00t.myreader.pdf.DocumentTooLargeException
import io.github.sw00t.myreader.pdf.readUpTo
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.CancellationException

/** The file is not readable text (for example a program or an image). */
class NotTextException : IOException("Not a text file")

/** Reads a text file into memory. Nothing is written to storage. */
object TextSource {

    /** Far above any real document, and small enough to parse without trouble. */
    const val MAX_BYTES = 4 * 1024 * 1024

    private const val SNIFF_BYTES = 1024

    @Throws(IOException::class)
    fun readText(resolver: ContentResolver, uri: Uri, checkActive: () -> Unit): String =
        decode(stream(resolver, uri).use { read(it, MAX_BYTES, checkActive) })

    /** Looks at the first bytes of a file whose name and type say nothing. */
    @Throws(IOException::class)
    fun detectKind(resolver: ContentResolver, uri: Uri): DocumentKind =
        kindOf(stream(resolver, uri).use { input ->
            val start = ByteArray(SNIFF_BYTES)
            start.copyOf(input.readUpTo(start))
        })

    internal fun kindOf(start: ByteArray): DocumentKind = when {
        "%PDF-" in String(start, Charsets.ISO_8859_1) -> DocumentKind.Pdf
        // Neither: the PDF renderer rejects it with a clear message.
        try { decode(start).isEmpty() } catch (_: NotTextException) { true } -> DocumentKind.Pdf
        else -> DocumentKind.PlainText
    }

    private fun stream(resolver: ContentResolver, uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException("Provider returned no stream")

    @Throws(IOException::class)
    internal fun read(input: InputStream, limit: Int, checkActive: () -> Unit = {}): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            checkActive()
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw DocumentTooLargeException(limit.toLong())
            out.write(buffer, 0, n)
        }
    }

    /** UTF-8, or UTF-16 with a byte order mark, or else Windows-1252 for old files. */
    @Throws(NotTextException::class)
    internal fun decode(bytes: ByteArray): String {
        fun startsWith(vararg mark: Int) =
            bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it].toByte() }
        val text = when {
            startsWith(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            startsWith(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            startsWith(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            // Text never contains NUL bytes. Binary files nearly always do.
            bytes.any { it == 0.toByte() } -> throw NotTextException()
            else -> try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, Charset.forName("windows-1252"))
            }
        }
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }

    /** Falls back to plain text if a hostile file manages to break the parser. */
    fun parse(text: String, kind: DocumentKind, imageLabel: String = "Image", checkActive: () -> Unit = {}): TextDoc {
        if (kind == DocumentKind.Markdown) {
            try {
                return MarkdownParser(imageLabel, checkActive).parse(text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                // Fall through.
            } catch (_: StackOverflowError) {
                // Fall through.
            } catch (_: OutOfMemoryError) {
                // Everything the parser had built is garbage by now. Fall through.
            }
        }
        return TextDoc.plain(text, checkActive)
    }
}
