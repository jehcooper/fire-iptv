package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Shelf(val label: String) {
    Continue("Continue Watching"), Recent("Recently Watched Channels"), Releases("New Movies"),
    Sports("Live & Upcoming Sports"), Series("Your Series"), Watchlist("My List"),
    Trakt("Up Next · Trakt"), Favourites("Favourite Channels"), Tables("Standings")
}

internal data class HomeLayout(val rows: List<Shelf> = Shelf.entries.toList(), val hidden: Set<Shelf> = emptySet()) {
    fun encode() = rows.joinToString(",") { (if (it in hidden) "-" else "") + it.name }
    fun move(row: Shelf, step: Int): HomeLayout {
        val index = rows.indexOf(row)
        if (index + step !in rows.indices) return this
        return copy(rows = rows.toMutableList().apply { removeAt(index); add(index + step, row) })
    }
    fun toggle(row: Shelf) = copy(hidden = if (row in hidden) hidden - row else hidden + row)
    companion object {
        fun decode(s: String): HomeLayout {
            val tokens = s.split(",")
            val known = tokens.mapNotNull { token -> Shelf.entries.find { it.name == token.removePrefix("-") } }
            return HomeLayout((known + Shelf.entries).distinct(), known.filter { "-${it.name}" in tokens }.toSet())
        }
    }
}

@Composable
internal fun CustomizeHome(initial: HomeLayout, close: () -> Unit, save: (HomeLayout) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    var moving by remember { mutableStateOf<Shelf?>(null) }
    var before by remember { mutableStateOf(initial) }
    val requests = remember { Shelf.entries.associateWith { FocusRequester() } }
    TvDialog({
        if (moving == null) close() else { draft = before; moving = null }
    }) {
        Row(Modifier.fillMaxSize().background(C.Bg).padding(horizontal = 40.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionTitle("Customize Home")
                draft.rows.forEachIndexed { i, row ->
                    key(row) {
                        FocusCard(onClick = {
                            if (moving == null) { before = draft; moving = row } else moving = null
                        }, onMenu = { if (moving == null) draft = draft.toggle(row) },
                            modifier = Modifier.fillMaxWidth().height(37.dp).focusRequester(requests.getValue(row))
                                .onPreviewKeyEvent { event ->
                                    if (moving != row) false else when (event.key) {
                                        Key.DirectionUp, Key.DirectionDown -> {
                                            if (event.type == KeyEventType.KeyDown)
                                                draft = draft.move(row, if (event.key == Key.DirectionUp) -1 else 1)
                                            true
                                        }
                                        Key.DirectionLeft, Key.DirectionRight -> true
                                        else -> false
                                    }
                                }, scaleOnFocus = 1f) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text((i+1).toString().padStart(2,'0'), color = C.Gold, fontSize = 14.sp, modifier = Modifier.width(36.dp))
                                Text(row.label, color = if (row in draft.hidden) C.Faint else C.Text, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text(if (moving == row) "▲  ▼" else if (row in draft.hidden) "Hidden" else "", color = C.Gold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("Home preview")
                Text("FEATURED MOVIES", color = C.Gold, fontSize = 13.sp)
                draft.rows.filterNot { it in draft.hidden }.take(3).forEach {
                    Text(it.label, fontSize = 16.sp, color = if (it == moving) C.Gold else C.Text)
                }
                Text("Empty rows stay hidden until content is available.", color = C.Muted, fontSize = 13.sp)
                Text(if (moving != null) "↑ ↓  Move   ·   OK  Place   ·   Back  Undo move"
                    else "OK  Pick up   ·   ≡  Hide / show   ·   →  Save options", fontSize = 14.sp, color = C.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("Save", true, { save(draft) })
                    Chip("Reset", false, { draft = HomeLayout() })
                }
            }
        }
        SafeEffect(Unit) { withFrameNanos { }; requests.getValue(initial.rows.first()).tryFocus() }
    }
}
