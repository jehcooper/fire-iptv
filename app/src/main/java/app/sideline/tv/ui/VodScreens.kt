package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.focus.FocusRequester
import app.sideline.tv.ui.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Category
import app.sideline.tv.data.Episode
import app.sideline.tv.data.Movie
import app.sideline.tv.data.MovieInfo
import app.sideline.tv.data.ProgressEntry
import app.sideline.tv.data.libraryKey
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.sideline.tv.data.MovieInfoService
import app.sideline.tv.data.Series
import app.sideline.tv.player.Play
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private const val ALL = "__all"
private const val FIND = "__search"
private const val EVERYTHING = "__everything"
private const val CONTINUE = "__continue"
private const val FEATURED = "__featured"
private const val WATCHLIST = "__watchlist"

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun <T> VodBrowser(
    kind: String,
    emptyTitle: String,
    cats: List<Category>,
    all: List<T>,
    catOf: (T) -> String,
    nameOf: (T) -> String,
    keyOf: (T) -> String,
    continueItems: List<ProgressEntry>,
    /** Optional "Featured" view (TMDB rows) shown first. */
    featured: (@Composable () -> Unit)? = null,
    yearOf: (T) -> Int? = { null },
    addedOf: (T) -> Long = { 0L },
    ratingOf: (T, Map<String, Double>) -> Double? = { _, _ -> null },
    tile: @Composable (T) -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = SidelineApp.prefs
    val hidden by prefs.hiddenCats.collectAsState()
    // Opens on your Watchlist each time (Featured if your watchlist is empty).
    var selected by remember {
        mutableStateOf(when {
            prefs.watchlist.value.any { it.startsWith("$kind:") } -> WATCHLIST
            featured != null -> FEATURED
            continueItems.isNotEmpty() -> CONTINUE
            else -> ALL
        })
    }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val searchBar = remember { FocusRequester() }

    val visibleCats = remember(cats, hidden) { cats.filter { "$kind:${it.accountId}:${it.id}" !in hidden } }

    // Everything in a hidden category is left out of "All", "Recently added" and search.
    val visibleAll = remember(all, hidden) {
        if (hidden.none { it.startsWith("$kind:") }) all else all.filter { "$kind:${catOf(it)}" !in hidden }
    }

    // Worked out off the main thread so the remote stays responsive with big libraries; search waits for a pause in typing.
    SafeEffect(Unit) { if (app.sideline.tv.data.Tmdb.configured) app.sideline.tv.data.TmdbApi.genres() }
    val watch by prefs.watchlist.collectAsState()
    val watchCount = remember(watch) { watch.count { it.startsWith("$kind:") } }
    val sortId = prefs.sorts.collectAsState().value[kind] ?: "provider"
    var sorting by remember { mutableStateOf(false) }
    // Build once off the UI thread. Reset immediately if the library or hidden categories change.
    var index by remember(visibleAll) { mutableStateOf<VodIndex<T>?>(null) }
    SafeEffect(visibleAll) {
        index = withContext(Dispatchers.Default) { VodIndex(visibleAll, catOf, keyOf) }
    }
    val section = selected
    val term = query
    val saved = watch
    val catalog = index
    val genre = section !in setOf(ALL, EVERYTHING, WATCHLIST, CONTINUE, FEATURED, FIND)
    val provider = sortId == "provider"
    // This cache belongs to one catalogue and sort order. Only the UI coroutine touches it.
    val sorted = remember(catalog, sortId) { mutableMapOf<String, List<T>>() }
    var result by remember(section, term, visibleAll, sortId, if (genre) catalog else null,
        if (section == WATCHLIST) saved else null) { mutableStateOf<List<T>?>(null) }
    val direct = if (genre && provider) catalog?.rows(section, true) else sorted[section]
    val fresh = direct ?: result
    val retained = remember(section, term, sortId, hidden) { RefreshRows<T>() }
    val ready = retained.display(fresh)
    val shown = ready.orEmpty()
    if (fresh == null && section != FEATURED && section != CONTINUE && (!genre || catalog != null)) {
        SafeEffect(section, term, visibleAll, sortId, if (genre) catalog else null,
            if (section == WATCHLIST) saved else null) {
            if (section == FIND) delay(250)
            val ratings = if (sortId == "rating") prefs.scoreSnapshot() else emptyMap()
            val rows = withContext(Dispatchers.Default) {
                val list = when (section) {
                    ALL -> if (visibleAll.any { addedOf(it) > 0 }) visibleAll.sortedByDescending(addedOf).take(300)
                           else visibleAll.takeLast(300).reversed()
                    EVERYTHING -> visibleAll
                    FIND -> if (term.length < 2) emptyList() else visibleAll.asSequence()
                        .filter { nameOf(it).contains(term, ignoreCase = true) }.take(300).toList()
                    WATCHLIST -> {
                        val matches = mutableMapOf<String, T>()
                        if (saved.isNotEmpty()) for (title in visibleAll) {
                            val k = "$kind:${keyOf(title)}"
                            if (k in saved && k !in matches) matches[k] = title
                        }
                        saved.mapNotNull { matches[it] }
                    }
                    else -> catalog?.rows(section, false).orEmpty()
                }
                val mode = if (section == EVERYTHING && provider) "az" else sortId
                val ordered = if (section == ALL) list else sortList(list, mode, nameOf, yearOf, addedOf, { ratingOf(it, ratings) }) {
                    ensureActive()
                }
                ordered.distinctBy(keyOf)
            }
            if (genre && sortId != "rating") sorted[section] = rows
            result = rows
        }
    }
    if (sorting) PickDialog("Sort ${if (kind == "vod") "movies" else "series"} by", SORTS, sortId,
        onPick = { prefs.setSort(kind, it); sorting = false }, onDismiss = { sorting = false })
    if (searching) SearchDialog(query, if (kind == "vod") "Search movies" else "Search series",
        onSearch = { query = it; selected = FIND; searching = false }, onDismiss = { searching = false })

    Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 22.dp, top = 2.dp)) {
        val entryReq = remember { FocusRequester() }
        val rail = androidx.compose.foundation.lazy.rememberLazyListState()
        val keys = buildList {
            if (featured != null) add(FEATURED)
            if (continueItems.isNotEmpty()) add(CONTINUE)
            add(WATCHLIST); add(EVERYTHING); add(ALL)
            addAll(visibleCats.map { it.accountId.toString() + ":" + it.id }.distinct())
        }
        val entryKey = if (selected == FIND) WATCHLIST else selected
        val firstButton = remember { FocusRequester() }
        val grid = rememberSaveable(section, saver = LazyGridState.Saver) { LazyGridState() }
        val nav = remember(section, grid) { VodFocus(if (section == FIND) searchBar else firstButton, grid) }
        val scope = rememberSafeScope()
        androidx.compose.runtime.SideEffect {
            nav.toRail = if (section == FIND) null else ({
                scope.launch {
                    val index = keys.indexOf(section)
                    if (index >= 0 && selected == section && !entryReq.tryFocus()) {
                        rail.scrollToItem(index)
                        repeat(8) {
                            androidx.compose.runtime.withFrameNanos { }
                            if (selected != section || entryReq.tryFocus()) return@launch
                        }
                    }
                }
                Unit
            })
        }
        fun mark(k: String) = if (entryKey == k) Modifier.focusRequester(entryReq).focusProperties {
            if (section != FIND) right = nav.destination(section == FEATURED)
        } else Modifier
        EnterTab(if (kind == "series") Tab.Series else Tab.Movies, entryReq, keys.indexOf(entryKey), rail, entryKey)
        val isSeries = kind == "series"
        val serif = androidx.compose.ui.text.font.FontFamily.Serif
        Column(Modifier.width(184.dp).fillMaxHeight().background(C.Rail)) {
        Text(if (isSeries) "Series" else "Movies", fontFamily = serif, color = C.Text, fontSize = 30.sp,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp))
        LazyColumn(Modifier.fillMaxWidth(), state = rail, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp)) {
            if (featured != null) item { CategoryItem("Featured", selected == FEATURED,
                modifier = mark(FEATURED)) { selected = FEATURED } }
            if (continueItems.isNotEmpty()) item { CategoryItem("Continue watching", selected == CONTINUE, modifier = mark(CONTINUE)) { selected = CONTINUE } }
            item { CategoryItem("Watchlist  ($watchCount)", selected == WATCHLIST,
                modifier = mark(WATCHLIST)) { selected = WATCHLIST } }
            item { CategoryItem("All titles  (${visibleAll.size})", selected == EVERYTHING, modifier = mark(EVERYTHING)) { selected = EVERYTHING } }
            item { CategoryItem("Recently added", selected == ALL, modifier = mark(ALL)) { selected = ALL } }
            items((visibleCats).distinctBy { "${it.accountId}:${it.id}" }, key = { "${it.accountId}:${it.id}" }) { c ->
                val k = "${c.accountId}:${c.id}"
                CategoryItem("${c.name}  (${catalog?.count(k) ?: "…"})", selected == k, modifier = mark(k), onMenu = {
                    Confirm.ask("Hide \"${c.name}\"?", "You can show it again in Settings → Show or hide categories.", "Hide", destructive = true) {
                        prefs.toggleHidden("$kind:$k")
                    }
                }) { selected = k }
            }
            item {
                Text(if (kind == "vod") "≡ on a category hides it · ≡ on a movie: trailer, watchlist, watched…" else "≡ on a category hides it · ≡ on a series: trailer, watchlist, favourite…", color = C.Faint, fontSize = 12.sp,
                    modifier = Modifier.padding(10.dp))
            }
        }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).arrive(selected, 4f, 125)) {
            val heading = when (selected) {
                FEATURED -> "Featured"
                CONTINUE -> "Continue watching"
                WATCHLIST -> "Watchlist"
                EVERYTHING -> if (isSeries) "All series" else "All movies"
                ALL -> "Recently added"
                FIND -> "Search results"
                else -> visibleCats.firstOrNull { "${it.accountId}:${it.id}" == selected }?.name.orEmpty()
            }
            val restore = if (fresh != null && retained.rows !== fresh && retained.rows != null) nav.active else null
            androidx.compose.runtime.SideEffect { retained.commit(fresh) }
            SafeEffect(nav, fresh) {
                if (restore != null && fresh != null) nav.restore(fresh, keyOf, restore, entryReq)
            }
            val header = LocalEntry.current.headers.getValue(if (isSeries) Tab.Series else Tab.Movies)
            val showSort = selected != ALL && selected != FEATURED && selected != CONTINUE
            fun headingButton(first: Boolean) = Modifier.focusProperties {
                up = header.orDefault()
                down = if (selected == FIND) searchBar.orDefault() else nav.destination(selected == FEATURED)
            }.then(if (first) Modifier.focusRequester(firstButton) else Modifier)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(heading, color = C.Text, fontSize = 32.sp, fontFamily = serif, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (showSort)
                    CinemaAction("Sort  ·  ${SORTS.firstOrNull { it.first == sortId }?.second ?: "Provider order"} ▾", modifier = headingButton(true)) { sorting = true }
                CinemaAction("Search", modifier = headingButton(!showSort)) { searching = true }
            }
            if (selected == FIND) {
                SearchButton(query, "Search all titles in every category", onClick = { searching = true }, modifier = Modifier.focusRequester(searchBar).focusProperties {
                    up = firstButton.orDefault()
                    down = nav.destination(false)
                })
                Spacer(Modifier.height(10.dp))
            }
            if (all.isEmpty()) {
                EmptyState(emptyTitle, "Add an account with on-demand titles in Settings, or wait for loading to finish.")
            } else if (selected == FEATURED && featured != null) {
                androidx.compose.runtime.CompositionLocalProvider(LocalLandscape provides isSeries, LocalFeaturedFocus provides nav) { featured() }
            } else if (selected == CONTINUE) {
                LazyVerticalGrid(
                    state = grid,
                    columns = GridCells.Adaptive(240.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 60.dp),
                ) {
                    itemsIndexed(continueItems.distinctBy { it.key }, key = { _, p -> p.key }) { i, p ->
                        ProgressCard(p, modifier = nav.tile(p.key, i, 0), onClick = { Play.resume(ctx, p) })
                    }
                }
            } else if (ready == null) {
                Text("Loading…", color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(12.dp))
            } else androidx.compose.runtime.key(section) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true, LocalLandscape provides (isSeries && selected != EVERYTHING)) {
                    LazyVerticalGrid(
                        state = grid,
                        columns = GridCells.Fixed(if (isSeries && selected != EVERYTHING) 3 else 5),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        contentPadding = PaddingValues(12.dp, 10.dp, 12.dp, 60.dp),
                    ) {
                        if (selected == WATCHLIST && shown.isEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text("Your watchlist is empty. Press ≡ on any title, or \"+ Watchlist\" on its page, to save it for later.", color = C.Muted, fontSize = 15.sp)
                    }
                    itemsIndexed(shown, key = { _, item -> keyOf(item) }) { i, item ->
                        Box(nav.tile(keyOf(item), i, if (isSeries && selected != EVERYTHING) 3 else 5)) { tile(item) }
                    }
                    }
                }
            }
        }
    }
}

/** A started movie or episode: image, how far in, and time left. Menu removes it from the list. */
@Composable
fun ProgressCard(p: ProgressEntry, onClick: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    // Wide picture (TMDB backdrop when found) with progress and ★ rating; title and time left underneath.
    val art = rememberTmdbArt(p.title, p.kind == "episode")
    var focused by remember { mutableStateOf(false) }
    Column(modifier.width(if (compact) 215.dp else 250.dp)) {
        FocusCard(onClick = onClick, onMenu = { TitleOptions.show(OptTarget(progress = p)) }, scaleOnFocus = 1.04f, travelling = true, shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().height(if (compact) 115.dp else 141.dp).onFocusChanged { focused = it.hasFocus }) { _ ->
            val image = art?.backdrop ?: p.image
            var unavailable by remember(image) { mutableStateOf(image.isNullOrBlank()) }
            if (unavailable) Text(MovieInfoService.cleanTitle(p.title).first, color=C.Gold, fontSize=16.sp,
                fontWeight=FontWeight.Bold, maxLines=3, overflow=TextOverflow.Ellipsis,
                modifier=Modifier.align(Alignment.Center).padding(14.dp))
            else AsyncImage(model=image, contentDescription=null,contentScale=ContentScale.Crop,
                modifier=Modifier.fillMaxSize(),onError={unavailable=true})
            val titles by SidelineApp.repo.progressTitles.collectAsState()
            val key = p.libraryKey()
            libraryScore(titles.movies[key], titles.series[key], art?.score)?.let {
                Text("★ %.1f".format(it), color = C.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(start = 6.dp, end = 6.dp, bottom = 10.dp)
                        .background(Color(0xCC0B0D10), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            if (!p.queued) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66000000))) {
                Box(Modifier.fillMaxWidth(p.fraction).fillMaxHeight().background(C.Accent))
            }
        }
        Text(MovieInfoService.cleanTitle(p.title).first, color = if (focused) C.Accent else C.Text, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold, minLines = if (compact) 1 else 2, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (compact) 3.dp else 8.dp, start = 2.dp))
        val left = "${fmtLeft((p.duration - p.position).coerceAtLeast(0))} left"
        Text(if (p.queued) "Up next  ·  ${p.subtitle}" else listOf(p.subtitle.takeIf { it.isNotBlank() }, left).filterNotNull().joinToString(" · ") + if (focused) "  ·  ≡ options" else "",
            color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp))
    }
}

/** Up Next (from Trakt): the next episode to watch of a show you follow. OK plays it; ≡ for the show's options. */
@Composable
fun UpNextCard(u: app.sideline.tv.data.Trakt.UpNext, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val art = rememberTmdbArt(u.series.name, true)
    var focused by remember { mutableStateOf(false) }
    Column(modifier.width(250.dp)) {
        FocusCard(onClick = { app.sideline.tv.player.Play.episode(ctx, u.episode, u.series.name, u.series.seriesId, u.series.cover) },
            onMenu = { TitleOptions.show(OptTarget(series = u.series)) }, scaleOnFocus = 1.04f, travelling = true, shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().height(141.dp).onFocusChanged { focused = it.hasFocus }) { _ ->
            AsyncImage(model = u.episode.image ?: art?.backdrop ?: u.series.cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Text("UP NEXT", color = C.OnAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(C.Accent, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Text(MovieInfoService.cleanTitle(u.series.name).first, color = if (focused) C.Accent else C.Text, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, start = 2.dp))
        Text(u.label + if (focused) "  ·  ≡ options" else "", color = C.Faint, fontSize = 12.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp))
    }
}

/** "1 h 12 min" / "17 min" for time left. */
fun fmtLeft(ms: Long): String {
    val m = (ms / 60_000).toInt()
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/** TMDB picture and score for a library title (looked up once, then cached). */
@Composable
fun rememberTmdbArt(rawTitle: String, isTv: Boolean): app.sideline.tv.data.TmdbApi.Details? {
    val art by produceSafe<app.sideline.tv.data.TmdbApi.Details?>(null, rawTitle, isTv) {
        if (!app.sideline.tv.data.Tmdb.configured || rawTitle.isBlank()) return@produceSafe
        val (clean, year) = MovieInfoService.cleanTitle(rawTitle)
        val id = app.sideline.tv.data.TmdbApi.findId(clean, year, isTv) ?: return@produceSafe
        value = app.sideline.tv.data.TmdbApi.details(id, isTv)
    }
    return art
}

@Composable
fun MoviesScreen() {
    val repo = SidelineApp.repo
    val cats by repo.vodCategories.collectAsState()
    val movies by repo.movies.collectAsState()
    var open by remember { mutableStateOf<Movie?>(null) }
    val progress by SidelineApp.progress.shelf.collectAsState()
    val cont = remember(progress) { progress.filter { it.kind == "movie" } }
    VodBrowser(
        "vod", "No movies yet", cats, movies,
        catOf = { "${it.accountId}:${it.categoryId}" }, nameOf = { it.name }, keyOf = { it.key }, continueItems = cont,
        featured = if (app.sideline.tv.data.Tmdb.configured) ({ FeaturedMovies(movies) { open = it } }) else null,
        yearOf = { it.year ?: MovieInfoService.cleanTitle(it.name).second?.toIntOrNull() }, addedOf = { it.added },
        ratingOf = { movie, scores -> posterScore(scores["movie:" + movie.key], movie.rating) },
    ) { m ->
        val inList = "vod:${m.key}" in SidelineApp.prefs.watchlist.collectAsState().value
        PosterCard(m.name, m.poster, onClick = { open = m }, playable = true, score = libraryScore(m), kind = "movie",
            onMenu = { TitleOptions.show(OptTarget(movie = m)) })
    }
    open?.let { MovieSheet(it) { open = null } }
}

@Composable
private fun DetailSheet(image: String?, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    TvDialog(onDismiss) {
    Box(Modifier.fillMaxSize().background(C.Bg)) {
        AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.25f)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(C.Bg, C.Bg.copy(alpha = 0.85f), Color.Transparent))))
        Column(Modifier.fillMaxHeight().width(900.dp).padding(start = 64.dp, top = 48.dp, end = 24.dp)) { content() }
    }
    }
}

@Composable
fun MovieSheet(m: Movie, onDismiss: () -> Unit) {
    // With TMDB set up, movies open the full title page (cast, trailer, more like this, Trakt).
    if (app.sideline.tv.data.Tmdb.configured) {
        SafeEffect(m.key) { Pages.movie(m); onDismiss() }
        return
    }
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<MovieInfo?>(null) }
    val play = remember { FocusRequester() }
    SafeEffect(m.key) { info = MovieInfoService.get(m) }
    SafeEffect(Unit) {
        delay(200)
        try { play.requestFocus() } catch (_: Exception) {}
    }
    val i = info
    DetailSheet(i?.backdrop ?: m.poster, onDismiss) {
        Row {
            Box(Modifier.size(180.dp,270.dp)) {
                AsyncImage(i?.poster ?: m.poster,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                PosterRating(libraryScore(m),true,Modifier.align(Alignment.BottomEnd))
            }
            Spacer(Modifier.width(28.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(i?.title ?: MovieInfoService.cleanTitle(m.name).first, color = C.Text, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                if (i == null) {
                    Text("Looking up details…", color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        if (i.certification.isNotBlank()) { RatingBadge(i.certification); Spacer(Modifier.width(10.dp)) }
                        val meta = i.copy(rating = libraryScore(m)?.let { "%.1f".format(it) }.orEmpty()).metaLine
                        if (meta.isNotBlank()) Text(meta, color = C.Accent, fontSize = 15.sp)
                    }
                    MovieSynopsis(i.plot.ifBlank { "No description found for this title." }, Modifier.padding(top=14.dp))
                    if (i.director.isNotBlank()) Text("Director: ${i.director}", color = C.Muted, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(top = 12.dp))
                    if (i.cast.isNotBlank()) Text("Cast: ${i.cast}", color = C.Muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (i.plotSource.isNotBlank()) Text(i.plotSource, color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(22.dp))
                // Re-read when coming back from the player so the resume time is current.
                var tick by remember { mutableStateOf(0) }
                androidx.lifecycle.compose.LifecycleResumeEffect(m.key) { tick++; onPauseOrDispose { } }
                val resumeAt = remember(m.key, tick) { Play.resumePosition(ctx, Play.movieKey(m)) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (resumeAt > 60_000) {
                        Chip("▶ Resume from ${fmtTime(resumeAt)}", selected = true, onClick = { Play.movie(ctx, m) }, modifier = Modifier.focusRequester(play))
                        Chip("⟲ Start from the beginning", selected = false, onClick = { Play.movie(ctx, m, fromStart = true) })
                    } else {
                        Chip("▶ Play", selected = true, onClick = { Play.movie(ctx, m, fromStart = true) }, modifier = Modifier.focusRequester(play))
                    }
                }
            }
        }
    }
}

fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun SeriesScreen() {
    val repo = SidelineApp.repo
    val cats by repo.seriesCategories.collectAsState()
    val series by repo.series.collectAsState()
    var open by remember { mutableStateOf<Series?>(null) }
    val progress by SidelineApp.progress.shelf.collectAsState()
    val cont = remember(progress) { progress.filter { it.kind == "episode" } }
    VodBrowser(
        "series", "No series yet", cats, series,
        catOf = { "${it.accountId}:${it.categoryId}" }, nameOf = { it.name }, keyOf = { "${it.accountId}:${it.seriesId}" }, continueItems = cont,
        featured = if (app.sideline.tv.data.Tmdb.configured) ({ FeaturedSeries(series) { open = it } }) else null,
        yearOf = { it.year ?: MovieInfoService.cleanTitle(it.name).second?.toIntOrNull() }, addedOf = { it.added },
        ratingOf = { series, scores -> posterScore(scores["series:" + series.accountId + ":" + series.seriesId], series.rating) },
    ) { s -> SeriesTile(s, onClick = { open = s }) }
    open?.let { SeriesSheet(it) { open = null } }
}

@Composable
fun SeriesSheet(s: Series, onDismiss: () -> Unit) {
    if (app.sideline.tv.data.Tmdb.configured) {
        SafeEffect(s.seriesId, s.accountId) { Pages.series(s); onDismiss() }
        return
    }
    val ctx = LocalContext.current
    var episodes by remember { mutableStateOf<List<Episode>?>(null) }
    var season by remember { mutableStateOf(1) }
    var rating by remember { mutableStateOf<String?>(null) }
    SafeEffect(s.seriesId) {
        val client = SidelineApp.repo.client(s.accountId)
        val eps = try { client?.episodes(s.seriesId) } catch (e: Exception) { null } ?: emptyList()
        episodes = eps
        season = eps.firstOrNull()?.season ?: 1
        rating = try { client?.lastSeriesRating ?: app.sideline.tv.data.Tmdb.series(MovieInfoService.cleanTitle(s.name).first)?.certification } catch (e: Exception) { null }
    }
    DetailSheet(s.cover, onDismiss) {
        Text(s.name, color = C.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        val favs by SidelineApp.prefs.favSeries.collectAsState()
        val favKey = "${s.accountId}:${s.seriesId}"
        val imdb = libraryScore(series = s)?.let { "★ %.1f".format(it) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            rating?.takeIf { it.isNotBlank() }?.let { RatingBadge(it); Spacer(Modifier.width(10.dp)) }
            imdb?.let { Text(it, color = C.Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(14.dp)) }
            val fav = favKey in favs
            Chip(if (fav) "★ In favourites" else "☆ Add to favourites", fav, onClick = {
                Confirm.ask(if (fav) "Remove ${s.name} from favourite series?" else "Add ${s.name} to favourite series?",
                    yes = if (fav) "Remove" else "Add", destructive = fav) { SidelineApp.prefs.toggleFavSeries(favKey) }
            })
        }
        if (!s.plot.isNullOrBlank()) Text(s.plot, color = C.Muted, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(16.dp))
        val eps = episodes
        if (eps == null) { Text("Loading episodes…", color = C.Muted); return@DetailSheet }
        if (eps.isEmpty()) { Text("No episodes found.", color = C.Muted); return@DetailSheet }
        val seasons = eps.map { it.season }.distinct().sorted()
        TvRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
            items(seasons) { n -> Chip("Season $n", n == season, onClick = { season = n }) }
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp)) {
            items((eps.filter { it.season == season }).distinctBy { it.id }, key = { it.id }) { e ->
                FocusCard(onClick = { Play.episode(ctx, e, s.name, s.seriesId, s.cover) }, modifier = Modifier.fillMaxWidth(), scaleOnFocus = 1.02f) { _ ->
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = e.image ?: s.cover, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 128.dp, height = 72.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${e.number}. ${e.title}", color = C.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!e.plot.isNullOrBlank()) Text(e.plot, color = C.Faint, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Audience rating chip, e.g. "PG-13", "TV-MA". */
@Composable
fun RatingBadge(text: String) {
    Text(text, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.border(1.5.dp, C.Muted, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
}

/** Series poster; Menu adds/removes it from your favourite series. */
@Composable
fun SeriesTile(s: Series, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val prefs = SidelineApp.prefs
    val favs by prefs.favSeries.collectAsState()
    val key = "${s.accountId}:${s.seriesId}"
    val fav = key in favs
    PosterCard(
        (if (fav) "★ " else "") + s.name, s.cover, onClick = onClick, modifier = modifier,
        playable = true, score = libraryScore(series = s), kind = "series",
        onMenu = { TitleOptions.show(OptTarget(series = s)) },
    )
}

/** Movies tab "Featured": trending, new, popular and top-rated movies from TMDB that are in your library. */
@Composable
private fun FeaturedMovies(movies: List<Movie>, onOpen: (Movie) -> Unit) {
    val raw by app.sideline.tv.data.Discover.raw.collectAsState()
    val status by app.sideline.tv.data.Discover.status.collectAsState()
    val series by SidelineApp.repo.series.collectAsState()
    val forYou by app.sideline.tv.data.ForYou.rows.collectAsState()
    SafeEffect(Unit) { app.sideline.tv.data.Discover.load(); app.sideline.tv.data.ForYou.load() }
    val rows by produceSafe<List<app.sideline.tv.data.Discover.Row>?>(null, raw, movies, series, forYou) {
        value = withContext(Dispatchers.Default) {
            val movieLists = forYou.filter { (_, t) -> t.none { it.isTv } } + raw.filter { (_, titles) -> titles.none { it.isTv } }
            app.sideline.tv.data.Discover.rows(movieLists, app.sideline.tv.data.Discover.indexFor(movies, series), onlyPlayable = true)
        }
    }
    val r = rows
    when {
        r == null -> Text("Matching what's trending with your movies…", color = C.Muted, modifier = Modifier.padding(16.dp))
        r.isEmpty() -> Text(
            if (raw.isEmpty() && status.isNotBlank() && !status.startsWith("Updating")) status
            else if (raw.isEmpty()) "Loading what's trending…" else "None of this week's trending movies are in your library yet.",
            color = C.Muted, modifier = Modifier.padding(16.dp),
        )
        else -> FeaturedShelves {
            items((r).distinctBy { it.title }, key = { it.title }) { row ->
                ShelfContent {
                    Column {
                        Text(row.title, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                        GlideRow(featured = true, horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 24.dp, bottom = 4.dp)) {
                            itemsIndexed((row.items).distinctBy { it.t.tmdbId }, key = { _, it -> it.t.tmdbId }) { index, i ->
                                val m = i.movie ?: return@itemsIndexed
                                PosterCard(i.t.title, i.t.poster ?: m.poster, onClick = { onOpen(m) },
                                    modifier = LocalFeaturedFocus.current?.tile("${row.title}:${i.t.tmdbId}", index, Int.MAX_VALUE, row.title == r.first().title) ?: Modifier,
                                    onMenu = { TitleOptions.show(OptTarget(movie = m, tmdb = i.t)) },
                                    playable = true, score = libraryScore(m, known = i.t.score),
                                    meta = listOfNotNull(i.t.year.takeIf { it.isNotBlank() }, app.sideline.tv.data.TmdbApi.genreNames(i.t).firstOrNull()).joinToString(" · "))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Trending/popular TV shows (TMDB) that are in your series library, as rows. */
@Composable
private fun FeaturedSeries(series: List<Series>, onOpen: (Series) -> Unit) {
    val raw by app.sideline.tv.data.Discover.raw.collectAsState()
    val status by app.sideline.tv.data.Discover.status.collectAsState()
    val movies by SidelineApp.repo.movies.collectAsState()
    val forYou by app.sideline.tv.data.ForYou.rows.collectAsState()
    SafeEffect(Unit) { app.sideline.tv.data.Discover.load(); app.sideline.tv.data.ForYou.load() }
    val rows by produceSafe<List<app.sideline.tv.data.Discover.Row>?>(null, raw, movies, series, forYou) {
        value = withContext(Dispatchers.Default) {
            val tvLists = forYou.filter { (_, t) -> t.all { it.isTv } } + raw.map { (name, titles) -> name to titles.filter { it.isTv } }.filter { it.second.isNotEmpty() }
            app.sideline.tv.data.Discover.rows(tvLists, app.sideline.tv.data.Discover.indexFor(movies, series), onlyPlayable = true)
        }
    }
    val r = rows
    when {
        r == null -> Text("Matching what's trending with your series…", color = C.Muted, modifier = Modifier.padding(16.dp))
        r.isEmpty() -> Text(
            if (raw.isEmpty() && status.isNotBlank() && !status.startsWith("Updating")) status
            else if (raw.isEmpty()) "Loading what's trending…" else "None of this week's trending shows are in your library yet.",
            color = C.Muted, modifier = Modifier.padding(16.dp),
        )
        else -> FeaturedShelves {
            items((r).distinctBy { it.title }, key = { it.title }) { row ->
                ShelfContent {
                    Column {
                        Text(row.title, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                        GlideRow(featured = true, horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 24.dp, bottom = 4.dp)) {
                            itemsIndexed((row.items).distinctBy { it.t.tmdbId }, key = { _, it -> it.t.tmdbId }) { index, i ->
                                val sr = i.series ?: return@itemsIndexed
                                PosterCard(i.t.title, i.t.backdrop?.replace("/w1280/", "/w780/") ?: i.t.poster ?: sr.cover, onClick = { onOpen(sr) },
                                    modifier = LocalFeaturedFocus.current?.tile("${row.title}:${i.t.tmdbId}", index, Int.MAX_VALUE, row.title == r.first().title) ?: Modifier,
                                    onMenu = { TitleOptions.show(OptTarget(series = sr, tmdb = i.t)) },
                                    playable = true, score = libraryScore(series = sr, known = i.t.score),
                                    meta = listOfNotNull(i.t.year.takeIf { it.isNotBlank() }, app.sideline.tv.data.TmdbApi.genreNames(i.t).firstOrNull()).joinToString(" · "))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Add/remove a title from the watchlist (with a quick confirmation). */
fun watchlistToggle(key: String, name: String, inList: Boolean) {
    val clean = MovieInfoService.cleanTitle(name).first
    if (inList) Confirm.ask("Remove \"$clean\" from your Watchlist?", yes = "Remove", destructive = true) { SidelineApp.prefs.toggleWatchlist(key) }
    else Confirm.ask("Add \"$clean\" to your Watchlist?", yes = "Add") { SidelineApp.prefs.toggleWatchlist(key) }
}

/** Sort choices for Movies and Series (id to label). */
internal val SORTS = listOf(
    "provider" to "Provider order", "az" to "Name A–Z", "za" to "Name Z–A",
    "new" to "Year: newest first", "old" to "Year: oldest first", "added" to "Recently added", "rating" to "Rating: highest first",
)

private val RX_SORT_PREFIX = Regex("^(?:[a-z0-9]{2,4}\\s*[:|\\-]\\s*)?(?:the|a|an)\\s+")

/** Name used for A–Z: lower case, without "The"/"A"/"An" or a "4K:" style prefix. */
internal fun sortName(n: String): String = MovieInfoService.cleanTitle(n).first.lowercase().replace(RX_SORT_PREFIX, "").trim()

// Parse metadata once per title. Cleaning titles inside the comparator multiplied regex work
// and kept obsolete sorts running even after focus moved away from All titles.
private data class SortRow<T>(val item: T, val name: String, val year: Int?, val rating: Double?)

internal fun <T> sortList(
    list: List<T>, mode: String, nameOf: (T) -> String, yearOf: (T) -> Int?, addedOf: (T) -> Long, ratingOf: (T) -> Double?,
    checkpoint: () -> Unit = {},
): List<T> {
    if (mode == "added") return list.sortedByDescending(addedOf)
    if (mode == "provider" || list.size < 2) return list
    val years = mode == "new" || mode == "old"
    val order: Comparator<SortRow<T>> = when (mode) {
        "az" -> compareBy { it.name }
        "za" -> compareByDescending { it.name }
        "new" -> compareBy<SortRow<T>> { it.year == null }.thenByDescending { it.year }.thenBy { it.name }
        "old" -> compareBy<SortRow<T>> { it.year == null }.thenBy { it.year }.thenBy { it.name }
        "rating" -> compareByDescending { it.rating }
        else -> return list
    }
    val rows = list.mapIndexed { i, item ->
        if (i % 64 == 0) checkpoint()
        SortRow(item, if (mode == "rating") "" else sortName(nameOf(item)),
            if (years) yearOf(item) else null, if (mode == "rating") ratingOf(item) else null)
    }
    return rows.sortedWith(order).map { it.item }
}
