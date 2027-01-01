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

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** On-screen size of one page, in pixels. */
data class PageBox(val width: Int, val height: Int)

/** Pure zoom and render-size arithmetic, kept free of Android types for unit tests. */
object ZoomMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 5f
    const val DOUBLE_TAP_ZOOM = 2.5f

    /** Never allocate a single page bitmap above this many pixels (about 64 MB). */
    const val MAX_BITMAP_PIXELS = io.github.sw00t.myreader.pdf.PdfDoc.MAX_BITMAP_PIXELS

    /**
     * Compose layout constraints can hold a fixed width up to 8190 px together
     * with a fixed height up to 262142 px (8191 already needs a wider slot that
     * leaves less room for height). Staying inside both keeps measurement valid
     * for any page shape, including hostile ones. Verified against the real
     * Constraints implementation in ZoomMathTest.
     */
    const val MAX_CONTENT_WIDTH_PX = 8_190
    const val MAX_PAGE_HEIGHT_PX = 262_142

    /** Render widths snap to this step so tiny zoom changes reuse the last render. */
    const val WIDTH_BUCKET_PX = 256

    /** Highest zoom that keeps the content within [MAX_CONTENT_WIDTH_PX]. */
    fun maxZoomFor(viewportWidthPx: Int): Float {
        if (viewportWidthPx <= 0) return MIN_ZOOM
        return (MAX_CONTENT_WIDTH_PX.toFloat() / viewportWidthPx).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /** Width of the zoomed column. Never narrower than the viewport, never past the limit unless the viewport is. */
    fun contentWidth(viewportWidthPx: Int, zoom: Float): Int =
        (viewportWidthPx * zoom).roundToInt()
            .coerceAtMost(maxOf(viewportWidthPx, MAX_CONTENT_WIDTH_PX))
            .coerceAtLeast(1)

    /**
     * Size of a page shown in a column [columnWidthPx] wide. Normally the page
     * fills the column. A page so tall that it would exceed
     * [MAX_PAGE_HEIGHT_PX] is shown narrower instead, keeping its shape.
     */
    fun pageBox(columnWidthPx: Int, aspect: Float): PageBox {
        val safeAspect = if (aspect.isFinite() && aspect > 0f) aspect else 1f
        val width = columnWidthPx.coerceIn(1, MAX_CONTENT_WIDTH_PX)
        val height = width.toDouble() * safeAspect
        if (height <= MAX_PAGE_HEIGHT_PX) return PageBox(width, height.roundToInt().coerceAtLeast(1))
        val narrowed = floor(MAX_PAGE_HEIGHT_PX / safeAspect.toDouble()).toInt().coerceIn(1, width)
        return PageBox(narrowed, MAX_PAGE_HEIGHT_PX)
    }

    /**
     * Scroll offset for [androidx.compose.foundation.lazy.LazyListState.scrollToItem]
     * that puts the point [fraction] of the way down an item of [newItemHeightPx]
     * at viewport y [focusY]. Negative means "scroll further up than the item top".
     */
    fun anchoredItemOffset(beforePaddingPx: Int, fraction: Float, newItemHeightPx: Int, focusY: Float): Float =
        beforePaddingPx + fraction * newItemHeightPx - focusY

    /** Zoom level after a double tap: in from 1x, otherwise back out to 1x. */
    fun doubleTapTarget(current: Float): Float =
        if (current < (MIN_ZOOM + DOUBLE_TAP_ZOOM) / 2f) DOUBLE_TAP_ZOOM else MIN_ZOOM

    /**
     * Bitmap width to render a page shown [displayWidthPx] wide with the given
     * height/width [aspect]. Rounded up to a bucket, then capped so the bitmap
     * stays under [MAX_BITMAP_PIXELS]. At high zoom the cap is reached quickly
     * (an A4 page at 5x on a 1440 px wide phone is upscaled about 2x), so text
     * looks soft. Tiled rendering of only the visible area is on the roadmap.
     */
    fun renderWidth(displayWidthPx: Int, aspect: Float): Int {
        if (displayWidthPx <= 0) return 1
        val safeAspect = if (aspect.isFinite() && aspect > 0f) aspect else 1f
        val bucketed = ((displayWidthPx + WIDTH_BUCKET_PX - 1) / WIDTH_BUCKET_PX) * WIDTH_BUCKET_PX
        val capByPixels = floor(sqrt(MAX_BITMAP_PIXELS / safeAspect.toDouble())).toInt()
        return bucketed.coerceAtMost(capByPixels).coerceAtLeast(1)
    }

    /**
     * New scroll position along one axis so that the point under [focusPx]
     * (measured from the viewport edge) stays put when content scales by [ratio].
     */
    fun anchoredScroll(scrollPx: Float, focusPx: Float, ratio: Float): Float =
        (scrollPx + focusPx) * ratio - focusPx

}
