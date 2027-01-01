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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeLogTest {
    private val log = ChangeLog()

    private fun mark(x: Float, color: Int = 1) =
        PageAnnotation(0, AnnotationKind.Highlight, listOf(PdfRect(x, 0f, x + 10f, 10f)), color)

    private fun add(a: PageAnnotation) = log.added(a, Recipe.Highlight(a.bounds, a.color))

    @Test fun undoneAdditionsLeaveNoTrace() {
        add(mark(1f))
        add(mark(2f))
        log.removed(0, mark(1f).key)
        assertEquals(listOf(mark(2f).key), log.all().map { it.current })
        assertTrue(log.all().none { it.recipe == Recipe.Highlight(mark(1f).bounds, 1) })
    }

    @Test fun removedOriginalsAreRemembered() {
        val removed = log.removed(0, mark(1f).key)
        assertEquals(mark(1f).key, log.all().single().original)
        assertNull(log.all().single().recipe)
        log.restored(removed)
        assertTrue(log.all().isEmpty())
    }

    @Test fun recoloringAnOriginalThenRemovingItStillTargetsTheOriginal() {
        val red = mark(1f, color = 2)
        log.recolored(0, mark(1f).key, red)
        assertEquals(Change(0, mark(1f).key, red.key, Recipe.Highlight(red.bounds, 2)), log.all().single())
        val removed = log.removed(0, red.key)
        assertEquals(Change(0, mark(1f).key, null, null), log.all().single())
        log.restored(removed)
        assertEquals(red.key, log.all().single().current)
        // Back to the first color: nothing has changed any more.
        log.recolored(0, red.key, mark(1f))
        assertTrue(log.all().isEmpty())
    }

    @Test fun recoloringAnAdditionKeepsOneEntry() {
        add(mark(1f))
        log.recolored(0, mark(1f).key, mark(1f, color = 3))
        assertEquals(Recipe.Highlight(mark(1f).bounds, 3), log.all().single().recipe)
        assertNull(log.all().single().original)
    }

    @Test fun pagesDoNotMix() {
        add(mark(1f))
        log.removed(5, mark(1f).key)
        assertEquals(2, log.all().size)
    }
}
