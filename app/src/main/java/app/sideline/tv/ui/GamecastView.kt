package app.sideline.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.sports.Game
import app.sideline.tv.sports.Gamecast
import app.sideline.tv.sports.GamecastService
import app.sideline.tv.sports.Leagues
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** A team colour from ESPN ("1d428a"), made light enough to read on dark backgrounds. */
fun teamColor(hex: String?, fallback: Color): Color {
    val h = hex?.removePrefix("#")?.takeIf { it.length == 6 } ?: return fallback
    val c = try { Color(("FF$h").toLong(16)) } catch (e: Exception) { return fallback }
    val lum = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
    return if (lum < 0.25f) Color(c.red * 0.5f + 0.5f, c.green * 0.5f + 0.5f, c.blue * 0.5f + 0.5f) else c
}

/** Loads (and every 20 seconds while live, refreshes) the Gamecast for a game. */
@Composable
fun rememberGamecast(g: Game): Gamecast? {
    var cast by remember(g.id) { mutableStateOf(GamecastService.cached(g)) }
    SafeEffect(g.id, g.state) {
        while (true) {
            GamecastService.load(g)?.let { cast = it }
            if (!g.isLive) break
            delay(20_000)
        }
    }
    return cast
}

/**
 * Gamecast-style stats: scoreboard, line score, the sport's live picture (field / diamond / possession),
 * win probability, team stats as comparison bars, leaders and the play timeline.
 * [compact] is the see-through panel while watching (fewer stats, latest events only).
 */
@Composable
fun GamecastView(g: Game, compact: Boolean = false, modifier: Modifier = Modifier) {
    val cast = rememberGamecast(g)
    val ranks = rememberTeamRanks(g)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
        GcTop(g, cast, compact, scoreboard = true)
        if (cast != null) {
            GcStats(g, cast, if (compact) 6 else 12, ranks = ranks)
            if (!compact) GcLeaders(cast)
            GcTimeline(g, cast, if (compact) 4 else 30)
            GcFooter(cast)
        }
    }
}

/** Each team's league rank per stat (pro leagues and soccer), loaded in the background. */
@Composable
fun rememberTeamRanks(g: Game): Pair<app.sideline.tv.sports.TeamRanks.Ranks, app.sideline.tv.sports.TeamRanks.Ranks>? {
    val r by produceSafe<Pair<app.sideline.tv.sports.TeamRanks.Ranks, app.sideline.tv.sports.TeamRanks.Ranks>?>(null, g.id) {
        value = try { app.sideline.tv.sports.TeamRanks.forGame(g) } catch (e: Exception) { null }
    }
    return r
}

/** Whether the top block (line score, field, diamond, possession, win probability) has anything to show. */
private fun topHasContent(g: Game, cast: Gamecast?): Boolean {
    if (cast == null) return true
    val sport = sportOf(g)
    return (cast.headers.isNotEmpty() && cast.lines.size == 2) ||
        (sport == "football" && g.situation != null) ||
        (cast.baseball != null && g.isLive) ||
        (sport == "soccer" && g.soccer?.possAway != null && g.soccer.possHome != null) ||
        (g.isLive && !cast.lastPlay.isNullOrBlank() && sport != "football") ||
        (cast.homeWinPct != null && !g.isFinal) ||
        (cast.headers.isEmpty() && cast.stats.isEmpty() && cast.timeline.isEmpty())
}

/** The Gamecast as separate selectable blocks for a scrolling list (game details). */
fun androidx.compose.foundation.lazy.LazyListScope.gamecastItems(
    g: Game, cast: Gamecast?,
    ranks: Pair<app.sideline.tv.sports.TeamRanks.Ranks, app.sideline.tv.sports.TeamRanks.Ranks>? = null,
) {
    // Before a game there's no line score or live picture: no empty box.
    if (topHasContent(g, cast)) item(key = "gc-top") { GcBlock { GcTop(g, cast, compact = false, scoreboard = false) } }
    if (cast == null) return
    // Team stats in small blocks, so ▼ steps through every line (one tall block can't scroll on a TV).
    cast.stats.chunked(4).forEachIndexed { i, part ->
        item(key = "gc-stats-$i") { GcBlock { GcStats(g, cast.copy(stats = part), 4, header = i == 0, ranks = ranks) } }
    }
    if (cast.leaders.isNotEmpty()) item(key = "gc-leaders") { GcBlock { GcLeaders(cast) } }
    if (cast.timeline.isNotEmpty()) cast.timeline.chunked(8).forEachIndexed { i, part ->
        item(key = "gc-tl-$i") { GcBlock { GcTimeline(g, cast.copy(timeline = part), 8, label = i == 0) } }
    }
    item(key = "gc-foot") { GcFooter(cast) }
}

@Composable
private fun GcBlock(content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable()
            .clip(RoundedCornerShape(10.dp)).background(C.Surface2)
            .border(2.dp, if (focused) C.Accent else Color.Transparent, RoundedCornerShape(10.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

private fun sportOf(g: Game) = Leagues.byId(g.leagueId)?.path?.substringBefore('/') ?: ""
private fun colors(g: Game) = teamColor(g.away?.color, Color(0xFF8FA3BF)) to teamColor(g.home?.color, Color(0xFF31B9D9))

@Composable
private fun GcTop(g: Game, cast: Gamecast?, compact: Boolean, scoreboard: Boolean) {
    val away = g.away; val home = g.home
    val (aCol, hCol) = colors(g)
    val sport = sportOf(g)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (scoreboard) Row(verticalAlignment = Alignment.CenterVertically) {
            TeamCell(away?.logo, away?.abbr ?: "", away?.record ?: "", Modifier.weight(1f), alignEnd = false)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1.1f).padding(horizontal = 4.dp)) {
                Text("${away?.score ?: ""}  –  ${home?.score ?: ""}", color = C.Text, fontSize = if (compact) 26.sp else 32.sp, fontWeight = FontWeight.Bold)
                Text(cast?.status?.takeIf { it.isNotBlank() } ?: g.detail, color = if (g.isLive) C.Live else C.Muted, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            TeamCell(home?.logo, home?.abbr ?: "", home?.record ?: "", Modifier.weight(1f), alignEnd = true)
        }
        if (cast == null) { Text("Loading game stats…", color = C.Muted, fontSize = 13.sp); return@Column }
        if (cast.headers.isNotEmpty() && cast.lines.size == 2) LineScore(cast, sport)
        if (sport == "football") g.situation?.let { sit ->
            Column {
                BoxWithConstraints(Modifier.fillMaxWidth()) { FieldBar(g, sit, maxWidth) }
                Text(sit.downDistance, color = if (sit.redZone) C.Live else C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                cast.drive?.let { Text("Drive: $it", color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        cast.baseball?.let { d -> if (g.isLive) DiamondView(d) }
        if (sport == "soccer") g.soccer?.let { sc ->
            if (sc.possAway != null && sc.possHome != null) Column {
                SectionLabel("Possession")
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    PossessionBar(g, sc.possAway, sc.possHome, (maxWidth - 110.dp).coerceAtLeast(24.dp))
                }
            }
        }
        if (g.isLive && !cast.lastPlay.isNullOrBlank() && sport != "football")
            Text("Last play: ${cast.lastPlay}", color = C.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        cast.homeWinPct?.let { p -> if (!g.isFinal) WinProbability(away?.abbr ?: "", home?.abbr ?: "", 100 - p, p, aCol, hCol) }
        if (cast.headers.isEmpty() && cast.stats.isEmpty() && cast.timeline.isEmpty())
            Text("ESPN has no detailed stats for this game.", color = C.Faint, fontSize = 12.sp)
    }
}

@Composable
private fun GcStats(
    g: Game, cast: Gamecast, max: Int, header: Boolean = true,
    ranks: Pair<app.sideline.tv.sports.TeamRanks.Ranks, app.sideline.tv.sports.TeamRanks.Ranks>? = null,
) {
    if (cast.stats.isEmpty()) return
    val (aCol, hCol) = colors(g)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val pre = g.state == "pre"
        if (header) SectionLabel(if (pre) "Season stats" + (if (ranks != null) " · league rank" else "") else "Team stats" + (if (ranks != null) " · season rank" else ""))
        Row(Modifier.fillMaxWidth()) {
            Text(g.away?.abbr ?: "", color = aCol, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(g.home?.abbr ?: "", color = hCol, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        cast.stats.take(max).forEach { s ->
            StatBar(s, aCol, hCol,
                app.sideline.tv.sports.TeamRanks.rankOf(ranks?.first, s.keys), app.sideline.tv.sports.TeamRanks.rankOf(ranks?.second, s.keys), pre)
        }
    }
}

@Composable
private fun GcLeaders(cast: Gamecast) {
    if (cast.leaders.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel("Leaders")
        cast.leaders.forEach { l ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(l.away, color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(l.category, color = C.Faint, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.width(110.dp))
                Text(l.home, color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GcTimeline(g: Game, cast: Gamecast, max: Int, label: Boolean = true) {
    if (cast.timeline.isEmpty()) return
    val (aCol, hCol) = colors(g)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label) SectionLabel(when (sportOf(g)) { "soccer" -> "Goals & cards"; "hockey" -> "Goals & penalties"; else -> "Scoring" } + " · latest first")
        cast.timeline.take(max).forEach { e -> EventRow(e, if (e.team == g.away?.abbr) aCol else if (e.team == g.home?.abbr) hCol else C.Muted) }
    }
}

@Composable
private fun GcFooter(cast: Gamecast) {
    Text("Live from ESPN · updated ${java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale.getDefault()).format(java.util.Date(cast.updatedAt))}",
        color = C.Faint, fontSize = 11.sp)
}

@Composable
private fun TeamCell(logo: String?, abbr: String, record: String, modifier: Modifier, alignEnd: Boolean) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start) {
        if (!alignEnd && logo != null) { AsyncImage(logo, null, Modifier.size(40.dp)); Spacer(Modifier.width(8.dp)) }
        Column(horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
            Text(abbr, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (record.isNotBlank()) Text(record, color = C.Faint, fontSize = 11.sp)
        }
        if (alignEnd && logo != null) { Spacer(Modifier.width(8.dp)); AsyncImage(logo, null, Modifier.size(40.dp)) }
    }
}

@Composable
private fun SectionLabel(t: String) {
    Text(t.uppercase(), color = C.Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 2.dp))
}

@Composable
private fun LineScore(cast: Gamecast, sport: String) {
    val extraHeads = if (sport == "baseball" && cast.lines.all { it.extra.size == 2 }) listOf("H", "E") else emptyList()
    ScoreGrid(cast.headers, cast.lines.map { Triple(it.abbr, it.periods, it.total) },
        if (sport == "baseball") "R" else "T", extraHeads, cast.lines.map { it.extra })
}

/** Wrap periods as a group so headers, values and totals stay aligned on narrow panels. */
@Composable
internal fun ScoreGrid(headers: List<String>, lines: List<Triple<String, List<String>, String>>,
    totalLabel: String = "T", extras: List<String> = emptyList(), values: List<List<String>> = emptyList()) {
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
        .background(C.Surface2).padding(horizontal = 8.dp, vertical = 6.dp)) {
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val available = ((maxWidth.value - 56f) / (28f * scale)).toInt()
        val capacity = (available - 1 - extras.size).coerceAtLeast(1)
        val bands = headers.indices.chunked(capacity).ifEmpty { listOf(emptyList<Int>()) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            bands.forEachIndexed { band, indexes ->
                val last = band == bands.lastIndex
                val columns = if (last) listOf(totalLabel) + extras else emptyList()
                val labels = indexes.map { headers[it] } + columns
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(56.dp))
                    labels.forEach { Text(it, color = C.Muted, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
                }
                lines.forEachIndexed { row, (team, periods, total) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(team, color = C.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
                        indexes.forEach { i -> Text(periods.getOrNull(i).orEmpty().ifBlank { "–" }, color = C.Text,
                            fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
                        if (last) {
                            Text(total, color = C.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                            extras.indices.forEach { i -> Text(values.getOrNull(row)?.getOrNull(i) ?: "–", color = C.Muted,
                                fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WinProbability(a: String, h: String, ap: Double, hp: Double, aCol: Color, hCol: Color) {
    Column {
        SectionLabel("Win probability")
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text("$a ${"%.0f".format(ap)}%", color = aCol, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${"%.0f".format(hp)}% $h", color = hCol, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
            Box(Modifier.weight((ap / 100).toFloat().fracIn(0.01f, 0.99f)).fillMaxHeight().background(aCol))
            Box(Modifier.weight((hp / 100).toFloat().fracIn(0.01f, 0.99f)).fillMaxHeight().background(hCol))
        }
    }
}

/** One stat: away value · label · home value, with a split bar (bigger share = more). */
@Composable
private fun StatBar(s: Gamecast.StatRow, aCol: Color, hCol: Color, rankA: Int? = null, rankB: Int? = null, pre: Boolean = true) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(s.away, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.8f))
            Text(s.label, color = C.Muted, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(s.home, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.8f))
        }
        // League rank under each team's number (season rank; "1st" = best in the league).
        if (rankA != null || rankB != null) Row(Modifier.fillMaxWidth()) {
            Text(rankA?.let { (if (pre) "" else "season ") + ordinal(it) } ?: "", color = if ((rankA ?: 99) <= 5) C.Accent else C.Faint,
                fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(rankB?.let { (if (pre) "" else "season ") + ordinal(it) } ?: "", color = if ((rankB ?: 99) <= 5) C.Accent else C.Faint,
                fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        val a = s.a ?: 0.0; val b = s.b ?: 0.0
        if (a + b > 0) Row(Modifier.fillMaxWidth().padding(top = 3.dp).height(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0x22FFFFFF)), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.fillMaxWidth((a / (a + b)).toFloat().fracIn(0.02f, 1f)).fillMaxHeight().background(aCol))
            }
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0x22FFFFFF)), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth((b / (a + b)).toFloat().fracIn(0.02f, 1f)).fillMaxHeight().background(hCol))
            }
        }
    }
}

@Composable
private fun EventRow(e: Gamecast.Event, teamCol: Color) {
    val (mark, markCol) = when (e.kind) {
        Gamecast.Kind.SCORE -> "●" to C.Live
        Gamecast.Kind.PENALTY -> "■" to C.Gold
        Gamecast.Kind.CARD_YELLOW -> "▮" to Color(0xFFFFD43B)
        Gamecast.Kind.CARD_RED -> "▮" to Color(0xFFE5484D)
        else -> "•" to C.Muted
    }
    Row(verticalAlignment = Alignment.Top) {
        Text(mark, color = markCol, fontSize = 12.sp, modifier = Modifier.width(16.dp).padding(top = 1.dp))
        Text(listOf(e.period, e.clock).filter { it.isNotBlank() }.joinToString(" "), color = C.Faint, fontSize = 12.sp, modifier = Modifier.width(74.dp))
        Text(e.team, color = teamCol, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
        Text(e.text, color = C.Text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** Baseball: bases, count and outs, batter vs pitcher. */
@Composable
private fun DiamondView(d: Gamecast.Diamond) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(64.dp)) {
            val s = size.minDimension
            fun base(cx: Float, cy: Float, on: Boolean) {
                val r = s * 0.13f
                val p = Path().apply { moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close() }
                if (on) drawPath(p, Color(0xFFD4AF37)) else drawPath(p, Color(0x88FFFFFF), style = Stroke(width = 2f))
            }
            base(s * 0.5f, s * 0.2f, d.second)
            base(s * 0.8f, s * 0.5f, d.first)
            base(s * 0.2f, s * 0.5f, d.third)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text("B ${d.balls}   S ${d.strikes}   O ${d.outs}", color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp)) {
                repeat(3) { i -> Box(Modifier.size(8.dp).clip(CircleShape).background(if (i < d.outs) C.Live else Color(0x44FFFFFF))) }
            }
            d.batter?.let { Text("At bat: $it", color = C.Muted, fontSize = 12.sp) }
            d.pitcher?.let { Text("Pitching: $it", color = C.Muted, fontSize = 12.sp) }
        }
    }
}

private fun ordinal(n: Int) = n.toString() + when { n % 100 in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }
