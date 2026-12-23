package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun DetailAction(text: String, selected: Boolean, onClick: () -> Unit,
                          modifier: Modifier = Modifier, compact: Boolean = false) {
    val shape = RoundedCornerShape(8.dp)
    val primary = selected && text.startsWith("▶")
    FocusCard(onClick, modifier, shape, travelling = true, scaleOnFocus = 1.025f) { focused ->
        val colour = when {
            primary -> C.OnAccent
            focused || selected -> C.Gold
            else -> C.Text
        }
        Box(Modifier.height(if (compact) 30.dp else 34.dp)
            .background(if (primary) C.Accent else C.Rail.copy(alpha = .86f))
            .border(1.dp, if (primary) C.Accent else C.Muted.copy(alpha = .24f), shape)
            .padding(horizontal = if (compact) 11.dp else 14.dp), contentAlignment = Alignment.Center) {
            Text(text, color = colour, fontSize = if (compact) 12.sp else 14.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun SynopsisDialog(title: String, synopsis: String, close: () -> Unit) {
    TvDialog(close) {
        val scroll = rememberScrollState()
        val target = remember { FocusRequester() }
        SafeEffect(Unit) { withFrameNanos { }; target.tryFocus() }
        Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = .75f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(670.dp).heightIn(max = 430.dp).clip(RoundedCornerShape(16.dp))
                .background(C.Surface).padding(24.dp).onPreviewKeyEvent { e ->
                    val step = when (e.key) {
                        Key.DirectionUp -> -1
                        Key.DirectionDown -> 1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (e.type == KeyEventType.KeyDown)
                        scroll.dispatchRawDelta(step * (scroll.viewportSize * .55f).coerceAtLeast(1f))
                    true
                }) {
                Text(title, color = C.Gold, fontWeight = FontWeight.Bold, fontSize = 23.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(14.dp))
                Text(synopsis, color = C.Text, fontSize = 16.sp, lineHeight = 24.sp,
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(scroll))
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Chip("Close", true, close, modifier = Modifier.focusRequester(target))
                    if (scroll.maxValue > 0) Text("    ↑ ↓   Scroll", color = C.Muted, fontSize = 13.sp)
                }
            }
        }
    }
}
