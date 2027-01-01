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

import io.github.sw00t.myreader.pdf.SearchMatch

/** Immutable search state with wrap-around navigation. */
data class SearchResults(
    val query: String = "",
    val matches: List<SearchMatch> = emptyList(),
    val current: Int = -1,
    val searching: Boolean = false,
    val truncated: Boolean = false,
) {
    val currentMatch: SearchMatch? get() = matches.getOrNull(current)

    fun next(): SearchResults =
        if (matches.isEmpty()) this else copy(current = (current + 1).mod(matches.size))

    fun previous(): SearchResults =
        if (matches.isEmpty()) this else copy(current = (current - 1).mod(matches.size))

    /** Matches on [pageIndex], for drawing highlights. */
    fun onPage(pageIndex: Int): List<SearchMatch> = matches.filter { it.pageIndex == pageIndex }

    companion object {
        const val MAX_MATCHES = 5_000

        /**
         * Picks the first match at or after [fromPage] so a search starts near
         * where the reader is, wrapping to the start if needed.
         */
        fun completed(query: String, matches: List<SearchMatch>, fromPage: Int): SearchResults {
            val start = matches.indexOfFirst { it.pageIndex >= fromPage }
                .let { if (it < 0 && matches.isNotEmpty()) 0 else it }
            return SearchResults(
                query = query,
                matches = matches,
                current = start,
                searching = false,
                truncated = matches.size >= MAX_MATCHES,
            )
        }
    }
}
