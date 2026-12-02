package app.sideline.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.sports.Game
import app.sideline.tv.ui.C
import app.sideline.tv.ui.GamecastView
import app.sideline.tv.ui.rememberGamecast

/** See-through Gamecast on the right while a game is on (Menu shows/hides it). */
@Composable
fun StatsPanel(g: Game) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.fillMaxHeight().width(460.dp).background(Color(0x99000000)).padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            GamecastView(g, compact = true)
            Text("Menu: hide stats · Hold Menu: other games", color = C.Faint, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/** "Catch me up" when you join a game already under way. */
@Composable
fun CatchUpCard(g: Game) {
    val cast = rememberGamecast(g)
    Box(Modifier.fillMaxSize().padding(36.dp), contentAlignment = Alignment.TopStart) {
        Column(
            Modifier.width(560.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xE6101620))
                .border(2.dp, C.Accent, RoundedCornerShape(16.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("CATCH ME UP", color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Text("${g.away?.abbr} ${g.away?.score}  –  ${g.home?.score} ${g.home?.abbr}", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(cast?.status?.takeIf { it.isNotBlank() } ?: g.detail, color = C.Live, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            val events = cast?.timeline.orEmpty().filter { it.kind == app.sideline.tv.sports.Gamecast.Kind.SCORE }.reversed()
            if (events.isNotEmpty()) {
                Text("SO FAR", color = C.Faint, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                events.takeLast(6).forEach { e ->
                    Text(listOf(e.period, e.clock, e.team).filter { it.isNotBlank() }.joinToString(" ") + " · " + e.text,
                        color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            cast?.stats?.take(3)?.forEach { s -> Text("${s.label}: ${s.away} – ${s.home}", color = C.Muted, fontSize = 13.sp) }
            cast?.homeWinPct?.let { Text("Win probability: ${g.home?.abbr} ${"%.0f".format(it)}%", color = C.Muted, fontSize = 13.sp) }
            Text("OK or Back to close", color = C.Faint, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** "OK  Skip intro" style prompt at the bottom right. */
@Composable
fun SkipPrompt(label: String) {
    Box(Modifier.fillMaxSize().padding(end = 56.dp, bottom = 120.dp), contentAlignment = Alignment.BottomEnd) {
        Row(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xEEFFFFFF)).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("OK", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.border(1.5.dp, Color.Black, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Next-episode countdown. */
@Composable
fun NextEpisodeCard(label: String, seconds: Int) {
    Box(Modifier.fillMaxSize().padding(end = 56.dp, bottom = 120.dp), contentAlignment = Alignment.BottomEnd) {
        Column(Modifier.width(440.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xEE101620))
            .border(2.dp, C.Accent, RoundedCornerShape(14.dp)).padding(18.dp)) {
            Text("NEXT EPISODE IN $seconds s", color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Text(label, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            Text("OK: play now · Back: cancel", color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Shown once per kind of player: what each button does. */
@Composable
fun KeysCard(title: String, lines: List<Pair<String, String>>) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(620.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0101620)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            lines.forEach { (k, v) ->
                Row {
                    Text(k, color = C.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(170.dp))
                    Text(v, color = C.Text, fontSize = 15.sp)
                }
            }
            Text("Press any button to close. The same hints show at the bottom whenever the controls appear.",
                color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
