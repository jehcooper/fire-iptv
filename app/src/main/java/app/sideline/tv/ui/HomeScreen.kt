package app.sideline.tv.ui

import app.sideline.tv.data.Series
import app.sideline.tv.data.Movie
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.sideline.tv.SidelineApp
import app.sideline.tv.player.Play
import app.sideline.tv.sports.Game

@Composable
fun HomeScreen(goTo: (Tab) -> Unit) {
    SafeEffect(Unit) { app.sideline.tv.data.Trakt.onAppOpen() }
    val ctx = LocalContext.current
    val prefs = SidelineApp.prefs
    val repo = SidelineApp.repo
    val accounts by prefs.accounts.collectAsState()
    val board by SidelineApp.scores.board.collectAsState()
    val followed by prefs.followedGames.collectAsState()
    val favTeams by prefs.favTeams.collectAsState()
    val spoilerFree by prefs.spoilerFree.collectAsState()
    val channels by repo.channels.collectAsState()
    val movies by repo.movies.collectAsState()
    val series by repo.series.collectAsState()
    val recent by prefs.recentChannels.collectAsState()
    val favCh by prefs.favChannels.collectAsState()
    val errors by repo.errors.collectAsState()
    val progress by SidelineApp.progress.shelf.collectAsState()
    val upNext by app.sideline.tv.data.Trakt.upNext.collectAsState()
    var openGame by remember { mutableStateOf<Game?>(null) }
    var openMovie by remember { mutableStateOf<app.sideline.tv.data.Movie?>(null) }
    var openSeries by remember { mutableStateOf<app.sideline.tv.data.Series?>(null) }

    val entry = LocalEntry.current
    if (accounts.isEmpty()) {
        val settings = remember { androidx.compose.ui.focus.FocusRequester() }
        SafeEffect(entry.pending) {
            if (entry.pending == Tab.Home && settings.tryFocus()) entry.pending = null
        }
        Column(Modifier.fillMaxSize()) {
            EmptyState("Welcome to Empire TV", "Add your IPTV logins in Settings to get started.")
            Chip("Open Settings", selected = true, onClick = { goTo(Tab.Settings) }, modifier = Modifier.padding(start = 48.dp).focusRequester(settings))
        }
        return
    }

    // Worked out only when the underlying data changes, not on every recomposition.
    val allGames = remember(board) { board.values.flatten().distinctBy { it.id } }
    val leagueOpts by prefs.leagueOpts.collectAsState()
    val mine = remember(allGames, followed, favTeams, leagueOpts) {
        allGames.filter { g ->
            g.id in followed || g.competitors.any { app.sideline.tv.sports.Leagues.teamKey(g.leagueId, it.id) in favTeams } ||
                // Followed leagues with "live games on Home": their live games join this row.
                (g.isLive && "${g.leagueId}|live" in leagueOpts)
        }
            .sortedWith(compareBy({ !it.isLive }, { it.isFinal }, { it.startMillis }))
    }
    val watch by prefs.watchlist.collectAsState()
    val watchItems by produceSafe(emptyList<Any>(), watch, movies, series) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val wanted = watch.toList()
            val found = mutableMapOf<String, Any>()
            if (wanted.isNotEmpty()) {
                val keys = wanted.toHashSet()
                for (m in movies) {
                    val key = "vod:${m.key}"
                    if (key in keys) found[key] = m
                }
                for (show in series) {
                    val key = "series:${show.accountId}:${show.seriesId}"
                    if (key in keys) found[key] = show
                }
            }
            wanted.mapNotNull { found[it] }.take(30)
        }
    }
    val recentCh = remember(recent, channels) { recent.mapNotNull { repo.channel(it) }.filterNot { app.sideline.tv.data.isEventChannel(it.baseName) } }
    val favOrder by prefs.favOrder.collectAsState()
    val favList = remember(favCh, favOrder, channels) { prefs.orderedFavs().mapNotNull { repo.channel(it) } }
    // Latest releases: newest release year first (then most recently added), when the provider gives years.
    // Sorting the whole library takes a moment on the stick, so it's done off the main thread.
    val latestMovies by produceSafe(emptyList<app.sideline.tv.data.Movie>(), movies) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            latestReleases(movies)
        }
    }
    // Your series: ones you've watched (most recent first), then ones you've starred.
    val favSeries by prefs.favSeries.collectAsState()
    val watchedSeries by prefs.watchedSeries.collectAsState()
    val yourSeries = remember(series, favSeries, watchedSeries) {
        if (watchedSeries.isEmpty() && favSeries.isEmpty()) return@remember emptyList<Series>()
        val byKey = series.associateBy { "${it.accountId}:${it.seriesId}" }
        (watchedSeries + favSeries).distinct().mapNotNull { byKey[it] }
    }

    val homeStore = remember { ctx.getSharedPreferences(app.sideline.tv.data.Profiles.store("sideline"), 0) }
    var layout by remember { mutableStateOf(HomeLayout.decode(homeStore.getString("homeRows", "").orEmpty())) }
    var editing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val openingTop = remember { entry.homeTop }
    SafeEffect(entry.homeTop) {
        if (entry.homeTop != openingTop) {
            androidx.compose.runtime.withFrameNanos { }
            listState.scrollToItem(0)
        }
    }
    val rowTargets = remember { (Shelf.entries.map { it.name } + "customize").associateWith { androidx.compose.ui.focus.FocusRequester() } }
    var continuing by remember { mutableStateOf(false) }
    fun rowTarget(key: String) = Modifier.focusRequester(rowTargets.getValue(key))
        .onFocusChanged { if (key == Shelf.Continue.name) continuing = it.hasFocus }
    val removedRow = remember(progress.isEmpty()) {
        if (progress.isEmpty() && continuing) listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == Shelf.Continue.name }?.index else null
    }
    SafeEffect(removedRow) {
        if (removedRow == null) return@SafeEffect
        androidx.compose.runtime.withFrameNanos { }
        var index: Int = removedRow
        while (index < listState.layoutInfo.totalItemsCount) {
            listState.scrollToItem(index)
            androidx.compose.runtime.withFrameNanos { }
            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            if (item != null && item.size > 0 && rowTargets[item.key.toString()]?.tryFocus() == true) break
            index++
        }
    }
    val heroPlay = remember { androidx.compose.ui.focus.FocusRequester() }
    SafeEffect(entry.pending, latestMovies.isEmpty()) {
        if (entry.pending != Tab.Home) return@SafeEffect
        listState.scrollToItem(0)
        androidx.compose.runtime.withFrameNanos { }
        if (entry.pending != Tab.Home) return@SafeEffect
        if (heroPlay.tryFocus()) {
            entry.pending = null
            return@SafeEffect
        }
        if (latestMovies.isEmpty()) {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                it.size > 0 && it.key.toString() in rowTargets
            }
            if (first != null && rowTargets[first.key.toString()]?.tryFocus() == true) entry.pending = null
        }
    }
    var inList by remember { mutableStateOf(false) }
    var onBanner by remember { mutableStateOf(false) }
    val scope = rememberSafeScope()
    androidx.activity.compose.BackHandler(inList && !onBanner && latestMovies.isNotEmpty()) {
        scope.launch {
            listState.scrollToItem(0)
            androidx.compose.runtime.withFrameNanos { }
            heroPlay.tryFocus()
        }
    }
    val atTop by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    if (editing) CustomizeHome(layout, { editing = false }) {
        layout = it
        homeStore.edit().putString("homeRows", it.encode()).apply()
        editing = false
    }
    val deskOptions by app.sideline.tv.sports.SportsDesk.settings.collectAsState()
    val sports = remember(mine, allGames,deskOptions) {
        (mine + allGames.filterNot { it.isFinal }.sortedBy { it.startMillis })
            .distinctBy { it.id }.sortedBy { if(app.sideline.tv.sports.SportsDesk.on("sync")) app.sideline.tv.sports.SportsDesk.priority(it) else 0 }.sortedBy { if (it.isLive) 0 else if (it.isFinal) 2 else 1 }.take(40)
    }
    LazyColumn(
        modifier = Modifier.onPreviewKeyEvent { e ->
            entry.upFromHome = e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp
            false
        }.onFocusChanged { inList = it.hasFocus }.focusGroup(),
        state = listState,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hero") {
            var active by remember { mutableStateOf(false) }
            SafeEffect(active) {
                if (active) {
                    androidx.compose.runtime.withFrameNanos { }
                    listState.scrollToItem(0)
                }
            }
            androidx.compose.foundation.layout.Box(Modifier.onFocusChanged { active = it.hasFocus; onBanner = it.hasFocus }.focusGroup()) {
                CinemaFeature(latestMovies, atTop && !editing, heroPlay) { editing = true }
            }
        }
        if (errors.isNotEmpty()) item(key = "provider-status") {
            Column(Modifier.fillMaxWidth().background(C.Surface).padding(horizontal = 14.dp, vertical = 9.dp)) {
                errors.forEach { Text(it, color = C.Gold, fontSize = 13.sp) }
                Text("Settings → Diagnostics centre → Provider health", color = C.Muted, fontSize = 12.sp)
            }
        }
        for (shelf in layout.rows) {
            if (shelf in layout.hidden) continue
            when (shelf) {
                Shelf.Continue -> if (progress.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        Text(shelf.label, color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        OrderedRow(progress.take(30), { it.key }, 12.dp, PaddingValues(6.dp)) { p ->
                                ProgressCard(p, modifier = Modifier.height(163.dp), onClick = { Play.resume(ctx, p) }, compact = true)
                        }
                    }
                }
                Shelf.Trakt -> if (upNext.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(upNext.take(20), { "un:${it.series.accountId}:${it.episode.id}" }, 16.dp, PaddingValues(start = 8.dp, top = 9.dp, end = 8.dp, bottom = 9.dp)) { u -> UpNextCard(u)
                        }
                    }
                }
                Shelf.Watchlist -> if (watchItems.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(watchItems, { when (it) { is Movie -> "m" + it.key; is Series -> "s" + it.accountId + ":" + it.seriesId; else -> it.toString() } }, 16.dp, PaddingValues(start = 8.dp, top = 9.dp, end = 8.dp, bottom = 9.dp)) { x ->
                                when (x) {
                                    is Movie -> PosterCard(x.name, x.poster, onClick = { Pages.movie(x) }, kind = "movie", playable = true, score = libraryScore(x), onMenu = { TitleOptions.show(OptTarget(movie = x)) })
                                    is Series -> PosterCard(x.name, x.cover, onClick = { Pages.series(x) }, kind = "series", onMenu = { TitleOptions.show(OptTarget(series = x)) })
                                }
                        }
                    }
                }
                Shelf.Favourites -> if (favList.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(favList, { it.key }, 16.dp, PaddingValues(start = 8.dp, top = 9.dp, end = 8.dp, bottom = 9.dp)) { c -> OnNowCard(c, onClick = { Play.channel(ctx, c, favList) })
                        }
                    }
                }
                Shelf.Recent -> if (recentCh.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(recentCh, { it.key }, 16.dp, PaddingValues(start = 8.dp, top = 9.dp, end = 8.dp, bottom = 9.dp)) { c -> OnNowCard(c, favourite = c.key in favCh, onClick = { Play.channel(ctx, c, recentCh) })
                        }
                    }
                }
                Shelf.Releases -> if (latestMovies.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(latestMovies, { it.key }, 16.dp, PaddingValues(start = 8.dp, top = 9.dp, end = 8.dp, bottom = 9.dp)) { m -> PosterCard(m.name, m.poster, onClick = { openMovie = m }, kind = "movie", playable = true, score = libraryScore(m), onMenu = { TitleOptions.show(OptTarget(movie = m)) })
                        }
                    }
                }
                Shelf.Series -> if (yourSeries.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(yourSeries, { "${it.accountId}:${it.seriesId}" }, 16.dp, PaddingValues(start = 8.dp, top = 9.dp, end = 8.dp, bottom = 9.dp)) { s -> SeriesTile(s, onClick = { openSeries = s })
                        }
                    }
                }
                Shelf.Sports -> if (sports.isNotEmpty()) homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) {
                    Column {
                        SectionTitle(shelf.label)
                        OrderedRow(sports, { it.id }, 12.dp, PaddingValues(6.dp)) { g ->
                                GameCard(g, g.id in followed, spoilerFree, modifier = Modifier.height(96.dp), onClick = { openGame = g }, compact = true)
                        }
                    }
                }
                Shelf.Tables -> homeShelf(listState, key = shelf.name, modifier = rowTarget(shelf.name)) { StandingsSection(allGames, favTeams, leagueOpts) }
            }
        }
        item(key = "customize") { HomeRow(listState, rowTarget("customize")) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Chip("Customize Home", false, { editing = true })
                Chip("Discover", false, { goTo(Tab.Discover) })
                Chip("Sports", false, { goTo(Tab.Sports) })
            }
        } }
    }

    openGame?.let { g -> GameSheet(g, onDismiss = { openGame = null }) }
    openMovie?.let { m -> MovieSheet(m) { openMovie = null } }
    openSeries?.let { s -> SeriesSheet(s) { openSeries = null } }
}

/** Favourite channel with what's on now and how far through it is. Menu (≡) = channel options. */
@Composable
fun OnNowCard(c: app.sideline.tv.data.Channel, favourite: Boolean = true, onClick: () -> Unit) {
    val guideVersion by app.sideline.tv.data.FullGuide.version.collectAsState()
    var now by remember(c.key) { mutableStateOf<app.sideline.tv.data.EpgItem?>(null) }
    var next by remember(c.key) { mutableStateOf<app.sideline.tv.data.EpgItem?>(null) }
    var tick by remember(c.key) { mutableStateOf(System.currentTimeMillis() / 1000) }
    SafeEffect(c.key, guideVersion) {
        while (true) {
            val items = SidelineApp.repo.epgCached(c)
            tick = System.currentTimeMillis() / 1000
            val (current, upcoming) = app.sideline.tv.data.programmeWindow(items, tick)
            now = current
            next = upcoming
            val boundary = current?.end ?: upcoming?.start ?: (tick + 60)
            do {
                kotlinx.coroutines.delay((boundary * 1000 - System.currentTimeMillis()).coerceIn(100L, 15000L))
                tick = System.currentTimeMillis() / 1000
            } while (tick < boundary)
        }
    }
    FocusCard(onClick = onClick, onMenu = { ChannelMenu.open(c, inFavourites = favourite) },
        travelling = true, modifier = Modifier.width(300.dp).height(132.dp)) { _ ->
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().padding(14.dp)) {
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ChannelLogo(c.logo, Modifier.size(width = 52.dp, height = 30.dp), c.name)
                androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                Text(c.name, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            val p = now
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Text(p?.title ?: "No guide info", color = if (p != null) C.Text else C.Faint, fontSize = 14.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (p != null) {
                val frac = ((tick - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).fracIn(0f, 1f)
                androidx.compose.foundation.layout.Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(C.Surface2)) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(frac).height(3.dp).background(C.Accent))
                }
                Text("Ends ${timeOf(p.end * 1000)}" + (next?.let { "  ·  Next: ${it.title}" } ?: ""), color = C.Faint, fontSize = 12.sp,
                    maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}
