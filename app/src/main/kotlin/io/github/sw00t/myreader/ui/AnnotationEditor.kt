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
package io.github.sw00t.myreader.ui

import io.github.sw00t.myreader.pdf.AnnotationKind
import io.github.sw00t.myreader.pdf.InkStroke
import io.github.sw00t.myreader.pdf.PageAnnotation
import io.github.sw00t.myreader.pdf.PdfDoc
import io.github.sw00t.myreader.pdf.PdfPoint
import io.github.sw00t.myreader.pdf.RemovedAnnotation
import io.github.sw00t.myreader.pdf.TextSelection
import io.github.sw00t.myreader.pdf.simplifyStroke
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DrawMode { Pen, Eraser }

/** Current drawing tool. Width is in PDF points so lines scale with the page. */
data class DrawTool(val mode: DrawMode, val color: Int, val widthPt: Float)

/** One undoable change. */
sealed interface Edit {
    data class Added(val annotation: PageAnnotation) : Edit
    data class Removed(val removed: RemovedAnnotation) : Edit
    data class Recolored(val annotation: PageAnnotation, val previousColor: Int) : Edit
}

/** Bounded undo stack. Pure, so it can be unit tested. */
class UndoStack(private val limit: Int = 200) {
    private val edits = ArrayDeque<Edit>()
    val size: Int get() = edits.size
    fun push(edit: Edit) {
        edits.addLast(edit)
        while (edits.size > limit) edits.removeFirst()
    }
    fun pop(): Edit? = edits.removeLastOrNull()
}

/**
 * Text selection, highlighting, drawing and undo for one open document. Every
 * change happens in memory; nothing is written until the reader saves a copy.
 * Calls are serialized so that rapid taps cannot interleave edits.
 */
class AnnotationEditor(private val doc: PdfDoc, private val scope: CoroutineScope) {

    private val mutex = Mutex()
    private val undo = UndoStack()
    private var selectJob: Job? = null
    private val cache = HashMap<Int, Pair<Int, List<PageAnnotation>>>()

    private val _selection = MutableStateFlow<TextSelection?>(null)
    val selection: StateFlow<TextSelection?> = _selection.asStateFlow()

    private val _focused = MutableStateFlow<PageAnnotation?>(null)
    /** Highlight the reader tapped, offered for recoloring or removal. */
    val focused: StateFlow<PageAnnotation?> = _focused.asStateFlow()

    private val _tool = MutableStateFlow<DrawTool?>(null)
    /** Non-null while drawing mode is on. */
    val tool: StateFlow<DrawTool?> = _tool.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private var lastTool = DrawTool(DrawMode.Pen, Palette.INK.first(), Palette.WIDTHS[1])

    // ---- Selection ------------------------------------------------------

    fun selectWordAt(pageIndex: Int, at: PdfPoint) {
        _focused.value = null
        launchSelect { doc.selectWord(pageIndex, at) }
    }

    /** Moves one end of the current selection to [to]. */
    fun moveHandle(start: Boolean, to: PdfPoint) {
        val current = _selection.value ?: return
        val s = if (start) to else current.start
        val e = if (start) current.end else to
        launchSelect(keepOnEmpty = true) { doc.selectRange(current.pageIndex, s, e) }
    }

    fun clearSelection() {
        selectJob?.cancel()
        _selection.value = null
    }

    private fun launchSelect(keepOnEmpty: Boolean = false, block: suspend () -> TextSelection?) {
        selectJob?.cancel()
        selectJob = scope.launch {
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (result != null || !keepOnEmpty) _selection.value = result
        }
    }

    fun highlightSelection(color: Int) {
        val sel = _selection.value ?: return
        clearSelection()
        edit { doc.addHighlight(sel.pageIndex, sel.bounds, color)?.let(Edit::Added) }
    }

    // ---- Existing highlights ---------------------------------------------

    /**
     * Handles a plain tap on a page. Returns true if it was used (closing a
     * selection or focusing a highlight), false if the caller may ignore it.
     */
    suspend fun tap(pageIndex: Int, at: PdfPoint, slopPt: Float): Boolean {
        if (_selection.value != null) {
            clearSelection()
            return true
        }
        if (_focused.value != null) {
            _focused.value = null
            return true
        }
        val hit = annotationsOn(pageIndex).lastOrNull {
            it.kind == AnnotationKind.Highlight && it.hit(at.x, at.y, slopPt)
        }
        _focused.value = hit
        return hit != null
    }

    fun dismissFocused() {
        _focused.value = null
    }

    fun recolorFocused(color: Int) {
        val target = _focused.value ?: return
        _focused.value = null
        if (target.color == color) return
        edit {
            doc.recolorHighlight(target.pageIndex, target.key, color)?.let { Edit.Recolored(it, target.color) }
        }
    }

    fun removeFocused() {
        val target = _focused.value ?: return
        _focused.value = null
        edit { doc.remove(target.pageIndex, target.key)?.let(Edit::Removed) }
    }

    // ---- Drawing --------------------------------------------------------

    fun startDrawing() {
        clearSelection()
        _focused.value = null
        _tool.value = lastTool
    }

    fun stopDrawing() {
        _tool.value = null
    }

    fun setTool(tool: DrawTool) {
        lastTool = tool
        _tool.value = tool
    }

    fun finishStroke(pageIndex: Int, points: List<PdfPoint>) {
        val tool = _tool.value ?: return
        if (points.isEmpty() || tool.mode != DrawMode.Pen) return
        val stroke = InkStroke(simplifyStroke(points, minDistance = 0.75f), tool.color, tool.widthPt)
        edit { doc.addInk(pageIndex, stroke)?.let(Edit::Added) }
    }

    /** Eraser: removes the topmost line under [at]. */
    fun eraseAt(pageIndex: Int, at: PdfPoint, slopPt: Float) {
        edit {
            val hit = annotationsOn(pageIndex).lastOrNull {
                it.kind == AnnotationKind.Ink && it.hit(at.x, at.y, slopPt)
            } ?: return@edit null
            doc.remove(pageIndex, hit.key)?.let(Edit::Removed)
        }
    }

    // ---- Undo -----------------------------------------------------------

    fun undo() {
        scope.launch {
            mutex.withLock {
                val last = undo.pop() ?: return@withLock
                safely {
                    when (last) {
                        is Edit.Added -> doc.remove(last.annotation.pageIndex, last.annotation.key)
                        is Edit.Removed -> doc.restore(last.removed)
                        is Edit.Recolored -> doc.recolorHighlight(
                            last.annotation.pageIndex,
                            last.annotation.key,
                            last.previousColor,
                        )
                    }
                }
                _canUndo.value = undo.size > 0
            }
        }
    }

    // ---- Internals ------------------------------------------------------

    private fun edit(block: suspend () -> Edit?) {
        scope.launch {
            mutex.withLock {
                safely(block)?.let { undo.push(it) }
                _canUndo.value = undo.size > 0
            }
        }
    }

    private suspend fun <T> safely(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun annotationsOn(pageIndex: Int): List<PageAnnotation> {
        val revision = doc.revisions.value[pageIndex] ?: 0
        cache[pageIndex]?.let { (rev, list) -> if (rev == revision) return list }
        val list = safely { doc.annotations(pageIndex) }.orEmpty()
        cache[pageIndex] = revision to list
        return list
    }
}
