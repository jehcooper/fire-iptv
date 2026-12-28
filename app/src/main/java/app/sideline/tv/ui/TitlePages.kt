package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import app.sideline.tv.ui.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Discover
import app.sideline.tv.data.Episode
import app.sideline.tv.data.MovieInfoService
import app.sideline.tv.data.Movie
import app.sideline.tv.data.Series
import app.sideline.tv.data.TmdbApi
import app.sideline.tv.data.Trakt
import app.sideline.tv.player.Play
import app.sideline.tv.player.TrailerActivity
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.withContext

/** Full-screen pages that stack on top of the tabs: a title, a person's work, or a list (genre/keyword). Back goes back one. */
sealed class Page {
    /** [t] may be null for a library item we haven't matched to TMDB yet. */
    data class Title(val t: Discover.Title?, val movie: Movie? = null, val series: Series? = null) : Page()
    data class Person(val id: String, val name: String, val photo: String?) : Page() {
        // Preserve this particular profile while a title is open above it.
        var role = "All"
        var order = "Library first"
        var returnTo: String? = null
        var credits: Map<String,List<Discover.Title>>? = null
        var profile: TmdbApi.Profile? = null
    }
    class Tags(val tags:List<TmdbApi.Keyword>): Page() { val options=androidx.compose.runtime.mutableStateMapOf<String,String>() }
    data class Browse(val title: String, val load: suspend () -> List<Discover.Title>) : Page()
}

object Pages {
    val stack = mutableStateListOf<Page>()
    fun open(p: Page) { if (stack.size > 12) stack.removeAt(0); stack.add(p) }
    fun back() { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1) }
    fun movie(m: Movie) = open(Page.Title(null, movie = m))
    fun series(s: Series) = open(Page.Title(null, series = s))
    fun title(t: Discover.Title) = open(Page.Title(t))
}

@Composable
fun PagesHost() {
    val top = Pages.stack.lastOrNull() ?: return
    val glide by SidelineApp.prefs.glide.collectAsState()
    TvDialog({ Pages.back() }) {
        key(Pages.stack.size, top) {
            Box(Modifier.fillMaxSize().background(C.Bg).arrive(top, 10f, 190)) {
                GlideSurface(top, glide) {
                    when (top) {
                        is Page.Title -> TitlePage(top)
                        is Page.Person -> PersonPage(top)
                        is Page.Tags -> Explore(top)
                        is Page.Browse -> BrowsePage(top)
                    }
                }
            }
        }
    }
}

/** Your library matched against TMDB titles (built in the background, cached). */
@Composable
fun rememberLibraryIndex(): Discover.Index? {
    val movies by SidelineApp.repo.movies.collectAsState()
    val series by SidelineApp.repo.series.collectAsState()
    var idx by remember(movies, series) { mutableStateOf(Discover.cachedIndex(movies, series)) }
    SafeEffect(movies, series) {
        idx = withContext(Dispatchers.Default) { Discover.indexFor(movies, series) }
    }
    return idx
}

/** TMDB poster; playable titles use the green rating badge. */
@Composable
fun TitlePoster(t: Discover.Title, index: Discover.Index?, modifier: Modifier = Modifier) {
    val m = if (!t.isTv) index?.movie(t) else null
    val sr = if (t.isTv) index?.series(t) else null
    val inLib = m != null || sr != null
    PosterCard(
        t.title, t.poster,
        onClick = { Pages.open(Page.Title(t, m, sr)) },
        onMenu = { TitleOptions.show(OptTarget(movie = m, series = sr, tmdb = t)) },
        modifier = modifier,
        playable = inLib, score = libraryScore(m, sr, t.score),
        meta = listOfNotNull(t.year.takeIf { it.isNotBlank() }, TmdbApi.genreNames(t).firstOrNull()).joinToString(" · "),
    )
}

/** Library titles first (they can be played), then the rest. */
fun libraryFirst(list: List<Discover.Title>, index: Discover.Index?): List<Discover.Title> =
    if (index == null) list else list.sortedBy { t -> if ((if (t.isTv) index.series(t) else index.movie(t)) != null) 0 else 1 }

// ------------------------------------------------------------------------------------------------
// Title page
// ------------------------------------------------------------------------------------------------

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TitlePage(page: Page.Title) {
    val ctx = LocalContext.current
    val prefs = SidelineApp.prefs
    val index = rememberLibraryIndex()
    val refreshing by SidelineApp.repo.loading.collectAsState()
    val checking = index == null || refreshing
    val isTv = page.t?.isTv ?: (page.series != null)
    val libMovie = page.movie ?: page.t?.takeIf { !it.isTv }?.let { index?.movie(it) }
    val libSeries = page.series ?: page.t?.takeIf { it.isTv }?.let { index?.series(it) }
    val libKey = libMovie?.let { "movie:${it.key}" } ?: libSeries?.let { "series:${it.accountId}:${it.seriesId}" }
    val knownIds by prefs.tmdbIds.collectAsState()

    // 1) Which TMDB title this is.
    val tmdbId by produceSafe(page.t?.tmdbId ?: libKey?.let { knownIds[it] }, page) {
        if (value != null || !app.sideline.tv.data.Tmdb.configured) return@produceSafe
        val name = libMovie?.name ?: libSeries?.name ?: return@produceSafe
        val (clean, year) = MovieInfoService.cleanTitle(name)
        value = TmdbApi.findId(clean, libMovie?.year?.toString() ?: year, isTv)
    }
    SafeEffect(tmdbId, libKey) { val id = tmdbId; if (id != null && libKey != null) prefs.rememberTmdbId(libKey, id) }
    // 2) Its details.
    val d by produceSafe<TmdbApi.Details?>(null, tmdbId) { tmdbId?.let { value = TmdbApi.details(it, isTv) } }
    val ratingScore = libraryScore(libMovie, libSeries, d?.score ?: page.t?.score, d?.score != null)
    val lookedUp by produceSafe(false, tmdbId) { delay(if (tmdbId == null) 6000 else 12000); value = true }

    val fallbackPlot by produceSafe<String?>(null, libMovie, lookedUp, d?.overview, page.t?.overview) {
        if (libMovie != null && (lookedUp || d != null || !app.sideline.tv.data.Tmdb.configured) &&
            d?.overview.isNullOrBlank() && page.t?.overview.isNullOrBlank())
            value = MovieInfoService.get(libMovie)?.plot
    }
    val title = d?.title ?: page.t?.title ?: (libMovie?.name ?: libSeries?.name)?.let { MovieInfoService.cleanTitle(it).first } ?: ""
    val backdrop = d?.backdrop ?: page.t?.backdrop
    val poster = d?.poster ?: page.t?.poster ?: libMovie?.poster ?: libSeries?.cover

    // Series: your provider's episodes (what you can actually play).
    val providerEps by produceSafe<List<Episode>?>(null, libSeries) {
        val s = libSeries ?: run { value = emptyList(); return@produceSafe }
        // The provider may not answer: show no episodes rather than closing the app.
        value = try { SidelineApp.repo.client(s.accountId)?.episodes(s.seriesId) } catch (e: Exception) { null } ?: emptyList()
    }
    val traktWatched by Trakt.watchedEps.collectAsState()
    val traktMovies by Trakt.watchedMovies.collectAsState()
    val done by SidelineApp.progress.done.collectAsState()
    val syncSet by prefs.traktSync.collectAsState()
    val syncAll by prefs.traktSyncAll.collectAsState()
    val syncExclude by prefs.traktExclude.collectAsState()
    val ratings by Trakt.ratings.collectAsState()
    val traktToken by prefs.traktToken.collectAsState()
    SafeEffect(Unit) { Trakt.refreshWatched() }

    fun epWatched(e: Episode): Boolean =
        Play.episodeKey(e) in done || (tmdbId != null && "${e.season}:${e.number}" in traktWatched[tmdbId].orEmpty())

    val seasonNums = remember(d, providerEps) {
        val fromTmdb = d?.seasons?.map { it.number }.orEmpty()
        val fromProvider = providerEps?.map { it.season }.orEmpty()
        (fromTmdb + fromProvider).distinct().sortedWith(compareBy { if (it == 0) 999 else it })
    }
    val progress by SidelineApp.progress.entries.collectAsState()
    val pending = libSeries?.let { sr -> progress.firstOrNull {
        it.kind == "episode" && it.accountId == sr.accountId && it.seriesId == sr.seriesId
    } }
    val target = remember(providerEps, pending, done, traktWatched, tmdbId) {
        val episodes = providerEps.orEmpty()
        pending?.takeUnless { it.queued }?.let { p -> episodes.firstOrNull { it.id == p.episodeId } }
            ?: app.sideline.tv.data.episodeTarget(episodes, pending, ::epWatched)
    }
    SafeEffect(libSeries, target, pending) {
        if (libSeries != null && target != null && pending == null && providerEps.orEmpty().any(::epWatched))
            SidelineApp.progress.restoreNext(libSeries, target)
    }
    // When caught up, leave the finale available for replay without requeueing the pilot.
    val nextEp = target ?: providerEps.orEmpty().maxWithOrNull(compareBy({ it.season }, { it.number }))
    var chosenSeason by remember(libKey, nextEp?.id) { mutableStateOf<Int?>(null) }
    val season = chosenSeason ?: nextEp?.season ?: seasonNums.firstOrNull() ?: 1
    val selectedTab = remember { FocusRequester() }
    val selectedSeason = remember { FocusRequester() }
    val selectedIndex = seasonNums.indexOf(season).coerceAtLeast(0)
    val seasonRow = androidx.compose.foundation.lazy.rememberLazyListState(selectedIndex)
    var returnToSeason by remember { mutableStateOf(false) }
    fun seasonLink(direction: Key): Modifier = Modifier.focusProperties {
        if (direction == Key.DirectionUp) up = selectedSeason.orDefault()
        else down = selectedSeason.orDefault()
    }.onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key == direction &&
            selectedSeason.orDefault() === FocusRequester.Default) {
            returnToSeason = true
            true
        } else false
    }
    val tmdbEps by produceSafe<List<TmdbApi.Ep>?>(null, tmdbId, season, d) {
        value = null
        val id = tmdbId
        value = if (id != null && isTv && d != null) TmdbApi.season(id, season) ?: emptyList() else emptyList()
    }

    var rating by remember { mutableStateOf(false) }
    var traktHint by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var initialFocus by remember { mutableStateOf(true) }
    var fullPlot by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var extras by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf("Episodes") }
    val info=d
    if(details && info!=null) FilmInfo(info,libMovie?.ext?.uppercase() ?: libSeries?.name) {details=false}
    val watchId=tmdbId
    if(sheet && watchId!=null) WatchSheet(watchId,isTv,title,when {
        libMovie!=null -> ({ Play.movie(ctx,libMovie) })
        libSeries!=null && nextEp!=null -> ({ Play.episode(ctx,nextEp,libSeries.name,libSeries.seriesId,libSeries.cover) })
        else -> null
    }) { sheet=false }
    fullPlot?.let { plot -> SynopsisDialog(title, plot) { fullPlot = null } }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown))
            initialFocus = false
        false
    }) {
        if (backdrop != null) {
            AsyncImage(model = backdrop, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg.copy(alpha = 0.96f), .47f to C.Bg.copy(alpha=.84f), .62f to C.Bg.copy(alpha=.54f), .82f to C.Bg.copy(alpha=.12f))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to C.Bg.copy(alpha=.55f), .17f to Color.Transparent, .43f to C.Bg.copy(alpha=.4f), .65f to C.Bg.copy(alpha=.98f), 1f to C.Bg)))
        }
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ---- Header ----
            homeShelf(key = "head") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Masthead()
                Row {
                    Column(Modifier.weight(1f).padding(end = 24.dp)) {
                        val logo=d?.logo
                        var loaded by remember(logo) { mutableStateOf(false) }
                        Box(Modifier.fillMaxWidth(.72f).height(67.dp),contentAlignment=Alignment.CenterStart) {
                            if(!loaded) Text(title,color=C.Text,fontSize=29.sp,fontWeight=FontWeight.Bold,maxLines=2,lineHeight=32.sp,overflow=TextOverflow.Ellipsis)
                            if(logo!=null) AsyncImage(model=logo,contentDescription=title,modifier=Modifier.fillMaxSize(),
                                alignment=Alignment.CenterStart,contentScale=ContentScale.Fit,onSuccess={loaded=true},onError={loaded=false})
                        }
                        val meta = listOfNotNull(
                            d?.genres?.take(3)?.joinToString(", ") { it.second }?.takeIf { it.isNotBlank() },
                            (d?.year ?: page.t?.year)?.takeIf { it.isNotBlank() },
                            ratingScore?.let { "★ %.1f".format(it) },
                            d?.runtime?.let { if (isTv) "${it} min episodes" else if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
                            d?.seasons?.count { it.number > 0 }?.takeIf { isTv && it > 0 }?.let { "$it season" + if (it > 1) "s" else "" },
                            d?.network?.takeIf { it.isNotBlank() },
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                            d?.certification?.takeIf { it.isNotBlank() }?.let { RatingBadge(it); Spacer(Modifier.width(10.dp)) }
                            Text(meta.joinToString("  ·  "), color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        // IMDb, Rotten Tomatoes and Metacritic (via your OMDb key).
                        val imdbId = d?.imdbId
                        val scores by produceSafe<app.sideline.tv.data.Omdb.Scores?>(null, imdbId) {
                            value = imdbId?.let { app.sideline.tv.data.Omdb.scores(it) }
                        }
                        scores?.takeIf { !it.isEmpty }?.let { sc ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                                sc.imdb?.let { ScorePill("IMDb", it, Color(0xFFF5C518), Color.Black) }
                                sc.rottenTomatoes?.let { ScorePill("Rotten Tomatoes", it, Color(0xFFFA320A), Color.White) }
                                sc.metacritic?.let { ScorePill("Metacritic", it, Color(0xFF66CC33), Color.Black) }
                            }
                        }
                        val overview = d?.overview?.takeIf { it.isNotBlank() } ?: page.t?.overview?.takeIf { it.isNotBlank() } ?: libSeries?.plot ?: fallbackPlot
                        var clipped by remember(overview) { mutableStateOf(false) }
                        when {
                            !isTv && !overview.isNullOrBlank() -> MovieSynopsis(overview,Modifier.padding(top=8.dp).fillMaxWidth(.85f))
                            overview != null -> Text(overview, color = C.Text, fontSize = 16.sp, lineHeight = 1.25.em, maxLines = 2,
                                onTextLayout = { clipped = it.hasVisualOverflow },
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp).fillMaxWidth(if(isTv) .63f else .79f))
                            tmdbId == null && !lookedUp && app.sideline.tv.data.Tmdb.configured ->
                                Text("Looking up details…", color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
                            !app.sideline.tv.data.Tmdb.configured ->
                                Text("Add a TMDB key in Settings for descriptions, cast, trailers and more.", color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
                        }
                        val lead=d?.makers?.firstOrNull {it.role=="Director" || it.role=="Creator"}
                        if(lead!=null) DetailAction((if(isTv) "Created by " else "Directed by ")+lead.name+"  ›",false,{
                            Pages.open(Page.Person(lead.id,lead.name,lead.photo))
                        },compact=true)
                        else d?.crew?.takeIf { it.isNotBlank() }?.let { Text(it, color = C.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp)) }
                        if (libMovie == null && libSeries == null) {
                            Text(if (checking) "Checking your library…" else "Not in your IPTV library — you can still watch the trailer and explore.", color = C.Gold, fontSize = 14.sp,
                                modifier = Modifier.padding(top = 10.dp))
                        }

                        // ---- Buttons ----
                        Spacer(Modifier.height(6.dp))
                        val trailers = d?.trailers.orEmpty()
                        val id = tmdbId
                        val firstKind = when {
                            libSeries != null && providerEps == null -> "pending"
                            libMovie != null || (libSeries != null && nextEp != null) -> "play"
                            trailers.isNotEmpty() -> "trailer"
                            id != null && d == null && !lookedUp -> "pending"
                            id != null -> "watch"
                            else -> "back"
                        }
                        SafeEffect(firstKind) {
                            if (initialFocus && firstKind != "pending") {
                                if (firstKind == "back") delay(200)
                                androidx.compose.runtime.withFrameNanos { }
                                if (initialFocus && first.tryFocus() && firstKind != "back" && (firstKind == "play" || !checking)) initialFocus = false
                            }
                        }
                        fun fm(kind: String) = if (kind == firstKind) Modifier.focusRequester(first) else Modifier
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                            // Coming back up to the buttons scrolls right to the top, so the title, year and runtime show again.
                            modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp)
                                .focusGroup(),
                        ) {
                            if (libMovie != null) {
                                val resumeAt = progress.firstOrNull { it.key == Play.movieKey(libMovie) }?.position
                                    ?: Play.resumePosition(ctx, Play.movieKey(libMovie))
                                if (resumeAt > 60_000) {
                                    DetailAction("▶  Resume ${fmtTime(resumeAt)}", true, onClick = { Play.movie(ctx, libMovie) }, modifier = fm("play"))
                                    if(extras) DetailAction("⟲  Start over", false, onClick = { Play.movie(ctx, libMovie, fromStart = true) })
                                } else DetailAction("▶  Play", true, onClick = { Play.movie(ctx, libMovie, fromStart = true) }, modifier = fm("play"))
                            }
                            if (libSeries != null && nextEp != null) {
                                val e = nextEp
                                val resumeAt = pending?.takeIf { it.episodeId == e.id }?.position ?: Play.resumePosition(ctx, Play.episodeKey(e))
                                DetailAction((if (resumeAt > 60_000) "▶  Resume" else "▶  Play") + " S${e.season} E${e.number}", true,
                                    onClick = { Play.episode(ctx, e, libSeries.name, libSeries.seriesId, libSeries.cover) }, modifier = fm("play"))
                            }
                            if (trailers.isNotEmpty()) {
                                DetailAction("▶  Trailer", false, onClick = { TrailerActivity.start(ctx, trailers.map { it.key }, trailers.map { it.name }, title) },
                                    modifier = fm("trailer"))
                            }
                            val wKey = libMovie?.let { "vod:${it.key}" } ?: libSeries?.let { "series:${it.accountId}:${it.seriesId}" }
                            if (wKey != null) {
                                val inList = wKey in prefs.watchlist.collectAsState().value
                                DetailAction(if (inList) "✓ On watchlist" else "+ Watchlist", inList, onClick = { prefs.toggleWatchlist(wKey) })
                            }
                            if(id!=null) DetailAction("Where to Watch",false,{sheet=true},fm("watch"))
                            if(info!=null) DetailAction("Details",false,{details=true})
                            if(id!=null || libSeries!=null || libMovie!=null) DetailAction(if(extras) "Less" else "•••",false,{extras=!extras})
                            if (extras && id != null) {
                                val synced = if (syncAll) Trakt.syncKey(isTv, id) !in syncExclude else Trakt.syncKey(isTv, id) in syncSet
                                DetailAction(if (traktToken.isBlank()) "Connect Trakt" else if (synced) "✓ Trakt" else "Trakt off", false, compact = true,
                                    onClick = {
                                        if (traktToken.isBlank()) traktHint = "Connect Trakt in Settings → Trakt first."
                                        else {
                                            Trakt.toggleSync(isTv, id)
                                            traktHint = if (!synced) "This title now syncs to Trakt: watching, watched progress and ratings." else "This title is left out of Trakt syncing."
                                        }
                                    }, modifier = fm("trakt"))
                                if (synced && traktToken.isNotBlank()) {
                                    val r = ratings[Trakt.syncKey(isTv, id)]
                                    DetailAction(if (r != null) "♥ $r/10" else "♡ Rate", r != null, onClick = { rating = true })
                                    if (!isTv) {
                                        val w = id in traktMovies
                                        DetailAction(if (w) "✓ Watched" else "Mark watched", w, onClick = { Trakt.markWatched(false, id, watched = !w) })
                                    }
                                }
                            }
                            if (extras && libSeries != null) {
                                val favs by prefs.favSeries.collectAsState()
                                val fk = "${libSeries.accountId}:${libSeries.seriesId}"
                                val fav = fk in favs
                                DetailAction(if (fav) "★ Favourite" else "☆ Favourite", fav, onClick = { prefs.toggleFavSeries(fk) })
                            }
                            if (isTv && clipped && overview != null && info==null) DetailAction("Read more", false, { fullPlot = overview })
                            if (firstKind == "back") DetailAction("Back", false, onClick = { Pages.back() }, modifier = fm("back"))
                        }
                        if (traktHint.isNotBlank()) Text(traktHint, color = C.Gold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (!isTv && poster != null) Box(Modifier.size(150.dp,225.dp).clip(RoundedCornerShape(9.dp))
                        .border(1.dp,C.Gold.copy(.64f),RoundedCornerShape(9.dp))) {
                        AsyncImage(poster,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                        PosterRating(ratingScore, libMovie!=null || libSeries!=null, Modifier.align(Alignment.BottomEnd))
                    }
                }
                }
            }

            if(!isTv && !info?.tags.isNullOrEmpty()) item(key="keywords") {TagRow(info?.tags.orEmpty())}
            if(isTv && seasonNums.isNotEmpty()) item(key="tabs") {
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf("Episodes","Cast & Crew","More Like This").forEach { tab ->
                        DetailAction(tab,section==tab,{section=tab},
                            modifier = (if (section == "Episodes") seasonLink(Key.DirectionDown) else Modifier)
                                .then(if (section == tab) Modifier.focusRequester(selectedTab) else Modifier), compact=true)
                    }
                }
            }
            val tabs=isTv && seasonNums.isNotEmpty()
            // ---- Seasons & episodes (TMDB names, pictures and descriptions; ▶ where your provider has it) ----
            if (tabs && section=="Episodes") {
                item(key = "seasons") {
                    SafeEffect(season, selectedIndex, returnToSeason) {
                        val info = seasonRow.layoutInfo
                        val chip = info.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
                        if (chip == null || chip.offset < 0 || chip.offset + chip.size > info.viewportEndOffset)
                            seasonRow.scrollToItem(selectedIndex)
                        if (returnToSeason) {
                            androidx.compose.runtime.withFrameNanos { }
                            selectedSeason.tryFocus()
                            returnToSeason = false
                        }
                    }
                    GlideRow(scrollState = seasonRow, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                        items(seasonNums, key = { it }) { n ->
                            val name = d?.seasons?.firstOrNull { it.number == n }?.name?.takeIf { it.isNotBlank() } ?: if (n == 0) "Specials" else "Season $n"
                            DetailAction(name, n == season, onClick = { chosenSeason = n },
                                modifier = Modifier.focusProperties { up = selectedTab.orDefault() }
                                    .then(if (n == season) Modifier.focusRequester(selectedSeason) else Modifier), compact = true)
                        }
                    }
                }
                val provider = providerEps.orEmpty().filter { it.season == season }
                val te = tmdbEps
                val numbers = ((te?.map { it.number }.orEmpty()) + provider.map { it.number }).distinct().sorted()
                if (te == null && providerEps == null) item(key = "eps-wait") { Text("Loading episodes…", color = C.Muted) }
                if(numbers.isNotEmpty()) homeShelf("episodes-$season") {
                    val start = numbers.indexOfFirst { nextEp != null && it == nextEp.number && season == nextEp.season }.coerceAtLeast(0)
                    val anchor = remember(season, start) { FocusRequester() }
                    Box(Modifier.focusProperties { enter = { anchor.orDefault() } }.focusGroup()) {
                      key(season, start) {
                       GlideRow(Arrangement.spacedBy(12.dp),PaddingValues(10.dp),initialIndex=start) {
                        items(numbers,key={it}) { n ->
                            val ep=te?.firstOrNull {it.number==n}
                            val pe=provider.firstOrNull {it.number==n}
                            EpisodeTile(n,ep,pe,libSeries,pe?.let {epWatched(it)} ?: ("$season:$n" in traktWatched[tmdbId].orEmpty()),
                                seasonLink(Key.DirectionUp).then(if (n == numbers[start]) Modifier.focusRequester(anchor) else Modifier)) {
                                fullPlot=listOfNotNull(ep?.name ?: pe?.title,ep?.overview ?: pe?.plot,if(pe==null) "Outside your library" else null).joinToString("\n\n")
                            }
                        }
                       }
                      }
                    }
                } else if(te!=null && providerEps!=null) item {Text("No episodes available",color=C.Muted)}
            }

            // ---- Cast ----
            val cast = if(!tabs || section=="Cast & Crew") (d?.cast.orEmpty().take(5)+d?.makers.orEmpty()+d?.cast.orEmpty().drop(5)).distinctBy {it.id} else emptyList()
            if(tabs && section=="Cast & Crew" && cast.isEmpty()) item {Text("No credits available",color=C.Muted)}
            if (cast.isNotEmpty()) homeShelf(key = "cast") {
                val castArea = remember { BringIntoViewRequester() }
                var inCast by remember { mutableStateOf(false) }
                var credit by remember { mutableStateOf("") }
                // Reveal names and roles once when the row gains focus.
                SafeEffect(inCast) {
                    if (inCast) {
                        androidx.compose.runtime.withFrameNanos { }
                        castArea.bringIntoView()
                    }
                }
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(castArea)
                    .onFocusChanged { inCast = it.hasFocus }.focusGroup()) {
                    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Cast & Crew", color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (inCast) Text(credit, color = C.Muted, fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp))
                    }
                    GlideRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(8.dp)) {
                        items(cast.distinctBy { it.id + it.role }, key = { it.id + it.role }) { p ->
                            var active by remember { mutableStateOf(false) }
                            Column(Modifier.width(135.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                FocusCard(onClick = { Pages.open(Page.Person(p.id, p.name, p.photo)) },
                                    modifier = Modifier.size(88.dp).border(1.dp,C.Gold.copy(.65f),CircleShape).onFocusChanged { active = it.hasFocus }
                                        .focusProperties { if (!isTv && info?.tags.isNullOrEmpty()) up = first.orDefault() },
                                    onFocus = { credit = listOf(p.name, p.role).filter { it.isNotBlank() }.joinToString("   ·   ") },
                                    shape = CircleShape, travelling = true, scaleOnFocus = 1.04f) {
                                    if (p.photo.isNullOrBlank()) Text(p.name.take(1), color = C.Gold,
                                        fontSize = 30.sp, modifier = Modifier.align(Alignment.Center))
                                    else AsyncImage(model = p.photo, contentDescription = p.name, contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize())
                                }
                                Text(p.name, color = if (active) C.Gold else C.Text, fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 2, minLines = 2, lineHeight = 16.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                                Text(p.role.ifBlank { " " }, color = C.Muted, fontSize = 13.sp, lineHeight = 16.sp,
                                    minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }

            // ---- The rest of the film series (TMDB collection), in release order ----
            d?.collection?.let { (cid, cname) ->
                item(key = "collection") {
                    val parts by produceSafe<List<Discover.Title>>(emptyList(), cid) { value = TmdbApi.collection(cid) }
                    if (parts.size > 1) Column {
                        val have = parts.count { t -> index?.movie(t) != null }
                        Text(cname, color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("${parts.size} films in release order · $have in your library", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))
                        CollectionStrip(parts,index,tmdbId)
                    }
                }
            }

            // ---- More like this ----
            val more = if(!tabs || section=="More Like This") d?.more.orEmpty() else emptyList()
            if(tabs && section=="More Like This" && more.isEmpty()) item { Text("No recommendations available",color=C.Muted) }
            if (more.isNotEmpty()) homeShelf(key = "more") {
                val library = index
                val matches = remember(more,library) {
                    if (library == null) emptyList() else profileShelf(more.distinctBy { it.tmdbId to it.isTv },library,"Library first")
                }
                var active by remember(matches) { mutableStateOf(0) }
                Column {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("More Like This",color=C.Text,fontSize=19.sp,fontWeight=FontWeight.Bold)
                        if (library != null) Text("    ▶  ${matches.count { it.playable }} in library",color=Color(0xff79e5bd),fontSize=13.sp)
                    }
                    if (library == null) Text("Checking library…",color=C.Muted)
                    GlideRow(horizontalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(9.dp)) {
                        itemsIndexed(matches,key={_,item->item.t.tmdbId+item.t.isTv}) { n,item ->
                            val navigation = if (!isTv && cast.isEmpty() && d?.collection == null && info?.tags.isNullOrEmpty())
                                Modifier.focusProperties { up = first.orDefault() } else Modifier
                            LibraryPoster(item,Modifier.size(140.dp,210.dp).then(navigation),onFocus={active=n})
                        }
                    }
                    matches.getOrNull(active)?.let { entry ->
                        Text(listOf(entry.t.title,entry.t.year,if(entry.playable) "In library" else "Outside library")
                            .filter {it.isNotBlank()}.joinToString("   ·   "),Modifier.height(25.dp).padding(start=9.dp),
                            color=C.Text,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    val id = tmdbId
    if (rating && id != null) RateDialog(ratings[Trakt.syncKey(isTv, id)], onPick = { Trakt.rate(isTv, id, it); rating = false }) { rating = false }
}

private fun prettyDate(iso: String): String = try {
    val d = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(iso)
    java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(d!!)
} catch (e: Exception) { iso }

@Composable
internal fun RateDialog(current: Int?, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    SafeEffect(Unit) { delay(200); try { first.requestFocus() } catch (_: Exception) {} }
    TvDialog(onDismiss) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(24.dp)) {
                Text("Your rating (sent to Trakt)", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("10 = loved it · 1 = hated it", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..10).forEach { r ->
                        Chip("$r", r == current, onClick = { onPick(r) },
                            modifier = if (r == (current ?: 7)) Modifier.focusRequester(first) else Modifier)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Person and list pages
// ------------------------------------------------------------------------------------------------

internal fun profileStart(position: Int, count: Int) =
    (position - 1).coerceIn(0, (count - 6).coerceAtLeast(0))

// Put narrative credits ahead of talk shows and news appearances. Popular still
// offers the original TMDB order, and neither list drops any appearances.
internal fun featuredCredits(items: List<Discover.Title>) =
    items.sortedBy { t -> t.isTv && t.genreIds.any { it == "10767" || it == "10763" } }

internal fun profileShelf(items: List<Discover.Title>, index: Discover.Index, order: String): List<Discover.Item> {
    val sorted = when (order) {
        "Library first", "Featured" -> featuredCredits(items)
        "Newest" -> items.sortedByDescending { it.year }
        "Rating" -> items.sortedByDescending { it.score }
        else -> items
    }
    // Resolve once so sorting, the badge and the selected title all agree.
    val matched = sorted.map { t ->
        if (t.isTv) Discover.Item(t, series = index.series(t))
        else Discover.Item(t, movie = index.movie(t))
    }
    return if (order == "Library first") matched.sortedByDescending { it.playable } else matched
}

internal fun profileRating(score: Double?, playable: Boolean): String {
    val value = score?.takeIf { it > 0 && it <= 10 }?.let { "%.1f".format(java.util.Locale.US, it) } ?: return if (playable) "▶" else ""
    return (if (playable) "▶  " else "") + "★ " + value
}

// Long descriptions have inline focus stops so the remote can scroll back
// through the whole plot, even when the action row is below the fold.
internal fun synopsisParts(plot: String): List<String> {
    if (plot.length <= 420) return listOf(plot)
    val parts = mutableListOf<String>()
    var start = 0
    while (plot.length - start > 300) {
        val end = plot.lastIndexOf(' ', start + 300).takeIf { it > start + 150 }?.plus(1) ?: start + 300
        parts.add(plot.substring(start,end))
        start = end
    }
    parts.add(plot.substring(start))
    return parts
}

@Composable
internal fun MovieSynopsis(plot: String, modifier: Modifier) {
    val parts = remember(plot) { synopsisParts(plot) }
    Column(modifier) {
        parts.forEach { part ->
            var focused by remember { mutableStateOf(false) }
            val target = if (parts.size == 1) Modifier else Modifier
                .onFocusChanged { focused = it.isFocused }.focusable()
            Text(part, modifier=target, color=if(focused) C.Gold else C.Text, fontSize=16.sp, lineHeight=1.25.em)
        }
    }
}

@Composable
internal fun libraryScore(movie: Movie? = null, series: Series? = null, known: Double? = null,
                          authoritative: Boolean = false): Double? {
    val key = movie?.let { "movie:" + it.key } ?: series?.let { "series:" + it.accountId + ":" + it.seriesId }
    val fresh = posterScore(known, null)
    if (key == null) return fresh
    val prefs = SidelineApp.prefs
    val cached = prefs.score(key)
    if (fresh != null && (cached == null || authoritative && cached != fresh))
        androidx.compose.runtime.SideEffect { prefs.saveScore(key, fresh) }
    return (if (authoritative) fresh ?: cached else cached ?: fresh)
        ?: posterScore(null, movie?.rating ?: series?.rating)
}

internal fun posterScore(score: Double?, provider: String?): Double? =
    score?.takeIf { it > 0 && it <= 10 } ?: provider?.trim()?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }

@Composable
internal fun PosterRating(score: Double?, playable: Boolean, modifier: Modifier) {
    val label = profileRating(score, playable)
    if (label.isEmpty()) return
    Text(label,
        modifier.padding(6.dp)
            .background(if (playable) Color(0xff006449) else Color(0xec16191f), RoundedCornerShape(5.dp))
            .padding(horizontal=7.dp, vertical=3.dp),
        fontSize=13.sp, fontWeight=FontWeight.Bold, color=Color.White, maxLines=1)
}

@Composable
private fun LibraryPoster(item: Discover.Item, modifier: Modifier,
                          onFocus: () -> Unit, beforeOpen: () -> Unit = {}) {
    val (t,movie,series) = item
    val muted = remember {
        androidx.compose.ui.graphics.ColorFilter.colorMatrix(
            androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(.63f) })
    }
    FocusCard(onClick={ beforeOpen(); Pages.open(Page.Title(t,movie,series)) },
        onMenu={TitleOptions.show(OptTarget(movie=movie,series=series,tmdb=t))},
        modifier=modifier, onFocus=onFocus, travelling=true,scaleOnFocus=1.03f,shape=RoundedCornerShape(8.dp)) {
        if(t.poster!=null) AsyncImage(t.poster,t.title,Modifier.fillMaxSize(),
            contentScale=ContentScale.Crop, colorFilter=if(item.playable) null else muted,
            alpha=if(item.playable) 1f else .87f)
        else Text(t.title,Modifier.align(Alignment.Center).padding(8.dp),color=C.Text,fontSize=14.sp)
        PosterRating(libraryScore(movie, series, t.score),item.playable,Modifier.align(Alignment.BottomEnd))
    }
}

@Composable
private fun PersonPage(p: Page.Person) {
    val index = rememberLibraryIndex()
    val credits by produceSafe(p.credits,p.id) {
        if (value == null) value = TmdbApi.filmography(p.id).also { if (it.isNotEmpty()) p.credits = it }
    }
    val profile by produceSafe(p.profile,p.id) {
        if (value == null) value = TmdbApi.personProfile(p.id).also { p.profile = it }
    }
    var role by remember { mutableStateOf(p.role) }
    var order by remember { mutableStateOf(p.order) }
    var read by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(false) }
    val bio = profile?.biography.orEmpty()
    val first = remember { FocusRequester() }
    val restore = remember { p.returnTo }
    val roles = credits?.keys.orEmpty().toList().ifEmpty { listOf("All") }
    if (choose) PickDialog("Filmography",roles.map {it to it},role,{role=it; p.role=it; choose=false},{choose=false})
    if (sort) PickDialog("Sort",listOf("Library first","Featured","Popular","Newest","Rating").map {it to it},
        order,{order=it; p.order=it; sort=false},{sort=false})
    if (read) SynopsisDialog(p.name,bio) { read=false }
    val titles = remember(credits,role,order,index) {
        if (index == null) emptyList() else profileShelf(credits?.get(role).orEmpty(),index,order)
    }
    val available = remember(titles) { titles.count { it.playable } }
    SafeEffect(Unit) { if (restore == null) { delay(100); first.tryFocus() } }
    SafeEffect(credits,index) {
        if (restore != null && credits != null && index != null && titles.isEmpty()) first.tryFocus()
    }
    val light = remember(credits) { featuredCredits(credits?.get("All").orEmpty()).firstOrNull { it.backdrop != null }?.backdrop }
    Box(Modifier.fillMaxSize().background(C.Bg)) {
        // Only use the film still as a wash. The actual portrait is fitted
        // inside the header and never shares pixels with filters or posters.
        AsyncImage(light,null,Modifier.fillMaxWidth().fillMaxHeight(.5f),contentScale=ContentScale.Crop,alpha=.32f)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(C.Bg,Color.Transparent)))
            .background(Brush.verticalGradient(0f to Color.Transparent,.49f to C.Bg,1f to C.Bg)))
        Column(Modifier.fillMaxSize().padding(horizontal=34.dp,vertical=10.dp)) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(.42f)) {
                Column(Modifier.fillMaxSize()) {
                    Masthead()
                    Text(p.name,Modifier.fillMaxWidth(.69f),fontSize=32.sp,color=C.Text,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    val facts = remember(profile) {
                        Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}""").replace(profile?.facts.orEmpty()) { prettyDate(it.value) }
                    }
                    Text(facts,Modifier.fillMaxWidth(.68f),color=C.Gold,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(bio.replace('\n',' ').ifBlank {if(profile==null) "Loading biography…" else "Biography unavailable"},
                        Modifier.fillMaxWidth(.66f).weight(1f).padding(vertical=7.dp),fontSize=15.sp,lineHeight=19.sp,color=C.Text,maxLines=3,overflow=TextOverflow.Ellipsis)
                    DetailAction(if(bio.isBlank()) "Back" else "Full biography   ›",bio.isNotBlank(),
                        {if(bio.isBlank()) Pages.back() else read=true},Modifier.focusRequester(first))
                }
                Box(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.30f).fillMaxHeight().padding(end=65.dp),
                    contentAlignment=Alignment.Center) {
                    val portrait = profile?.portrait ?: p.photo
                    if (portrait != null) AsyncImage(portrait,p.name,
                        Modifier.fillMaxHeight().aspectRatio(2f/3f).clip(RoundedCornerShape(12.dp))
                            .border(1.dp,C.Gold.copy(.52f),RoundedCornerShape(12.dp)), contentScale=ContentScale.Fit)
                }
            }
            Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Filmography",Modifier.weight(1f),color=C.Text,fontSize=20.sp,fontWeight=FontWeight.Bold)
                if (titles.isNotEmpty()) Text("▶  $available in library", color=Color(0xff79e5bd), fontSize=13.sp)
                DetailAction("$role  ▾",false,{choose=true},compact=true)
                DetailAction("$order  ▾",false,{sort=true},compact=true)
            }
            if(titles.isEmpty()) Text(if(credits==null || index==null) "Loading…" else "No credits available",color=C.Muted)
            else key(role,order) {
                val target = remember { FocusRequester() }
                val start = remember { titles.indexOfFirst { it.t.tmdbId+it.t.isTv == p.returnTo }.coerceAtLeast(0) }
                var active by remember { mutableStateOf(start) }
                SafeEffect(Unit) {
                    if (p.returnTo != null) {
                        p.returnTo=null
                        androidx.compose.runtime.withFrameNanos { }
                        if(!target.tryFocus()) first.tryFocus()
                    }
                }
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val w = (maxWidth - 78.dp) / 6
                    val h = maxHeight - 18.dp
                    GlideRow(Arrangement.spacedBy(12.dp),PaddingValues(9.dp),initialIndex=profileStart(start,titles.size)) {
                        itemsIndexed(titles,key={_,item->item.t.tmdbId+item.t.isTv}) { n,item ->
                            LibraryPoster(item, Modifier.size(w,h).then(if(n==start) Modifier.focusRequester(target) else Modifier),
                                onFocus={ active=n }, beforeOpen={ p.returnTo=item.t.tmdbId+item.t.isTv })
                        }
                    }
                }
                val credit = titles[active.coerceIn(0,titles.lastIndex)]
                val current = credit.t
                Row(Modifier.fillMaxWidth().height(25.dp).padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(listOfNotNull(current.title,current.year.takeIf {it.isNotBlank()},if(current.isTv) "Series" else "Movie",
                        if (credit.playable) "In library" else "Outside library").joinToString("   ·   "),Modifier.weight(1f),
                        color=C.Text,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text("  ${active+1} / ${titles.size}",fontSize=13.sp,color=C.Gold)
                }
            }
        }
    }
}

@Composable
private fun BrowsePage(p: Page.Browse) {
    val index = rememberLibraryIndex()
    val list by produceSafe<List<Discover.Title>?>(null, p) { value = p.load() }
    GridPage(p.title, "Library titles first", list, index)
}

@Composable
private fun GridPage(title: String, subtitle: String, list: List<Discover.Title>?, index: Discover.Index?) {
    val first = remember { FocusRequester() }
    val sorted = remember(list, index) { list?.let { libraryFirst(it, index) } }
    SafeEffect(sorted?.isNotEmpty()) { if (sorted?.isNotEmpty() == true) { delay(250);first.tryFocus() } }
    Column(Modifier.fillMaxSize().padding(start = 64.dp, end = 48.dp, top = 36.dp)) {
        Text(title,color=C.Text,fontSize=32.sp,fontWeight=FontWeight.Bold)
        Text(subtitle,color=C.Muted,fontSize=14.sp)
        Spacer(Modifier.height(16.dp))
        when {
            sorted == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp)); Text("Loading…", color = C.Muted)
            }
            sorted.isEmpty() -> Text(app.sideline.tv.data.Tmdb.lastError.value ?: "Nothing found.", color = C.Muted)
            else -> androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true) { LazyVerticalGrid(
                GridCells.Fixed(6), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 60.dp),
            ) {
                items((sorted).distinctBy { (if (it.isTv) "t" else "m") + it.tmdbId }, key = { (if (it.isTv) "t" else "m") + it.tmdbId }) { t ->
                    TitlePoster(t, index, modifier = if (t === sorted.first()) Modifier.focusRequester(first) else Modifier)
                }
            } }
        }
    }
}

@Composable
private fun ScorePill(source: String, value: String, bg: Color, fg: Color) {
    Row(Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x33FFFFFF)), verticalAlignment = Alignment.CenterVertically) {
        Text(source, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.background(bg).padding(horizontal = 7.dp, vertical = 3.dp))
        Text(value, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
    }
}
