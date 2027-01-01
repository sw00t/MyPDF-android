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

/** Annotation colors (ARGB) and line widths offered in the toolbars. */
object Palette {
    /** Translucent so the text underneath stays readable. */
    val HIGHLIGHT: List<Int> = listOf(
        0x80FFEB3B.toInt(), // yellow
        0x808BC34A.toInt(), // green
        0x804FC3F7.toInt(), // blue
        0x80F48FB1.toInt(), // pink
        0x80FFB74D.toInt(), // orange
    )

    val INK: List<Int> = listOf(
        0xFF212121.toInt(), // black
        0xFFE53935.toInt(), // red
        0xFF1E88E5.toInt(), // blue
        0xFF43A047.toInt(), // green
        0xFFFDD835.toInt(), // yellow
        0xFF8E24AA.toInt(), // purple
    )

    /** Thin, medium and thick, in PDF points. */
    val WIDTHS: List<Float> = listOf(1f, 2.5f, 5f)
}
