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

/** An annotation the reader made, with everything needed to make it again. */
sealed interface Recipe {
    data class Highlight(val bounds: List<PdfRect>, val color: Int) : Recipe
    data class Ink(val stroke: InkStroke) : Recipe
}

/**
 * What became of one annotation. [original] is its key in the file as opened, or
 * null if the reader added it. [current] is its key now, or null if it was
 * removed. [recipe] makes it, or for an original gives its new color.
 */
data class Change(val pageIndex: Int, val original: AnnotationKey?, val current: AnnotationKey?, val recipe: Recipe?)

/** How [ChangeLog.remove] changed the log, so that it can be undone. */
data class RemovedChange(val before: Change?, val after: Change?)

/**
 * The net difference between the file as opened and what is on screen. Things
 * that were drawn and then undone or erased leave no entry, so a saved copy made
 * from this log cannot contain them, not even as hidden leftovers.
 */
class ChangeLog {
    private val changes = ArrayList<Change>()

    fun all(): List<Change> = changes.toList()

    fun added(annotation: PageAnnotation, recipe: Recipe) {
        changes += Change(annotation.pageIndex, original = null, current = annotation.key, recipe = recipe)
    }

    fun removed(pageIndex: Int, key: AnnotationKey): RemovedChange {
        val before = take(pageIndex, key)
        val original = if (before == null) key else before.original
        val after = original?.let { Change(pageIndex, it, current = null, recipe = null) }
        after?.let { changes += it }
        return RemovedChange(before, after)
    }

    fun restored(removed: RemovedChange) {
        removed.after?.let { changes.remove(it) }
        removed.before?.let { changes += it }
    }

    fun recolored(pageIndex: Int, key: AnnotationKey, new: PageAnnotation) {
        val before = take(pageIndex, key)
        val original = if (before == null) key else before.original
        if (original == new.key) return
        changes += Change(pageIndex, original, new.key, Recipe.Highlight(new.bounds, new.color))
    }

    private fun take(pageIndex: Int, key: AnnotationKey): Change? {
        val index = changes.indexOfLast { it.pageIndex == pageIndex && it.current == key }
        return if (index < 0) null else changes.removeAt(index)
    }
}
