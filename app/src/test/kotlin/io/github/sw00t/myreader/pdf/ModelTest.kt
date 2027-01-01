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

import io.github.sw00t.myreader.IncomingIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {

    @Test fun pageSizeFallsBackOnNonsense() {
        assertEquals(PageSize.FALLBACK, PageSize.sanitized(0, 100))
        assertEquals(PageSize.FALLBACK, PageSize.sanitized(100, -1))
        assertEquals(PageSize(10, 20), PageSize.sanitized(10, 20))
        assertEquals(2f, PageSize(10, 20).aspect)
    }

    @Test fun rectContainsIsInclusive() {
        val r = PdfRect(10f, 10f, 20f, 20f)
        assertTrue(r.contains(10f, 10f))
        assertTrue(r.contains(20f, 20f))
        assertFalse(r.contains(9.9f, 15f))
        assertFalse(r.contains(15f, 20.1f))
    }

    @Test fun onlyContentSchemeIsAccepted() {
        assertTrue(IncomingIntent.isAllowedScheme("content"))
        assertTrue(IncomingIntent.isAllowedScheme("CONTENT"))
        assertFalse(IncomingIntent.isAllowedScheme("file"))
        assertFalse(IncomingIntent.isAllowedScheme("https"))
        assertFalse(IncomingIntent.isAllowedScheme("http"))
        assertFalse(IncomingIntent.isAllowedScheme(""))
        assertFalse(IncomingIntent.isAllowedScheme(null))
    }
}
