package app.sideline.tv.ui

import android.content.Context
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProduceStateScope
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.ComposeView
import app.sideline.tv.data.CrashLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import androidx.compose.ui.focus.focusRequester as composeFocusRequester

/*
 * Crash guards used across the app. The idea: a problem in one place (a key press, a screen's data load,
 * a button action) is written to the problem log and skipped, instead of closing the whole app.
 */

// ---------------- Key presses ----------------

/**
 * Holds a screen. If handling a remote key goes wrong (for example a press that lands while the screen is
 * still settling where the cursor is), that one press is skipped and noted, and the app keeps running.
 */
class SafeKeyFrame(ctx: Context) : FrameLayout(ctx) {
    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean = try {
        super.dispatchKeyEventPreIme(event)
    } catch (e: RuntimeException) {
        CrashLog.skipped(e, "remote key (before keyboard)"); false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        super.dispatchKeyEvent(event)
    } catch (e: RuntimeException) {
        CrashLog.skipped(e, "remote key"); true
    }
}

/** Like setContent { }, with the screen inside a [SafeKeyFrame]. */
fun ComponentActivity.setSafeContent(content: @Composable () -> Unit) {
    val compose = ComposeView(this).apply { setContent(content) }
    val frame = SafeKeyFrame(this).apply {
        addView(compose, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    setContentView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
}

/** For pop-up windows: a key press that goes wrong is skipped and noted instead of closing the app. */
class SafeWindowCallback(private val inner: Window.Callback) : Window.Callback by inner {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        inner.dispatchKeyEvent(event)
    } catch (e: RuntimeException) {
        CrashLog.skipped(e, "remote key (pop-up)"); true
    }
}

fun Window.guardKeys() {
    val cb = callback ?: return
    if (cb !is SafeWindowCallback) callback = SafeWindowCallback(cb)
}

// ---------------- Focus ----------------

/** Which focus targets are on screen right now (a target in a list that has scrolled away is not). */
object FocusTracking {
    private val attached = java.util.WeakHashMap<FocusRequester, Int>()
    fun isAttached(r: FocusRequester): Boolean = synchronized(attached) { (attached[r] ?: 0) > 0 }
    internal fun add(r: FocusRequester) = synchronized(attached) { attached[r] = (attached[r] ?: 0) + 1 }
    internal fun remove(r: FocusRequester) = synchronized(attached) {
        val n = (attached[r] ?: 0) - 1
        if (n <= 0) attached.remove(r) else attached[r] = n
    }
}

/**
 * Same as Compose's focusRequester, and also notes whether the target is on screen, so the app never
 * sends the cursor to something that isn't there (that closes the app).
 */
fun Modifier.focusRequester(focusRequester: FocusRequester): Modifier =
    this.composeFocusRequester(focusRequester).then(FocusTrackElement(focusRequester))

private class FocusTrackElement(val requester: FocusRequester) : ModifierNodeElement<FocusTrackNode>() {
    override fun create() = FocusTrackNode(requester)
    override fun update(node: FocusTrackNode) {
        if (node.requester === requester) return
        if (node.isAttached) { FocusTracking.remove(node.requester); FocusTracking.add(requester) }
        node.requester = requester
    }
    override fun equals(other: Any?) = other is FocusTrackElement && other.requester === requester
    override fun hashCode() = System.identityHashCode(requester)
}

private class FocusTrackNode(var requester: FocusRequester) : Modifier.Node() {
    override fun onAttach() { FocusTracking.add(requester) }
    override fun onDetach() { FocusTracking.remove(requester) }
}

/** This target if it's on screen; otherwise let the cursor move the normal way. Use in focusProperties. */
fun FocusRequester.orDefault(): FocusRequester =
    if (this === FocusRequester.Default || this === FocusRequester.Cancel || FocusTracking.isAttached(this)) this
    else FocusRequester.Default

/** Moves the cursor here if the target is on screen. Never throws. */
fun FocusRequester.tryFocus(): Boolean {
    if (!FocusTracking.isAttached(this)) return false
    return try { requestFocus(); true } catch (e: Exception) { false }
}

// ---------------- Screen tasks ----------------

/** LaunchedEffect whose problems are noted in the problem log instead of closing the app. */
@Composable
fun SafeEffect(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    LaunchedEffect(*keys) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.skipped(e, "screen task") }
    }
}

/** produceState whose problems are noted in the problem log instead of closing the app (the value stays as it was). */
@Composable
fun <T> produceSafe(initialValue: T, vararg keys: Any?, producer: suspend ProduceStateScope<T>.() -> Unit): State<T> =
    produceState(initialValue, *keys) {
        try { producer() } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.skipped(e, "loading screen data") }
    }

/**
 * rememberCoroutineScope for button actions: if an action fails, it's noted in the problem log and the
 * screen carries on (one failed action doesn't stop the others).
 */
@Composable
fun rememberSafeScope(): CoroutineScope {
    val base = rememberCoroutineScope()
    return remember(base) { CoroutineScope(base.coroutineContext + SupervisorJob(base.coroutineContext[Job]) + CrashLog.handler) }
}

// ---------------- Numbers for bars ----------------

/** coerceIn for bar sizes that also copes with "not a number" (e.g. 0/0 from missing stats), which would close the app. */
fun Float.fracIn(min: Float, max: Float): Float = if (isNaN()) min else coerceIn(min, max)
