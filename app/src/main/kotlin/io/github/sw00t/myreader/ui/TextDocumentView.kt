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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle as TextSpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.sw00t.myreader.R
import io.github.sw00t.myreader.text.CellAlign
import io.github.sw00t.myreader.text.Code
import io.github.sw00t.myreader.text.DocumentKind
import io.github.sw00t.myreader.text.Heading
import io.github.sw00t.myreader.text.Marker
import io.github.sw00t.myreader.text.Paragraph
import io.github.sw00t.myreader.text.RichText
import io.github.sw00t.myreader.text.Rule
import io.github.sw00t.myreader.text.SpanStyle
import io.github.sw00t.myreader.text.TableRow
import io.github.sw00t.myreader.text.TextBlock
import io.github.sw00t.myreader.text.TextDoc
import io.github.sw00t.myreader.text.TextSpot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Scrolling reader for Markdown and plain text files. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TextDocumentView(
    doc: TextDoc,
    textScale: Float,
    search: SearchResults?,
    scrollRequests: Flow<ScrollRequest>,
    onScaleText: (Float) -> Unit,
    onVisibleBlockChanged: (Int) -> Unit,
    onExternalLink: (String) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentScaleText by rememberUpdatedState(onScaleText)
    val currentExternalLink by rememberUpdatedState(onExternalLink)
    // Layouts of the blocks on screen, to find the line a search match is on.
    val layouts = remember { HashMap<Pair<Int, Int>, TextLayoutResult>() }
    val tableScroll = remember { HashMap<Int, ScrollState>() }
    val selection = rememberSelectionState()
    val density = LocalDensity.current
    val currentScale by rememberUpdatedState(textScale)
    val currentDensity by rememberUpdatedState(density)

    val position = remember { ReadingPosition(list, layouts) }

    // Registered after the screen's own handler, so Back clears a selection first.
    BackHandler(enabled = selection.selectedTexts.isNotEmpty()) { selection.clear() }

    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect(onVisibleBlockChanged)
    }
    LaunchedEffect(scrollRequests) {
        scrollRequests.collect { request ->
            if (request.pageIndex !in doc.blocks.indices) return@collect
            list.scrollToItem(request.pageIndex)
            val spot = request.spot ?: return@collect
            val layout = layouts[request.pageIndex to spot.part] ?: return@collect
            val offset = spot.start.coerceAtMost(layout.layoutInput.text.length)
            val line = layout.getLineTop(layout.getLineForOffset(offset))
            // Near the end of a file the block cannot reach the top of the screen,
            // so start from where it really is. Leave some context above the match.
            val info = list.layoutInfo
            val top = info.visibleItemsInfo.firstOrNull { it.index == request.pageIndex }?.offset ?: return@collect
            list.scrollBy(top + line - info.viewportSize.height / 3f)
            (doc.blocks[request.pageIndex].content as? TableRow)?.let { row ->
                val left = columnWidths(row.columnChars, currentScale).take(spot.part)
                tableScroll[row.tableId]?.scrollTo(with(currentDensity) { left.sumOf { it.roundToPx() } })
            }
        }
    }

    val current = search?.currentMatch
    val highlights = remember(search?.matches, current) {
        buildMap<Int, MutableList<Highlight>> {
            search?.matches.orEmpty().forEach { m ->
                m.spot?.let { getOrPut(m.pageIndex) { ArrayList() } += Highlight(it, m == current) }
                m.spotBelow?.let { getOrPut(m.pageIndex + 1) { ArrayList() } += Highlight(it, m == current) }
            }
        }
    }
    val followLink: (String) -> Unit = remember(doc) {
        { target ->
            val block = doc.blockForAnchor(target)
            if (block != null) scope.launch { list.scrollToItem(block) } else currentExternalLink(target)
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        if (doc.blocks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.empty_document))
            }
            return@Surface
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The width this layout is about to use. The window's own size can arrive
            // later than the new layout on Android 12, and then the place is lost.
            val reflow = ReadingPosition.Reflow(
                fontSize = textScale * density.fontScale * density.density,
                width = constraints.maxWidth,
            )
            DisposableEffect(reflow) {
                position.onReflow(reflow)
                onDispose { }
            }
            LaunchedEffect(reflow) { position.settle() }

            SelectionContainer(
                selection,
                Modifier
                    .fillMaxSize()
                    // Only Copy and Select all. By default Android would also offer
                    // to hand the selected text to other apps (translate, web search).
                    .filterTextContextMenuComponents {
                        it.key == TextContextMenuKeys.CopyKey || it.key == TextContextMenuKeys.SelectAllKey
                    }
                    .pinchToScale { currentScaleText(it) },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = list,
                    contentPadding = PaddingValues(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(doc.blocks, contentType = { _, b -> b.content::class }) { index, block ->
                        DisposableEffect(index) {
                            onDispose { block.parts.indices.forEach { layouts.remove(index to it) } }
                        }
                        BlockRow(
                            block = block,
                            plainText = doc.kind == DocumentKind.PlainText,
                            scale = textScale,
                            highlights = highlights[index].orEmpty(),
                            tableScroll = { id -> tableScroll.getOrPut(id) { ScrollState(0) } },
                            onLayout = { part, layout -> layouts[index to part] = layout },
                            onLink = followLink,
                        )
                    }
                }
            }
        }
    }
}

/** Keeps the same text at the top of the screen when the text is laid out again. */
private class ReadingPosition(
    private val list: LazyListState,
    private val layouts: Map<Pair<Int, Int>, TextLayoutResult>,
) {
    /** What decides where lines break. */
    data class Reflow(val fontSize: Float, val width: Int)

    /** A character near the top, and how far below the top of its line the screen starts. */
    private class Anchor(val block: Int, val char: Int, val rest: Float)

    private var reflow: Reflow? = null
    private var anchor: Anchor? = null
    private var before: TextLayoutResult? = null
    /** Where the list was left. If it is still there, the old anchor is still exact. */
    private var settledAt: Pair<Int, Int>? = null
    private var settling = false

    private fun position() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

    /** Call before the new layout. Moves to about the right place to avoid a visible jump. */
    fun onReflow(new: Reflow) {
        val old = reflow
        reflow = new
        if (old == null || old == new) return
        val (block, offset) = position()
        if (!settling && position() != settledAt) {
            anchor = layouts[block to 0]?.takeIf { offset > 0 }?.let { layout ->
                val line = layout.getLineForVerticalPosition(offset.toFloat())
                Anchor(block, layout.getLineStart(line), offset - layout.getLineTop(line))
            }
        }
        val anchor = anchor ?: return
        settling = true
        before = layouts[anchor.block to 0]
        val top = before?.let { it.getLineTop(it.getLineForOffset(anchor.char)) } ?: return
        val growth = (new.fontSize / old.fontSize).let { it * it } * old.width / new.width.coerceAtLeast(1)
        list.requestScrollToItem(anchor.block, (top * growth + anchor.rest).toInt().coerceAtLeast(0))
    }

    /** Call after [onReflow]. Waits for the new layout, then goes to the exact place. */
    suspend fun settle() {
        if (!settling) return
        val anchor = anchor ?: return
        var frames = 0
        while (layouts[anchor.block to 0].let { it == null || it === before } && frames++ < MAX_FRAMES) withFrameNanos {}
        layouts[anchor.block to 0]?.let { layout ->
            val top = layout.getLineTop(layout.getLineForOffset(anchor.char))
            list.scrollToItem(anchor.block, (top + anchor.rest).toInt().coerceAtLeast(0))
        }
        settledAt = position()
        settling = false
    }

    private companion object {
        const val MAX_FRAMES = 10
    }
}

@Composable
private fun BlockRow(
    block: TextBlock,
    plainText: Boolean,
    scale: Float,
    highlights: List<Highlight>,
    tableScroll: (Int) -> ScrollState,
    onLayout: (Int, TextLayoutResult) -> Unit,
    onLink: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val quoteBar = colors.outline
    val listDepth = block.indent.coerceAtMost(MAX_VISIBLE_DEPTH)
    val quoteDepth = block.quoteDepth.coerceAtMost(MAX_VISIBLE_DEPTH)
    val gap = when {
        block.continued -> 0.dp
        block.content is Heading -> 20.dp
        block.marker != null -> 4.dp
        else -> 10.dp
    }

    val part: @Composable (Int, RichText, TextStyle, Modifier) -> Unit = { index, rich, style, modifier ->
        val code = colors.surfaceContainerHighest
        val link = colors.primary
        val text = remember(rich, highlights, colors) {
            rich.toAnnotated(
                codeBackground = code,
                linkColor = link,
                highlights = highlights.filter { it.spot.part == index },
                onLink = onLink,
            )
        }
        Text(text, modifier, style = style, onTextLayout = { onLayout(index, it) })
    }

    Row(
        Modifier
            .widthIn(max = MAX_TEXT_WIDTH)
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .drawBehind {
                repeat(quoteDepth) { i ->
                    drawRect(quoteBar, Offset((i * QUOTE_STEP.toPx()), 0f), Size(3.dp.toPx(), size.height))
                }
            }
            .padding(start = QUOTE_STEP * quoteDepth + LIST_STEP * (listDepth - 1).coerceAtLeast(0), top = gap),
    ) {
        if (listDepth > 0) MarkerSlot(block.marker, block.markerChars, scale)
        val body = MaterialTheme.typography.bodyLarge.scaled(scale)
        when (val content = block.content) {
            is Heading -> part(
                0,
                content.text,
                when (content.level) {
                    1 -> MaterialTheme.typography.headlineMedium
                    2 -> MaterialTheme.typography.headlineSmall
                    3 -> MaterialTheme.typography.titleLarge
                    else -> MaterialTheme.typography.titleMedium
                }.scaled(scale).copy(fontWeight = FontWeight.SemiBold),
                Modifier.weight(1f).semantics { heading() },
            )
            is Paragraph -> part(
                0,
                content.text,
                if (plainText) body.copy(fontFamily = FontFamily.Monospace) else body,
                Modifier.weight(1f),
            )
            is Code -> part(
                0,
                remember(content) { RichText(content.text) },
                MaterialTheme.typography.bodyMedium.scaled(scale).copy(fontFamily = FontFamily.Monospace),
                Modifier
                    .weight(1f)
                    .background(colors.surfaceContainerHighest, if (block.continued) CODE_SHAPE_CONTINUED else CODE_SHAPE)
                    .padding(12.dp),
            )
            is TableRow -> TableRowView(content, scale, tableScroll(content.tableId), Modifier.weight(1f)) { i, rich, style ->
                part(i, rich, style, Modifier.fillMaxWidth())
            }
            Rule -> HorizontalDivider(Modifier.weight(1f).padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun MarkerSlot(marker: Marker?, markerChars: Int, scale: Float) {
    val done = stringResource(R.string.task_done)
    val open = stringResource(R.string.task_open)
    // Markers are not part of the text, so they are left out when copying.
    DisableSelection {
        val style = MaterialTheme.typography.bodyLarge.scaled(scale)
        // Room for the longest number in the list, at least a normal list step. Check
        // boxes are about two digits wide.
        val chars = if (marker is Marker.Task) 2 else markerChars
        val needed = with(LocalDensity.current) { (style.fontSize * (chars * DIGIT_WIDTH_EM)).toDp() } + 8.dp
        Box(Modifier.width(maxOf(LIST_STEP, needed)).padding(end = 8.dp), contentAlignment = Alignment.TopEnd) {
            when (marker) {
                null -> Unit
                Marker.Bullet -> Text("\u2022", style = style)
                is Marker.Number -> Text(marker.text, style = style, softWrap = false, maxLines = 1)
                is Marker.Task -> Text(
                    if (marker.done) "\u2611" else "\u2610",
                    Modifier.semantics { contentDescription = if (marker.done) done else open },
                    style = style,
                )
            }
        }
    }
}

@Composable
private fun TableRowView(
    row: TableRow,
    scale: Float,
    scroll: ScrollState,
    modifier: Modifier,
    cell: @Composable (Int, RichText, TextStyle) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val widths = remember(row.columnChars, scale) { columnWidths(row.columnChars, scale) }
    // Every row of a table shares one scroll position, so the columns stay aligned.
    Box(modifier.horizontalScroll(scroll)) {
        // Not a Row with an intrinsic height: that crashes on very tall cells.
        Layout(
            content = {
                row.cells.forEachIndexed { i, text ->
                    val style = MaterialTheme.typography.bodyMedium.scaled(scale).copy(
                        fontWeight = if (row.header) FontWeight.SemiBold else null,
                        textAlign = when (row.alignments[i]) {
                            CellAlign.Start -> TextAlign.Start
                            CellAlign.Center -> TextAlign.Center
                            CellAlign.End -> TextAlign.End
                        },
                    )
                    Box(Modifier.padding(8.dp)) { cell(i, text, style) }
                }
            },
            modifier = Modifier
                .background(if (row.header) colors.surfaceContainerHigh else Color.Transparent)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawRect(colors.outlineVariant, style = Stroke(stroke))
                    var x = 0f
                    widths.dropLast(1).forEach { width ->
                        x += width.roundToPx()
                        val line = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                        drawLine(colors.outlineVariant, Offset(line, 0f), Offset(line, size.height), stroke)
                    }
                },
        ) { measurables, _ ->
            val cells = measurables.mapIndexed { i, m ->
                val width = widths[i].roundToPx()
                m.measure(Constraints(minWidth = width, maxWidth = width))
            }
            layout(cells.sumOf { it.width }, cells.maxOf { it.height }) {
                var x = 0
                cells.forEach {
                    it.placeRelative(x, 0)
                    x += it.width
                }
            }
        }
    }
}

/** A search match to mark in one block. */
private data class Highlight(val spot: TextSpot, val current: Boolean)

/** Column widths from the longest cell, within limits that keep any table layable. */
internal fun columnWidths(chars: List<Int>, scale: Float): List<Dp> {
    val widest = minOf(280f, MAX_TABLE_WIDTH_DP / chars.size)
    return chars.map { n -> ((n * 8.5f + 20f) * scale).coerceIn(minOf(56f, widest), widest).dp }
}

private fun TextStyle.scaled(scale: Float) = copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

private fun RichText.toAnnotated(
    codeBackground: Color,
    linkColor: Color,
    highlights: List<Highlight>,
    onLink: (String) -> Unit,
): AnnotatedString = AnnotatedString.Builder(text).apply {
    styles.forEach { s ->
        addStyle(
            when (s.style) {
                SpanStyle.Bold -> TextSpanStyle(fontWeight = FontWeight.Bold)
                SpanStyle.Italic -> TextSpanStyle(fontStyle = FontStyle.Italic)
                SpanStyle.Strikethrough -> TextSpanStyle(textDecoration = TextDecoration.LineThrough)
                SpanStyle.Code -> TextSpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)
            },
            s.start,
            s.end,
        )
    }
    val linkStyle = TextLinkStyles(TextSpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    links.forEach { l ->
        addLink(LinkAnnotation.Clickable(l.target, linkStyle) { onLink(l.target) }, l.start, l.end)
    }
    highlights.forEach { (spot, isCurrent) ->
        // Black on a light color stays readable in both light and dark themes.
        addStyle(
            TextSpanStyle(color = Color.Black, background = if (isCurrent) CURRENT_MATCH else OTHER_MATCH),
            spot.start,
            spot.end,
        )
    }
}.toAnnotatedString()

/** Two-finger pinch changes the text size. One finger still scrolls and selects. */
private fun Modifier.pinchToScale(onScale: (Float) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                if (zoom != 1f) onScale(zoom)
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

private val MAX_TEXT_WIDTH = 760.dp
private val LIST_STEP = 28.dp
private const val DIGIT_WIDTH_EM = 0.65f
private val QUOTE_STEP = 14.dp
private const val MAX_VISIBLE_DEPTH = 6
private const val MAX_TABLE_WIDTH_DP = 12_000f
private val CODE_SHAPE = RoundedCornerShape(8.dp)
private val CODE_SHAPE_CONTINUED = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
private val CURRENT_MATCH = Color(0xFFFFB74D)
private val OTHER_MATCH = Color(0xFFFFF176)
