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

import io.github.sw00t.myreader.pdf.PdfRect
import io.github.sw00t.myreader.pdf.SearchMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultsTest {

    private fun match(page: Int) = SearchMatch(page, listOf(PdfRect(0f, 0f, 1f, 1f)))

    private val three = listOf(match(0), match(2), match(5))

    @Test fun emptyResultsDoNotMove() {
        val empty = SearchResults()
        assertSame(empty, empty.next())
        assertSame(empty, empty.previous())
        assertNull(empty.currentMatch)
    }

    @Test fun navigationWrapsAround() {
        val r = SearchResults.completed("q", three, fromPage = 0)
        assertEquals(0, r.current)
        assertEquals(1, r.next().current)
        assertEquals(0, r.next().next().next().current)
        assertEquals(2, r.previous().current)
    }

    @Test fun completedStartsNearReader() {
        assertEquals(1, SearchResults.completed("q", three, fromPage = 1).current)
        assertEquals(2, SearchResults.completed("q", three, fromPage = 5).current)
        // Past the last match: wrap to the first one.
        assertEquals(0, SearchResults.completed("q", three, fromPage = 9).current)
        assertEquals(-1, SearchResults.completed("q", emptyList(), fromPage = 0).current)
    }

    @Test fun truncationFlagFollowsLimit() {
        assertFalse(SearchResults.completed("q", three, 0).truncated)
        val many = List(SearchResults.MAX_MATCHES) { match(0) }
        assertTrue(SearchResults.completed("q", many, 0).truncated)
    }

    @Test fun onPageFiltersMatches() {
        val r = SearchResults.completed("q", three + match(2), 0)
        assertEquals(2, r.onPage(2).size)
        assertTrue(r.onPage(3).isEmpty())
    }
}
