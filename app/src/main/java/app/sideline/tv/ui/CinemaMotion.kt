package app.sideline.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** Key events are never queued behind animation. Read progress only in the layer. */
@Composable
internal fun Modifier.focusLift(active: Boolean, zoom: Float): Modifier {
    if (zoom == 1f) return this
    val scale = animateFloatAsState(if (active) zoom else 1f,
        tween(if (active) 155 else 100, easing = LinearOutSlowInEasing), label = "Remote focus")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** One current screen, one focus tree. A new target cancels the previous entrance. */
@Composable
internal fun Modifier.arrive(target: Any?, distance: Float = 7f, duration: Int = 175): Modifier {
    val gate = remember { MotionGate() }
    val progress = remember { Animatable(0f) }
    val glide = glideEnabled()
    LaunchedEffect(target) {
        // Repeated directions should glide through results, never bob on every key repeat.
        if (gate.start(android.os.SystemClock.uptimeMillis(), duration)) progress.snapTo(0f)
        progress.animateTo(1f, tween(if (glide) 230 else duration, easing = LinearOutSlowInEasing))
    }
    return graphicsLayer {
        translationY = (1f - progress.value) * distance.dp.toPx() * (if (glide) 3f else 1f)
        if (glide) alpha = .72f + .28f * progress.value
    }
}

internal class MotionGate {
    private var previous: Long? = null
    fun start(now: Long, duration: Int): Boolean {
        val last = previous
        previous = now
        return last == null || now - last >= duration + 50L
    }
}

internal fun shelfDistance(offset: Float, size: Float, viewport: Float, heading: Float): Float =
    offset - heading.coerceAtMost((viewport - size).coerceAtLeast(0f))

// Anchor the focused poster just below its shelf heading. Horizontal rows must
// keep the platform's independent left/right scrolling policy.
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FeaturedShelves(content: LazyListScope.() -> Unit) {
    val heading = with(LocalDensity.current) { 48.dp.toPx() }
    val policy = remember(heading) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                shelfDistance(offset, size, containerSize, heading)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides policy) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 180.dp)) {
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfContent(content: @Composable () -> Unit) {
    val horizontal = remember { object : BringIntoViewSpec {} }
    CompositionLocalProvider(LocalBringIntoViewSpec provides horizontal, content = content)
}
