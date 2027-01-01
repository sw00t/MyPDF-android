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

import android.app.assist.AssistContent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.contentcapture.ContentCaptureManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalClipboard
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sw00t.myreader.ui.DocState
import io.github.sw00t.myreader.ui.IncognitoKeyboard
import io.github.sw00t.myreader.ui.PrivacyShield
import io.github.sw00t.myreader.ui.SensitiveClipboard
import io.github.sw00t.myreader.ui.ViewerScreen
import io.github.sw00t.myreader.ui.ViewerViewModel
import io.github.sw00t.myreader.ui.theme.MyReaderTheme

class MainActivity : ComponentActivity() {

    private val vm: ViewerViewModel by viewModels()

    /**
     * System file picker. The app gets read access to the chosen file only, and
     * only until the activity finishes. No persistable grant is taken, so the
     * app cannot reopen the file later and keeps no list of what was viewed.
     */
    private val openDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) vm.open(uri)
        }

    /**
     * System "save as" screen for Save a copy. The reader chooses the place and
     * name; the app writes only there and never touches the original file.
     */
    private val createDocument =
        registerForActivityResult(ActivityResultContracts.CreateDocument(PDF_MIME)) { uri ->
            vm.onSaveTarget(uri)
        }

    @OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Keep page content out of the recent apps overview. Android 12 cannot do
        // this on its own, so there "Block screenshots" starts switched on.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)

        // Smart selection hands selected text to a separate system service to guess
        // what it is (an address, a phone number). Keep document text in this app.
        ComposeFoundationFlags.isSmartSelectionEnabled = false

        // By default Compose reports the text on screen to a system service that
        // learns from it (content capture). Android's own switch does nothing for
        // apps that target Android 17, so stop it here and in PrivacyShield.
        ContentCaptureManager.isEnabled = false

        if (!vm.launchIntentHandled) {
            vm.launchIntentHandled = true
            // First launch: act on the intent. After process death: only if the
            // intent's document was still the one on screen.
            if (savedInstanceState == null || savedInstanceState.getBoolean(KEY_SHOWING_INTENT_DOC)) {
                handleIntent(intent)
            }
        }

        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

        // Before anything is drawn. Dialogs copy this when they open.
        if (vm.blockScreenshots.value) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val content = ComposeView(this)
        setContentView(PrivacyShield(this).apply { addView(content) })
        content.setContent {
            val blockScreenshots by vm.blockScreenshots.collectAsStateWithLifecycle()
            LaunchedEffect(blockScreenshots) {
                if (blockScreenshots) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            LaunchedEffect(Unit) {
                vm.saveRequests.collect { name -> createDocument.launch(name) }
            }
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(state) {
                // Once a file is closed, do not keep its address.
                if (state == DocState.Empty) intent = Intent(Intent.ACTION_MAIN)
            }
            val systemClipboard = LocalClipboard.current
            CompositionLocalProvider(
                // Android saves interface state outside the app. That would include
                // selected text, scroll position and zoom, so save none of it.
                LocalSaveableStateRegistry provides null,
                LocalClipboard provides remember(systemClipboard) { SensitiveClipboard(systemClipboard) },
            ) {
                MyReaderTheme {
                    IncognitoKeyboard {
                        ViewerScreen(
                            vm = vm,
                            versionName = versionName,
                            onOpenPicker = { openDocument.launch(OPEN_TYPES) },
                            // The manifest removes the finished task from Recents.
                            onExit = ::finish,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SHOWING_INTENT_DOC, vm.showingIntentDocument)
    }

    /** Android would tell an assistant the address of the open document. */
    override fun onProvideAssistContent(outContent: AssistContent) {
        outContent.intent = Intent(Intent.ACTION_MAIN)
        outContent.clipData = null
        outContent.webUri = null
    }

    private fun handleIntent(intent: Intent?) {
        when (val result = IncomingIntent.parse(intent)) {
            is IncomingIntent.Result.Document -> vm.open(result.uri, result.type, fromIntent = true)
            IncomingIntent.Result.Rejected -> vm.rejectSource()
            IncomingIntent.Result.None -> Unit
        }
    }

    private companion object {
        const val PDF_MIME = "application/pdf"
        val OPEN_TYPES = arrayOf(PDF_MIME, "text/markdown", "text/x-markdown", "text/plain")
        const val KEY_SHOWING_INTENT_DOC = "showing_intent_document"
    }
}
