@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.sideline.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.LazyListState

// The inner row scrolls to the card. Only the whole shelf, including the
// heading and captions, should request vertical movement from Home.
internal class HomeShelfBounds : BringIntoViewResponder {
    var height = 0
    override fun calculateRectForParent(localRect: Rect): Rect =
        if (height <= 0) localRect else Rect(localRect.left, 0f, localRect.right, height.toFloat())

    override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
}

@Composable
internal fun HomeRow(state: LazyListState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val request = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var bottom by remember { mutableStateOf(0) }
    SafeEffect(focused, bottom) {
        if (!focused || state.isScrollInProgress) return@SafeEffect
        androidx.compose.runtime.withFrameNanos { }
        if (focused && !state.isScrollInProgress && bottom > state.layoutInfo.viewportEndOffset)
            request.bringIntoView()
    }
    Box(modifier.fillMaxWidth().bringIntoViewRequester(request)
        .onGloballyPositioned { if (focused) bottom = it.positionInParent().y.toInt() + it.size.height }
        .onFocusChanged { focused = it.hasFocus }.focusGroup()) { content() }
}

internal fun LazyListScope.homeShelf(state: LazyListState, key: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    item(key = key) { HomeRow(state, modifier) { StableShelf(content) } }
}

@Composable
internal fun StableShelf(content: @Composable () -> Unit) {
    val bounds = remember { HomeShelfBounds() }
    Box(Modifier.fillMaxWidth().onSizeChanged { bounds.height = it.height }
        .bringIntoViewResponder(bounds)) { content() }
}

internal fun LazyListScope.homeShelf(key: String, content: @Composable () -> Unit) {
    item(key = key) { StableShelf(content) }
}
