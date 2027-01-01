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

import androidx.compose.ui.unit.Constraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomMathTest {

    @Test fun doubleTapTogglesBetweenFitAndZoomed() {
        assertEquals(ZoomMath.DOUBLE_TAP_ZOOM, ZoomMath.doubleTapTarget(1f))
        assertEquals(1f, ZoomMath.doubleTapTarget(ZoomMath.DOUBLE_TAP_ZOOM))
        assertEquals(1f, ZoomMath.doubleTapTarget(5f))
    }

    @Test fun renderWidthRoundsUpToBucket() {
        assertEquals(1280, ZoomMath.renderWidth(1080, 1.4f))
        assertEquals(256, ZoomMath.renderWidth(1, 1.4f))
        assertEquals(1024, ZoomMath.renderWidth(1024, 1.4f))
    }

    @Test fun renderWidthRespectsPixelBudget() {
        val aspect = 792f / 612f
        val width = ZoomMath.renderWidth(7200, aspect)
        val pixels = width.toLong() * (width * aspect).toLong()
        assertTrue("$pixels pixels", pixels <= ZoomMath.MAX_BITMAP_PIXELS)
        assertTrue(width < 7200)
    }

    @Test fun renderWidthSurvivesBadInput() {
        assertEquals(1, ZoomMath.renderWidth(0, 1f))
        assertEquals(1, ZoomMath.renderWidth(-5, 1f))
        assertTrue(ZoomMath.renderWidth(1000, Float.NaN) >= 1)
        assertTrue(ZoomMath.renderWidth(1000, 0f) >= 1)
        // An absurdly tall page still yields at least one pixel.
        assertTrue(ZoomMath.renderWidth(1000, 1e12f) >= 1)
    }

    @Test fun anchoredScrollKeepsFocusPointFixed() {
        // Point under the finger is at content x = 300 + 200 = 500. After 2x it
        // is at 1000, so scroll must be 800 for it to stay under the finger.
        assertEquals(800f, ZoomMath.anchoredScroll(300f, 200f, 2f))
        assertEquals(300f, ZoomMath.anchoredScroll(300f, 200f, 1f))
    }

    @Test fun normalPageFillsColumn() {
        assertEquals(PageBox(1000, 1294), ZoomMath.pageBox(1000, 1.2941f))
        assertEquals(PageBox(1, 1), ZoomMath.pageBox(1, 0.0001f))
    }

    @Test fun hostileTallPageIsNarrowedNotCrashed() {
        // 100 x 14400 pt page at 2.5x on a 1080 px phone: would be 388,800 px tall.
        val box = ZoomMath.pageBox(2700, 144f)
        assertEquals(ZoomMath.MAX_PAGE_HEIGHT_PX, box.height)
        assertTrue(box.width in 1..2700)
        // Absurd aspect still gives a valid box.
        val absurd = ZoomMath.pageBox(8190, 1e9f)
        assertEquals(1, absurd.width)
    }

    @Test fun everyPageBoxFitsComposeConstraints() {
        for (w in listOf(1, 360, 1080, 4000, 8190, 8191, 20_000)) {
            for (aspect in listOf(0.001f, 0.5f, 1.4f, 50f, 144f, 1e6f, Float.NaN, -1f)) {
                val box = ZoomMath.pageBox(w, aspect)
                assertTrue("$w $aspect -> $box", box.width in 1..ZoomMath.MAX_CONTENT_WIDTH_PX)
                assertTrue("$w $aspect -> $box", box.height in 1..ZoomMath.MAX_PAGE_HEIGHT_PX)
            }
        }
    }

    /** Uses Compose's own Constraints, which throws for sizes it cannot hold. */
    @Test fun pageBoxesAreAcceptedByRealComposeConstraints() {
        val widths = listOf(
            1, 1080, 1639, 2340, 2560, 8189, 8190, 8191, 20_000,
            ZoomMath.contentWidth(2340, ZoomMath.maxZoomFor(2340)),
            ZoomMath.contentWidth(1640, ZoomMath.maxZoomFor(1640)),
        )
        val aspects = listOf(0.001f, 1f, 1.4f, 8.1f, 10f, 31f, 32.5f, 144f, 1e6f, Float.NaN)
        for (w in widths) {
            for (aspect in aspects) {
                val box = ZoomMath.pageBox(w, aspect)
                Constraints.fixed(box.width, box.height)
            }
            // The column itself: zoomed width by a tall viewport.
            Constraints.fixed(ZoomMath.contentWidth(w, 1f).coerceAtMost(ZoomMath.MAX_CONTENT_WIDTH_PX), 4000)
        }
    }

    @Test fun maxZoomKeepsContentWithinLimit() {
        assertEquals(5f, ZoomMath.maxZoomFor(1080))
        val tablet = ZoomMath.maxZoomFor(2560)
        assertTrue(tablet < 5f)
        assertTrue(ZoomMath.contentWidth(2560, tablet) <= ZoomMath.MAX_CONTENT_WIDTH_PX)
        assertEquals(1f, ZoomMath.maxZoomFor(0))
    }

    @Test fun contentWidthNeverBelowOnePixel() {
        assertEquals(1080, ZoomMath.contentWidth(1080, 1f))
        assertEquals(ZoomMath.MAX_CONTENT_WIDTH_PX, ZoomMath.contentWidth(4000, 5f))
        assertEquals(1, ZoomMath.contentWidth(0, 2f))
    }

    @Test fun anchoredItemOffsetKeepsPointUnderFinger() {
        // Item top lands at padding - offset; the point fraction*height below it
        // must end up at focusY.
        val padding = 20
        val offset = ZoomMath.anchoredItemOffset(padding, 0.25f, 4000, 500f)
        assertEquals(500f, padding - offset + 0.25f * 4000, 0.001f)
    }
}
