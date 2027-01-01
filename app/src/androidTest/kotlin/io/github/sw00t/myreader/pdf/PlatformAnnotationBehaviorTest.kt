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
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.RenderParams
import android.graphics.pdf.component.HighlightAnnotation
import android.graphics.pdf.component.PdfPagePathObject
import android.graphics.pdf.component.StampAnnotation
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pins down platform behavior the annotation features depend on: coordinate
 * origin of highlight and stamp annotations, word selection from a single
 * point, and whether annotations survive PdfRendererPreV.write. These are not
 * spelled out in the platform documentation, so they are tested on a device.
 */
@RunWith(AndroidJUnit4::class)
class PlatformAnnotationBehaviorTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var file: File

    @Before fun writeFixture() {
        assumeTrue("no annotations on this system", PdfFeatures.ofThisPhone.annotations)
        file = File.createTempFile("probe", ".pdf", context.cacheDir)
        val pdf = PdfDocument()
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create())
        page.canvas.drawText("Hello world from MyReader", 72f, 100f, Paint().apply { textSize = 24f })
        pdf.finishPage(page)
        file.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    @After fun cleanUp() {
        if (::file.isInitialized) file.delete()
    }

    private fun isColored(bmp: Bitmap, x: Int, y: Int): Boolean {
        val c = bmp.getPixel(x, y)
        return Color.red(c) < 200 || Color.green(c) < 200 || Color.blue(c) < 200
    }

    private fun describe(bmp: Bitmap) =
        "top-left colored=${isColored(bmp, 30, 30)}, bottom-left colored=${isColored(bmp, 30, 762)}"

    @Test fun textBoundsUseTopLeftOrigin() {
        openPdf(file).use { r ->
            // Search results carry bounds (getTextContents does not), and they
            // are what the app draws for search matches.
            val bounds = r.openPage(0).use { it.searchText("Hello") }.flatMap { it.bounds }
            assertTrue("no match found", bounds.isNotEmpty())
            val top = bounds.minOf { it.top }
            // Baseline at y=100 from the top, 24pt text: glyph tops near 80.
            assertTrue("text top was $top, bounds=$bounds", top in 60f..110f)
        }
    }

    @Test fun singlePointSelectionSelectsAWord() {
        openPdf(file).use { r ->
            val p = Point(85, 92)
            val sel = r.openPage(0).use { it.selectContent(SelectionBoundary(p), SelectionBoundary(p)) }
            val text = sel?.selectedTextContents?.map { it.text }?.joinToString("")
            assertEquals("selection at $p gave '$text' bounds=${sel?.selectedTextContents?.flatMap { it.bounds }}", "Hello", text?.trim())
        }
    }

    @Test fun rangeSelectionCoversDraggedSpan() {
        openPdf(file).use { r ->
            val sel = r.openPage(0).use {
                it.selectContent(SelectionBoundary(Point(74, 92)), SelectionBoundary(Point(200, 92)))
            }
            val text = sel?.selectedTextContents?.map { it.text }?.joinToString("").orEmpty()
            assertTrue("range selection gave '$text'", text.startsWith("Hello") && text.length in 7..22)
        }
    }

    @Test fun highlightUsesTopLeftOrigin() {
        openPdf(file).use { r ->
            val id = r.openPage(0).use {
                it.addPageAnnotation(
                    HighlightAnnotation(listOf(RectF(0f, 0f, 100f, 100f))).apply { color = Color.RED },
                )
            }
            assertTrue("addPageAnnotation returned $id", id >= 0)
            val bmp = renderPage(r)
            assertTrue("highlight: ${describe(bmp)}", isColored(bmp, 30, 30) && !isColored(bmp, 30, 762))
        }
    }

    @Test fun stampPathUsesTopLeftOrigin() {
        openPdf(file).use { r ->
            val path = Path().apply {
                moveTo(10f, 10f); lineTo(90f, 10f); lineTo(90f, 90f); lineTo(10f, 90f); close()
            }
            val obj = PdfPagePathObject(path).apply {
                renderMode = PdfPagePathObject.RENDER_MODE_FILL
                fillColor = Color.BLUE
            }
            val stamp = StampAnnotation(RectF(0f, 0f, 100f, 100f)).apply { addObject(obj) }
            val id = r.openPage(0).use { it.addPageAnnotation(stamp) }
            assertTrue("addPageAnnotation returned $id", id >= 0)
            val bmp = renderPage(r)
            assertTrue("stamp: ${describe(bmp)}", isColored(bmp, 30, 30) && !isColored(bmp, 30, 762))
        }
    }

    @Test fun annotationIdsAfterRemoval() {
        openPdf(file).use { r ->
            r.openPage(0).use { page ->
                val a = page.addPageAnnotation(HighlightAnnotation(listOf(RectF(0f, 0f, 10f, 10f))))
                val b = page.addPageAnnotation(HighlightAnnotation(listOf(RectF(20f, 0f, 30f, 10f))))
                page.removePageAnnotation(a)
                val ids = page.pageAnnotations.map { it.first }
                // Recorded so the app's undo logic can rely on it.
                assertTrue("ids before=[$a,$b] after removing $a: $ids", ids.size == 1)
            }
        }
    }

    @Test fun annotationsSurviveWrite() {
        val out = File.createTempFile("probe-out", ".pdf", context.cacheDir)
        try {
            openPdf(file).use { r ->
                r.openPage(0).use {
                    it.addPageAnnotation(
                        HighlightAnnotation(listOf(RectF(0f, 0f, 100f, 100f))).apply { color = Color.RED },
                    )
                }
                ParcelFileDescriptor.open(
                    out,
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE,
                ).use { r.write(it, false) }
            }
            openPdf(out).use { r ->
                val count = r.openPage(0).use { it.pageAnnotations.size }
                val bmp = renderPage(r)
                assertTrue("after write: annotations=$count, ${describe(bmp)}", count >= 1 && isColored(bmp, 30, 30))
            }
        } finally {
            out.delete()
        }
    }
}

// Outside the class: the test runner lists the class's functions, and that fails on
// phones without this PDF component if one of them mentions it.
private fun openPdf(file: File) =
    PdfRendererPreV(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))

private fun renderPage(renderer: PdfRendererPreV): Bitmap {
    val bmp = Bitmap.createBitmap(612, 792, Bitmap.Config.ARGB_8888)
    bmp.eraseColor(Color.WHITE)
    val params = RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY)
        .setRenderFlags(
            RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or RenderParams.FLAG_RENDER_STAMP_ANNOTATIONS,
        )
        .build()
    renderer.openPage(0).use { it.render(bmp, null, null, params) }
    return bmp
}
