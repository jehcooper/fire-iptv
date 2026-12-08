package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.sports.Game
import app.sideline.tv.sports.League
import app.sideline.tv.sports.StandRow
import app.sideline.tv.sports.TeamInfo
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** Opens a team's card from any table row. */
object TeamCard {
    var target by mutableStateOf<Pair<League, StandRow>?>(null)
    fun show(l: League?, r: StandRow) { if (l != null) target = l to r }
}

@Composable
fun TeamCardHost() {
    val (l, r) = TeamCard.target ?: return
    TeamCardDialog(l, r) { TeamCard.target = null }
}

@Composable
private fun TeamCardDialog(l: League, r: StandRow, onDismiss: () -> Unit) {
    val prefs = SidelineApp.prefs
    val followed by prefs.followedGames.collectAsState()
    val spoilerFree by prefs.spoilerFree.collectAsState()
    var info by remember(r.teamId) { mutableStateOf<TeamInfo.Info?>(null) }
    var open by remember { mutableStateOf<Game?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(r.teamId) { info = TeamInfo.load(l, r) }
    LaunchedEffect(info != null) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
    open?.let { g -> GameSheet(SidelineApp.scores.game(g.id) ?: g) { open = null }; return }
    val df = remember { java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()) }
    val tf = remember { java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()) }

    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(860.dp).fillMaxHeight(0.9f).clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(r.logo, null, Modifier.size(56.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${l.tag} · ${r.record}" + (r.points?.let { " · $it pts" } ?: ""), color = C.Muted, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                val inf = info
                if (inf == null) { Text("Loading…", color = C.Muted); return@Column }
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    // Left: games.
                    LazyColumn(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 24.dp)) {
                        item { TcLabel("Last 5 results") }
                        if (inf.last.isEmpty()) item { Text(inf.error ?: "No results yet this season.", color = C.Faint, fontSize = 13.sp) }
                        items((inf.last).distinctBy { "l" + it.id }, key = { "l" + it.id }) { g ->
                            val me = g.competitors.firstOrNull { it.id == r.teamId }
                            val opp = g.competitors.firstOrNull { it.id != r.teamId }
                            val ms = me?.score?.toDoubleOrNull(); val os = opp?.score?.toDoubleOrNull()
                            val res = when { ms == null || os == null -> ""; ms > os -> "W"; ms < os -> "L"; else -> "D" }
                            TcGameLine(
                                date = df.format(java.util.Date(g.startMillis)),
                                vs = (if (me?.home == true) "vs " else "@ ") + (opp?.abbr ?: opp?.name ?: ""), logo = opp?.logo,
                                right = if (spoilerFree) "Result hidden" else "$res ${me?.score}–${opp?.score}",
                                rightColor = when (res) { "W" -> C.Accent; "L" -> C.Live; else -> C.Muted },
                                hint = "OK: stats & clips",
                                modifier = if (g == inf.last.first()) Modifier.focusRequester(first) else Modifier,
                            ) { open = g }
                        }
                        item { Spacer(Modifier.height(6.dp)); TcLabel("Next games") }
                        if (inf.next.isEmpty()) item { Text("No upcoming games scheduled.", color = C.Faint, fontSize = 13.sp) }
                        items((inf.next).distinctBy { "n" + it.id }, key = { "n" + it.id }) { g ->
                            val opp = g.competitors.firstOrNull { it.id != r.teamId }
                            val me = g.competitors.firstOrNull { it.id == r.teamId }
                            val on = g.id in followed
                            TcGameLine(
                                date = df.format(java.util.Date(g.startMillis)) + " · " + tf.format(java.util.Date(g.startMillis)),
                                vs = (if (me?.home == true) "vs " else "@ ") + (opp?.abbr ?: opp?.name ?: ""), logo = opp?.logo,
                                right = if (on) "🔔 Reminder on" else "🔕 Remind me", rightColor = if (on) C.Accent else C.Muted,
                                hint = if (on) "OK: cancel reminder" else "OK: pop-up when it starts",
                                modifier = if (inf.last.isEmpty() && g == inf.next.first()) Modifier.focusRequester(first) else Modifier,
                            ) { prefs.toggleFollow(g.id) }
                        }
                    }
                    // Right: numbers with league ranks.
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TcLabel("Team stats · rank in ${l.tag}")
                        inf.stats.forEach { s ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.label, color = C.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text(s.value, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                if (s.rank != null) Text("  ${tcOrdinal(s.rank)}", color = if (s.rank <= 5) C.Accent else C.Faint, fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold, modifier = Modifier.width(48.dp))
                                else Spacer(Modifier.width(48.dp))
                            }
                        }
                        if (inf.stats.isEmpty()) Text("Open this league's table once to load its numbers.", color = C.Faint, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun tcOrdinal(n: Int) = n.toString() + when { n % 100 in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }

@Composable
private fun TcLabel(t: String) = Text(t.uppercase(), color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)

@Composable
private fun TcGameLine(date: String, vs: String, logo: String?, right: String, rightColor: Color, hint: String, modifier: Modifier, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    FocusCard(onClick = onClick, shape = RoundedCornerShape(10.dp), scaleOnFocus = 1.02f, modifier = modifier.fillMaxWidth()) { focused ->
        f = focused
        Row(Modifier.fillMaxWidth().background(if (focused) C.Surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(logo, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(vs, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Text(if (focused) "$date · $hint" else date, color = C.Faint, fontSize = 12.sp, maxLines = 1)
            }
            Text(right, color = rightColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
