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
package io.github.sw00t.myreader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Parcelable

/** Extracts a document URI from an incoming "Open with" or "Share" intent. */
object IncomingIntent {

    sealed interface Result {
        /** [type] is what the sending app says the file is. */
        data class Document(val uri: Uri, val type: String?) : Result
        /** The intent carried something we refuse to read, e.g. a file:// path. */
        data object Rejected : Result
        /** Plain launch from the home screen. */
        data object None : Result
    }

    fun parse(intent: Intent?): Result {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            // Any app can send us extras. A malformed or unknown Parcelable must
            // not crash the viewer.
            Intent.ACTION_SEND -> try {
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
                }
            } catch (_: RuntimeException) {
                null
            }
            else -> return Result.None
        } ?: return Result.Rejected
        return if (isAllowedScheme(uri.scheme)) Result.Document(uri, intent.type) else Result.Rejected
    }

    /**
     * Only content:// URIs are accepted. They come with a per-file read grant
     * from the sender. file:// would require broad storage permissions and lets
     * a sender point us at arbitrary paths, so it is refused.
     */
    fun isAllowedScheme(scheme: String?): Boolean =
        scheme.equals("content", ignoreCase = true)
}
