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

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A point in PDF page coordinates (points, origin top-left). */
data class PdfPoint(val x: Float, val y: Float)

/** Text the reader selected on one page. */
data class TextSelection(
    val pageIndex: Int,
    val start: PdfPoint,
    val end: PdfPoint,
    val text: String,
    val bounds: List<PdfRect>,
)

/** A freehand line drawn by the reader. Width is in PDF points. */
data class InkStroke(val points: List<PdfPoint>, val color: Int, val widthPt: Float) {
    /** Area the stroke covers, including half the line width on every side. */
    fun bounds(): PdfRect {
        val pad = widthPt / 2f + 1f
        return PdfRect(
            points.minOf { it.x } - pad,
            points.minOf { it.y } - pad,
            points.maxOf { it.x } + pad,
            points.maxOf { it.y } + pad,
        )
    }
}

enum class AnnotationKind { Highlight, Ink }

/**
 * An annotation as MyReader sees it, for hit testing and undo. [key] identifies
 * the annotation by content rather than by platform id, because platform ids
 * are not guaranteed to stay the same when other annotations are removed.
 */
data class PageAnnotation(
    val pageIndex: Int,
    val kind: AnnotationKind,
    val bounds: List<PdfRect>,
    val color: Int,
    /** For ink: the line(s) as sampled points, for precise hit testing. */
    val polylines: List<List<PdfPoint>> = emptyList(),
) {
    val key: AnnotationKey get() = AnnotationKey.of(kind, bounds, color)

    /** True if (x, y) is on this annotation, within [slop] points. */
    fun hit(x: Float, y: Float, slop: Float): Boolean = when (kind) {
        AnnotationKind.Highlight -> bounds.any {
            x in it.left - slop..it.right + slop && y in it.top - slop..it.bottom + slop
        }
        AnnotationKind.Ink -> if (polylines.all { it.size < 2 }) {
            bounds.any { it.contains(x, y) }
        } else {
            polylines.any { line -> line.zipWithNext().any { (a, b) -> distanceToSegment(x, y, a, b) <= slop } }
        }
    }
}

/** Content fingerprint of an annotation: kind, color and bounds rounded to half a point. */
data class AnnotationKey(val kind: AnnotationKind, val color: Int, val bounds: List<List<Int>>) {
    companion object {
        fun of(kind: AnnotationKind, bounds: List<PdfRect>, color: Int): AnnotationKey = AnnotationKey(
            kind,
            if (kind == AnnotationKind.Highlight) color else 0,
            bounds.map { r -> listOf(r.left, r.top, r.right, r.bottom).map { (it * 2).roundToInt() } },
        )
    }
}

internal fun distanceToSegment(px: Float, py: Float, a: PdfPoint, b: PdfPoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lengthSq = dx * dx + dy * dy
    if (lengthSq == 0f) return hypot(px - a.x, py - a.y)
    val t = (((px - a.x) * dx + (py - a.y) * dy) / lengthSq).coerceIn(0f, 1f)
    return hypot(px - (a.x + t * dx), py - (a.y + t * dy))
}

/**
 * Drops points closer than [minDistance] to the previous kept point, so a
 * stroke stays small without visibly changing shape. Keeps the last point.
 */
fun simplifyStroke(points: List<PdfPoint>, minDistance: Float): List<PdfPoint> {
    if (points.size <= 2) return points
    val out = ArrayList<PdfPoint>(points.size)
    out += points.first()
    for (i in 1 until points.size - 1) {
        val p = points[i]
        val last = out.last()
        if (abs(p.x - last.x) + abs(p.y - last.y) >= minDistance) out += p
    }
    out += points.last()
    return out
}

/** An annotation that was removed, with what is needed to put it back exactly. */
class RemovedAnnotation internal constructor(
    val annotation: PageAnnotation,
    internal val platform: android.graphics.pdf.component.PdfAnnotation,
    internal val change: RemovedChange,
)
