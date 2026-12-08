package nl.nvict.reader.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntRect
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.flow.collectLatest
import nl.nvict.reader.pdf.InkColors
import nl.nvict.reader.pdf.NPoint
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import nl.nvict.reader.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import nl.nvict.reader.pdf.Annotation
import nl.nvict.reader.pdf.PageBitmapCache
import nl.nvict.reader.pdf.PageLink
import android.graphics.Rect as ARect
import kotlin.math.roundToInt

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 6f
private const val MAX_RENDER_WIDTH = 2400
private val PAGE_MARGIN = 8.dp
private val PAGE_SPACING = 8.dp

/**
 * Verticaal scrollende paginaweergave met knijpzoom, horizontaal scrollen bij inzoomen,
 * dubbeltikken om te zoomen, links, tekstselectie (lang indrukken en slepen) en zoekmarkeringen.
 */
@Composable
fun PdfPagesView(
    state: DocState,
    darkPages: Boolean,
    vm: ReaderViewModel,
    modifier: Modifier = Modifier,
) {
    val doc = state.doc
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.currentPage)
    val hScroll = rememberScrollState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val marginPx = with(density) { PAGE_MARGIN.toPx() }
        val spacingPx = with(density) { PAGE_SPACING.toPx() }
        val fitWidthPx = (containerWidthPx - 2 * marginPx).coerceAtLeast(100f)
        val pageWidthPx = (fitWidthPx * state.scale).roundToInt()
        val contentWidthDp: Dp = with(density) { (pageWidthPx + 2 * marginPx).toDp() }

        fun pageHeightPx(i: Int): Float = pageWidthPx * doc.pageSizes[i].ratio

        /** Geschatte verticale scrollpositie in pixels (nodig om rond de vingers te zoomen). */
        fun scrollYPx(): Float {
            val first = listState.firstVisibleItemIndex
            var y = 0f
            for (i in 0 until first) y += pageHeightPx(i) + spacingPx
            return y + listState.firstVisibleItemScrollOffset
        }

        // Scrollverzoeken (ga naar pagina, zoektreffer, link)
        LaunchedEffect(state.scrollRequest) {
            val req = state.scrollRequest ?: return@LaunchedEffect
            listState.scrollToItem(req.page)
            // Verzoek is uitgevoerd; anders zou het bij terugkeer naar dit tabblad opnieuw gelden
            if (state.scrollRequest === req) state.scrollRequest = null
        }

        // Bijhouden welke pagina het grootste deel van het scherm vult
        LaunchedEffect(listState) {
            snapshotFlow {
                val info = listState.layoutInfo
                val viewportEnd = info.viewportEndOffset
                info.visibleItemsInfo.maxByOrNull { item ->
                    val top = item.offset.coerceAtLeast(0)
                    val bottom = (item.offset + item.size).coerceAtMost(viewportEnd)
                    bottom - top
                }?.index ?: -1
            }.distinctUntilChanged().collect { page -> if (page >= 0) vm.pageShown(state, page) }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                // Knijpzoom in de Initial-pass, zodat de lijst niet tegelijk scrolt
                .pointerInput(doc.id) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pinching = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                pinching = true
                                val zoom = event.calculateZoom()
                                val centroid = event.calculateCentroid()
                                val old = state.scale
                                val new = (old * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                                if (new != old) {
                                    val factor = new / old
                                    state.scale = new
                                    // Houd het punt tussen de vingers op zijn plaats
                                    val dx = (hScroll.value + centroid.x) * (factor - 1)
                                    val dy = (scrollYPx() + centroid.y) * (factor - 1)
                                    hScroll.dispatchRawDelta(dx)
                                    listState.dispatchRawDelta(dy)
                                }
                                // Met twee vingers schuiven (ook in de tekenmodus, waar één vinger tekent)
                                val pan = event.calculatePan()
                                if (pan != Offset.Zero) {
                                    hScroll.dispatchRawDelta(-pan.x)
                                    listState.dispatchRawDelta(-pan.y)
                                }
                                event.changes.forEach { it.consume() }
                            } else if (pinching) {
                                // Na een knijpgebaar: resterende vinger niet als scroll/tik laten doorgaan
                                event.changes.forEach { it.consume() }
                            }
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                }
                .horizontalScroll(hScroll),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .width(contentWidthDp)
                    .fillMaxHeight(),
                contentPadding = PaddingValues(vertical = PAGE_MARGIN),
            ) {
                items(count = doc.pageCount, key = { it }) { index ->
                    val heightDp = with(density) { pageHeightPx(index).toDp() }
                    PageItem(
                        state = state,
                        vm = vm,
                        pageIndex = index,
                        widthPx = pageWidthPx,
                        heightPx = pageHeightPx(index).roundToInt(),
                        darkPages = darkPages,
                        onDoubleTap = { tap ->
                            val target = if (state.scale > 1.01f) MIN_SCALE else 2.5f
                            val factor = target / state.scale
                            // Positie van de tik in de totale inhoud (vóór het zoomen)
                            val xContent = hScroll.value + marginPx + tap.x
                            var yContent = marginPx + tap.y
                            for (i in 0 until index) yContent += pageHeightPx(i) + spacingPx
                            val viewportX = xContent - hScroll.value
                            state.scale = target
                            scope.launch {
                                hScroll.scrollTo((xContent * factor - viewportX).roundToInt().coerceAtLeast(0))
                                listState.dispatchRawDelta(yContent * (factor - 1))
                            }
                        },
                        modifier = Modifier
                            .padding(horizontal = PAGE_MARGIN)
                            .padding(bottom = PAGE_SPACING)
                            .width(with(density) { pageWidthPx.toDp() })
                            .height(heightDp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PageItem(
    state: DocState,
    vm: ReaderViewModel,
    pageIndex: Int,
    widthPx: Int,
    heightPx: Int,
    darkPages: Boolean,
    onDoubleTap: (Offset) -> Unit,
    modifier: Modifier,
) {
    val doc = state.doc
    val renderWidth = widthPx.coerceAtMost(MAX_RENDER_WIDTH)
    val renderHeight = (renderWidth * doc.pageSizes[pageIndex].ratio).roundToInt().coerceAtLeast(1)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // Rendering: cache eerst, anders renderen (met korte vertraging zodat knijpzoom niet elke frame rendert)
    val bitmap: State<Bitmap?> = produceState<Bitmap?>(
        initialValue = PageBitmapCache[PageBitmapCache.Key(doc.id, pageIndex, renderWidth, darkPages)]
            ?: PageBitmapCache.anyFor(doc.id, pageIndex, darkPages),
        doc.id, pageIndex, renderWidth, darkPages,
    ) {
        val key = PageBitmapCache.Key(doc.id, pageIndex, renderWidth, darkPages)
        val cached = PageBitmapCache[key]
        if (cached != null) {
            value = cached
            return@produceState
        }
        delay(120)
        val bmp = runCatching { doc.render(pageIndex, renderWidth, renderHeight, darkPages) }.getOrNull()
        if (bmp != null) {
            PageBitmapCache.put(key, bmp)
            value = bmp
        }
    }

    // Ver ingezoomd: de hele pagina past niet meer scherp in één bitmap. Dan wordt alleen het zichtbare
    // deel op volle resolutie gerenderd en over de (onscherpere) basisafbeelding gelegd.
    val needPatch = widthPx > renderWidth
    var visible by remember { mutableStateOf<IntRect?>(null) }
    val patch by produceState<PagePatch?>(null, doc.id, pageIndex, widthPx, heightPx, darkPages, needPatch) {
        if (!needPatch) {
            value = null
            return@produceState
        }
        val margin = 160
        snapshotFlow { visible }.collectLatest { v ->
            if (v == null) return@collectLatest
            val cur = value
            if (cur != null && cur.widthPx == widthPx && cur.dark == darkPages &&
                cur.rect.left <= v.left && cur.rect.top <= v.top && cur.rect.right >= v.right && cur.rect.bottom >= v.bottom
            ) return@collectLatest
            delay(180)
            val r = IntRect(
                (v.left - margin).coerceAtLeast(0),
                (v.top - margin).coerceAtLeast(0),
                (v.right + margin).coerceAtMost(widthPx),
                (v.bottom + margin).coerceAtMost(heightPx),
            )
            if (r.width <= 0 || r.height <= 0) return@collectLatest
            val bmp = runCatchingSuspend {
                doc.renderRegion(pageIndex, widthPx, heightPx, r.left, r.top, r.width, r.height, darkPages)
            }
            if (bmp != null) value = PagePatch(r, widthPx, darkPages, bmp)
        }
    }

    // Links op deze pagina, in pixels van de huidige weergavegrootte
    val links by produceState<List<PageLink>>(emptyList(), doc.id, pageIndex, widthPx, heightPx) {
        value = runCatching { doc.links(pageIndex, widthPx, heightPx) }.getOrDefault(emptyList())
    }

    // Selectie-rechthoeken
    val selection = state.selection?.takeIf { it.page == pageIndex }
    val selectionRects by produceState<List<ARect>>(emptyList(), selection, widthPx, heightPx) {
        value = selection?.let {
            runCatching { doc.rangeRects(pageIndex, it.start, it.count, widthPx, heightPx) }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    // Zoektreffers op deze pagina
    val hitsOnPage = remember(state.searchHits, pageIndex) { state.searchHits.filter { it.page == pageIndex } }
    val currentHit = state.currentHit
    val hitRects by produceState<List<Pair<List<ARect>, Boolean>>>(emptyList(), hitsOnPage, currentHit, widthPx, heightPx) {
        value = hitsOnPage.map { hit ->
            val rects = runCatching { doc.rangeRects(pageIndex, hit.start, hit.length, widthPx, heightPx) }
                .getOrDefault(emptyList())
            rects to (hit == currentHit)
        }
    }

    val pageBackground = if (darkPages) Color(0xFF121212) else Color.White
    val isDark = LocalAppDark.current

    Box(
        modifier = modifier
            .shadow(2.dp)
            .background(pageBackground)
            .then(
                if (!needPatch) Modifier else Modifier.onGloballyPositioned { c ->
                    val b = c.boundsInRoot()
                    val p = c.positionInRoot()
                    visible = if (b.width <= 0f || b.height <= 0f) null else IntRect(
                        (b.left - p.x).toInt(), (b.top - p.y).toInt(),
                        (b.right - p.x).toInt() + 1, (b.bottom - p.y).toInt() + 1,
                    )
                },
            )
            .pointerInput(doc.id, pageIndex, widthPx, heightPx) {
                val handleRadius = HANDLE_RADIUS.toPx()
                val tolerance = 24.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val pageWidthPt = doc.pageSizes[pageIndex].widthPt

                    // Tekenmodus: één vinger tekent een lijn (knijpen met twee vingers blijft zoomen)
                    if (state.drawMode) {
                        down.consume()
                        fun point(o: Offset) = NPoint((o.x / widthPx).coerceIn(0f, 1f), (o.y / heightPx).coerceIn(0f, 1f))
                        val pts = ArrayList<NPoint>()
                        pts += point(down.position)
                        state.liveStroke = LiveStroke(pageIndex, pts.toList())
                        val finished = drag(down.id) { ch ->
                            ch.consume()
                            pts += point(ch.position)
                            state.liveStroke = LiveStroke(pageIndex, pts.toList())
                        }
                        state.liveStroke = null
                        // Afgebroken (bijvoorbeeld door een knijpgebaar): niets vastleggen
                        if (finished) vm.addInk(state, pageIndex, pts)
                        return@awaitEachGesture
                    }
                    val mine = state.annotations.filter { it.page == pageIndex }

                    // 0a) Schaalgreep van de geselecteerde handtekening/afbeelding
                    val selectedImg = mine.firstOrNull { it.id == state.selectedAnnotation } as? Annotation.Image
                    if (selectedImg != null) {
                        val b = annotationBounds(selectedImg, widthPx, heightPx, pageWidthPt).inflate(4.dp.toPx())
                        if ((down.position - b.bottomRight).getDistance() < handleRadius * 2.5f) {
                            down.consume()
                            vm.beginTransform(state)
                            drag(down.id) { ch ->
                                ch.consume()
                                vm.resizeImage(state, selectedImg.id, ch.position.x / widthPx)
                            }
                            return@awaitEachGesture
                        }
                    }

                    // 0b) Tekst of handtekening vastpakken: verslepen (tik op geselecteerde tekst = bewerken)
                    val movable = hitTest(mine.filter { it is Annotation.Text || it is Annotation.Image }, down.position, widthPx, heightPx, pageWidthPt, tolerance / 2)
                    if (movable != null) {
                        down.consume()
                        state.selection = null
                        state.selectedMark = null
                        val wasSelected = state.selectedAnnotation == movable.id
                        state.selectedAnnotation = movable.id
                        var moved = false
                        var pending = Offset.Zero
                        drag(down.id) { ch ->
                            val d = ch.positionChange()
                            ch.consume()
                            if (!moved) {
                                pending += d
                                if (pending.getDistance() < viewConfiguration.touchSlop) return@drag
                                vm.beginTransform(state)
                                moved = true
                                vm.moveAnnotation(state, movable.id, pending.x / widthPx, pending.y / heightPx)
                            } else {
                                vm.moveAnnotation(state, movable.id, d.x / widthPx, d.y / heightPx)
                            }
                        }
                        if (!moved && wasSelected && movable is Annotation.Text) state.editingText = movable.id
                        return@awaitEachGesture
                    }

                    // 1) Greep van een bestaande selectie vastgepakt? Dan direct slepen.
                    val sel = state.selection?.takeIf { it.page == pageIndex }
                    val rects = selectionRects
                    if (sel != null && rects.isNotEmpty()) {
                        val startHandle = Offset(rects.first().left.toFloat(), rects.first().bottom + handleRadius)
                        val endHandle = Offset(rects.last().right.toFloat(), rects.last().bottom + handleRadius)
                        val grabStart = (down.position - startHandle).getDistance() < handleRadius * 1.8f
                        val grabEnd = !grabStart && (down.position - endHandle).getDistance() < handleRadius * 1.8f
                        if (grabStart || grabEnd) {
                            down.consume()
                            val fixed = if (grabStart) sel.start + sel.count - 1 else sel.start
                            dragSelection(scope, down.id, doc, pageIndex, widthPx, heightPx, tolerance, handleRadius * 2) { idx ->
                                state.selection = if (grabStart) Selection(pageIndex, idx, fixed) else Selection(pageIndex, fixed, idx)
                            }
                            return@awaitEachGesture
                        }
                    }

                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                    if (up == null) {
                        // 2) Lang ingedrukt: woord selecteren, daarna slepen verlengt de selectie
                        val stillPressed = currentEvent.changes.any { it.id == down.id && it.pressed && !it.isConsumed }
                        if (!stillPressed) return@awaitEachGesture
                        down.consume()
                        state.selectedAnnotation = null
                        state.selectedMark = null
                        var anchor = -1
                        val anchorJob = scope.launch {
                            val idx = runCatchingSuspend {
                                doc.charIndexAt(pageIndex, widthPx, heightPx, down.position.x.roundToInt(), down.position.y.roundToInt(), tolerance)
                            } ?: -1
                            val word = if (idx >= 0) runCatchingSuspend { doc.wordAt(pageIndex, idx) } else null
                            if (word != null) {
                                anchor = word.first
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                state.selection = Selection(pageIndex, word.first, word.second)
                            } else {
                                state.selection = null
                            }
                        }
                        dragSelection(scope, down.id, doc, pageIndex, widthPx, heightPx, tolerance, 0f, before = { anchorJob.join(); anchor >= 0 }) { idx ->
                            state.selection = Selection(pageIndex, anchor, idx)
                        }
                        return@awaitEachGesture
                    }
                    // 3) Tik: dubbeltik?
                    val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
                    if (second != null) {
                        second.consume()
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                        onDoubleTap(up.position)
                        return@awaitEachGesture
                    }
                    // 4) Enkele tik: invulveld verlaten, markering selecteren, selectie opheffen, of link openen
                    focusManager.clearFocus()
                    val hl = hitTest(
                        mine.filter { it is Annotation.Highlight || it is Annotation.Ink },
                        up.position, widthPx, heightPx, pageWidthPt, tolerance / 2,
                    )
                    if (hl != null) {
                        state.selection = null
                        state.selectedMark = null
                        state.selectedAnnotation = hl.id
                        return@awaitEachGesture
                    }
                    if (state.selection != null || state.selectedAnnotation != null || state.selectedMark != null) {
                        state.selection = null
                        state.selectedAnnotation = null
                        state.selectedMark = null
                        return@awaitEachGesture
                    }
                    val px = up.position.x.roundToInt()
                    val py = up.position.y.roundToInt()
                    val link = links.firstOrNull { it.bounds.contains(px, py) }
                    if (link != null) {
                        vm.openLink(state, link.uri, link.destPage)
                        return@awaitEachGesture
                    }
                    // Markering die al in het bestand staat: selecteren om te kunnen verwijderen
                    val nx = up.position.x / widthPx
                    val ny = up.position.y / heightPx
                    state.marks.firstOrNull { m ->
                        m.page == pageIndex && m.id !in state.removedMarks && m.rects.any { it.contains(nx, ny) }
                    }?.let { state.selectedMark = it.id }
                }
            },
    ) {
        val bmp = bitmap.value
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        }
        patch?.takeIf { it.widthPx == widthPx && it.dark == darkPages }?.let { p ->
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(p.bitmap.asImageBitmap(), topLeft = Offset(p.rect.left.toFloat(), p.rect.top.toFloat()))
            }
        }
        // Bestaande markeringen: geselecteerd (kader) of gemarkeerd om te verwijderen (afgedekt)
        val pageMarks = state.marks.filter { it.page == pageIndex && (it.id in state.removedMarks || it.id == state.selectedMark) }
        if (pageMarks.isNotEmpty()) {
            val cover = pageBackground.copy(alpha = 0.85f)
            Canvas(modifier = Modifier.fillMaxSize()) {
                pageMarks.forEach { m ->
                    m.rects.forEach { r ->
                        val topLeft = Offset(r.left * widthPx, r.top * heightPx)
                        val size = Size(r.width * widthPx, r.height * heightPx)
                        if (m.id in state.removedMarks) {
                            drawRect(cover, topLeft, size)
                        } else {
                            drawRect(
                                NVictColors.Accent, topLeft, size,
                                style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f))),
                            )
                        }
                    }
                }
            }
        }
        FormOverlay(
            state = state,
            vm = vm,
            pageIndex = pageIndex,
            widthPx = widthPx,
            heightPx = heightPx,
            pageWidthPt = doc.pageSizes[pageIndex].widthPt,
        )
        if (selectionRects.isNotEmpty() || hitRects.isNotEmpty()) {
            val selColor = if (isDark) NVictColors.SelectionDark else NVictColors.SelectionLight
            val handleColor = NVictColors.Accent
            Canvas(modifier = Modifier.fillMaxSize()) {
                hitRects.forEach { (rects, current) ->
                    val c = if (current) NVictColors.SearchHitCurrent else NVictColors.SearchHit
                    rects.forEach { r -> drawRect(c, Offset(r.left.toFloat(), r.top.toFloat()), Size(r.width().toFloat(), r.height().toFloat())) }
                }
                selectionRects.forEach { r ->
                    drawRect(selColor, Offset(r.left.toFloat(), r.top.toFloat()), Size(r.width().toFloat(), r.height().toFloat()))
                }
                if (selectionRects.isNotEmpty()) {
                    val radius = HANDLE_RADIUS.toPx()
                    val first = selectionRects.first()
                    val last = selectionRects.last()
                    drawHandle(Offset(first.left.toFloat(), first.bottom.toFloat()), radius, handleColor, left = true)
                    drawHandle(Offset(last.right.toFloat(), last.bottom.toFloat()), radius, handleColor, left = false)
                }
            }
        }
        val pageAnnots = state.annotations.filter { it.page == pageIndex }
        if (pageAnnots.isNotEmpty()) {
            val pageWidthPt = doc.pageSizes[pageIndex].widthPt
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawAnnotations(
                    annots = pageAnnots,
                    selectedId = state.selectedAnnotation,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    pageWidthPt = pageWidthPt,
                    darkPages = darkPages,
                    accent = NVictColors.Accent,
                    handleRadius = HANDLE_RADIUS.toPx(),
                )
            }
            pageAnnots.firstOrNull { it.id == state.selectedAnnotation }?.let { a ->
                val density = LocalDensity.current
                AnnotationBar(
                    annotation = a,
                    anchor = annotationBounds(a, widthPx, heightPx, pageWidthPt),
                    pageWidthPx = widthPx,
                    handleGap = with(density) { (HANDLE_RADIUS * 2).roundToPx() },
                    onColor = { vm.setHighlightColor(state, a.id, it) },
                    onEdit = { state.editingText = a.id },
                    onDelete = { vm.deleteAnnotation(state, a.id) },
                )
            }
        }
        // Lijn die nu getekend wordt
        state.liveStroke?.takeIf { it.page == pageIndex }?.let { live ->
            val pageWidthPt = doc.pageSizes[pageIndex].widthPt
            val inkColor = if (darkPages) invertRgb(state.inkColor) else state.inkColor
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawPath(
                    path = inkPath(live.points, widthPx, heightPx),
                    color = Color(inkColor),
                    style = Stroke(width = InkColors.WIDTH_PT * widthPx / pageWidthPt, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
        // Geselecteerde bestaande markering: balk met Verwijderen
        state.marks.firstOrNull { it.id == state.selectedMark && it.page == pageIndex }?.let { m ->
            val density = LocalDensity.current
            val anchor = androidx.compose.ui.geometry.Rect(
                m.rects.minOf { it.left } * widthPx,
                m.rects.minOf { it.top } * heightPx,
                m.rects.maxOf { it.right } * widthPx,
                m.rects.maxOf { it.bottom } * heightPx,
            )
            FloatingBar(anchor = anchor, pageWidthPx = widthPx, belowGap = with(density) { 8.dp.roundToPx() }) {
                TextButton(onClick = { vm.removeMark(state, m.id) }) {
                    Text(stringResource(R.string.remove_highlight), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (selection != null && selectionRects.isNotEmpty()) {
            SelectionToolbar(
                rects = selectionRects,
                pageWidthPx = widthPx,
                onCopy = { vm.copySelection(state) },
                onHighlight = { vm.highlightSelection(state) },
                onSelectAll = { vm.selectWholePage(state) },
            )
        }
    }
}

private val HANDLE_RADIUS = 11.dp

/** Scherp gerenderd deel van een pagina; [rect] in pixels van de pagina bij breedte [widthPx]. */
private class PagePatch(val rect: IntRect, val widthPx: Int, val dark: Boolean, val bitmap: Bitmap)

/** Tekent een Android-achtige selectiegreep: een druppel onder de tekstrand. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHandle(anchor: Offset, radius: Float, color: Color, left: Boolean) {
    val center = Offset(anchor.x + if (left) -radius else radius, anchor.y + radius)
    drawCircle(color, radius, center)
    // Hoekje tegen de tekst aan, zodat de druppel aan de tekstrand 'hangt'
    val corner = if (left) Offset(center.x + radius, center.y - radius) else Offset(center.x - radius, center.y - radius)
    drawRect(color, Offset(minOf(corner.x, center.x), corner.y), Size(radius, radius))
}

/** Zwevende werkbalk boven (of onder) de selectie, zoals de standaard Android-tekstselectie. */
@Composable
private fun SelectionToolbar(
    rects: List<ARect>,
    pageWidthPx: Int,
    onCopy: () -> Unit,
    onHighlight: () -> Unit,
    onSelectAll: () -> Unit,
) {
    val density = LocalDensity.current
    val anchor = androidx.compose.ui.geometry.Rect(
        rects.first().left.toFloat(),
        rects.minOf { it.top }.toFloat(),
        rects.maxOf { it.right }.toFloat(),
        rects.maxOf { it.bottom }.toFloat(),
    )
    FloatingBar(anchor = anchor, pageWidthPx = pageWidthPx, belowGap = with(density) { (HANDLE_RADIUS * 2).roundToPx() }) {
        TextButton(onClick = onCopy) { Text(stringResource(R.string.copy)) }
        TextButton(onClick = onHighlight) { Text(stringResource(R.string.highlight)) }
        TextButton(onClick = onSelectAll) { Text(stringResource(R.string.select_all_page)) }
    }
}

/**
 * Sleept een selectie-uiteinde: de pointer-lus blijft licht, het opzoeken van tekenindexen gebeurt
 * in een aparte coroutine (geconflateerd op de laatste vingerpositie).
 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.dragSelection(
    scope: kotlinx.coroutines.CoroutineScope,
    pointerId: androidx.compose.ui.input.pointer.PointerId,
    doc: nl.nvict.reader.pdf.OpenDocument,
    pageIndex: Int,
    widthPx: Int,
    heightPx: Int,
    tolerance: Float,
    yOffset: Float,
    before: suspend () -> Boolean = { true },
    onIndex: (Int) -> Unit,
) {
    var latest: Offset? = null
    var lookup: Job? = null
    drag(pointerId) { change ->
        change.consume()
        latest = change.position
        if (lookup?.isActive != true) {
            lookup = scope.launch {
                if (!before()) return@launch
                while (true) {
                    val p = latest ?: break
                    latest = null
                    val x = p.x.roundToInt().coerceIn(0, widthPx)
                    val y = (p.y - yOffset).roundToInt().coerceIn(0, heightPx)
                    val idx = runCatchingSuspend { doc.charIndexAt(pageIndex, widthPx, heightPx, x, y, tolerance) } ?: -1
                    if (idx >= 0) onIndex(idx)
                }
            }
        }
    }
}

private suspend inline fun <T> runCatchingSuspend(block: () -> T): T? =
    try { block() } catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
