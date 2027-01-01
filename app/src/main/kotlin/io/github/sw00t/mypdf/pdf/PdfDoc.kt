/*
 * MyPDF, a private PDF viewer for Android.
 * Copyright (C) 2026 MyPDF contributors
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
package io.github.sw00t.mypdf.pdf

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.component.HighlightAnnotation
import android.graphics.pdf.component.PdfAnnotation
import android.graphics.pdf.component.PdfPagePathObject
import android.graphics.pdf.component.StampAnnotation
import android.graphics.pdf.models.selection.SelectionBoundary
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.RenderParams
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * An open PDF. Thread-safe: every call into [PdfRenderer], which is not
 * thread-safe and allows only one open page at a time, is funnelled through a
 * private single-thread dispatcher.
 */
class PdfDoc private constructor(
    private val renderer: PdfRenderer,
    /** Own handle on the file as opened, to build a saved copy from. */
    private val source: ParcelFileDescriptor,
    /** Kept in memory while the document is open, because saving reopens [source]. */
    private val password: String?,
    private val executor: ExecutorService,
    private val dispatcher: CoroutineDispatcher,
    val pageSizes: List<PageSize>,
) {
    private val closed = AtomicBoolean(false)

    val pageCount: Int get() = pageSizes.size

    /**
     * Renders page [index] to a new bitmap [widthPx] wide. Height follows the
     * page aspect ratio. Annotations and form field appearances are drawn so
     * the page looks the way its author intended.
     */
    // Plain framework call on purpose: avoids a direct dependency on core-ktx.
    @SuppressLint("UseKtx")
    suspend fun render(index: Int, widthPx: Int): Bitmap = onPdfThread {
        renderer.openPage(index).use { page ->
            val size = pageSizes[index]
            val w = widthPx.coerceAtLeast(1)
            // Bound height as well as width so a pathological page cannot ask for
            // a huge allocation.
            val h = (w.toLong() * size.height / size.width)
                .coerceIn(1L, MAX_BITMAP_PIXELS / w)
                .toInt()
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            // PdfRenderer draws onto a transparent canvas; paper is white.
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, RENDER_PARAMS)
            bitmap
        }
    }

    /**
     * Finds [query] on every page. Stops early once [limit] hits are found.
     * Each page is a separate task on the renderer thread, so page renders the
     * reader triggers while a long search runs are not stuck behind it.
     */
    suspend fun search(query: String, limit: Int): List<SearchMatch> {
        val matches = ArrayList<SearchMatch>()
        for (i in 0 until pageCount) {
            coroutineContext.ensureActive()
            val hits = onPdfThread {
                renderer.openPage(i).use { page -> page.searchText(query).map { it.bounds.map(::toPdfRect) } }
            }
            for (bounds in hits) {
                matches += SearchMatch(i, bounds)
                if (matches.size >= limit) return matches
            }
        }
        return matches
    }

    /** Link areas on page [index]. Returns [PageLinks.EMPTY] if the page has none. */
    suspend fun links(index: Int): PageLinks = onPdfThread {
        renderer.openPage(index).use { page ->
            val goto = page.gotoLinks.mapNotNull { link ->
                val dest = link.destination
                if (dest.pageNumber !in 0 until pageCount) {
                    null
                } else {
                    GotoLink(link.bounds.map(::toPdfRect), dest.pageNumber)
                }
            }
            val external = page.linkContents.map { link ->
                ExternalLink(link.bounds.map(::toPdfRect), link.uri.toString())
            }
            PageLinks(goto, external)
        }
    }

    // ---- Text selection -------------------------------------------------

    /** Selects the word at [at], or returns null if there is no text there. */
    suspend fun selectWord(pageIndex: Int, at: PdfPoint): TextSelection? = selectRange(pageIndex, at, at)

    /** Selects the text between two points on one page, or null if none. */
    suspend fun selectRange(pageIndex: Int, start: PdfPoint, end: PdfPoint): TextSelection? = onPdfThread {
        renderer.openPage(pageIndex).use { page ->
            val selection = page.selectContent(boundary(start), boundary(end)) ?: return@use null
            val contents = selection.selectedTextContents
            val text = contents.joinToString("") { it.text }
            if (text.isBlank()) {
                null
            } else {
                TextSelection(pageIndex, start, end, text, contents.flatMap { it.bounds }.map(::fromPlatform))
            }
        }
    }

    // ---- Annotations ----------------------------------------------------

    private val _revisions = MutableStateFlow<Map<Int, Int>>(emptyMap())

    /** Bumped per page whenever its annotations change, so the page re-renders. */
    val revisions: StateFlow<Map<Int, Int>> = _revisions.asStateFlow()

    private val _edited = MutableStateFlow(false)

    /** True when there are annotation changes that have not been saved to a copy. */
    val edited: StateFlow<Boolean> = _edited.asStateFlow()

    /** Highlights and ink on page [pageIndex]. Other annotation types are ignored. */
    suspend fun annotations(pageIndex: Int): List<PageAnnotation> = onPdfThread {
        renderer.openPage(pageIndex).use { page ->
            page.pageAnnotations.mapNotNull { describe(pageIndex, it.second) }
        }
    }

    private val changes = ChangeLog()

    suspend fun addHighlight(pageIndex: Int, bounds: List<PdfRect>, color: Int): PageAnnotation? =
        add(pageIndex, Recipe.Highlight(bounds, color))

    suspend fun addInk(pageIndex: Int, stroke: InkStroke): PageAnnotation? = add(pageIndex, Recipe.Ink(stroke))

    private suspend fun add(pageIndex: Int, recipe: Recipe): PageAnnotation? = mutate(pageIndex) { page ->
        place(pageIndex, page, make(recipe))?.also { changes.added(it, recipe) }
    }

    /**
     * Adds [annotation] and describes it the way Android reports it from now on.
     * Its edges can differ a little from the ones asked for, and annotations are
     * found again by their edges.
     */
    private fun place(pageIndex: Int, page: PdfRenderer.Page, annotation: PdfAnnotation): PageAnnotation? {
        if (page.addPageAnnotation(annotation) < 0) return null
        return page.pageAnnotations.lastOrNull()?.let { describe(pageIndex, it.second) }
    }

    private fun make(recipe: Recipe): PdfAnnotation = when (recipe) {
        is Recipe.Highlight -> HighlightAnnotation(recipe.bounds.map(::toPlatform)).apply { color = recipe.color }
        is Recipe.Ink -> {
            val stroke = recipe.stroke
            val path = PdfPagePathObject(strokePath(stroke.points)).apply {
                renderMode = PdfPagePathObject.RENDER_MODE_STROKE
                strokeColor = stroke.color
                strokeWidth = stroke.widthPt
            }
            StampAnnotation(toPlatform(stroke.bounds())).apply { addObject(path) }
        }
    }

    /** Removes the annotation matching [key]. Returns what is needed to put it back. */
    suspend fun remove(pageIndex: Int, key: AnnotationKey): RemovedAnnotation? = mutate(pageIndex) { page ->
        val match = page.pageAnnotations.lastOrNull { describe(pageIndex, it.second)?.key == key }
            ?: return@mutate null
        page.removePageAnnotation(match.first)
        RemovedAnnotation(describe(pageIndex, match.second)!!, match.second, changes.removed(pageIndex, key))
    }

    /** Puts back an annotation removed with [remove]. */
    suspend fun restore(removed: RemovedAnnotation): PageAnnotation? = mutate(removed.annotation.pageIndex) { page ->
        // Make the reader's own annotations afresh, so they come back exactly as before.
        val own = removed.change.before?.takeIf { it.original == null }?.recipe
        place(removed.annotation.pageIndex, page, own?.let(::make) ?: removed.platform)
            ?.also { changes.restored(removed.change) }
    }

    /** Changes the color of the highlight matching [key]. */
    suspend fun recolorHighlight(pageIndex: Int, key: AnnotationKey, color: Int): PageAnnotation? =
        mutate(pageIndex) { page ->
            val match = page.pageAnnotations.lastOrNull { describe(pageIndex, it.second)?.key == key }
                ?: return@mutate null
            val highlight = match.second as? HighlightAnnotation ?: return@mutate null
            highlight.color = color
            if (!page.updatePageAnnotation(match.first, highlight)) return@mutate null
            val updated = page.pageAnnotations.firstOrNull { it.first == match.first }?.second ?: highlight
            describe(pageIndex, updated)?.also { changes.recolored(pageIndex, key, it) }
        }

    /**
     * Writes a copy, including annotations, to [target].
     *
     * The renderer's own document still holds everything that was ever drawn on
     * it, even after undo. So the copy is built from the file as opened, with only
     * the annotations that are left. It is finished in memory before [target] is
     * touched.
     *
     * @throws SaveOverOriginalException if [target] is the open file itself.
     */
    suspend fun saveCopy(resolver: ContentResolver, target: Uri) {
        onPdfThread {
            if (PdfSource.hasSameContent(resolver, target, source)) throw SaveOverOriginalException()
            PdfSource.inMemory().use { copy ->
                createRenderer(source.dup(), password).use { fresh ->
                    changes.all().groupBy { it.pageIndex }.forEach { (pageIndex, list) ->
                        fresh.openPage(pageIndex).use { page -> list.forEach { apply(it, page) } }
                    }
                    copy.dup().use { fresh.write(it, false) }
                }
                PdfSource.write(copy, resolver, target)
            }
            _edited.value = false
        }
    }

    private fun apply(change: Change, page: PdfRenderer.Page) {
        val done = if (change.original == null) {
            change.recipe == null || page.addPageAnnotation(make(change.recipe)) >= 0
        } else {
            val match = page.pageAnnotations.lastOrNull { describe(change.pageIndex, it.second)?.key == change.original }
            val highlight = match?.second as? HighlightAnnotation
            when {
                match == null -> false
                change.recipe == null -> {
                    page.removePageAnnotation(match.first)
                    true
                }
                highlight != null && change.recipe is Recipe.Highlight -> {
                    highlight.color = change.recipe.color
                    page.updatePageAnnotation(match.first, highlight)
                }
                else -> false
            }
        }
        // Better no copy than one that silently lacks something.
        if (!done) throw IOException("Could not apply an annotation")
    }

    private suspend fun <T : Any> mutate(pageIndex: Int, block: (PdfRenderer.Page) -> T?): T? = onPdfThread {
        val result = renderer.openPage(pageIndex).use(block)
        if (result != null) {
            _revisions.update { it + (pageIndex to ((it[pageIndex] ?: 0) + 1)) }
            _edited.value = true
        }
        result
    }

    private fun describe(pageIndex: Int, annotation: PdfAnnotation): PageAnnotation? = when (annotation) {
        is HighlightAnnotation -> PageAnnotation(
            pageIndex,
            AnnotationKind.Highlight,
            annotation.boundsList.map(::fromPlatform),
            annotation.color,
        )
        is StampAnnotation -> PageAnnotation(
            pageIndex,
            AnnotationKind.Ink,
            listOf(fromPlatform(annotation.bounds)),
            annotation.objects.filterIsInstance<PdfPagePathObject>().firstOrNull()?.strokeColor ?: 0,
            polylines = annotation.objects.filterIsInstance<PdfPagePathObject>().flatMap { samplePath(it.toPath()) },
        )
        else -> null
    }

    /** Releases the renderer and the file descriptor. Safe to call twice. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Queued after any in-flight work, on the same thread that owns the renderer.
        executor.execute {
            renderer.close()
            closeQuietly(source)
        }
        executor.shutdown()
    }

    private suspend fun <T> onPdfThread(block: suspend () -> T): T {
        if (closed.get()) throw CancellationException("Document closed")
        return withContext(dispatcher) {
            if (closed.get()) throw CancellationException("Document closed")
            block()
        }
    }

    companion object {
        /** Hard ceiling for a single page bitmap, in pixels (about 64 MB). */
        const val MAX_BITMAP_PIXELS = 16_000_000L

        private val RENDER_PARAMS: RenderParams =
            RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY)
                .setRenderFlags(
                    RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or
                        RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS or
                        RenderParams.FLAG_RENDER_STAMP_ANNOTATIONS or
                        RenderParams.FLAG_RENDER_FREETEXT_ANNOTATIONS,
                )
                .setRenderFormContentMode(RenderParams.RENDER_FORM_CONTENT_ENABLED)
                .build()

        /**
         * Opens [uri] read-only. [password] stays in memory until the document is
         * closed and is never written anywhere.
         *
         * @throws PasswordRequiredException if the file is encrypted and the
         *   password is missing or wrong.
         * @throws InvalidPdfException if the bytes are not a readable PDF.
         * @throws IOException or [SecurityException] if the file cannot be read.
         *
         * Callers that may be cancelled should wrap this in
         * `withContext(NonCancellable)` so a document that finishes opening is
         * always handed back to them, and close it if it is no longer wanted.
         * [isCancelled] lets such a caller still stop the expensive parts (stream
         * copy, page scan) early; everything opened so far is closed.
         */
        suspend fun open(
            resolver: ContentResolver,
            uri: Uri,
            password: String?,
            isCancelled: () -> Boolean = { false },
        ): PdfDoc {
            val executor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "mypdf-renderer").apply { isDaemon = true }
            }
            val dispatcher = executor.asCoroutineDispatcher()
            try {
                return withContext(dispatcher) {
                    val fd = PdfSource.open(resolver, uri, isCancelled)
                    val source = try {
                        fd.dup()
                    } catch (e: IOException) {
                        closeQuietly(fd)
                        throw e
                    }
                    val renderer = try {
                        createRenderer(fd, password)
                    } catch (t: Throwable) {
                        closeQuietly(source)
                        throw t
                    }
                    try {
                        val sizes = List(renderer.pageCount) { i ->
                            if (isCancelled()) throw CancellationException("Open cancelled")
                            renderer.openPage(i).use { PageSize.sanitized(it.width, it.height) }
                        }
                        PdfDoc(renderer, source, password, executor, dispatcher, sizes)
                    } catch (t: Throwable) {
                        renderer.close()
                        closeQuietly(source)
                        if (t is RuntimeException && t !is CancellationException) throw InvalidPdfException(t)
                        throw t
                    }
                }
            } catch (t: Throwable) {
                executor.shutdown()
                throw t
            }
        }

        /** Takes ownership of [fd]: it is closed with the renderer or on failure. */
        private fun createRenderer(fd: ParcelFileDescriptor, password: String?): PdfRenderer {
            try {
                val renderer = if (password == null) {
                    PdfRenderer(fd)
                } else {
                    PdfRenderer(fd, LoadParams.Builder().setPassword(password).build())
                }
                if (renderer.pageCount <= 0) {
                    renderer.close()
                    throw InvalidPdfException()
                }
                return renderer
            } catch (e: SecurityException) {
                closeQuietly(fd)
                throw PasswordRequiredException(e)
            } catch (e: InvalidPdfException) {
                throw e
            } catch (e: IOException) {
                closeQuietly(fd)
                throw InvalidPdfException(e)
            } catch (e: RuntimeException) {
                // Malformed input can surface as IllegalArgumentException,
                // IllegalStateException or others from the native layer.
                closeQuietly(fd)
                throw InvalidPdfException(e)
            }
        }

        private fun closeQuietly(fd: ParcelFileDescriptor) {
            try {
                fd.close()
            } catch (_: IOException) {
                // Already closed by the renderer.
            }
        }

        private fun toPdfRect(r: RectF) = PdfRect(r.left, r.top, r.right, r.bottom)

        // Coordinate conversion between MyPDF (points, origin top-left) and the
        // platform annotation APIs. Kept in one place; the convention is pinned
        // by PlatformAnnotationBehaviorTest on a real Android 17 system.
        private fun toPlatform(r: PdfRect) = RectF(r.left, r.top, r.right, r.bottom)

        private fun fromPlatform(r: RectF) = PdfRect(r.left, r.top, r.right, r.bottom)

        private fun boundary(p: PdfPoint) = SelectionBoundary(Point(p.x.roundToInt(), p.y.roundToInt()))

        /** Smooth path through the points using quadratic curves between midpoints. */
        private fun strokePath(points: List<PdfPoint>): Path = Path().apply {
            val first = points.first()
            moveTo(first.x, first.y)
            if (points.size == 1) {
                // A tap leaves a dot.
                lineTo(first.x + 0.1f, first.y + 0.1f)
                return@apply
            }
            for (i in 1 until points.size - 1) {
                val p = points[i]
                val next = points[i + 1]
                quadTo(p.x, p.y, (p.x + next.x) / 2f, (p.y + next.y) / 2f)
            }
            val last = points.last()
            lineTo(last.x, last.y)
        }

        /** Samples every contour of [path] about every 2 points, for hit testing. */
        private fun samplePath(path: Path): List<List<PdfPoint>> {
            val lines = ArrayList<List<PdfPoint>>()
            val measure = PathMeasure(path, false)
            val pos = FloatArray(2)
            do {
                val length = measure.length
                if (length <= 0f) continue
                val steps = (length / 2f).toInt().coerceIn(1, 2_000)
                lines += List(steps + 1) { i ->
                    measure.getPosTan(length * i / steps, pos, null)
                    PdfPoint(pos[0], pos[1])
                }
            } while (measure.nextContour())
            return lines
        }
    }
}
