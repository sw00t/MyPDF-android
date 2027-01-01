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

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sw00t.myreader.R
import io.github.sw00t.myreader.pdf.AnnotationKind
import io.github.sw00t.myreader.ui.theme.ReaderTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(vm: ViewerViewModel, versionName: String, onOpenPicker: () -> Unit, onExit: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val nightMode by vm.nightMode.collectAsStateWithLifecycle()
    val blockScreenshots by vm.blockScreenshots.collectAsStateWithLifecycle()

    var showAbout by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var externalLink by remember { mutableStateOf<String?>(null) }
    val ready = state as? DocState.Ready
    val textReady = state as? DocState.ReadyText
    val documentOpen = ready != null || textReady != null
    var currentPage by remember(ready?.doc) { mutableIntStateOf(0) }

    val editor = ready?.editor
    val selection by (editor?.selection ?: NO_SELECTION).collectAsStateWithLifecycle()
    val focused by (editor?.focused ?: NO_FOCUS).collectAsStateWithLifecycle()
    val tool by (editor?.tool ?: NO_TOOL).collectAsStateWithLifecycle()
    val canUndo by (editor?.canUndo ?: NO_UNDO).collectAsStateWithLifecycle()
    val edited by (ready?.doc?.edited ?: NO_UNDO).collectAsStateWithLifecycle()
    val unsavedPrompt by vm.unsavedPrompt.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    message?.let { msg ->
        val text = when (msg) {
            UserMessage.Saved -> stringResource(R.string.message_saved)
            UserMessage.SaveOverOriginal -> stringResource(R.string.message_save_over_original)
            UserMessage.PartsMayBeMissing -> stringResource(R.string.message_parts_missing)
            UserMessage.DrawingsMayBeMissing -> stringResource(R.string.message_drawings_missing)
            UserMessage.SaveFailed -> stringResource(R.string.message_save_failed)
            UserMessage.UnsupportedSource -> stringResource(R.string.error_unsupported_source)
        }
        LaunchedEffect(msg) {
            // Shown from the screen's scope: clearing the message removes this
            // effect, which must not cancel the snackbar.
            scope.launch { snackbar.showSnackbar(text, duration = SnackbarDuration.Long) }
            vm.messageShown()
        }
    }

    // Back steps out one level at a time: text selection, selected highlight,
    // drawing mode, search bar, then the open document (asking first if there
    // are unsaved annotations), then (with nothing open) the app itself.
    // Later handlers take priority, so the innermost level is registered last.
    BackHandler(enabled = !documentOpen) { onExit() }
    BackHandler(enabled = documentOpen) { vm.requestClose() }
    BackHandler(enabled = search != null) { vm.closeSearch() }
    BackHandler(enabled = tool != null) { editor?.stopDrawing() }
    BackHandler(enabled = focused != null) { editor?.dismissFocused() }
    BackHandler(enabled = selection != null) { editor?.clearSelection() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (search != null && documentOpen) {
                SearchBar(
                    results = search!!,
                    onSearch = vm::search,
                    onNext = vm::nextMatch,
                    onPrevious = vm::previousMatch,
                    onClose = vm::closeSearch,
                )
            } else {
                TopAppBar(
                    title = {
                        if (ready != null) {
                            Column(Modifier.clickable { showGoTo = true }) {
                                Text(
                                    ready.title ?: stringResource(R.string.app_name),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    stringResource(R.string.page_indicator, currentPage + 1, ready.doc.pageCount),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        } else {
                            Text(
                                textReady?.title ?: stringResource(R.string.app_name),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = if (textReady != null) MaterialTheme.typography.titleMedium else LocalTextStyle.current,
                            )
                        }
                    },
                    actions = {
                        if (ready != null) {
                            if (canUndo && tool == null) {
                                IconButton(onClick = { editor?.undo() }) {
                                    Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.action_undo))
                                }
                            }
                            if (ready.doc.features.annotations) {
                                IconButton(onClick = { if (tool == null) editor?.startDrawing() else editor?.stopDrawing() }) {
                                    Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.action_draw))
                                }
                            }
                        }
                        if (textReady != null || ready?.doc?.features?.text == true) {
                            IconButton(onClick = vm::openSearch) {
                                Icon(painterResource(R.drawable.ic_search), stringResource(R.string.action_search))
                            }
                        }
                        IconButton(onClick = onOpenPicker) {
                            Icon(painterResource(R.drawable.ic_folder_open), stringResource(R.string.action_open))
                        }
                        OverflowMenu(
                            documentOpen = documentOpen,
                            textDocument = textReady != null,
                            onScaleText = vm::scaleText,
                            canAnnotate = ready?.doc?.features?.annotations == true,
                            canSave = edited,
                            onSaveCopy = vm::requestSaveCopy,
                            nightMode = nightMode,
                            blockScreenshots = blockScreenshots,
                            onGoToPage = { showGoTo = true },
                            onNightMode = vm::setNightMode,
                            onBlockScreenshots = vm::setBlockScreenshots,
                            onCloseDocument = vm::requestClose,
                            onAbout = { showAbout = true },
                        )
                    },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val s = state) {
                // key: a new document always starts with fresh scroll and zoom state.
                is DocState.Ready -> key(s.doc) {
                    DocumentView(
                    doc = s.doc,
                    nightMode = nightMode,
                    search = search,
                    scrollRequests = vm.scrollRequests,
                    onVisiblePageChanged = { page ->
                        currentPage = page
                        vm.visiblePage = page
                    },
                    onExternalLink = { externalLink = it },
                    editor = s.editor,
                    selection = selection,
                    focused = focused,
                    tool = tool,
                    )
                    val barModifier = Modifier.align(Alignment.BottomCenter)
                    val currentTool = tool
                    val currentSelection = selection
                    val currentFocus = focused
                    when {
                        currentTool != null -> DrawBar(
                            tool = currentTool,
                            canUndo = canUndo,
                            onTool = s.editor::setTool,
                            onUndo = s.editor::undo,
                            onDone = s.editor::stopDrawing,
                            modifier = barModifier,
                        )
                        currentSelection != null -> SelectionBar(
                            onCopy = {
                                // Marked sensitive, like copied links: document text can be private.
                                val clip = textClip(currentSelection.text)
                                scope.launch { clipboard.setClipEntry(clip) }
                                s.editor.clearSelection()
                            },
                            onHighlight = if (s.doc.features.annotations) s.editor::highlightSelection else null,
                            onClose = s.editor::clearSelection,
                            modifier = barModifier,
                        )
                        currentFocus != null && currentFocus.kind == AnnotationKind.Highlight -> HighlightBar(
                            currentColor = currentFocus.color,
                            onColor = s.editor::recolorFocused,
                            onRemove = s.editor::removeFocused,
                            onClose = s.editor::dismissFocused,
                            modifier = barModifier,
                        )
                    }
                }
                is DocState.ReadyText -> key(s.doc) {
                    val textScale by vm.textScale.collectAsStateWithLifecycle()
                    ReaderTheme(nightMode) {
                        TextDocumentView(
                            doc = s.doc,
                            textScale = textScale,
                            search = search,
                            scrollRequests = vm.scrollRequests,
                            onScaleText = vm::scaleText,
                            onVisibleBlockChanged = { vm.visiblePage = it },
                            onExternalLink = { externalLink = it },
                        )
                    }
                }
                DocState.Loading -> {
                    val loading = stringResource(R.string.loading)
                    CircularProgressIndicator(
                        Modifier
                            .align(Alignment.Center)
                            .semantics { contentDescription = loading },
                    )
                }
                else -> EmptyState(onOpenPicker, Modifier.align(Alignment.Center))
            }
        }
    }

    when (val s = state) {
        is DocState.NeedsPassword -> PasswordDialog(s.wrongAttempt, vm::submitPassword, vm::cancelPassword)
        is DocState.Failed -> ErrorDialog(s.error, vm::dismissError)
        else -> Unit
    }
    if (showGoTo && ready != null) {
        GoToPageDialog(
            pageCount = ready.doc.pageCount,
            onGo = { page ->
                vm.goToPage(page)
                showGoTo = false
            },
            onDismiss = { showGoTo = false },
        )
    }
    if (unsavedPrompt != null) {
        UnsavedChangesDialog(
            onSave = vm::saveAndContinue,
            onDiscard = vm::discardAndContinue,
            onCancel = vm::cancelUnsavedPrompt,
        )
    }
    externalLink?.let { uri ->
        ExternalLinkDialog(
            uri = uri,
            onCopy = {
                // Marked sensitive: links can carry tokens or personal data, so the
                // system hides the preview and keyboards should not keep it in history.
                val clip = textClip(uri)
                scope.launch { clipboard.setClipEntry(clip) }
                externalLink = null
            },
            onDismiss = { externalLink = null },
        )
    }
    if (showAbout) AboutDialog(versionName) { showAbout = false }
}

@Composable
private fun EmptyState(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.widthIn(max = 420.dp).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_document),
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onOpen) { Text(stringResource(R.string.action_open)) }
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(R.string.empty_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OverflowMenu(
    documentOpen: Boolean,
    textDocument: Boolean,
    onScaleText: (Float) -> Unit,
    canAnnotate: Boolean,
    canSave: Boolean,
    onSaveCopy: () -> Unit,
    nightMode: Boolean,
    blockScreenshots: Boolean,
    onGoToPage: () -> Unit,
    onNightMode: (Boolean) -> Unit,
    onBlockScreenshots: (Boolean) -> Unit,
    onCloseDocument: () -> Unit,
    onAbout: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.action_more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (textDocument) {
                // Stay open, so the size can be changed in several steps.
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_larger_text)) },
                    onClick = { onScaleText(ViewerViewModel.TEXT_SCALE_STEP) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_smaller_text)) },
                    onClick = { onScaleText(1f / ViewerViewModel.TEXT_SCALE_STEP) },
                )
            } else if (documentOpen) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_go_to_page)) },
                    onClick = { expanded = false; onGoToPage() },
                )
                if (canAnnotate) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_save_copy)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_save), null) },
                        enabled = canSave,
                        onClick = { expanded = false; onSaveCopy() },
                    )
                }
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_night_mode)) },
                trailingIcon = { Checkbox(checked = nightMode, onCheckedChange = null) },
                onClick = { onNightMode(!nightMode) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_block_screenshots)) },
                trailingIcon = { Checkbox(checked = blockScreenshots, onCheckedChange = null) },
                onClick = { onBlockScreenshots(!blockScreenshots) },
            )
            if (documentOpen) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_close_document)) },
                    onClick = { expanded = false; onCloseDocument() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_about)) },
                onClick = { expanded = false; onAbout() },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(
    results: SearchResults,
    onSearch: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf(results.query) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }

    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close_search))
            }
        },
        title = {
            TextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.focusRequester(focus).withoutAutofill(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                supportingText = searchStatus(results)?.let { status -> { Text(status) } },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        // The keyboard could cover a match near the bottom.
                        keyboard?.hide()
                        onSearch(query)
                    },
                ),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
            )
        },
        actions = {
            val hasMatches = results.matches.isNotEmpty()
            IconButton(onClick = onPrevious, enabled = hasMatches) {
                Icon(painterResource(R.drawable.ic_arrow_up), stringResource(R.string.action_previous_match))
            }
            IconButton(onClick = onNext, enabled = hasMatches) {
                Icon(painterResource(R.drawable.ic_arrow_down), stringResource(R.string.action_next_match))
            }
        },
    )
}

@Composable
private fun searchStatus(results: SearchResults): String? = when {
    results.searching -> stringResource(R.string.search_searching)
    results.query.isEmpty() -> null
    results.matches.isEmpty() -> stringResource(R.string.search_no_results)
    results.truncated -> pluralStringResource(R.plurals.search_truncated, results.matches.size, results.matches.size)
    else -> stringResource(R.string.search_count, results.current + 1, results.matches.size)
}

private val NO_SELECTION = kotlinx.coroutines.flow.MutableStateFlow<io.github.sw00t.myreader.pdf.TextSelection?>(null)
private val NO_FOCUS = kotlinx.coroutines.flow.MutableStateFlow<io.github.sw00t.myreader.pdf.PageAnnotation?>(null)
private val NO_TOOL = kotlinx.coroutines.flow.MutableStateFlow<DrawTool?>(null)
private val NO_UNDO = kotlinx.coroutines.flow.MutableStateFlow(false)
