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

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real platform renderer. Parts the
 * phone's PDF component does not support are skipped. Test fixtures are generated on the fly, so no binary PDFs live
 * in the repository.
 */
@RunWith(AndroidJUnit4::class)
class PdfDocInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var file: File

    @Before fun writeFixture() {
        file = File.createTempFile("fixture", ".pdf", context.cacheDir)
        val pdf = PdfDocument()
        val paint = Paint().apply { textSize = 24f }
        for (i in 1..3) {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(612, 792, i).create())
            page.canvas.drawText("Hello page $i", 72f, 100f, paint)
            pdf.finishPage(page)
        }
        file.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    @After fun cleanUp() {
        file.delete()
    }

    @Test fun opensRendersAndSearches() = runBlocking {
        val doc = PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null)
        try {
            assertEquals(3, doc.pageCount)
            assertEquals(PageSize(612, 792), doc.pageSizes[0])
            val bitmap = doc.render(0, 300)
            assertEquals(300, bitmap.width)
            assertEquals(388, bitmap.height)
            assertTrue("blank page", hasInk(bitmap))
            if (!doc.features.text) return@runBlocking
            val hits = doc.search("page 2", limit = 10)
            assertEquals(1, hits.size)
            assertEquals(1, hits[0].pageIndex)
            assertTrue(doc.links(0).goto.isEmpty())
        } finally {
            doc.close()
        }
    }

    /** Phones without updates show pages and quietly leave out the rest. */
    @Test fun olderPhonesCanStillView() = runBlocking {
        for (extension in listOf(0, 13, 18).filter { it == 0 || it <= SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) }) {
            val features = PdfFeatures(extension)
            val doc = PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null, features = features)
            try {
                assertEquals(3, doc.pageCount)
                assertEquals(PageSize(612, 792), doc.pageSizes[2])
                assertTrue("blank page with $extension", hasInk(doc.render(0, 300)))
                assertEquals(if (features.text) 1 else 0, doc.search("page 2", limit = 10).size)
                assertEquals(features.text, doc.selectWord(0, PdfPoint(85f, 92f)) != null)
                assertEquals(PageLinks.EMPTY, doc.links(0))
                assertTrue(doc.annotations(0).isEmpty())
                val added = doc.addHighlight(0, listOf(PdfRect(72f, 80f, 130f, 101f)), 0x80FFEB3B.toInt())
                assertEquals(features.annotations, added != null)
                assertEquals(features.annotations, doc.edited.value)
            } finally {
                doc.close()
            }
        }
    }

    private fun hasInk(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.any { Color.red(it) < 128 }
    }

    /** The app's own annotation path: select, highlight, draw, undo, save a copy, reopen. */
    @Test fun annotatesAndSavesACopy() = runBlocking {
        assumeTrue(PdfFeatures.ofThisPhone.annotations)
        val original = file.readBytes()
        val copy = File.createTempFile("copy", ".pdf", context.cacheDir)
        try {
            val doc = PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null)
            try {
                val word = doc.selectWord(0, PdfPoint(85f, 92f))
                assertNotNull("no word selected", word)
                assertEquals("Hello", word!!.text.trim())
                val highlight = doc.addHighlight(0, word.bounds, 0x80FFEB3B.toInt())
                assertNotNull("highlight not added", highlight)
                // Hit testing in the app's coordinates finds the highlight where the word is.
                assertTrue(highlight!!.hit(85f, 92f, 0f))

                val stroke = InkStroke(listOf(PdfPoint(100f, 300f), PdfPoint(200f, 320f), PdfPoint(300f, 300f)), 0xFFE53935.toInt(), 2.5f)
                val ink = doc.addInk(0, stroke)
                assertNotNull("ink not added", ink)
                assertTrue(doc.edited.value)

                val found = doc.annotations(0)
                assertEquals(found.toString(), 2, found.size)
                val foundInk = found.single { it.kind == AnnotationKind.Ink }
                assertTrue("ink bounds ${foundInk.bounds}", foundInk.bounds.any { it.contains(200f, 310f) })

                // Remove and restore (undo) the highlight.
                val removed = doc.remove(0, highlight.key)
                assertNotNull("highlight not removed", removed)
                assertEquals(1, doc.annotations(0).size)
                assertNotNull("highlight not restored", doc.restore(removed!!))
                assertEquals(2, doc.annotations(0).size)

                doc.saveCopy(context.contentResolver, Uri.fromFile(copy))
                assertFalse(doc.edited.value)
            } finally {
                doc.close()
            }
            assertTrue("original was modified", original.contentEquals(file.readBytes()))

            val reopened = PdfDoc.open(context.contentResolver, Uri.fromFile(copy), password = null)
            try {
                val kinds = reopened.annotations(0).map { it.kind }.sorted()
                assertEquals(listOf(AnnotationKind.Highlight, AnnotationKind.Ink), kinds)
            } finally {
                reopened.close()
            }
        } finally {
            copy.delete()
        }
    }

    /** Undo and the eraser find annotations by key, so a key must never change by itself. */
    @Test fun annotationsKeepTheirKeys() = runBlocking {
        assumeTrue(PdfFeatures.ofThisPhone.annotations)
        val copy = File.createTempFile("keys", ".pdf", context.cacheDir)
        suspend fun check(doc: PdfDoc, what: String, given: PageAnnotation) {
            suspend fun now() = doc.annotations(0).filter { it.kind == given.kind }
            assertEquals("$what, as added: ${given.bounds} now ${now().map { it.bounds }}", listOf(given.key), now().map { it.key })
            doc.render(0, 300)
            assertEquals("$what, after drawing the page", listOf(given.key), now().map { it.key })
            repeat(3) { round ->
                val removed = doc.remove(0, given.key)
                assertNotNull("$what, not removed in round $round", removed)
                assertEquals("$what, still there in round $round", 0, now().size)
                val back = doc.restore(removed!!)
                assertEquals("$what, restored in round $round: ${given.bounds} now ${back?.bounds}", given.key, back?.key)
            }
        }
        try {
            var doc = PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null)
            try {
                val ink = InkStroke(listOf(PdfPoint(111.125f, 300.25f), PdfPoint(180f, 330.6f), PdfPoint(222.375f, 300.25f)), 0xFF1E88E5.toInt(), 2.5f)
                check(doc, "ink", doc.addInk(0, ink)!!)
                check(doc, "highlight", doc.addHighlight(0, listOf(PdfRect(72.3f, 80.7f, 130.2f, 101.9f)), 0x80FFEB3B.toInt())!!)
                doc.saveCopy(context.contentResolver, Uri.fromFile(copy))
            } finally {
                doc.close()
            }
            doc = PdfDoc.open(context.contentResolver, Uri.fromFile(copy), password = null)
            try {
                val saved = doc.annotations(0)
                assertEquals(2, saved.size)
                saved.forEach { check(doc, "saved ${it.kind}", it) }
                val highlight = saved.single { it.kind == AnnotationKind.Highlight }
                val green = doc.recolorHighlight(0, highlight.key, 0x8066BB6A.toInt())!!
                check(doc, "recolored highlight", green)
                assertEquals(highlight.key, doc.recolorHighlight(0, green.key, highlight.color)?.key)
            } finally {
                doc.close()
            }
        } finally {
            copy.delete()
        }
    }

    /** Anything undone, erased or removed must be gone from the copy, not just hidden. */
    @Test fun savedCopyHoldsNoTraceOfUndoneWork() = runBlocking {
        assumeTrue(PdfFeatures.ofThisPhone.annotations)
        val first = File.createTempFile("first", ".pdf", context.cacheDir)
        val second = File.createTempFile("second", ".pdf", context.cacheDir)
        // Android may move coordinates around, so tell the lines apart by color.
        val undoneColor = 0x112233
        val keptColor = 0x445566
        fun line(y: Float, rgb: Int) =
            InkStroke(listOf(PdfPoint(111f, y), PdfPoint(222f, y)), 0xFF000000.toInt() or rgb, 2.5f)
        try {
            var doc = PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null)
            try {
                val undone = doc.addInk(0, line(300f, undoneColor))!!
                doc.addInk(0, line(400f, keptColor))!!
                doc.render(0, 300)
                doc.remove(0, undone.key)!!
                doc.render(0, 300)
                doc.saveCopy(context.contentResolver, Uri.fromFile(first))
            } finally {
                doc.close()
            }
            val saved = strokeColors(first)
            assertTrue("the kept line was not found, so this test proves nothing: $saved", keptColor in saved)
            assertFalse("the undone line is still in the copy", undoneColor in saved)

            doc = PdfDoc.open(context.contentResolver, Uri.fromFile(first), password = null)
            try {
                doc.render(0, 300)
                val kept = doc.annotations(0).single()
                doc.remove(0, kept.key)!!
                doc.render(0, 300)
                doc.saveCopy(context.contentResolver, Uri.fromFile(second))
            } finally {
                doc.close()
            }
            assertFalse("the removed line is still in the copy", keptColor in strokeColors(second))
            doc = PdfDoc.open(context.contentResolver, Uri.fromFile(second), password = null)
            try {
                assertEquals(1, doc.search("page 2", limit = 10).size)
                assertTrue(doc.annotations(0).isEmpty())
            } finally {
                doc.close()
            }
        } finally {
            first.delete()
            second.delete()
        }
    }

    @Test fun refusesToSaveOverTheOriginal() = runBlocking {
        assumeTrue(PdfFeatures.ofThisPhone.annotations)
        val original = file.readBytes()
        val doc = PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null)
        try {
            doc.addInk(0, InkStroke(listOf(PdfPoint(10f, 10f), PdfPoint(50f, 50f)), 0xFF000000.toInt(), 2f))
            try {
                doc.saveCopy(context.contentResolver, Uri.fromFile(file))
                fail("Expected SaveOverOriginalException")
            } catch (_: SaveOverOriginalException) {
                // Expected.
            }
            assertTrue(doc.edited.value)
        } finally {
            doc.close()
        }
        assertTrue("original was modified", original.contentEquals(file.readBytes()))
    }

    /** Every line color set anywhere in the file, used or not. */
    private fun strokeColors(pdf: File): Set<Int> =
        Regex("([\\d.]+) ([\\d.]+) ([\\d.]+) RG").findAll(inflated(pdf)).map { match ->
            match.groupValues.drop(1).fold(0) { rgb, part -> (rgb shl 8) or Math.round(part.toFloat() * 255) }
        }.toSet()

    /** The raw file plus the unpacked contents of every compressed stream in it. */
    private fun inflated(pdf: File): String {
        val raw = pdf.readBytes()
        val text = String(raw, Charsets.ISO_8859_1)
        val out = StringBuilder(text)
        Regex("stream\r?\n").findAll(text).forEach { match ->
            val inflater = java.util.zip.Inflater()
            try {
                inflater.setInput(raw, match.range.last + 1, raw.size - match.range.last - 1)
                val buffer = ByteArray(8192)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buffer)
                    if (n == 0) break
                    out.append(String(buffer, 0, n, Charsets.ISO_8859_1))
                }
            } catch (_: java.util.zip.DataFormatException) {
                // Not a compressed stream.
            } finally {
                inflater.end()
            }
        }
        return out.toString()
    }

    @Test fun rejectsGarbage() = runBlocking {
        file.writeText("this is not a pdf")
        try {
            PdfDoc.open(context.contentResolver, Uri.fromFile(file), password = null).close()
            fail("Expected InvalidPdfException")
        } catch (_: InvalidPdfException) {
            // Expected.
        }
    }
}
