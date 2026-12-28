package app.sideline.tv.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

// Keep a poster's centre about one third across the screen. LazyRow clamps at
// either end so short rows and the first/last cards don't acquire empty margins.
internal fun rowDistance(offset: Float, size: Float, viewport: Float): Float {
    val anchor = (viewport * .33f - size * .5f).coerceAtLeast(0f)
    return offset - anchor
}

@OptIn(ExperimentalFoundationApi::class)
private object RowAnchor : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
        rowDistance(offset, size, containerSize)
}

// Limit motion to the available content on either side. When a row is
// scrolling under the focus frame, changes in offset and remaining travel
// cancel out, leaving the frame aimed at one stable point on screen.
internal fun settledDelta(offset: Float, width: Float, viewport: Float,
                          backward: Float, forward: Float): Float =
    rowDistance(offset, width, viewport).coerceIn(-backward.coerceAtLeast(0f), forward.coerceAtLeast(0f))

internal fun frameTravel(scrolling: Boolean, predicted: Float) = if (scrolling) predicted else 0f

internal fun movedIndex(before: List<String>, after: List<String>, focused: String?): Int {
    if (focused == null) return -1
    val old = before.indexOf(focused)
    val new = after.indexOf(focused)
    return when {
        old < 0 || old == new -> -1
        new < 0 -> old.coerceAtMost(after.lastIndex)
        else -> new
    }
}

private class RowCursor {
    var focused: String? = null
    var order = emptyList<String>()
}

// Only a change to the focused key's index requests a new layout. Ordinary
// lateral movement is entirely owned by LazyRow's bring-into-view animation.
@Composable
internal fun <T> OrderedRow(data: List<T>, id: (T) -> String, gap: androidx.compose.ui.unit.Dp,
                            padding: PaddingValues, state: LazyListState = rememberLazyListState(),
                            card: @Composable (T) -> Unit) {
    val cursor = remember { RowCursor() }
    val items = remember(data) { data.distinctBy(id) }
    val keys = remember(items) { items.map(id) }
    val moved = remember(keys) { movedIndex(cursor.order, keys, cursor.focused) }
    val target = remember { FocusRequester() }
    SideEffect { cursor.order = keys }
    SafeEffect(keys) {
        if (moved < 0) return@SafeEffect
        val expected = keys[moved]
        if (cursor.focused != null && cursor.focused != expected && keys.contains(cursor.focused.orEmpty())) return@SafeEffect
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == expected }
        if (moved == 0 || item == null || item.offset < 0 || item.offset + item.size > info.viewportEndOffset)
            state.scrollToItem(moved)
        withFrameNanos { }
        if (cursor.focused == null || !keys.contains(cursor.focused.orEmpty())) target.tryFocus()
    }
    GlideRow(Arrangement.spacedBy(gap), padding, scrollState = state) {
        items(items.size, key = { keys[it] }) { index ->
            val key = keys[index]
            Box(Modifier.then(if (moved == index) Modifier.focusRequester(target) else Modifier)
                .onFocusChanged { state ->
                    if (state.hasFocus) cursor.focused = key
                    else if (cursor.focused == key) cursor.focused = null
                }) { card(items[index]) }
        }
    }
}

private class RowGeometry(val state: LazyListState, val featured: Boolean) {
    var coords: LayoutCoordinates? = null
    fun travel(card: LayoutCoordinates): Float {
        val row = coords?.takeIf { it.isAttached } ?: return 0f
        val layout = state.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull() ?: return 0f
        val last = layout.visibleItemsInfo.last()
        val backward = if (first.index == 0) -first.offset.toFloat() else Float.POSITIVE_INFINITY
        val forward = if (last.index == layout.totalItemsCount - 1)
            (last.offset + last.size - layout.viewportEndOffset + layout.afterContentPadding).toFloat()
            else Float.POSITIVE_INFINITY
        val width = card.size.width.toFloat()
        val centre = row.localPositionOf(card, androidx.compose.ui.geometry.Offset(width / 2f, 0f))
        return settledDelta(centre.x - width / 2f, width, row.size.width.toFloat(), backward, forward)
    }
}

private val LocalRow = staticCompositionLocalOf<RowGeometry?> { null }

@Composable
internal fun inFeaturedGlide() = LocalRow.current != null

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GlideRow(horizontalArrangement: Arrangement.Horizontal, contentPadding: PaddingValues,
                      featured: Boolean = false, initialIndex: Int = 0, scrollState: LazyListState? = null, content: LazyListScope.() -> Unit) {
    val normal = LocalBringIntoViewSpec.current
    val state = scrollState ?: rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val enabled = glideEnabled()
    val geometry = remember(state, featured, enabled) { if (enabled) RowGeometry(state, featured) else null }
    val background = C.Bg
    val edge = if (!featured || LocalLayoutDirection.current != LayoutDirection.Ltr) Modifier else Modifier.drawWithCache {
        val fade = Brush.horizontalGradient(listOf(background.copy(alpha = 0f), background.copy(alpha = .88f)),
            startX = size.width - 26.dp.toPx(), endX = size.width)
        onDrawWithContent {
            drawContent()
            if (state.canScrollForward) drawRect(fade)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides if (enabled) RowAnchor else normal,
        LocalRow provides geometry) {
        TvRow(modifier = edge.onGloballyPositioned { geometry?.coords = it },
            horizontalArrangement = horizontalArrangement, contentPadding = contentPadding, state = state, content = content)
    }
}

// Progress and destination belong to the same flight from the very first draw.
// A new target can never inherit the previous animation's completed progress.
internal class GlideFlight(val owner: Any, val start: Rect, end: Rect,
                           val startRadius: Float = 0f, val endRadius: Float = 0f) {
    fun radiusAt(fraction: Float) = startRadius + (endRadius - startRadius) * fraction
    var target by mutableStateOf(end)
    val progress = Animatable(if (start == end) 1f else 0f)
}

internal class GlideFrame {
    var flight by mutableStateOf<GlideFlight?>(null)
    var leaving by mutableStateOf<Any?>(null)
    var painted = Rect.Zero

    var paintedRadius = 0f

    fun move(token: Any, bounds: Rect, radius: Float = 0f) {
        leaving = null
        val active = flight
        if (active != null && active.owner === token) {
            active.target = bounds
        } else {
            flight = GlideFlight(token, if (painted == Rect.Zero) bounds else painted, bounds,
                if (painted == Rect.Zero) radius else paintedRadius, radius)
        }
    }

    fun clear(token: Any) {
        if (flight?.owner === token) leaving = token
    }
}

private val LocalFrame = staticCompositionLocalOf<GlideFrame?> { null }

@Composable
internal fun GlideSurface(screen: Any, enabled: Boolean, content: @Composable () -> Unit) {
    val frame = remember(screen, enabled) { if (enabled) GlideFrame() else null }
    CompositionLocalProvider(LocalFrame provides frame) {
        content()
        if (frame != null) FrameOverlay(frame)
    }
}

// Only the frame animates. The selected item owns OK immediately, including
// during a direction reversal. Scrolling updates the destination without
// restarting the animation or accumulating requests.
@Composable
private fun FrameOverlay(frame: GlideFrame) {
    // Keep the last painted frame while Compose hands focus to a sibling.
    val leaving = frame.leaving
    LaunchedEffect(leaving) {
        if (leaving != null) {
            withFrameNanos { }
            if (frame.leaving === leaving && frame.flight?.owner === leaving) {
                frame.flight = null
                frame.painted = Rect.Zero
                frame.leaving = null
            }
        }
    }
    val active = frame.flight ?: return
    LaunchedEffect(active) {
        if (active.progress.value < 1f)
            active.progress.animateTo(1f, tween(195, easing = FastOutSlowInEasing))
    }
    val colour = C.Accent
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        val current = frame.flight ?: return@Canvas
        if (current.owner === frame.leaving) return@Canvas
        val rect = lerp(current.start, current.target, current.progress.value)
        frame.painted = rect
        val top = rect.topLeft - origin
        frame.paintedRadius = current.radiusAt(current.progress.value)
        val corners = CornerRadius(frame.paintedRadius)
        drawRoundRect(colour.copy(alpha = .16f), top, rect.size, corners, style = Stroke(4.dp.toPx()))
        drawRoundRect(colour, top, rect.size, corners, style = Stroke(1.8.dp.toPx()))
    }
}

@Composable
internal fun glideEnabled() = LocalFrame.current != null

@Composable
internal fun Modifier.trackFrame(focused: Boolean, zoom: Float, shape: androidx.compose.ui.graphics.Shape): Modifier {
    val frame = LocalFrame.current ?: return this
    if (!focused) return this
    val row = LocalRow.current
    val predict = LocalLayoutDirection.current == LayoutDirection.Ltr
    val density = androidx.compose.ui.platform.LocalDensity.current
    val token = remember(frame) { Any() }
    // Reconcile with the measured position after scrolling, including short rows,
    // interrupted scrolls, and devices that skip system animations.
    val latest = remember(token) { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(token) { onDispose { frame.clear(token) } }
    if (row != null && predict) SafeEffect(token, row) {
        snapshotFlow { row.state.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) {
                withFrameNanos { }
                withFrameNanos { }
                val coords = latest[0] ?: return@collectLatest
                val active = frame.flight ?: return@collectLatest
                if (active.owner === token && coords.isAttached && !row.state.isScrollInProgress) {
                    val centre = coords.localToRoot(androidx.compose.ui.geometry.Offset(coords.size.width / 2f, coords.size.height / 2f))
                    active.target = active.target.translate(centre - active.target.center)
                }
            }
        }
    }
    return onGloballyPositioned { coords ->
        latest[0] = coords
        val centre = coords.localToRoot(androidx.compose.ui.geometry.Offset(coords.size.width / 2f, coords.size.height / 2f))
        val x = coords.size.width * zoom / 2f
        val y = coords.size.height * zoom / 2f
        val travel = if (predict && row != null)
            frameTravel(row.state.isScrollInProgress, row.travel(coords)) else 0f
        val settled = centre.x - travel
        val bounds = Rect(settled - x, centre.y - y, settled + x, centre.y + y)
        val radius = (shape as? androidx.compose.foundation.shape.CornerBasedShape)
            ?.topStart?.toPx(bounds.size, density) ?: 0f
        frame.move(token, bounds, radius)
    }
}
