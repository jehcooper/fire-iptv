package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.text.style.TextOverflow
import androidx.activity.compose.BackHandler
import app.sideline.tv.sports.LeagueKind
import app.sideline.tv.sports.StandGroup
import app.sideline.tv.sports.StandRow
import app.sideline.tv.sports.Standings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import app.sideline.tv.ui.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.player.Play
import app.sideline.tv.sports.ChannelMatch
import app.sideline.tv.sports.MatchTier
import app.sideline.tv.sports.Game
import app.sideline.tv.sports.brief
import app.sideline.tv.sports.scheduleException
import androidx.compose.foundation.layout.FlowRow
import app.sideline.tv.sports.GameMatcher
import app.sideline.tv.sports.Leagues
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import app.sideline.tv.sports.SportsDesk as Desk
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private enum class StateFilter(val label: String) { ALL("All games"), LIVE("Live"), UPCOMING("Upcoming"), FINAL("Final") }
private enum class FavFilter(val label: String) { ALL("All teams"), MINE("My teams"), FOLLOWED("Pop-ups & pinned") }

/** Rough game length, only for the estimated end time and progress bar (shown with "~"). */
fun estDurationMin(leagueId: String): Int {
    val p = Leagues.byId(leagueId)?.path ?: ""
    return when {
        p.startsWith("football/college") -> 210
        p.startsWith("football") -> 190
        p.startsWith("hockey") -> 160
        p.startsWith("basketball/nba") || p.startsWith("basketball/wnba") -> 145
        p.startsWith("basketball") -> 125
        p.startsWith("baseball") -> 175
        p.startsWith("soccer") -> 115
        p.startsWith("tennis") -> 150
        p.startsWith("golf") -> 300
        p.startsWith("racing") -> 120
        else -> 240
    }
}

private fun dayLabel(ms: Long): String {
    val cal = java.util.Calendar.getInstance()
    val today = cal.get(java.util.Calendar.DAY_OF_YEAR) to cal.get(java.util.Calendar.YEAR)
    cal.timeInMillis = ms
    val d = cal.get(java.util.Calendar.DAY_OF_YEAR) to cal.get(java.util.Calendar.YEAR)
    cal.timeInMillis = System.currentTimeMillis() + 86_400_000L
    val tomorrow = cal.get(java.util.Calendar.DAY_OF_YEAR) to cal.get(java.util.Calendar.YEAR)
    return when (d) {
        today -> "Today"
        tomorrow -> "Tomorrow"
        else -> java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(java.util.Date(ms))
    }
}

/**
 * Sports tab: a list of games on the left (time + progress, league and clock, both teams with their table position,
 * scores) and the highlighted game's details on the right (channels showing it, pop-ups/pin, live stats).
 * Filters along the top; "Tables" switches to full league tables.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SportsScreen(goTo: (Tab) -> Unit) {
    val prefs = SidelineApp.prefs
    val scores by SidelineApp.scores.board.collectAsState()
    val options by Desk.settings.collectAsState()
    val clips by Desk.clips.collectAsState()
    var customize by remember { mutableStateOf(false) }
    var inbox by remember { mutableStateOf<String?>(null) }
    var date by rememberSaveable { mutableStateOf("") }
    var schedule by remember(date) { mutableStateOf<Map<String,List<Game>>?>(null) }
    val favLeagues by prefs.favLeagues.collectAsState()
    val followed by prefs.followedGames.collectAsState()
    val pinned by prefs.pinnedGames.collectAsState()
    val favTeams by prefs.favTeams.collectAsState()
    val spoilerFree by prefs.spoilerFree.collectAsState()
    val favConfs by prefs.favConferences.collectAsState()
    val confs by SidelineApp.scores.conferences.collectAsState()
    val leagues = Leagues.all.filter { it.id in favLeagues } +
        confs.filter { it.id in favConfs }.map { Leagues.conferenceLeague(it) }
    val order = leagues.map { it.id }
    val rev by SidelineApp.repo.liveRevision.collectAsState()
    val watching=options["watch"]=="1"
    var failures by remember(date, order) { mutableStateOf(emptySet<String>()) }
    SafeEffect(date,order) {
        if (date.isEmpty()) return@SafeEffect
        val failed = mutableSetOf<String>()
        val format = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
        val result = leagues.associate { league ->
            val games = app.sideline.tv.sports.EspnClient.scoreboard(league, date)
            if (games == null) failed.add(league.id)
            league.id to games.orEmpty().filter { format.format(java.util.Date(it.startMillis)) == date }
        }
        failures = failed
        schedule = result
    }
    val source=if(date=="") scores else schedule.orEmpty()
    val candidates=remember(source){source.values.flatten().distinctBy { it.id }.filterNot { it.isFinal }}
    var playable by remember(watching,date){mutableStateOf<Set<String>?>(null)}
    SafeEffect(watching,rev,candidates.map { it.id to it.broadcasts }) {
        if(watching) playable=withContext(Dispatchers.Default) {
            candidates.filter { g->(GameMatcher.cached(g.id) ?: GameMatcher.quick(g,SidelineApp.repo)).isNotEmpty() }.map { it.id }.toSet()
        }
    }
    val board=remember(source,watching,playable) { if(!watching) source else source.mapValues { (_,games)->games.filter { it.id in playable.orEmpty() } } }
    if(customize) DeskOptions { customize=false }
    inbox?.let { Highlights(it.ifBlank { null }) { inbox=null } }

    var stateF by rememberSaveable { mutableStateOf(StateFilter.ALL) }
    var sport by rememberSaveable { mutableStateOf("all") }
    var favF by rememberSaveable { mutableStateOf(FavFilter.ALL) }
    var tables by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf<String?>(null) }
    var shownId by remember { mutableStateOf<String?>(null) }
    var openGame by remember { mutableStateOf<Game?>(null) }
    val detailsFirst = remember { FocusRequester() }


    var restoreStandings by remember { mutableStateOf(false) }
    val standingsButton = remember { FocusRequester() }
    BackHandler(enabled = tables != null) { restoreStandings = true; tables = null }
    // Event channels ("NHL 03: Flames at Senators") are renamed daily, so use a fresh channel list.
    SafeEffect(Unit) { SidelineApp.repo.refreshLiveIfOlder(60 * 60_000L) }

    val all = remember(board) { board.values.flatten().distinctBy { it.id } }
    // League tables give each team's position "(3)"; downloaded in the background, cached 15 minutes.
    var standTick by remember { mutableStateOf(0) }
    val tableLeagues = remember(all) {
        all.mapNotNull { Leagues.byId(it.leagueId) }.filter { it.kind == LeagueKind.TEAM }.map { it.baseId }.distinct()
    }
    SafeEffect(tableLeagues) {
        tableLeagues.forEach { id -> Leagues.byId(id)?.let { Standings.official(it) }; standTick++ }
    }

    fun isMine(g: Game) = g.competitors.any { Leagues.teamKey(g.leagueId, it.id) in favTeams }
    fun filtered(games: List<Game>) = when (favF) {
        FavFilter.ALL -> games
        FavFilter.MINE -> games.filter { isMine(it) }
        FavFilter.FOLLOWED -> games.filter { it.id in followed || it.id in pinned }
    }
    val pool = remember(board, favF, favTeams, followed, pinned) {
        board.mapValues { filtered(it.value.distinctBy { g -> g.id }) } + ("all" to filtered(all))
    }
    val byFav = pool[sport].orEmpty()
    val counts = mapOf(
        StateFilter.ALL to byFav.size,
        StateFilter.LIVE to byFav.count { it.isLive },
        StateFilter.UPCOMING to byFav.count { it.state == "pre" },
        StateFilter.FINAL to byFav.count { it.isFinal },
    )
    fun sortKey(list: List<Game>, newestFirst: Boolean) = list.sortedWith(
        compareByDescending<Game> { isMine(it) }
            .thenBy { order.indexOf(it.leagueId).let { i -> if (i < 0) 999 else i } }
            .thenBy { if (newestFirst) -it.startMillis else it.startMillis },
    )
    val sections = remember(board, sport, favF, favTeams, followed, pinned, order, stateF) {
        listOf(
            "Live" to sortKey(byFav.filter { it.isLive }, false),
            "Upcoming" to sortKey(byFav.filter { it.state == "pre" }, false),
            "Final" to sortKey(byFav.filter { it.isFinal }, true),
        ).filter { (t, l) ->
            l.isNotEmpty() && when (stateF) {
                StateFilter.ALL -> true; StateFilter.LIVE -> t == "Live"; StateFilter.UPCOMING -> t == "Upcoming"; StateFilter.FINAL -> t == "Final"
            }
        }
    }
    val shownGames = remember(sections) { sections.flatMap { it.second } }
    val shown = shownGames.firstOrNull { it.id == shownId } ?: shownGames.firstOrNull()
    val shortcuts = remember(pool, leagues, sport) {
        listOf("all") + leagues.map { it.id }.distinct().filter { it == sport || pool[it].orEmpty().isNotEmpty() }
            .sortedBy { when (it) { "epl" -> 0; "ncaaf" -> 1; "ncaab" -> 2; else -> 3 } }
    }
    fun selectLeague(id: String) {
        sport = id
        shownId = null
        val games = pool[id].orEmpty()
        if (games.none { when (stateF) {
            StateFilter.ALL -> true
            StateFilter.LIVE -> it.isLive
            StateFilter.UPCOMING -> it.state == "pre"
            StateFilter.FINAL -> it.isFinal
        } }) stateF = StateFilter.ALL
    }

    var listMode by rememberSaveable { mutableStateOf(Desk.on("board")) }
    val priority=remember(shownGames,options,favTeams,pinned) {
        shownGames.sortedWith(compareBy<Game>({if(it.isLive) 0 else if(it.isFinal) 2 else 1},{it.id !in pinned},{!isMine(it)},{Desk.priority(it)},{if(it.isFinal) -it.startMillis else it.startMillis}))
    }
    val hero=priority.firstOrNull()
    val normalDashboard = !listMode && date.isEmpty() && stateF in listOf(StateFilter.ALL,StateFilter.UPCOMING) &&
        favF != FavFilter.FOLLOWED && Desk.on("row:My teams")
    var fixturesReady by remember(favTeams, normalDashboard) { mutableStateOf(!normalDashboard || favTeams.isEmpty()) }
    var fixtures by remember(favTeams) { mutableStateOf<List<Game>>(emptyList()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    SafeEffect(favTeams,normalDashboard) {
        if (normalDashboard) while (true) {
            val loaded = mutableListOf<Game>()
            for (batch in favTeams.chunked(3)) {
                kotlinx.coroutines.coroutineScope {
                    batch.map { key -> async(Dispatchers.Default) { app.sideline.tv.sports.EspnClient.upcoming(key).sortedBy { it.startMillis }.take(3) } }
                        .forEach { loaded.addAll(it.await()) }
                }
                fixtures = (loaded + fixtures).distinctBy { it.id }
            }
            fixtures = loaded.distinctBy { it.id }
            fixturesReady = true
            repeat(5) { delay(60000L); now = System.currentTimeMillis() }
        }
    }
    val groups=remember(priority,options,clips,favTeams,sport,fixtures,normalDashboard,now,confs,source) {
        val mine = priority.filter { isMine(it) }
        val myGames = if (!normalDashboard) mine else {
            val league = Leagues.byId(sport)
            val conference = confs.firstOrNull { Leagues.conferenceLeague(it).id == sport }
            val known = source.values.flatten().associateBy { it.id }
            val future = (known.values.filter { isMine(it) } + fixtures.map { known[it.id] ?: it }).filter { game ->
                game.state == "pre" && !game.scheduleException() && game.startMillis > now &&
                    (game.startMillis-now <= 14L*86400000L || fixtures.any { it.id == game.id }) &&
                    (sport == "all" || sport == game.leagueId ||
                        (league?.baseId == game.leagueId && conference?.teams?.any { t -> game.competitors.any { it.id==t.id } } == true))
            }.sortedBy { it.startMillis }
            val next = favTeams.mapNotNull { team -> future.firstOrNull { team in Desk.keys(it) } }
                .distinctBy { it.id }.sortedWith(compareBy({Desk.priority(it)}, {it.startMillis}))
            mine.filter { it.isLive } + next + mine.filter { it.isFinal }
        }
        Desk.order().filter { Desk.on("row:"+it) }.map { title->title to when(title){
            "My teams" -> myGames
            "Live now" -> priority.filter { it.isLive }
            "Starting soon" -> priority.filter { it.state=="pre" }
            "Recent results" -> priority.filter { it.isFinal }
            "Highlights" -> priority.filter { g->clips.any { it.game==g.id } }
            else -> emptyList()
        } }.filter { it.second.isNotEmpty() || it.first=="League standings" && sport=="all" }
    }
    val entry = LocalEntry.current
    val target = remember { FocusRequester() }
    val actions = rememberLazyListState()
    SafeEffect(restoreStandings, tables) {
        if (restoreStandings && tables == null) {
            actions.scrollToItem(7)
            androidx.compose.runtime.withFrameNanos { }
            standingsButton.tryFocus()
            restoreStandings = false
        }
    }
    val vertical = rememberLazyListState()
    val matches = if (!listMode && hero != null && !hero.isFinal && tables == null) rememberMatches(hero) else null
    val watch = hero?.isLive == true && !matches.isNullOrEmpty()
    val matcherRevision by GameMatcher.updates.collectAsState()
    val channelsLoading by SidelineApp.repo.loadingLive.collectAsState()
    val matchesReady = listMode || hero?.isLive != true || watch ||
        (!channelsLoading && (SidelineApp.repo.channels.value.isEmpty() ||
            remember(hero.id, matcherRevision, rev) { GameMatcher.cached(hero.id) != null }))
    val initialReady = tables != null || (fixturesReady && matchesReady &&
        (date.isEmpty() || schedule != null) && (!watching || playable != null))
    val rows = if (listMode) sections else groups
    var switching by remember { mutableStateOf<String?>(null) }
    val retained = switching?.let { id -> rows.firstOrNull { pair -> pair.second.any { it.id == id } } }
    val row = retained ?: rows.firstOrNull { it.second.isNotEmpty() }
    val gameId = if (retained == null) row?.second?.firstOrNull()?.id else switching
    val column = row?.second?.distinctBy { it.id }?.indexOfFirst { it.id == gameId }?.coerceAtLeast(0) ?: 0
    val rowNumber = rows.indexOfFirst { it.first == row?.first }.coerceAtLeast(0)
    val position = if (!listMode) rowNumber else rows.take(rowNumber).sumOf { 1 + it.second.distinctBy { g -> g.id }.size } + 1 + column
    val preferWatch = watch && retained == null
    val control = remember { FocusRequester() }
    val controlIndex = when {
        stateF != StateFilter.ALL -> 5
        favF != FavFilter.ALL -> 6
        watching -> 2
        date.isNotEmpty() -> 1
        sport != "all" -> -1
        else -> 0
    }
    val strip = rememberLazyListState()
    val selectedFilter = remember { FocusRequester() }
    val firstGames = groups.firstOrNull { it.first != "League standings" && it.second.isNotEmpty() }
    val returnCard = remember(sport) { FocusRequester() }
    var lastGame by remember(sport) { mutableStateOf<String?>(null) }
    val returnId = firstGames?.second?.firstOrNull { it.id == lastGame }?.id ?: firstGames?.second?.firstOrNull()?.id
    val filterScope = rememberSafeScope()
    fun gameLink(id: String) = Modifier.then(if (id == returnId) Modifier.focusRequester(returnCard) else Modifier)
        .onFocusChanged { if (it.hasFocus) lastGame = id }
        .focusProperties { up = selectedFilter.orDefault() }
        .onPreviewKeyEvent { event ->
            if (event.key == Key.DirectionUp && event.type == KeyEventType.KeyDown) {
                filterScope.launch {
                    val i = shortcuts.indexOf(sport).coerceAtLeast(0) + 4
                    val chip = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
                    if (chip == null || chip.offset < 0 || chip.offset + chip.size > strip.layoutInfo.viewportEndOffset)
                        strip.scrollToItem(i)
                    androidx.compose.runtime.withFrameNanos { }
                    selectedFilter.tryFocus()
                }
                true
            } else false
        }
    fun mark(index: Int) = if (index == controlIndex) Modifier.focusRequester(control) else Modifier
    fun switchView() {
        switching = shownId
        listMode = !listMode
        entry.pending = Tab.Sports
    }
    SafeEffect(entry.pending) { if (entry.pending == null) switching = null }
    fun entering() = entry.pending == Tab.Sports || entry.initialSports
    SafeEffect(entry.pending, entry.initialSports, gameId, preferWatch, listMode, position, tables, controlIndex, sport, initialReady) {
        if (!entering()) return@SafeEffect
        val controls = tables != null || (!preferWatch && gameId == null)
        if (tables == null) {
            actions.scrollToItem(if (controls) controlIndex.coerceAtLeast(0) else 0)
            if (controls && controlIndex < 0)
                strip.scrollToItem(shortcuts.indexOf(sport).coerceAtLeast(0) + if (listMode) 1 else 4)
            if (!controls && !preferWatch) vertical.scrollToItem(position)
        }
        val destination = if (controls) control else target
        while (entering()) {
            androidx.compose.runtime.withFrameNanos { }
            if (entering() && destination.tryFocus()) {
                entry.pending = null
                if (initialReady) entry.initialSports = false
                break
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Night).padding(horizontal = 24.dp).onPreviewKeyEvent { e->
        if(tables==null && e.key==Key.Menu) { if(e.type==KeyEventType.KeyUp) switchView();true } else false
    }) {
        if (tables == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if(listMode) "Sports Hub" else "My Sports", color = C.Text, fontSize = 27.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 5.dp, end = 18.dp))
                LazyRow(state = actions, horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(5.dp)) {
                    item { CinemaAction(if (listMode) "My Sports" else "All Games", modifier = mark(0)) { switchView() } }
                    item { CinemaAction(if(date=="") "Schedule ▾" else date.takeLast(4)+" ▾", modifier = mark(1)){picker="date"} }
                    item { CinemaAction("Watchable only",watching,mark(2)){ Desk.toggle("watch") } }
                    item { CinemaAction("Highlights  "+clips.count { !it.seen }) { inbox="" } }
                    item { CinemaAction("Customize"){customize=true} }
                    item { CinemaAction("${stateF.label}  ${counts[stateF] ?: 0} ▾", stateF != StateFilter.ALL, mark(5)) { picker = "state" } }
                    item { CinemaAction("${favF.label} ▾", favF != FavFilter.ALL, mark(6)) { picker = "fav" } }
                    item { CinemaAction("Standings ▾", modifier = Modifier.focusRequester(standingsButton)) { picker = "tables" } }
                    item { CinemaAction("Settings") { goTo(Tab.Settings) } }
                }
            }
            if(!listMode && hero!=null) Spotlight(hero,isMine(hero),spoilerFree,{openGame=hero},{inbox=hero.id},matches,if(preferWatch) Modifier.focusRequester(target) else Modifier)
            SafeEffect(sport,listMode) {
                if(sport=="all") return@SafeEffect
                val index = shortcuts.indexOf(sport)
                if (index >= 0 && strip.layoutInfo.visibleItemsInfo.none { it.index == index + (if(listMode) 1 else 4) })
                    strip.animateScrollToItem(if(listMode) index else index+3)
            }
            LazyRow(modifier = Modifier.onPreviewKeyEvent { event ->
                !listMode && event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown && returnCard.tryFocus()
            }, state = strip, horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                if(!listMode) {
                    item { CinemaAction("My teams",favF==FavFilter.MINE){favF=if(favF==FavFilter.MINE) FavFilter.ALL else FavFilter.MINE} }
                    item { CinemaAction("Live  "+counts[StateFilter.LIVE],stateF==StateFilter.LIVE){stateF=if(stateF==StateFilter.LIVE) StateFilter.ALL else StateFilter.LIVE} }
                    item { CinemaAction("Upcoming  "+counts[StateFilter.UPCOMING],stateF==StateFilter.UPCOMING){stateF=if(stateF==StateFilter.UPCOMING) StateFilter.ALL else StateFilter.UPCOMING} }
                }
                item { CinemaAction("Leagues ▾") { picker = "sport" } }
                items(shortcuts, key = { it }) { id ->
                    val league = Leagues.byId(id)
                    val name = when {
                        id == "all" -> "All sports"
                        id == "epl" -> "Premier League"
                        id.startsWith(Leagues.CONF_PREFIX) -> league?.name ?: id
                        else -> league?.tag ?: id
                    }
                    val games = pool[id].orEmpty()
                    val live = games.count { it.isLive }
                    val summary = if (live > 0) "  ·  $live live" else "  ·  ${games.size}"
                    CinemaAction(name + summary, id == sport, if (id == sport) mark(-1).focusRequester(selectedFilter) else Modifier) { selectLeague(id) }
                }
            }
        } else {
            Chip("Tables  ·  ${Leagues.byId(tables!!)?.name.orEmpty()} ▾", true, { picker = "tables" },
                modifier = Modifier.padding(8.dp).focusRequester(control), compact = true)
        }

        val t = tables
        val failedSchedule = sport in failures || (sport == "all" && failures.isNotEmpty())
        if (failedSchedule && shownGames.isNotEmpty() && t == null)
            Text("Couldn't load the schedule for " + failures.joinToString { Leagues.byId(it)?.name ?: it }, color = C.Muted)
        if (t != null) {
            TablesView(t, remember(favTeams) { favTeams.map { it.substringAfter('|') }.toSet() })
        } else if (shownGames.isEmpty() && (listMode || groups.none { it.second.isNotEmpty() })) {
            EmptyState(if (failedSchedule) "Couldn't load the schedule" else "No games here", if (failedSchedule) "Please try again." else if(watching && playable==null) "Checking your channels…" else if(date!="" && schedule==null) "Loading schedule…" else "Nothing matches these filters right now. Try “All games” or “All sports”.")
        } else if (!listMode) {
            androidx.compose.runtime.key(sport, stateF, favF) {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                    val cardWidth = (maxWidth - 36.dp) / 3
                    LazyColumn(Modifier.fillMaxSize().arrive(sport, 5f, 150), state = vertical, contentPadding = PaddingValues(bottom = 20.dp)) {
                        items(groups, key = { it.first }) { (title, games) ->
                            if(title=="League standings") StandingsSection(all,favTeams,order.map { it+"|standings" }.toSet())
                            else Column {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp)) {
                                    if (title == "Live now") Text("●  ", color = C.Live, fontSize = 16.sp)
                                    Text(title, color = C.Text,
                                        fontWeight = FontWeight.Bold, fontSize = 20.sp)
                                    Text("   ${games.size}", color = C.Muted, fontSize = 14.sp)
                                }
                                val horizontal = rememberLazyListState()
                                SafeEffect(entry.pending, entry.initialSports, gameId, preferWatch, column) {
                                    if (entering() && !preferWatch && title == row?.first) horizontal.scrollToItem(column)
                                }
                                OrderedRow(games, { it.id }, 12.dp, PaddingValues(6.dp), horizontal) { game ->
                                        MatchTile(game, Modifier.width(cardWidth).then(if (title == firstGames?.first) gameLink(game.id) else Modifier).then(if (!preferWatch && title == row?.first && game.id == gameId) Modifier.focusRequester(target) else Modifier), isMine(game), alertsEnabled(game),
                                            spoilerFree, { if(title=="Highlights") inbox=game.id else openGame = game }, { shownId = game.id })
                                }
                            }
                        }
                    }
                }
            }
        } else androidx.compose.runtime.key(sport, stateF, favF) { Row(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1.05f).fillMaxHeight(), state = vertical, verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                sections.forEach { (title, list) ->
                    item(key = "h-$title") {
                        Text("${Leagues.byId(sport)?.name ?: "All sports"}  ·  $title  ${list.size}", color = if (title == "Live") C.Live else C.Muted, fontSize = 13.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp))
                    }
                    items((list).distinctBy { it.id }, key = { it.id }) { g ->
                        GameListRow(
                            g, standTick, alertsEnabled(g), g.id in pinned, spoilerFree, selected = g.id == shown?.id, modifier = if (g.id == gameId) Modifier.focusRequester(target) else Modifier,
                            onFocus = { shownId = g.id },
                            onClick = {
                                shownId = g.id
                                try { detailsFirst.requestFocus() } catch (_: IllegalStateException) {}
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                shown?.let { current ->
                    androidx.compose.runtime.key(current.id) {
                        SportsDetails(current, detailsFirst, onMore = { openGame = current })
                    }
                }
            }
        } }
    }

    when (picker) {
        "date" -> PickDialog("Schedule", listOf("" to "Current schedule")+(-3..7).map { d->
            val day=java.util.Calendar.getInstance().apply { add(java.util.Calendar.DATE,d) }.time
            java.text.SimpleDateFormat("yyyyMMdd",java.util.Locale.US).format(day) to if(d==0) "Today" else java.text.SimpleDateFormat("EEE d MMM",java.util.Locale.getDefault()).format(day)
        },date,{date=it;picker=null},{picker=null})
        "state" -> PickDialog("Game status", StateFilter.values().map { it.name to "${it.label}  ${counts[it] ?: 0}" },
            stateF.name, onPick = { stateF = StateFilter.valueOf(it); shownId = null; picker = null }, onDismiss = { picker = null })
        "sport" -> PickDialog("Choose a league", (listOf("all") + leagues.map { it.id }.distinct()).map { id ->
            val games = pool[id].orEmpty()
            id to "${Leagues.byId(id)?.name ?: "All sports"}  ·  ${games.count { it.isLive }} live  ·  ${games.count { it.state == "pre" }} upcoming  ·  ${games.count { it.isFinal }} final"
        }, sport, onPick = { selectLeague(it); picker = null }, onDismiss = { picker = null })
        "fav" -> PickDialog("Teams", FavFilter.values().map { it.name to it.label }, favF.name,
            onPick = { favF = FavFilter.valueOf(it); picker = null }, onDismiss = { picker = null })
        "tables" -> {
            val opts = (Leagues.all.filter { it.kind == LeagueKind.TEAM }
                .sortedByDescending { l -> l.id in favLeagues || favTeams.any { it.startsWith(l.id + "|") } })
                .map { it.id to it.name }
            PickDialog("League tables", (if (tables != null) listOf("" to "← Back to games") else emptyList()) + opts, tables ?: "",
                onPick = { tables = it.ifBlank { null }; picker = null }, onDismiss = { picker = null })
        }
    }
    openGame?.let { g -> GameSheet(g, onDismiss = { openGame = null }) }
}

/** One game line, like a sports-bar table: time + progress | league · clock, both teams (position) | scores. */
@Composable
private fun GameListRow(
    g: Game, standTick: Int, followed: Boolean, pinned: Boolean, spoilerFree: Boolean, selected: Boolean,
    modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit,
) {
    val tag = Leagues.byId(g.leagueId)?.tag ?: ""
    val end = if (g.startMillis > 0) g.startMillis + estDurationMin(g.leagueId) * 60_000L else 0L
    val progress = when {
        g.isFinal -> 1f
        g.isLive && end > g.startMillis -> ((System.currentTimeMillis() - g.startMillis).toFloat() / (end - g.startMillis)).fracIn(0.03f, 0.97f)
        else -> 0f
    }
    FocusCard(onClick = onClick, onFocus = onFocus, modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp), scaleOnFocus = 1.01f) { focused ->
        if (selected && !focused) Box(Modifier.matchParentSize().background(C.Accent.copy(alpha = 0.08f)))
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(76.dp)) {
                if (g.state == "pre" && g.scheduleException()) {
                    Text(g.detail, color = C.Gold, fontSize = 12.sp)
                } else if (g.startMillis > 0) {
                    Text(timeOf(g.startMillis), color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(if (g.isFinal) dayLabel(g.startMillis) else if (g.isLive) "LIVE" else dayLabel(g.startMillis), color = if (g.isLive) C.Live else C.Muted, fontSize = 12.sp)
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth(0.9f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(C.Surface2)) {
                    if (progress > 0f) Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(if (g.isLive) C.Live else C.Faint))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tag, color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            g.isLive -> if (spoilerFree) "In progress" else "● " + g.detail
                            g.state == "pre" -> g.broadcasts.firstOrNull() ?: "Upcoming"
                            else -> if (spoilerFree) "Final" else g.detail
                        },
                        color = if (g.isLive) C.Live else C.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (followed) Text("🔔", fontSize = 12.sp)
                    if (pinned) Text("📌", fontSize = 12.sp)
                }
                if (g.competitors.size == 2) {
                    val a = g.away; val h = g.home
                    val sa = a?.score?.toIntOrNull(); val sh = h?.score?.toIntOrNull()
                    listOfNotNull(a, h).forEach { c ->
                        val won = !spoilerFree && g.isFinal && sa != null && sh != null && sa != sh && ((c == a && sa > sh) || (c == h && sh > sa))
                        val lost = !spoilerFree && g.isFinal && sa != null && sh != null && sa != sh && !won
                        val rank = remember(standTick, c.id, c.pollRank, g.leagueId) { c.pollRank ?: Standings.rankOf(g.leagueId, c.id) }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(23.dp))
                            Spacer(Modifier.width(7.dp))
                            // Name + (position) take all the room up to the score; the name only shortens if it truly can't fit.
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Text(c.name.ifBlank { c.shortName }, color = if (lost) C.Muted else C.Text, fontSize = 15.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                rank?.let { Text("  ($it)", color = C.Faint, fontSize = 13.sp, maxLines = 1, softWrap = false) }
                            }
                            if (g.state != "pre") Text(if (spoilerFree) "•" else c.score.ifBlank { "–" }, color = if (lost) C.Muted else C.Text,
                                fontSize = 17.sp, fontWeight = if (won || g.isLive) FontWeight.Bold else FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                } else {
                    Text(g.title, color = C.Text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    if (!spoilerFree && g.state != "pre") g.competitors.firstOrNull()?.let { c ->
                        Text("1. ${c.name}  ${if (spoilerFree) "" else c.score}", color = C.Muted, fontSize = 13.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Right-hand panel for the highlighted game. Every block can take focus, so ▲▼ scrolls through all of it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SportsDetails(game: Game, first: FocusRequester, onMore: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = SidelineApp.prefs
    val followed by prefs.followedGames.collectAsState()
    val pinned by prefs.pinnedGames.collectAsState()
    val spoilerFree by prefs.spoilerFree.collectAsState()
    // Keep the local scoreboard instant. Skip network work for rows passed during a scroll.
    var settled by remember(game.id) { mutableStateOf(false) }
    SafeEffect(game.id) { delay(180); settled = true }
    val matches = if (settled && !game.isFinal) rememberMatches(game) else null
    var detail by remember(game.id) { mutableStateOf<app.sideline.tv.sports.GameDetail?>(null) }
    val cast = if (settled && !spoilerFree) rememberGamecast(game) else null
    val ranks = if (settled && !spoilerFree) rememberTeamRanks(game) else null
    SafeEffect(game.id, game.state, settled, spoilerFree) {
        if (!settled || spoilerFree || game.state == "pre") return@SafeEffect
        while (true) {
            app.sideline.tv.sports.GameDetails.load(SidelineApp.scores.game(game.id) ?: game)?.let { detail = it }
            delay(if ((SidelineApp.scores.game(game.id) ?: game).isLive) 30_000 else 5 * 60_000)
        }
    }
    val end = if (game.startMillis > 0) game.startMillis + estDurationMin(game.leagueId) * 60_000L else 0L
    LazyColumn(
        Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(C.Surface.copy(alpha = 0.7f)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 40.dp),
    ) {
        item(key = "head") { Column(Modifier.fillMaxWidth()) { ScoreHeader(game, spoilerFree, compact = true) } }
        item(key = "actions") {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val feeds = matches.orEmpty()
                val watchable = game.isLive && feeds.isNotEmpty()
                val alerting = alertsEnabled(game)
                if (watchable) Chip("▶  Watch live", true, onClick = {
                    Play.channel(ctx, feeds.first().channel, feeds.map { it.channel }, game)
                }, modifier = Modifier.focusRequester(first))
                if (game.isFinal) RecapChip(game, compact = true, modifier = Modifier.focusRequester(first))
                Chip(if (game.isFinal) "Game report" else "Full details", false, onClick = onMore,
                    modifier = if (game.isFinal || watchable) Modifier else Modifier.focusRequester(first), compact = true)
                if (!game.isFinal || game.id in followed) Chip(if (alerting) "Alerts on" else "Alerts off", alerting,
                    onClick = { SidelineApp.scores.toggleAlerts(game) }, compact = true)
                Chip(if (game.id in pinned) "Pinned" else "Pin", game.id in pinned, onClick = { prefs.togglePin(game.id) }, compact = true)
            }
        }
        item(key = "info") {
            Column {
                val info = listOfNotNull(
                    when {
                        game.startMillis <= 0 -> null
                        game.isLive && end > System.currentTimeMillis() -> "Estimated finish  ${timeOf(end)}"
                        game.isFinal -> "Played ${dayTimeOf(game.startMillis)}"
                        game.state == "pre" && !game.scheduleException() -> "Estimated duration  ${estDurationMin(game.leagueId)} min"
                        else -> null
                    },
                    game.venue.takeIf { it.isNotBlank() },
                )
                info.forEach { Text(it, color = C.Muted, fontSize = 13.sp) }
                if (!(spoilerFree && game.isFinal) && game.competitors.size == 2) {
                    val recs = listOfNotNull(game.away, game.home).filter { it.record.isNotBlank() }
                    if (recs.isNotEmpty()) Text("Records: " + recs.joinToString("  ·  ") { "${it.abbr.ifBlank { it.shortName }} ${it.record}" },
                        color = C.Muted, fontSize = 13.sp)
                }
            }
        }
        if (!game.isFinal) {
            item(key = "ch-title") { Text(if (game.isLive) "All feeds  ·  OK to tune in" else "Possible channels  ·  OK opens live TV", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            when {
                matches == null -> item(key = "ch-wait") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Searching your channels…", color = C.Muted, fontSize = 13.sp)
                    }
                }
                matches.isEmpty() -> item(key = "ch-none") {
                    Text(if (GameMatcher.cached(game.id) == null) "Checking programme listings…" else "No match yet. See Full details → Guide categories.", color = C.Muted, fontSize = 13.sp)
                }
                else -> items((matches.take(8)).distinctBy { "ch-" + it.channel.key }, key = { "ch-" + it.channel.key }) { m ->
                    MatchRow(m, onClick = { Play.channel(ctx, m.channel, matches.map { it.channel },game) })
                }
            }
        }
        if (!spoilerFree) {
            gamecastItems(game, cast, ranks)
            detail?.let { d ->
                item(key = "detail") {
                    GameDetailView(d)
                }
            }
        }
    }
}

/** Simple ▾ menu: a short list in a panel; OK picks, Back closes. */
@Composable
internal fun PickDialog(title: String, options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val start = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (start - 3).coerceAtLeast(0))
    SafeEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(440.dp).fillMaxHeight(0.85f).clip(RoundedCornerShape(16.dp)).background(C.Surface).padding(18.dp)) {
                Text(title, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 10.dp))
                LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
                    itemsIndexed(options, key = { _, o -> o.first }) { i, (key, label) ->
                        FocusCard(onClick = { onPick(key) }, modifier = Modifier.fillMaxWidth().let { if (i == start) it.focusRequester(first) else it },
                            shape = RoundedCornerShape(10.dp), scaleOnFocus = 1.02f) { _ ->
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (key == selected) "✓" else "", color = C.Accent, fontSize = 15.sp, modifier = Modifier.width(22.dp))
                                Text(label, color = C.Text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Sports → Tables: every group of one league, live games counted "as if they ended now". ▲▼ scrolls line by line. */
@Composable
private fun TablesView(leagueId: String, favIds: Set<String>) {
    var groups by remember(leagueId) { mutableStateOf<List<StandGroup>?>(null) }
    val first = remember { FocusRequester() }
    SafeEffect(leagueId) {
        val l = Leagues.byId(leagueId) ?: return@SafeEffect
        while (true) {
            val off = Standings.official(l)
            val games = SidelineApp.scores.board.value.values.flatten().filter { Leagues.byId(it.leagueId)?.baseId == l.baseId }
            groups = Standings.project(l, off, games)
            delay(60_000)
        }
    }
    val l = Leagues.byId(leagueId)
    val g = groups
    when {
        g == null -> EmptyState("Loading tables…", "")
        g.isEmpty() -> EmptyState("No table available", "ESPN didn't return standings for this league right now.")
        else -> {
            // Flat list (group headers + lines) so we can scroll straight to your team.
            val entries = remember(g) { g.flatMapIndexed { gi, grp -> listOf(Triple(gi, -1, null as StandRow?)) + grp.rows.mapIndexed { i, r -> Triple(gi, i, r) } } }
            val target = remember(g, favIds) {
                entries.indexOfFirst { e -> e.third?.teamId?.let { it in favIds } == true }.takeIf { it >= 0 } ?: entries.indexOfFirst { it.third != null }.coerceAtLeast(0)
            }
            val state = rememberLazyListState(initialFirstVisibleItemIndex = (target - 4).coerceAtLeast(0))
            SafeEffect(leagueId) { delay(250); try { first.requestFocus() } catch (_: Exception) {} }
            LazyColumn(state = state, modifier = Modifier.width(760.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                itemsIndexed(entries, key = { _, e -> "${e.first}-${e.third?.teamId ?: "h"}" }) { idx, (gi, i, r) ->
                    if (r == null) {
                        Column(Modifier.padding(top = if (gi == 0) 0.dp else 14.dp)) {
                            Text(g[gi].name, color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            StandHeader(l)
                        }
                    } else {
                        FocusCard(onClick = { TeamCard.show(l, r) }, shape = RoundedCornerShape(6.dp), scaleOnFocus = 1f,
                            modifier = if (idx == target) Modifier.focusRequester(first) else Modifier) { _ ->
                            Box(Modifier.padding(horizontal = 6.dp)) { StandLine(l, i, r, favIds, full = true) }
                        }
                    }
                }
            }
        }
    }
}

/** Live view of one game: updates as scores come in. */
@Composable
fun liveGame(game: Game): Game {
    val board by SidelineApp.scores.board.collectAsState()
    return remember(board, game.id) { board.values.flatten().firstOrNull { it.id == game.id } ?: game }
}

/** Channel matches for a game: instant results first, TV-guide results fill in without blocking. */
@Composable
fun rememberMatches(game: Game): List<ChannelMatch>? {
    val repo = SidelineApp.repo
    val updates by GameMatcher.updates.collectAsState()
    val version by repo.liveRevision.collectAsState()
    val loading by repo.loadingLive.collectAsState()
    val previous = remember(game.id) { RefreshRows<ChannelMatch>() }
    var quick by remember(game.id, version) { mutableStateOf<List<ChannelMatch>?>(null) }
    SafeEffect(game.id, version, game.broadcasts) {
        if (GameMatcher.cached(game.id) == null) {
            quick = GameMatcher.quick(game, repo)
            GameMatcher.prefetch(listOf(game), repo)
        }
    }
    val audit = remember(updates, version, game.id) { GameMatcher.coverage(game.id) }
    SafeEffect(game.id, version, audit, loading) {
        if (loading || game.isFinal) return@SafeEffect
        if (repo.channels.value.isEmpty() || (audit != null &&
            app.sideline.tv.data.needsSportsRetry(audit.total, audit.candidates, audit.categories.size))) {
            delay(500)
            repo.refreshSports()
        }
    }
    val matches = remember(updates, quick, game.id, version, loading) {
        val final = GameMatcher.cached(game.id)
        val current = previous.rows?.mapNotNull { match ->
            repo.channel(match.channel.key)?.let { match.copy(channel = it) }
        }
        final ?: current?.takeIf { it.isNotEmpty() } ?: quick ?: current
    }
    androidx.compose.runtime.SideEffect { previous.commit(matches) }
    return matches
}

@Composable
fun MatchRow(m: ChannelMatch, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusCard(onClick = onClick, modifier = modifier.fillMaxWidth(), scaleOnFocus = 1.02f) { _ ->
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(m.channel.logo, Modifier.size(width = 44.dp, height = 32.dp), m.channel.name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.channel.name, color = C.Text, fontSize = 15.sp)
                Text(m.reason, color = C.Muted, fontSize = 12.sp)
            }
            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(if (m.strong) C.Accent else C.Surface2).padding(6.dp)) {
                Text(if (m.strong) "Likely" else "Possible", color = if (m.strong) C.Bg else C.Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun ScoreHeader(live: Game, spoilerFree: Boolean, compact: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(Leagues.byId(live.leagueId)?.name ?: live.leagueId, color = C.Gold, fontSize = 14.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Pill(when { live.isLive -> "LIVE"; live.isFinal -> "FINAL"; else -> "UPCOMING" },
            if (live.isLive) C.Live else C.Surface2, Color.White)
    }
    Spacer(Modifier.fillMaxWidth().padding(top = 6.dp).height(1.dp).background(C.Gold.copy(alpha = 0.42f)))
    Spacer(Modifier.height(8.dp))
    if (live.competitors.size == 2) {
        live.competitors.sortedBy { it.home }.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(if (compact) 30.dp else 44.dp))
                Spacer(Modifier.width(if (compact) 10.dp else 14.dp))
                Text(c.name.ifBlank { c.shortName }, color = C.Text, fontSize = if (compact) 17.sp else 21.sp,
                    modifier = Modifier.weight(1f).padding(end = 8.dp))
                if (live.state != "pre") Text(if (spoilerFree) "•" else c.score.ifBlank { "–" }, color = C.Text, fontSize = if (compact) 22.sp else 28.sp, fontWeight = FontWeight.Bold)
            }
        }
    } else {
        Text(live.title, color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        Text(
            when {
                live.state == "pre" && live.scheduleException() -> live.detail
                live.state == "pre" && live.startMillis > 0 -> "${dayLabel(live.startMillis)}  ·  ${timeOf(live.startMillis)}"
                live.state == "pre" -> live.detail.ifBlank { "Time to be confirmed" }
                spoilerFree -> "Scores hidden"
                else -> live.detail
            },
            color = C.Muted, fontSize = 15.sp,
        )
    }
    var now by remember(live.id) { mutableStateOf(System.currentTimeMillis()) }
    SafeEffect(live.id, live.state) {
        if (live.state == "pre") while (true) { now = System.currentTimeMillis(); delay(30_000) }
    }
    live.brief(now, spoilerFree).forEach { Text(it, color = C.Gold, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    if (!live.isFinal && live.broadcasts.isNotEmpty()) Text(live.broadcasts.distinct().joinToString("  ·  "), color = C.Muted, fontSize = 14.sp)
}

/** Game details: channels showing it (pre-loaded), pop-ups and pin. */
@Composable
fun GameSheet(game: Game, onDismiss: () -> Unit) {
    if(SidelineApp.prefs.spoilerFree.collectAsState().value) GameReport(game,onDismiss)
    else GameCentre(game,close=onDismiss)
}

@Composable
internal fun GameReport(game: Game, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = SidelineApp.prefs
    val followed by prefs.followedGames.collectAsState()
    val pinned by prefs.pinnedGames.collectAsState()
    val spoilerFree by prefs.spoilerFree.collectAsState()
    val live = liveGame(game)
    val matches = rememberMatches(live)
    var inspect by remember(live.id) { mutableStateOf(false) }
    val revision by GameMatcher.updates.collectAsState()
    val repo = SidelineApp.repo
    val version by repo.liveRevision.collectAsState()
    val busy by repo.refreshingLive.collectAsState()
    val loading by repo.loadingLive.collectAsState()
    val message by repo.refreshMessage.collectAsState()
    val audit = remember(revision, version, live.id) { GameMatcher.coverage(live.id) }
    if (inspect) {
        val title = when {
            busy -> "Refreshing live channels…"
            audit == null -> if (loading) "Loading channels…" else "Checking the TV guide…"
            else -> "Guide search · ${audit.candidates} channels · ${audit.categories.size} ${if (audit.categories.size == 1) "category" else "categories"}"
        }
        val refresh = when {
            busy || loading -> "Updating lists…"
            message.isNotBlank() -> "Refresh live channels · $message"
            else -> "Refresh live channels"
        }
        PickDialog(title,
            listOf("close" to "Return to game", "refresh" to refresh) +
                audit?.categories.orEmpty().mapIndexed { i, name -> i.toString() to name },
            "close", onPick = { if (it == "refresh") repo.refreshSports(manual = true) else inspect = false },
            onDismiss = { inspect = false })
    }
    val first = remember { FocusRequester() }
    var detail by remember(game.id) { mutableStateOf<app.sideline.tv.sports.GameDetail?>(null) }
    val cast = if (spoilerFree) null else rememberGamecast(live)
    val ranks = if (spoilerFree) null else rememberTeamRanks(live)

    // Keep the clock, score and game detail fresh while this panel is open.
    SafeEffect(game.id) {
        while (!(SidelineApp.scores.game(game.id) ?: game).isFinal) { SidelineApp.scores.refreshNow(); delay(15_000) }
    }
    SafeEffect(game.id, live.state, spoilerFree) {
        if (spoilerFree || live.state == "pre") return@SafeEffect
        while (true) {
            app.sideline.tv.sports.GameDetails.load(SidelineApp.scores.game(game.id) ?: game)?.let { detail = it }
            delay(if ((SidelineApp.scores.game(game.id) ?: game).isLive) 30_000 else 5 * 60_000)
        }
    }
    SafeEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }

    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.fillMaxSize().background(C.Surface).padding(start = 28.dp, top = 24.dp, end = 20.dp)) {
                // Left: score and everything about the game.
                // ◀ moves in here from the buttons; ▲▼ then steps through every block and scrolls.
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp)) {
                    item { Column { ScoreHeader(live, spoilerFree, compact = true) } }
                    if (!spoilerFree) {
                        gamecastItems(live, cast, ranks)
                        detail?.let { d -> item { GameDetailView(d) } }
                    }
                }
                Spacer(Modifier.width(20.dp))
                // Right: actions and channels showing it.
                Column(Modifier.fillMaxWidth(0.38f)) {
                    val alerting = alertsEnabled(live)
                    Chip(if (alerting) "🔔 Pop-ups on" else "🔕 Pop-ups off", alerting,
                        onClick = { SidelineApp.scores.toggleAlerts(live) }, modifier = Modifier.focusRequester(first))
                    Spacer(Modifier.height(8.dp))
                    Chip(if (live.id in pinned) "📌 Pinned" else "📌 Pin score", live.id in pinned,
                        onClick = { prefs.togglePin(live.id) })
                    if (live.isFinal) RecapChip(live)
                    if (!live.isFinal) Chip("Guide categories", false, { inspect = true }, compact = true)
                    Spacer(Modifier.height(12.dp))
                    Text(if (live.isFinal) "Related live channels  ·  no replay" else "Possible channels", color = C.Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    when {
                        matches == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Searching your channels…", color = C.Muted, fontSize = 13.sp)
                        }
                        matches.isEmpty() -> Text(
                            "No channel match yet. Try the sports categories in Live TV.",
                            color = C.Muted, fontSize = 13.sp,
                        )
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                            items((matches).distinctBy { it.channel.key }, key = { it.channel.key }) { m ->
                                MatchRow(m, onClick = { Play.channel(ctx, m.channel, matches.map { it.channel },live) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Basketball/hockey extras: period table, shots, leaders, team stats, goals and penalties by period, goalies. */
@Composable
fun GameDetailView(d: app.sideline.tv.sports.GameDetail) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Score by period, team stats and leaders are in the Gamecast above; this adds shots and the watchable plays.
        if (d.shotsLines.isNotEmpty()) PeriodTable("Shots on goal", d.periodHeaders, d.shotsLines)
        // One block per period, so ▲▼ can step through them and the list scrolls with you.
        if (d.clips.isNotEmpty()) {
            // Each goal / score is selectable: OK plays its video.
            d.clips.forEach { (p, clips) ->
                val lines = d.goalsByPeriod.firstOrNull { it.first == p }?.second
                ClipBlock("${d.clipWord} · $p", clips.mapIndexed { i, c -> (lines?.getOrNull(i) ?: c.line) to c })
            }
        } else d.goalsByPeriod.forEach { (p, lines) ->
            DetailBlock("Goals · $p") { lines.forEach { Text(it, color = C.Text, fontSize = 13.sp) } }
        }
        d.penaltiesByPeriod.forEach { (p, lines) ->
            DetailBlock("Penalties · $p") { lines.forEach { Text(it, color = C.Muted, fontSize = 13.sp) } }
        }
        if (d.goalies.isNotEmpty()) DetailBlock("Goalies") { d.goalies.forEach { Text(it, color = C.Text, fontSize = 12.sp) } }
    }
}

@Composable
private fun DetailBlock(title: String, content: @Composable () -> Unit) {
    // Each block can be selected (white outline), so the remote can reach and scroll through all of them.
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable()
            .clip(RoundedCornerShape(10.dp)).background(C.Surface2)
            .border(2.dp, if (focused) C.Accent else Color.Transparent, RoundedCornerShape(10.dp)).padding(10.dp),
    ) {
        Text(title, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        content()
    }
}

@Composable
private fun PeriodTable(title: String, headers: List<String>, lines: List<Triple<String, List<String>, String>>) {
    DetailBlock(title) { ScoreGrid(headers, lines) }
}

/** "▶ Recap" for finished games: finds the highlight video on YouTube and plays it in the app. */
@Composable
fun RecapChip(game: Game, compact: Boolean = false, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberSafeScope()
    var msg by remember(game.id) { mutableStateOf<String?>(null) }
    var busy by remember(game.id) { mutableStateOf(false) }
    var list by remember(game.id) { mutableStateOf<List<app.sideline.tv.data.Recaps.Video>?>(null) }
    list?.let { vids ->
        val names = listOfNotNull(game.away?.shortName, game.home?.shortName)
        VideoListDialog(if (names.size == 2) "Recap: ${names[0]} @ ${names[1]}" else "Recap", vids) { list = null }
    }
    Column {
        Chip(if (busy) "Finding recap…" else "▶  Recap", true, modifier = modifier, compact = compact, onClick = {
            if (busy) return@Chip
            busy = true; msg = null
            scope.launch {
                // Official first: the NHL's own recap (hockey), then the league's channel and your country's broadcaster.
                val nhl = if (game.leagueId == "nhl") app.sideline.tv.data.Recaps.nhlOfficial(game) else emptyList()
                val r = app.sideline.tv.data.Recaps.find(game)
                busy = false
                val all = nhl + r.videos
                if (all.isNotEmpty()) list = (nhl + r.videos.take(4 - minOf(nhl.size, 2))).take(5) else msg = r.error
            }
        })
        msg?.let { Text(it, color = C.Gold, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp).width(320.dp)) }
    }
}

/** A period's goals/scores; each line can be selected and OK plays a video of it (NHL clip or YouTube). */
@Composable
private fun ClipBlock(title: String, rows: List<Pair<String, app.sideline.tv.sports.Clip>>) {
    val ctx = LocalContext.current
    val scope = rememberSafeScope()
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(-1) }
    var choose by remember { mutableStateOf<Pair<String, List<app.sideline.tv.data.Recaps.Video>>?>(null) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Surface2).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$title  —  OK to watch", color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        rows.forEachIndexed { i, (line, clip) ->
            FocusCard(onClick = {
                msg = null
                if (busy >= 0) return@FocusCard
                busy = i
                scope.launch {
                    val hockey = clip.leaguePath == "hockey/nhl" || clip.nhlId != null
                    // Hockey: only the NHL's own feed, played directly in our player.
                    val nhl = if (hockey && (clip.nhlId != null || clip.url != null)) {
                        msg = "Getting the official NHL clip…"
                        app.sideline.tv.data.ClipVideo.nhl(ctx, clip.nhlId, clip.url)
                    } else null
                    // Other sports: ESPN's own clip only where ESPN is the official broadcaster (US).
                    val src = nhl ?: clip.direct?.takeIf { !hockey && app.sideline.tv.data.Recaps.country() == "US" }?.let { app.sideline.tv.data.ClipVideo.espn(it) }
                    if (src != null) {
                        busy = -1; msg = null
                        app.sideline.tv.player.ClipPlayerActivity.start(ctx, src.url, line + if (hockey) " · NHL official" else "", src.hls)
                        return@launch
                    }
                    // Then YouTube: league channel first, then your country's official broadcaster, then others (marked).
                    msg = null
                    val r = app.sideline.tv.data.Recaps.search(clip.query, System.currentTimeMillis() - 10 * 86_400_000L, clip.words, clip.leaguePath)
                    busy = -1
                    if (r.videos.isNotEmpty()) choose = (if (hockey) "$line · Not the official NHL feed" else line) to r.videos.take(5)
                    else msg = r.error ?: "No video of this one yet."
                }
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), scaleOnFocus = 1f) { f ->
                Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (busy == i) "…" else "▶", color = if (f) C.Accent else C.Faint, fontSize = 12.sp, modifier = Modifier.width(18.dp))
                    Text(line, color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                }
            }
        }
        msg?.let { Text(it, color = C.Gold, fontSize = 12.sp) }
    }
    choose?.let { (title2, vids) -> VideoListDialog(title2, vids) { choose = null } }
}

/** Short list of videos (title, channel, length); OK plays the chosen one (the rest follow with ▲▼). */
@Composable
fun VideoListDialog(title: String, vids: List<app.sideline.tv.data.Recaps.Video>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberSafeScope()
    var busyId by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(680.dp).clip(RoundedCornerShape(16.dp)).background(C.Surface).padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Text("Official sources are listed first · lengths on the right", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                err?.let { Text(it, color = C.Gold, fontSize = 12.sp) }
                vids.forEachIndexed { i, v ->
                    FocusCard(onClick = {
                        if (v.id.startsWith("nhl:")) {
                            // The NHL's own video: played directly, no YouTube.
                            scope.launch {
                                busyId = v.id
                                val src = app.sideline.tv.data.ClipVideo.nhl(ctx, v.id.removePrefix("nhl:"), null)
                                busyId = null
                                if (src != null) { onDismiss(); app.sideline.tv.player.ClipPlayerActivity.start(ctx, src.url, "$title · ${v.title} · NHL official", src.hls) }
                                else err = "The NHL video isn't available right now. Pick another."
                            }
                            return@FocusCard
                        }
                        onDismiss()
                        val yt = vids.filter { !it.id.startsWith("nhl:") }
                        val order = listOf(v) + yt.filter { it.id != v.id }
                        app.sideline.tv.player.TrailerActivity.start(ctx, order.map { it.id }, order.map { it.title }, title, order.map { it.length })
                    }, modifier = Modifier.fillMaxWidth().let { if (i == 0) it.focusRequester(first) else it }, shape = RoundedCornerShape(10.dp), scaleOnFocus = 1.02f) { f ->
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(v.title, color = if (f) C.Text else C.Muted, fontSize = 15.sp, fontWeight = if (f) FontWeight.Bold else FontWeight.Medium, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text(if (busyId == v.id) "Getting the NHL video…" else v.source, color = when (v.tier) { 0 -> C.Accent; 1 -> C.Muted; else -> C.Gold },
                                    fontSize = 12.sp, maxLines = 1)
                            }
                            if (v.length.isNotBlank()) Text(v.length, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 12.dp).background(C.Surface2, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchTile(game: Game, modifier: Modifier, favourite: Boolean, alerts: Boolean,
                      hidden: Boolean, open: () -> Unit, focused: () -> Unit) {
    val edge = C.hex(game.home?.color, Color(0xFF346598))
    val shape = RoundedCornerShape(9.dp)
    FocusCard(onClick = open, onFocus = focused, travelling = true, modifier = modifier.height(138.dp),
        shape = shape, scaleOnFocus = 1.018f) { focus ->
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            drawRect(Color(0xFF070B12))
            drawRect(Brush.radialGradient(listOf(edge.copy(alpha = .16f), Color.Transparent),
                center = Offset(size.width, size.height * .52f), radius = size.width * .74f))
            // Curved banks of distant lights stay behind the scores, with no network artwork.
            for (i in 0..23) {
                val u = i / 23f
                val at = Offset(size.width * u, size.height * (.04f + .22f * u * (1f - u)))
                if (i % 4 == 0) drawCircle(Brush.radialGradient(listOf(Color(0x163F79AF), Color.Transparent),
                    at, size.height * .24f), size.height * .24f, at)
                drawCircle(Color(0x405990BF), .8.dp.toPx(), at)
            }
        }
        Column(Modifier.fillMaxSize().border(if (focus) 3.dp else 1.dp, if (focus) C.Accent else Color(0xFF354153), shape)
            .padding(horizontal = 12.dp, vertical = 7.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text((Leagues.byId(game.leagueId)?.tag ?: game.leagueId) + (if (favourite) "  ★" else "") + (if (alerts) "  • Alerts" else ""),
                    color = C.Gold, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                val status = when {
                    game.state == "pre" && !game.scheduleException() && game.startMillis > 0 -> (game.startMillis-System.currentTimeMillis()).let { if(it in 1L..3600000L) "In ${(it+59999)/60000} min" else dayTimeOf(game.startMillis) }
                    hidden && game.isLive -> "Live"
                    hidden && game.isFinal -> "Final"
                    else -> game.detail
                }
                Text(status, color = C.Text, fontSize = 12.sp, modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (game.isTeamGame) listOfNotNull(game.away, game.home).forEach { team ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(model = team.logo, contentDescription = null, modifier = Modifier.size(30.dp))
                    Text(team.name.ifBlank { team.shortName }, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 7.dp))
                    if (!hidden && game.state != "pre") Text(team.score, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                }
            } else Text(game.title, color = C.Text, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x44FFFFFF)))
            Text(listOfNotNull(game.line.takeIf { Desk.on("lines") && it.isNotBlank() },game.broadcasts.firstOrNull()).joinToString("  ·  ").ifBlank { game.venue.ifBlank { "Game details" } },
                color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun alertsEnabled(game: Game): Boolean {
    val prefs = SidelineApp.prefs
    // Subscribe to the same switches used by the background monitor.
    Desk.settings.collectAsState().value
    prefs.followedGames.collectAsState().value
    prefs.autoFollowTeams.collectAsState().value
    prefs.favTeams.collectAsState().value
    prefs.leagueOpts.collectAsState().value
    return SidelineApp.scores.isWatched(game)
}
