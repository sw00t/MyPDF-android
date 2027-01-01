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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import io.github.sw00t.myreader.pdf.PageAnnotation
import io.github.sw00t.myreader.pdf.PdfPoint
import io.github.sw00t.myreader.pdf.TextSelection
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.sw00t.myreader.R
import io.github.sw00t.myreader.pdf.PageLinks
import io.github.sw00t.myreader.pdf.PdfDoc
import io.github.sw00t.myreader.pdf.SearchMatch
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val PAGE_GAP = 8.dp
private const val RERENDER_DEBOUNCE_MS = 150L
private const val FAR_JUMP_PAGES = 3

private val INVERT = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private val MATCH_COLOR = Color(0x66FFD54F)
private val SELECTION_COLOR = Color(0x553D8BFD)
private val FOCUS_COLOR = Color(0xFF3D8BFD)
private val HANDLE_SIZE = 22.dp
private val TOUCH_SLOP = 12.dp
private val CURRENT_MATCH_COLOR = Color(0x99FF8F00)

/** A horizontal scroll target that only applies once content is [contentW] wide. */
private data class HorizontalTarget(val contentW: Int, val scrollX: Float)

/**
 * Continuous vertical document with pinch and double-tap zoom.
 *
 * Pages are laid out at viewport width times zoom. Vertical scrolling is a
 * LazyColumn, so only pages near the screen are rendered; horizontal panning
 * is a plain scroll container that only becomes active once zoomed in.
 *
 * Callers should wrap this in `key(doc)` so all scroll and zoom state starts
 * fresh for each document.
 */
@Composable
fun DocumentView(
    doc: PdfDoc,
    nightMode: Boolean,
    search: SearchResults?,
    scrollRequests: Flow<ScrollRequest>,
    onVisiblePageChanged: (Int) -> Unit,
    onExternalLink: (String) -> Unit,
    editor: AnnotationEditor,
    selection: TextSelection?,
    focused: PageAnnotation?,
    tool: DrawTool?,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var liveStroke by remember { mutableStateOf<LiveStroke?>(null) }
    val currentTool by rememberUpdatedState(tool)
    val haptics = LocalHapticFeedback.current
    val touchSlopPx = with(LocalDensity.current) { TOUCH_SLOP.toPx() }
    val hScroll = rememberScrollState()
    var zoom by rememberSaveable { mutableFloatStateOf(ZoomMath.MIN_ZOOM) }
    var pendingHorizontal by remember { mutableStateOf<HorizontalTarget?>(null) }
    val scope = rememberCoroutineScope()
    val linkCache = remember(doc) { HashMap<Int, PageLinks>() }
    val zoomInLabel = stringResource(R.string.action_zoom_in)
    val zoomOutLabel = stringResource(R.string.action_zoom_out)

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .background(if (nightMode) Color.Black else Color(0xFF9E9E9E)),
    ) {
        val viewportW = constraints.maxWidth
        val viewportH = constraints.maxHeight
        val maxZoom = ZoomMath.maxZoomFor(viewportW)
        val effectiveZoom = zoom.coerceIn(ZoomMath.MIN_ZOOM, maxZoom)
        val contentW = ZoomMath.contentWidth(viewportW, effectiveZoom)
        val currentContentW by rememberUpdatedState(contentW)
        val currentViewportW by rememberUpdatedState(viewportW)
        val currentViewportH by rememberUpdatedState(viewportH)

        fun pageSizePx(page: Int, width: Int): PageBox =
            ZoomMath.pageBox(width, doc.pageSizes[page].aspect)

        // Gesture handlers outlive recompositions, so read the latest layout
        // values through the rememberUpdatedState holders, never captured vals.
        fun applyZoom(target: Float, focus: Offset) {
            val vw = currentViewportW
            val maxZ = ZoomMath.maxZoomFor(vw)
            val old = zoom.coerceIn(ZoomMath.MIN_ZOOM, maxZ)
            val new = target.coerceIn(ZoomMath.MIN_ZOOM, maxZ)
            if (new == old) return
            val oldContentW = ZoomMath.contentWidth(vw, old)
            val newContentW = ZoomMath.contentWidth(vw, new)
            val ratio = newContentW.toFloat() / oldContentW
            pendingHorizontal = HorizontalTarget(
                newContentW,
                ZoomMath.anchoredScroll(hScroll.value.toFloat(), focus.x, ratio),
            )
            // Keep the same spot of the page under the fingers: remember which
            // page is there and how far down it, then restore that after resizing.
            // If the fingers are between pages, anchor on the nearest page edge
            // and keep the (unscaled) gap distance.
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.minByOrNull { item ->
                val top = item.offset - info.viewportStartOffset
                when {
                    focus.y < top -> top - focus.y
                    focus.y > top + item.size -> focus.y - (top + item.size)
                    else -> 0f
                }
            }
            zoom = new
            if (item != null) {
                val top = item.offset - info.viewportStartOffset
                val fraction = ((focus.y - top) / item.size).coerceIn(0f, 1f)
                val gap = focus.y - (top + fraction * item.size)
                val newHeight = pageSizePx(item.index, newContentW).height
                val offset = ZoomMath.anchoredItemOffset(
                    beforePaddingPx = -info.viewportStartOffset,
                    fraction = fraction,
                    newItemHeightPx = newHeight,
                    focusY = focus.y - gap,
                )
                scope.launch {
                    if (offset >= 0f) {
                        listState.scrollToItem(item.index, offset.roundToInt())
                    } else {
                        listState.scrollToItem(item.index, 0)
                        listState.scrollBy(offset)
                    }
                }
            }
        }

        val zoomTo by rememberUpdatedState<(Float, Offset) -> Unit> { t, f -> applyZoom(t, f) }

        /** Page and page point under a viewport position, or null if between pages. */
        fun pagePointAt(pos: Offset, onlyPage: Int? = null): Pair<Int, PdfPoint>? {
            val info = listState.layoutInfo
            val item = if (onlyPage != null) {
                info.visibleItemsInfo.firstOrNull { it.index == onlyPage }
            } else {
                info.visibleItemsInfo.firstOrNull { item ->
                    val top = item.offset - info.viewportStartOffset
                    pos.y >= top && pos.y < top + item.size
                }
            } ?: return null
            val top = (item.offset - info.viewportStartOffset).toFloat()
            val box = pageSizePx(item.index, currentContentW)
            val left = (currentContentW - box.width) / 2f
            val size = doc.pageSizes[item.index]
            val scale = box.width.toFloat() / size.width
            val x = ((pos.x + hScroll.value - left) / scale).coerceIn(0f, size.width.toFloat())
            val y = ((pos.y - top) / scale).coerceIn(0f, size.height.toFloat())
            return item.index to PdfPoint(x, y)
        }

        /** Touch tolerance in page points at the current zoom. */
        fun slopPt(page: Int): Float =
            touchSlopPx * doc.pageSizes[page].width / pageSizePx(page, currentContentW).width

        // Horizontal anchoring has to wait until the wider content is measured,
        // otherwise the scroll position is clamped to the old width. A target is
        // only applied for the width it was computed for.
        LaunchedEffect(contentW) {
            val target = pendingHorizontal ?: return@LaunchedEffect
            if (target.contentW != contentW) return@LaunchedEffect
            val expectedMax = (contentW - viewportW).coerceAtLeast(0)
            withTimeoutOrNull(250) { snapshotFlow { hScroll.maxValue }.first { it == expectedMax } }
            hScroll.scrollTo(target.scrollX.roundToInt().coerceIn(0, expectedMax))
            if (pendingHorizontal == target) pendingHorizontal = null
        }

        val visiblePage by remember(doc) {
            derivedStateOf { pageAtViewportCenter(listState) }
        }
        LaunchedEffect(visiblePage) { onVisiblePageChanged(visiblePage) }

        LaunchedEffect(doc) {
            scrollRequests.collect { req ->
                val page = req.pageIndex.coerceIn(0, doc.pageCount - 1)
                val box = pageSizePx(page, currentContentW)
                val scale = box.width.toFloat() / doc.pageSizes[page].width
                val yOffset = req.y
                    ?.let { (it * scale - currentViewportH / 3f).roundToInt().coerceAtLeast(0) }
                    ?: 0
                val far = kotlin.math.abs(page - listState.firstVisibleItemIndex) > FAR_JUMP_PAGES
                if (far) listState.scrollToItem(page, yOffset) else listState.animateScrollToItem(page, yOffset)
                req.x?.let {
                    val left = (currentContentW - box.width) / 2f
                    hScroll.animateScrollTo((left + it * scale - currentViewportW / 3f).roundToInt())
                }
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .semantics {
                    // Pinch and double tap are not usable with TalkBack.
                    customActions = listOf(
                        CustomAccessibilityAction(zoomInLabel) {
                            zoomTo(zoom * 1.5f, Offset(currentViewportW / 2f, currentViewportH / 2f))
                            true
                        },
                        CustomAccessibilityAction(zoomOutLabel) {
                            zoomTo(zoom / 1.5f, Offset(currentViewportW / 2f, currentViewportH / 2f))
                            true
                        },
                    )
                }
                .pointerInput(Unit) {
                    // Two-finger pinch. Runs in the Initial pass so the list
                    // never sees the gesture as a scroll.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                val factor = event.calculateZoom()
                                if (factor != 1f) zoomTo(zoom * factor, event.calculateCentroid())
                                // Two fingers also pan, which is how to move around while drawing.
                                val pan = event.calculatePan()
                                if (pan != Offset.Zero) {
                                    listState.dispatchRawDelta(-pan.y)
                                    hScroll.dispatchRawDelta(-pan.x)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(doc, tool != null) {
                    if (currentTool == null) return@pointerInput
                    // Drawing mode: one finger draws or erases. Runs in the Initial
                    // pass and consumes, so the list does not scroll; a second
                    // finger cancels the line and becomes a pinch or pan.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val (page, start) = pagePointAt(down.position) ?: return@awaitEachGesture
                        val t = currentTool ?: return@awaitEachGesture
                        down.consume()
                        val points = arrayListOf(start)
                        if (t.mode == DrawMode.Pen) {
                            liveStroke = LiveStroke(page, points.toList(), t.color, t.widthPt)
                        } else {
                            editor.eraseAt(page, start, slopPt(page))
                        }
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                cancelled = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if (change.positionChanged()) {
                                val p = pagePointAt(change.position, onlyPage = page)?.second
                                if (p != null) {
                                    if (t.mode == DrawMode.Pen) {
                                        points += p
                                        liveStroke = LiveStroke(page, points.toList(), t.color, t.widthPt)
                                    } else {
                                        editor.eraseAt(page, p, slopPt(page))
                                    }
                                }
                                change.consume()
                            }
                        }
                        if (!cancelled && t.mode == DrawMode.Pen) editor.finishStroke(page, points)
                        liveStroke = null
                    }
                }
                .pointerInput(doc) {
                    detectTapGestures(
                        onDoubleTap = { pos -> zoomTo(ZoomMath.doubleTapTarget(zoom), pos) },
                        onLongPress = { pos ->
                            if (currentTool != null) return@detectTapGestures
                            val (page, at) = pagePointAt(pos) ?: return@detectTapGestures
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            editor.selectWordAt(page, at)
                        },
                        onTap = { pos ->
                            if (currentTool != null) return@detectTapGestures
                            val hit = hitTestPage(listState, pos.y) ?: return@detectTapGestures
                            val (page, topPx) = hit
                            val box = pageSizePx(page, currentContentW)
                            val left = (currentContentW - box.width) / 2f
                            val scale = box.width.toFloat() / doc.pageSizes[page].width
                            val x = (pos.x + hScroll.value - left) / scale
                            val y = (pos.y - topPx) / scale
                            scope.launch {
                                // An open selection or highlight menu closes first.
                                if ((selection != null || focused != null) &&
                                    editor.tap(page, PdfPoint(x, y), slopPt(page))
                                ) {
                                    return@launch
                                }
                                val links = linkCache[page] ?: try {
                                    doc.links(page).also { linkCache[page] = it }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    PageLinks.EMPTY
                                }
                                val goto = links.goto.firstOrNull { l -> l.bounds.any { it.contains(x, y) } }
                                if (goto != null) {
                                    listState.scrollToItem(goto.pageIndex)
                                    return@launch
                                }
                                val external = links.external.firstOrNull { l -> l.bounds.any { it.contains(x, y) } }
                                if (external != null) {
                                    onExternalLink(external.uri)
                                    return@launch
                                }
                                editor.tap(page, PdfPoint(x, y), slopPt(page))
                            }
                        },
                    )
                }
                .horizontalScroll(hScroll, enabled = effectiveZoom > ZoomMath.MIN_ZOOM),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.layout { measurable, constraints ->
                    val height = constraints.maxHeight
                    val placeable = measurable.measure(Constraints.fixed(contentW, height))
                    layout(contentW, height) { placeable.place(0, 0) }
                },
                contentPadding = PaddingValues(vertical = PAGE_GAP),
                verticalArrangement = Arrangement.spacedBy(PAGE_GAP),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(count = doc.pageCount, key = { it }) { index ->
                    val box = pageSizePx(index, contentW)
                    PageItem(
                        doc = doc,
                        index = index,
                        widthPx = box.width,
                        heightPx = box.height,
                        nightMode = nightMode,
                        matches = search?.onPage(index).orEmpty(),
                        currentMatch = search?.currentMatch,
                        selection = selection?.takeIf { it.pageIndex == index },
                        focused = focused?.takeIf { it.pageIndex == index },
                        liveStroke = liveStroke?.takeIf { it.pageIndex == index },
                        onHandleMoved = editor::moveHandle,
                    )
                }
            }
        }
    }
}

@Composable
private fun PageItem(
    doc: PdfDoc,
    index: Int,
    widthPx: Int,
    heightPx: Int,
    nightMode: Boolean,
    matches: List<SearchMatch>,
    currentMatch: SearchMatch?,
    selection: TextSelection?,
    focused: PageAnnotation?,
    liveStroke: LiveStroke?,
    onHandleMoved: (start: Boolean, to: PdfPoint) -> Unit,
) {
    val pageSize = doc.pageSizes[index]
    val renderWidth = ZoomMath.renderWidth(widthPx, pageSize.aspect)
    var bitmap by remember(doc, index) { mutableStateOf<ImageBitmap?>(null) }
    var renderedRevision by remember(doc, index) { mutableIntStateOf(-1) }
    val revisions by doc.revisions.collectAsState()
    val revision = revisions[index] ?: 0

    LaunchedEffect(doc, index, renderWidth, revision) {
        if (bitmap?.width == renderWidth && renderedRevision == revision) return@LaunchedEffect
        // While a pinch is in progress the width changes every frame. Keep
        // showing the old bitmap scaled and render once the zoom settles.
        // Annotation edits re-render right away.
        if (bitmap != null && renderedRevision == revision) delay(RERENDER_DEBOUNCE_MS)
        try {
            bitmap = doc.render(index, renderWidth).asImageBitmap()
            renderedRevision = revision
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A broken page stays blank rather than taking the app down.
        } catch (_: OutOfMemoryError) {
            // Same for a page too large for the memory left. Drop the old
            // bitmap too, so the next attempt has more room.
            bitmap = null
        }
    }

    val description = stringResource(R.string.page_description, index + 1, doc.pageCount)
    Box(
        Modifier
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(widthPx, heightPx))
                layout(widthPx, heightPx) { placeable.place(0, 0) }
            }
            .background(if (nightMode) Color.Black else Color.White)
            .semantics { contentDescription = description },
    ) {
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.Medium,
                colorFilter = if (nightMode) INVERT else null,
            )
        }
        if (selection != null || focused != null || liveStroke != null) {
            Canvas(Modifier.fillMaxSize()) {
                val scale = size.width / pageSize.width
                selection?.bounds?.forEach { r ->
                    drawRect(
                        color = SELECTION_COLOR,
                        topLeft = Offset(r.left * scale, r.top * scale),
                        size = Size((r.right - r.left) * scale, (r.bottom - r.top) * scale),
                    )
                }
                focused?.bounds?.forEach { r ->
                    drawRect(
                        color = FOCUS_COLOR,
                        topLeft = Offset(r.left * scale - 2f, r.top * scale - 2f),
                        size = Size((r.right - r.left) * scale + 4f, (r.bottom - r.top) * scale + 4f),
                        style = Stroke(width = 3f),
                    )
                }
                liveStroke?.let { stroke ->
                    val path = Path()
                    stroke.points.forEachIndexed { i, p ->
                        if (i == 0) path.moveTo(p.x * scale, p.y * scale) else path.lineTo(p.x * scale, p.y * scale)
                    }
                    val color = Color(stroke.color).let { if (nightMode) it.inverted() else it }
                    drawPath(
                        path,
                        color = color,
                        style = Stroke(width = stroke.widthPt * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
        selection?.let { sel ->
            val scale = widthPx.toFloat() / pageSize.width
            val ordered = sel.bounds.sortedWith(compareBy({ it.top }, { it.left }))
            val first = ordered.first()
            val last = ordered.last()
            SelectionHandle(
                anchorPx = Offset(first.left * scale, first.bottom * scale),
                // Aim the selection point inside the line, not at its bottom edge.
                lineHeightPx = (first.bottom - first.top) * scale,
                scale = scale,
                start = true,
                onMoved = { onHandleMoved(true, it) },
            )
            SelectionHandle(
                anchorPx = Offset(last.right * scale, last.bottom * scale),
                lineHeightPx = (last.bottom - last.top) * scale,
                scale = scale,
                start = false,
                onMoved = { onHandleMoved(false, it) },
            )
        }
        if (matches.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                val scale = size.width / pageSize.width
                for (match in matches) {
                    val color = if (match == currentMatch) CURRENT_MATCH_COLOR else MATCH_COLOR
                    for (r in match.bounds) {
                        drawRect(
                            color = color,
                            topLeft = Offset(r.left * scale, r.top * scale),
                            size = Size((r.right - r.left) * scale, (r.bottom - r.top) * scale),
                        )
                    }
                }
            }
        }
    }
}

/** A line being drawn, in page points, before it is committed to the PDF. */
private data class LiveStroke(val pageIndex: Int, val points: List<PdfPoint>, val color: Int, val widthPt: Float)

private fun Color.inverted() = Color(1f - red, 1f - green, 1f - blue, alpha)

/**
 * A draggable selection handle drawn below one end of the selection. Dragging
 * reports page points; the selection is recomputed from them.
 */
@Composable
private fun SelectionHandle(
    anchorPx: Offset,
    lineHeightPx: Float,
    scale: Float,
    start: Boolean,
    onMoved: (PdfPoint) -> Unit,
) {
    val sizePx = with(LocalDensity.current) { HANDLE_SIZE.toPx() }
    val currentAnchor by rememberUpdatedState(anchorPx)
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .offset {
                IntOffset(
                    (anchorPx.x - if (start) sizePx else 0f).roundToInt(),
                    anchorPx.y.roundToInt(),
                )
            }
            .size(HANDLE_SIZE)
            .pointerInput(start) {
                var origin = Offset.Zero
                var dragged = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        origin = currentAnchor
                        dragged = Offset.Zero
                    },
                ) { change, amount ->
                    change.consume()
                    dragged += amount
                    val target = origin + dragged
                    onMoved(PdfPoint(target.x / scale, (target.y - lineHeightPx / 2f) / scale))
                }
            }
            .drawBehind {
                // Teardrop: a circle with its pointed corner touching the text.
                drawCircle(color, radius = size.minDimension / 2f)
                drawRect(
                    color,
                    topLeft = if (start) Offset(size.width / 2f, 0f) else Offset.Zero,
                    size = Size(size.width / 2f, size.height / 2f),
                )
            },
    )
}

/** Index of the page under the vertical center of the viewport. */
private fun pageAtViewportCenter(state: LazyListState): Int {
    val info = state.layoutInfo
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.firstOrNull { center in it.offset until it.offset + it.size }?.index
        ?: info.visibleItemsInfo.firstOrNull()?.index
        ?: 0
}

/** Page under viewport y, plus that page's top edge in viewport pixels. */
private fun hitTestPage(state: LazyListState, y: Float): Pair<Int, Float>? {
    val info = state.layoutInfo
    for (item in info.visibleItemsInfo) {
        val top = (item.offset - info.viewportStartOffset).toFloat()
        if (y >= top && y < top + item.size) return item.index to top
    }
    return null
}
