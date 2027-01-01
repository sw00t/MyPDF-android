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

import android.content.Context
import android.view.ViewStructure
import android.view.autofill.AutofillId
import android.view.translation.TranslationCapability
import android.view.translation.ViewTranslationRequest
import android.widget.FrameLayout
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics

/**
 * Holds the whole screen and keeps its text from other parts of Android: the
 * assistant, which is offered the text of the app underneath when it opens;
 * content capture, a system service that learns from what is on screen; the
 * autofill service, often a password manager; and on-screen translation.
 * Accessibility services such as TalkBack use another path and still work.
 */
class PrivacyShield(context: Context) : FrameLayout(context) {
    init {
        importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    override fun dispatchProvideStructure(structure: ViewStructure) = Unit

    override fun dispatchCreateViewTranslationRequest(
        viewIds: Map<AutofillId, LongArray>,
        supportedFormats: IntArray,
        capability: TranslationCapability?,
        requests: List<ViewTranslationRequest>,
    ) = Unit
}

/**
 * Keeps what is typed in a text field from the autofill service. Needed on each
 * field because dialogs have their own window, outside [PrivacyShield].
 */
fun Modifier.withoutAutofill(): Modifier = semantics { contentDataType = ContentDataType.None }
