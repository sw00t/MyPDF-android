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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationsTest {

    private fun p(x: Float, y: Float) = PdfPoint(x, y)

    @Test
    fun highlightHitIncludesSlop() {
        val a = PageAnnotation(0, AnnotationKind.Highlight, listOf(PdfRect(10f, 10f, 50f, 20f)), 0)
        assertTrue(a.hit(30f, 15f, 0f))
        assertTrue(a.hit(52f, 15f, 3f))
        assertFalse(a.hit(52f, 15f, 1f))
    }

    @Test
    fun inkHitFollowsTheLineNotItsBox() {
        // A diagonal line: the box corner is far from the line itself.
        val line = listOf(p(0f, 0f), p(100f, 100f))
        val a = PageAnnotation(0, AnnotationKind.Ink, listOf(PdfRect(0f, 0f, 100f, 100f)), 0, listOf(line))
        assertTrue(a.hit(50f, 52f, 3f))
        assertFalse(a.hit(95f, 5f, 3f))
    }

    @Test
    fun inkWithoutPolylinesFallsBackToBounds() {
        val a = PageAnnotation(0, AnnotationKind.Ink, listOf(PdfRect(0f, 0f, 10f, 10f)), 0)
        assertTrue(a.hit(5f, 5f, 0f))
        assertFalse(a.hit(15f, 5f, 0f))
    }

    @Test
    fun distanceToSegmentClampsToEndpoints() {
        assertEquals(5f, distanceToSegment(3f, 4f, p(0f, 0f), p(0f, 0f)), 1e-4f)
        assertEquals(2f, distanceToSegment(5f, 2f, p(0f, 0f), p(10f, 0f)), 1e-4f)
        assertEquals(5f, distanceToSegment(13f, 4f, p(0f, 0f), p(10f, 0f)), 1e-4f)
    }

    @Test
    fun simplifyKeepsEndsAndDropsClosePoints() {
        val pts = listOf(p(0f, 0f), p(0.1f, 0f), p(0.2f, 0f), p(5f, 0f), p(5.1f, 0f))
        val out = simplifyStroke(pts, minDistance = 1f)
        assertEquals(listOf(p(0f, 0f), p(5f, 0f), p(5.1f, 0f)), out)
        assertEquals(listOf(p(1f, 1f)), simplifyStroke(listOf(p(1f, 1f)), 1f))
    }

    @Test
    fun keyToleratesTinyDriftButNotColorChangeOfHighlights() {
        val r = listOf(PdfRect(10f, 10f, 50f, 20f))
        val drift = listOf(PdfRect(10.1f, 9.9f, 50.1f, 20.1f))
        assertEquals(AnnotationKey.of(AnnotationKind.Highlight, r, 1), AnnotationKey.of(AnnotationKind.Highlight, drift, 1))
        assertNotEquals(AnnotationKey.of(AnnotationKind.Highlight, r, 1), AnnotationKey.of(AnnotationKind.Highlight, r, 2))
        // Ink color is not part of the key: the platform may report stamp colors differently.
        assertEquals(AnnotationKey.of(AnnotationKind.Ink, r, 1), AnnotationKey.of(AnnotationKind.Ink, r, 2))
    }

    @Test
    fun strokeBoundsIncludeHalfTheWidth() {
        val b = InkStroke(listOf(p(10f, 20f), p(30f, 40f)), 0, widthPt = 4f).bounds()
        assertEquals(PdfRect(7f, 17f, 33f, 43f), b)
    }
}
