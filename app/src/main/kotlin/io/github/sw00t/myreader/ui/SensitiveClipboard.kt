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

import android.content.ClipData
import android.os.PersistableBundle
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

/** Marks everything copied in the app as sensitive, so Android 13 and newer hide its preview. */
class SensitiveClipboard(private val system: Clipboard) : Clipboard by system {
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        clipEntry?.clipData?.description?.let { description ->
            description.extras = (description.extras ?: PersistableBundle()).apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
            }
        }
        system.setClipEntry(clipEntry)
    }
}

/** ClipDescription.EXTRA_IS_SENSITIVE, which Android 12 does not have. It ignores this. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

/** Clipboard entry without a label. [SensitiveClipboard] flags it. */
fun textClip(text: String): ClipEntry = ClipEntry(ClipData.newPlainText(null, text))
