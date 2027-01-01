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
import io.github.sw00t.myreader.pdf.PageAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoStackTest {

    private fun added(i: Int) = Edit.Added(PageAnnotation(i, AnnotationKind.Highlight, emptyList(), 0))

    @Test
    fun popsInReverseOrder() {
        val stack = UndoStack()
        stack.push(added(1))
        stack.push(added(2))
        assertEquals(added(2), stack.pop())
        assertEquals(added(1), stack.pop())
        assertNull(stack.pop())
    }

    @Test
    fun dropsOldestBeyondLimit() {
        val stack = UndoStack(limit = 3)
        (1..5).forEach { stack.push(added(it)) }
        assertEquals(3, stack.size)
        assertEquals(added(5), stack.pop())
        assertEquals(added(4), stack.pop())
        assertEquals(added(3), stack.pop())
        assertNull(stack.pop())
    }
}
