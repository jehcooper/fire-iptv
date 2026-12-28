package app.sideline.tv.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged

internal fun firstPosterRow(index: Int, columns: Int, measuredRow: Int): Boolean =
    if (columns > 0) index in 0 until columns else measuredRow == 0

internal fun returnPoster(last: String?, visible: List<String>): String? =
    last?.takeIf { it in visible } ?: visible.firstOrNull()

internal class VodFocus(val above: FocusRequester, val state: LazyGridState) {
    private val attached = linkedMapOf<String, FocusRequester>()
    private var last: String? = null

    fun destination(featured: Boolean): FocusRequester {
        val visible = if (featured) attached.keys.toList() else
            state.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter { it in attached }
        val key = returnPoster(last, visible) ?: return FocusRequester.Default
        return attached[key]?.orDefault() ?: FocusRequester.Default
    }

    @Composable
    fun tile(key: String, index: Int, columns: Int): Modifier {
        val request = remember(this, key) { FocusRequester() }
        DisposableEffect(this, request) {
            attached[key] = request
            onDispose { if (attached[key] === request) attached.remove(key) }
        }
        return Modifier.focusRequester(request).onFocusChanged { if (it.hasFocus) last = key }
            .focusProperties {
                val row = if (columns == 0) state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.row ?: -1 else -1
                if (firstPosterRow(index, columns, row)) up = above.orDefault()
            }
    }
}

internal val LocalFeaturedFocus = staticCompositionLocalOf<VodFocus?> { null }
