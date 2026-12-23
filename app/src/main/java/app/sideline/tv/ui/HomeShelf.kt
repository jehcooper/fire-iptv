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

// The inner row scrolls to the card. Only the whole shelf, including the
// heading and captions, should request vertical movement from Home.
internal class HomeShelfBounds : BringIntoViewResponder {
    var height = 0
    override fun calculateRectForParent(localRect: Rect): Rect =
        if (height <= 0) localRect else Rect(localRect.left, 0f, localRect.right, height.toFloat())

    override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
}

internal fun LazyListScope.homeShelf(key: String, content: @Composable () -> Unit) {
    item(key = key) { StableShelf(content) }
}

@Composable
internal fun StableShelf(content: @Composable () -> Unit) {
    val bounds = remember { HomeShelfBounds() }
    Box(Modifier.fillMaxWidth().onSizeChanged { bounds.height = it.height }
        .bringIntoViewResponder(bounds)) { content() }
}
