package app.sideline.tv.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged

internal fun firstPosterRow(index: Int, columns: Int, measuredRow: Int): Boolean =
    if (columns > 0) index in 0 until columns else measuredRow == 0

internal fun returnPoster(last: String?, visible: List<String>): String? =
    last?.takeIf { it in visible } ?: visible.firstOrNull()

internal class RefreshRows<T> {
    var rows: List<T>? = null
        private set
    fun display(next: List<T>?) = next ?: rows
    fun commit(next: List<T>?) { if (next != null) rows = next }
}

internal fun <T> replacementIndex(rows: List<T>, keyOf: (T) -> String, key: String, position: Int): Int {
    val found = rows.indexOfFirst { keyOf(it) == key }
    return if (found >= 0) found else minOf(rows.lastIndex, position)
}

internal class VodFocus(val above: FocusRequester, val state: LazyGridState) {
    private val attached = linkedMapOf<String, FocusRequester>()
    private var last: String? = null
    var toRail: (() -> Unit)? = null

    var active: Pair<String, Int>? = null
        private set

    suspend fun <T> restore(rows: List<T>, keyOf: (T) -> String, previous: Pair<String, Int>, rail: FocusRequester) {
        if (active != null && active?.first != previous.first) return
        val index = replacementIndex(rows, keyOf, previous.first, previous.second)
        if (index < 0) { rail.tryFocus(); return }
        val key = keyOf(rows[index])
        if (active?.first == key && state.layoutInfo.visibleItemsInfo.any { it.key == key }) return
        if (attached[key] == null) state.scrollToItem(index)
        withFrameNanos { }
        if (active == null || active?.first == previous.first) attached[key]?.tryFocus()
    }

    fun destination(featured: Boolean): FocusRequester {
        val visible = if (featured) attached.keys.toList() else
            state.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { it in attached }
        val key = returnPoster(last, visible) ?: return FocusRequester.Default
        return attached[key]?.orDefault() ?: FocusRequester.Default
    }

    @Composable
    fun tile(key: String, index: Int, columns: Int, top: Boolean = true): Modifier {
        val request = remember(this, key) { FocusRequester() }
        DisposableEffect(this, request) {
            attached[key] = request
            onDispose { if (attached[key] === request) attached.remove(key) }
        }
        return Modifier.onPreviewKeyEvent { event ->
            val move = toRail
            if (move == null || event.key != Key.DirectionLeft || event.type != KeyEventType.KeyDown) false
            else {
                val first = if (columns == 0) state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.column == 0
                    else index % columns == 0
                if (first) move()
                first
            }
        }.focusRequester(request).onFocusChanged { if (it.hasFocus) { last = key; active = key to index } else if (active?.first == key) active = null }
            .focusProperties {
                val row = if (columns == 0) state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.row ?: -1 else -1
                if (top && firstPosterRow(index, columns, row)) up = above.orDefault()
            }
    }
}

internal val LocalFeaturedFocus = staticCompositionLocalOf<VodFocus?> { null }
