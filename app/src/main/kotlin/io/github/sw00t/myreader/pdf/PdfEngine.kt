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

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.RenderParams
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import java.io.IOException

/**
 * What can be done with PDFs on this phone. Android's PDF component is updated
 * through Google Play system updates, so this depends on more than the Android
 * version. [extension] is the "S" extension version those updates raise.
 */
data class PdfFeatures(private val extension: Int) {
    /** Search, links, text selection and password-protected files. */
    val text: Boolean get() = extension >= 13

    /** Highlights, drawing and saving a copy. */
    val annotations: Boolean get() = extension >= 18

    /**
     * False if parts of a page can be missing: drawings, stamps and text boxes,
     * and without [text] also highlights, notes and filled-in form fields.
     */
    val everythingShown: Boolean get() = annotations

    /** Choosing how filled-in forms are drawn. */
    val formContent: Boolean get() = extension >= 19

    companion object {
        val ofThisPhone: PdfFeatures by lazy {
            PdfFeatures(SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S))
        }
    }
}

/** An open PDF file in one of Android's two PDF components. Not thread-safe. */
internal sealed interface PdfEngine : AutoCloseable {
    val pageCount: Int
    fun pageSize(index: Int): PageSize
    fun render(index: Int, bitmap: Bitmap)
}

/**
 * The updatable component. Android names it "PreV" (before Android 15), but it
 * is present on newer versions too, so every up to date phone uses this one.
 */
// Only created when PdfFeatures says the component is there.
@SuppressLint("NewApi")
internal class ModernPdfEngine(
    private val fd: ParcelFileDescriptor,
    password: String?,
    features: PdfFeatures,
) : PdfEngine {
    private val renderer =
        if (password == null) PdfRendererPreV(fd) else PdfRendererPreV(fd, LoadParams.Builder().setPassword(password).build())

    private val params: RenderParams = RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).run {
        var flags = RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS
        if (features.annotations) {
            flags = flags or RenderParams.FLAG_RENDER_STAMP_ANNOTATIONS or RenderParams.FLAG_RENDER_FREETEXT_ANNOTATIONS
        }
        setRenderFlags(flags)
        if (features.formContent) setRenderFormContentMode(RenderParams.RENDER_FORM_CONTENT_ENABLED)
        build()
    }

    override val pageCount: Int get() = renderer.pageCount

    override fun pageSize(index: Int) = onPage(index) { PageSize.sanitized(it.width, it.height) }

    override fun render(index: Int, bitmap: Bitmap) = onPage(index) { it.render(bitmap, null, null, params) }

    inline fun <T> onPage(index: Int, block: (PdfRendererPreV.Page) -> T): T = renderer.openPage(index).use(block)

    fun write(target: ParcelFileDescriptor) = renderer.write(target, false)

    override fun close() {
        renderer.close()
        closeQuietly(fd)
    }
}

/**
 * The component every Android version has. It can only show pages,
 * without annotations or filled-in form fields.
 */
internal class BasicPdfEngine(private val fd: ParcelFileDescriptor) : PdfEngine {
    private val renderer = PdfRenderer(fd)

    override val pageCount: Int get() = renderer.pageCount

    override fun pageSize(index: Int) =
        renderer.openPage(index).use { PageSize.sanitized(it.width, it.height) }

    override fun render(index: Int, bitmap: Bitmap) =
        renderer.openPage(index).use { it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }

    override fun close() {
        renderer.close()
        closeQuietly(fd)
    }
}

internal fun closeQuietly(fd: ParcelFileDescriptor) {
    try {
        fd.close()
    } catch (_: IOException) {
        // Already closed by the renderer.
    }
}
