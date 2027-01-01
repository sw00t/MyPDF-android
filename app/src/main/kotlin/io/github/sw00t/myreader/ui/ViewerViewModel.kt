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

import android.app.Application
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.sw00t.myreader.pdf.DocumentTooLargeException
import io.github.sw00t.myreader.pdf.InvalidPdfException
import io.github.sw00t.myreader.pdf.PasswordRequiredException
import io.github.sw00t.myreader.pdf.PasswordUnsupportedException
import io.github.sw00t.myreader.R
import io.github.sw00t.myreader.pdf.PdfDoc
import io.github.sw00t.myreader.pdf.SaveOverOriginalException
import io.github.sw00t.myreader.pdf.SearchMatch
import io.github.sw00t.myreader.text.DocumentKind
import io.github.sw00t.myreader.text.NotTextException
import io.github.sw00t.myreader.text.TextDoc
import io.github.sw00t.myreader.text.TextSource
import io.github.sw00t.myreader.text.TextSpot
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

enum class OpenError { NotPdf, PasswordUnsupported, NotText, TooLarge, CannotRead, UnsupportedSource }

sealed interface DocState {
    data object Empty : DocState
    data object Loading : DocState
    data class NeedsPassword(val wrongAttempt: Boolean) : DocState
    data class Ready(val doc: PdfDoc, val title: String?, val editor: AnnotationEditor) : DocState
    /** A Markdown or plain text file. Read-only, so it never has unsaved changes. */
    data class ReadyText(val doc: TextDoc, val title: String?) : DocState
    data class Failed(val error: OpenError) : DocState
}

/** Something the reader asked for that would discard unsaved annotations. */
sealed interface PendingAction {
    data object Close : PendingAction
    data class Open(val uri: Uri, val type: String?, val fromIntent: Boolean) : PendingAction
}

/** Short status messages shown in a snackbar. */
enum class UserMessage { Saved, SaveFailed, SaveOverOriginal, UnsupportedSource, PartsMayBeMissing, DrawingsMayBeMissing }

/**
 * Ask the document view to bring a spot into view. [y] is in PDF points. In text
 * documents [pageIndex] is the block index and [spot] the match inside it.
 */
data class ScrollRequest(
    val pageIndex: Int,
    val x: Float? = null,
    val y: Float? = null,
    val spot: TextSpot? = null,
)

/**
 * Holds the open document for the life of the screen. Nothing here is saved:
 * no recent files, no last page, no settings. When the process dies, it is gone.
 */
class ViewerViewModel(application: Application) : AndroidViewModel(application) {

    private val resolver get() = getApplication<Application>().contentResolver

    private val _state = MutableStateFlow<DocState>(DocState.Empty)
    val state: StateFlow<DocState> = _state.asStateFlow()

    private val _search = MutableStateFlow<SearchResults?>(null)
    /** Null when the search bar is closed. */
    val search: StateFlow<SearchResults?> = _search.asStateFlow()

    private val _nightMode = MutableStateFlow(false)
    val nightMode: StateFlow<Boolean> = _nightMode.asStateFlow()

    private val _textScale = MutableStateFlow(DEFAULT_TEXT_SCALE)
    /** Text size in Markdown and text files. Like every setting, forgotten on exit. */
    val textScale: StateFlow<Float> = _textScale.asStateFlow()

    private val _blockScreenshots = MutableStateFlow(Build.VERSION.SDK_INT < 33)
    /** Starts on for Android 12, the only way there to keep pages out of recent apps. */
    val blockScreenshots: StateFlow<Boolean> = _blockScreenshots.asStateFlow()

    private val scrollChannel = Channel<ScrollRequest>(Channel.CONFLATED)
    val scrollRequests = scrollChannel.receiveAsFlow()

    /** Page the reader is looking at, reported by the view. Used to start searches nearby. */
    var visiblePage: Int = 0

    /**
     * True once the activity's launch intent has been acted on. Lives in the
     * ViewModel so it survives configuration changes but not process death:
     * after process death the system still holds the launch intent and its read
     * grant, so the document is reopened from it. Nothing is stored by the app.
     */
    var launchIntentHandled: Boolean = false

    /**
     * True while the document on screen is the one the activity's current
     * intent points to. Only this boolean (never the URI) goes into saved
     * state, so after process death the app reopens the intent's document only
     * if the reader had not closed it or moved on to another file.
     */
    var showingIntentDocument: Boolean = false
        private set

    private val _unsavedPrompt = MutableStateFlow<PendingAction?>(null)
    /** Non-null while asking whether to save annotations before [PendingAction]. */
    val unsavedPrompt: StateFlow<PendingAction?> = _unsavedPrompt.asStateFlow()

    private val _message = MutableStateFlow<UserMessage?>(null)
    val message: StateFlow<UserMessage?> = _message.asStateFlow()

    private val saveChannel = Channel<String>(Channel.CONFLATED)
    /** Suggested file names; the activity opens the system "save as" screen for each. */
    val saveRequests = saveChannel.receiveAsFlow()

    /** What to do once the current save succeeds (from the unsaved prompt). */
    private var afterSave: PendingAction? = null

    private val hasUnsavedEdits: Boolean
        get() = (_state.value as? DocState.Ready)?.doc?.edited?.value == true

    private var pendingUri: Uri? = null
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private val parseLock = Mutex()

    /** [type] is what the sending app says the file is, if it says anything. */
    fun open(uri: Uri, type: String? = null, fromIntent: Boolean = false) {
        if (hasUnsavedEdits) {
            _unsavedPrompt.value = PendingAction.Open(uri, type, fromIntent)
            return
        }
        showingIntentDocument = fromIntent
        load(uri, type)
    }

    /** Close, but ask first if there are unsaved annotations. */
    fun requestClose() {
        if (hasUnsavedEdits) _unsavedPrompt.value = PendingAction.Close else closeDocument()
    }

    /** Unsaved prompt: throw the annotations away and carry on. */
    fun discardAndContinue() {
        val action = _unsavedPrompt.value ?: return
        _unsavedPrompt.value = null
        closeDocument()
        perform(action)
    }

    /** Unsaved prompt: save a copy first, then carry on. */
    fun saveAndContinue() {
        afterSave = _unsavedPrompt.value
        _unsavedPrompt.value = null
        requestSaveCopy()
    }

    fun cancelUnsavedPrompt() {
        _unsavedPrompt.value = null
    }

    fun requestSaveCopy() {
        val ready = _state.value as? DocState.Ready ?: return
        val base = ready.title?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.takeIf { it.isNotBlank() } ?: "document"
        saveChannel.trySend("$base (annotated).pdf")
    }

    /**
     * The reader picked where to save, or cancelled ([target] null). The copy is
     * written only to the place they chose; the original file is never changed.
     */
    fun onSaveTarget(target: Uri?) {
        val doc = (_state.value as? DocState.Ready)?.doc
        if (target == null || doc == null) {
            afterSave = null
            return
        }
        viewModelScope.launch {
            val result = try {
                doc.saveCopy(resolver, target)
                UserMessage.Saved
            } catch (e: CancellationException) {
                throw e
            } catch (_: SaveOverOriginalException) {
                UserMessage.SaveOverOriginal
            } catch (_: Exception) {
                UserMessage.SaveFailed
            } catch (_: OutOfMemoryError) {
                UserMessage.SaveFailed
            }
            _message.value = result
            val next = afterSave
            afterSave = null
            if (result == UserMessage.Saved && next != null) {
                closeDocument()
                perform(next)
            }
        }
    }

    fun messageShown() {
        _message.value = null
    }

    private fun perform(action: PendingAction) {
        when (action) {
            PendingAction.Close -> Unit
            is PendingAction.Open -> open(action.uri, action.type, action.fromIntent)
        }
    }

    fun rejectSource() {
        if (hasUnsavedEdits) {
            // Do not throw away the reader's work because another app sent junk.
            _message.value = UserMessage.UnsupportedSource
            return
        }
        closeDocument()
        showingIntentDocument = false
        _state.value = DocState.Failed(OpenError.UnsupportedSource)
    }

    fun submitPassword(password: String) {
        val uri = pendingUri ?: return
        load(uri, PDF_TYPE, password)
    }

    fun cancelPassword() {
        pendingUri = null
        showingIntentDocument = false
        _state.value = DocState.Empty
    }

    fun dismissError() {
        _state.value = DocState.Empty
    }

    fun closeDocument() {
        loadJob?.cancel()
        closeSearch()
        (_state.value as? DocState.Ready)?.doc?.close()
        pendingUri = null
        visiblePage = 0
        showingIntentDocument = false
        _state.value = DocState.Empty
    }

    fun setNightMode(enabled: Boolean) {
        _nightMode.value = enabled
    }

    fun scaleText(factor: Float) {
        _textScale.update { (it * factor).coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) }
    }

    fun setBlockScreenshots(enabled: Boolean) {
        _blockScreenshots.value = enabled
    }

    fun goToPage(pageIndex: Int) {
        scrollChannel.trySend(ScrollRequest(pageIndex))
    }

    fun openSearch() {
        if (_search.value == null) _search.value = SearchResults()
    }

    fun closeSearch() {
        searchJob?.cancel()
        _search.value = null
    }

    fun search(query: String) {
        val find: suspend (String) -> List<SearchMatch> = when (val s = _state.value) {
            is DocState.Ready -> { text -> s.doc.search(text, SearchResults.MAX_MATCHES) }
            is DocState.ReadyText -> { text ->
                withContext(Dispatchers.Default) {
                    s.doc.search(text, SearchResults.MAX_MATCHES) { ensureActive() }
                }
            }
            else -> return
        }
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _search.value = SearchResults()
            return
        }
        _search.value = SearchResults(query = trimmed, searching = true)
        val fromPage = visiblePage
        searchJob = viewModelScope.launch {
            val matches = try {
                find(trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val results = SearchResults.completed(trimmed, matches, fromPage)
            _search.value = results
            results.currentMatch?.let(::scrollToMatch)
        }
    }

    fun nextMatch() = stepMatch(forward = true)

    fun previousMatch() = stepMatch(forward = false)

    private fun stepMatch(forward: Boolean) {
        _search.update { current -> current?.let { if (forward) it.next() else it.previous() } }
        _search.value?.currentMatch?.let(::scrollToMatch)
    }

    private fun scrollToMatch(match: SearchMatch) {
        val box = match.bounds.firstOrNull()
        scrollChannel.trySend(ScrollRequest(match.pageIndex, box?.left, box?.top, match.spot))
    }

    private fun load(uri: Uri, type: String?, password: String? = null) {
        loadJob?.cancel()
        closeSearch()
        (_state.value as? DocState.Ready)?.doc?.close()
        visiblePage = 0
        _state.value = DocState.Loading
        loadJob = viewModelScope.launch {
            val next = try {
                // Resolve the name first: nothing may suspend between opening the
                // document and publishing it, or a cancellation could leak it.
                val title = displayName(uri)
                val kind = DocumentKind.of(title, mimeType(uri), type)
                    ?: withContext(Dispatchers.IO) { TextSource.detectKind(resolver, uri) }
                if (kind != DocumentKind.Pdf) {
                    pendingUri = null
                    val imageLabel = getApplication<Application>().getString(R.string.image_label)
                    val text = withContext(Dispatchers.IO) {
                        TextSource.readText(resolver, uri) { ensureActive() }
                    }
                    // One at a time: a file the reader gave up on must not pile up
                    // memory next to the one they opened instead.
                    val doc = parseLock.withLock {
                        withContext(Dispatchers.Default) {
                            TextSource.parse(text, kind, imageLabel) { ensureActive() }
                        }
                    }
                    _state.value = DocState.ReadyText(doc, title)
                    return@launch
                }
                // NonCancellable so a document that finishes opening always comes
                // back here, where it is either published or closed.
                val job = coroutineContext[Job]
                val doc = withContext(NonCancellable) {
                    PdfDoc.open(resolver, uri, password, isCancelled = { job?.isCancelled == true })
                }
                if (!isActive) {
                    // Another file was opened while this one loaded.
                    doc.close()
                    return@launch
                }
                pendingUri = null
                DocState.Ready(doc, title, AnnotationEditor(doc, viewModelScope))
            } catch (e: CancellationException) {
                throw e
            } catch (_: PasswordRequiredException) {
                pendingUri = uri
                DocState.NeedsPassword(wrongAttempt = password != null)
            } catch (_: PasswordUnsupportedException) {
                DocState.Failed(OpenError.PasswordUnsupported)
            } catch (_: InvalidPdfException) {
                DocState.Failed(OpenError.NotPdf)
            } catch (_: NotTextException) {
                DocState.Failed(OpenError.NotText)
            } catch (_: DocumentTooLargeException) {
                DocState.Failed(OpenError.TooLarge)
            } catch (_: IOException) {
                DocState.Failed(OpenError.CannotRead)
            } catch (_: SecurityException) {
                DocState.Failed(OpenError.CannotRead)
            } catch (_: RuntimeException) {
                // Parser errors arrive as InvalidPdfException; anything else here
                // comes from the provider or resolver.
                DocState.Failed(OpenError.CannotRead)
            } catch (_: OutOfMemoryError) {
                DocState.Failed(OpenError.TooLarge)
            }
            if (isActive) {
                _state.value = next
                val features = (next as? DocState.Ready)?.doc?.features
                if (features?.everythingShown == false) {
                    _message.value = if (features.text) UserMessage.DrawingsMayBeMissing else UserMessage.PartsMayBeMissing
                }
            } else {
                (next as? DocState.Ready)?.doc?.close()
            }
        }
    }

    /** Reads only the display name column. No other file metadata is queried. */
    private suspend fun displayName(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun mimeType(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            resolver.getType(uri)
        } catch (_: Exception) {
            null
        }
    }

    override fun onCleared() {
        (_state.value as? DocState.Ready)?.doc?.close()
    }

    companion object {
        const val TEXT_SCALE_STEP = 1.15f

        /** Three taps of "Smaller text" below Android's normal reading size. */
        private const val DEFAULT_TEXT_SCALE = 1f / (TEXT_SCALE_STEP * TEXT_SCALE_STEP * TEXT_SCALE_STEP)
        private const val MIN_TEXT_SCALE = 0.4f
        private const val MAX_TEXT_SCALE = 3f
        private const val PDF_TYPE = "application/pdf"
    }
}
