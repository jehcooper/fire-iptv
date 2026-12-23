package app.sideline.tv.ui

import android.os.SystemClock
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GlideRow(horizontalArrangement: Arrangement.Horizontal, contentPadding: PaddingValues,
                      content: LazyListScope.() -> Unit) {
    val normal = LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides if (LocalFrame.current != null) RowAnchor else normal) {
        TvRow(horizontalArrangement = horizontalArrangement, contentPadding = contentPadding, content = content)
    }
}

private class Frame {
    var owner by mutableStateOf<Any?>(null)
    var target by mutableStateOf(Rect.Zero)
    var start = Rect.Zero
    var painted = Rect.Zero
    var lostAt = 0L
    fun move(token: Any, bounds: Rect) {
        if (owner !== token) {
            start = if (painted != Rect.Zero && (owner != null || SystemClock.uptimeMillis() - lostAt < 80L))
                painted else bounds
            owner = token
        }
        target = bounds
    }
    fun clear(token: Any) {
        if (owner !== token) return
        lostAt = SystemClock.uptimeMillis()
        owner = null
    }
}

private val LocalFrame = staticCompositionLocalOf<Frame?> { null }

@Composable
internal fun GlideSurface(screen: Any, enabled: Boolean, content: @Composable () -> Unit) {
    val frame = remember(screen, enabled) { if (enabled) Frame() else null }
    CompositionLocalProvider(LocalFrame provides frame) {
        content()
        if (frame != null) FrameOverlay(frame)
    }
}

// Only the frame animates. The selected item owns OK immediately, including
// during a direction reversal. Scrolling updates the destination without
// restarting the animation or accumulating requests.
@Composable
private fun FrameOverlay(frame: Frame) {
    val token = frame.owner ?: return
    val progress = remember(token) { Animatable(0f) }
    LaunchedEffect(token) { progress.animateTo(1f, tween(195, easing = FastOutSlowInEasing)) }
    val colour = C.Accent
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        val rect = lerp(frame.start, frame.target, progress.value)
        frame.painted = rect
        val top = rect.topLeft - origin
        val corners = CornerRadius(10.dp.toPx())
        drawRoundRect(colour.copy(alpha = .16f), top, rect.size, corners, style = Stroke(6.dp.toPx()))
        drawRoundRect(colour, top, rect.size, corners, style = Stroke(2.2.dp.toPx()))
    }
}

@Composable
internal fun glideEnabled() = LocalFrame.current != null

@Composable
internal fun Modifier.trackFrame(focused: Boolean, zoom: Float): Modifier {
    val frame = LocalFrame.current ?: return this
    if (!focused) return this
    val token = remember(frame) { Any() }
    DisposableEffect(token) { onDispose { frame.clear(token) } }
    return onGloballyPositioned { coords ->
        val centre = coords.localToRoot(androidx.compose.ui.geometry.Offset(coords.size.width / 2f, coords.size.height / 2f))
        val x = coords.size.width * zoom / 2f
        val y = coords.size.height * zoom / 2f
        frame.move(token, Rect(centre.x - x, centre.y - y, centre.x + x, centre.y + y))
    }
}
