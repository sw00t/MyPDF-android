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

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.sw00t.myreader.R
import io.github.sw00t.myreader.pdf.PdfFeatures

@Composable
fun PasswordDialog(wrongAttempt: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    // Plain remember, not rememberTextFieldState: that one is saveable and would
    // put the typed password into the activity's saved-state bundle.
    val state = remember { TextFieldState() }
    val focus = remember { FocusRequester() }
    // Do not leave the typed password sitting in the field's buffer.
    DisposableEffect(Unit) { onDispose { state.clearText() } }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun submit() {
        val password = state.text.toString()
        state.clearText()
        if (password.isNotEmpty()) onSubmit(password)
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.password_title)) },
        text = {
            Column {
                Text(stringResource(R.string.password_message))
                Spacer(Modifier.height(16.dp))
                OutlinedSecureTextField(
                    state = state,
                    modifier = Modifier.focusRequester(focus).withoutAutofill(),
                    label = { Text(stringResource(R.string.password_label)) },
                    isError = wrongAttempt,
                    supportingText = if (wrongAttempt) {
                        { Text(stringResource(R.string.password_wrong)) }
                    } else {
                        null
                    },
                    // Must restate the password type: passing any KeyboardOptions replaces
                    // the secure field's defaults, and the keyboard would see plain text.
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    onKeyboardAction = { submit() },
                )
            }
        },
        confirmButton = { TextButton(onClick = ::submit) { Text(stringResource(R.string.action_unlock)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun GoToPageDialog(pageCount: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val page = text.toIntOrNull()?.takeIf { it in 1..pageCount }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_go_to_page)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { new -> text = new.filter(Char::isDigit).take(9) },
                modifier = Modifier.focusRequester(focus).withoutAutofill(),
                singleLine = true,
                label = { Text(stringResource(R.string.go_to_page_label, pageCount)) },
                isError = text.isNotEmpty() && page == null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onGo = { page?.let { onGo(it - 1) } },
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { page?.let { onGo(it - 1) } }, enabled = page != null) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ExternalLinkDialog(uri: String, onCopy: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // Before Android 14 the mark on the address below does not stop the assistant
        // from reading it. A secure window does.
        properties = DialogProperties(
            securePolicy = if (Build.VERSION.SDK_INT < 34) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
        title = { Text(stringResource(R.string.external_link_title)) },
        text = {
            Column {
                Text(
                    uri,
                    // Dialogs have their own window, outside PrivacyShield.
                    Modifier.semantics { isSensitiveData = true },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 6,
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.external_link_message), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onCopy) { Text(stringResource(R.string.action_copy)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ErrorDialog(error: OpenError, onDismiss: () -> Unit) {
    val message = when (error) {
        OpenError.NotPdf -> R.string.error_not_pdf
        OpenError.PasswordUnsupported -> R.string.error_password_unsupported
        OpenError.NotText -> R.string.error_not_text
        OpenError.TooLarge -> R.string.error_too_large
        OpenError.CannotRead -> R.string.error_cannot_read
        OpenError.UnsupportedSource -> R.string.error_unsupported_source
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.error_title)) },
        text = { Text(stringResource(message)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) } },
    )
}

@Composable
fun AboutDialog(versionName: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_title)) },
        text = {
            val features = PdfFeatures.ofThisPhone
            val missing = when {
                !features.text -> "\n\n" + stringResource(R.string.about_view_only)
                !features.annotations -> "\n\n" + stringResource(R.string.about_no_annotations)
                else -> ""
            }
            Text(stringResource(R.string.about_body, versionName) + missing)
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) } },
    )
}
