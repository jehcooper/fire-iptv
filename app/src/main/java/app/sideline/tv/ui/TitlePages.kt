package app.sideline.tv.ui

import androidx.compose.foundation.background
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
    data class Person(val id: String, val name: String, val photo: String?) : Page()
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
    val idx by produceSafe(Discover.cachedIndex(movies, series), movies, series) {
        value = withContext(Dispatchers.Default) { Discover.indexFor(movies, series) }
    }
    return idx
}

/** TMDB poster; titles you can play get a red ▶ badge. */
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
        badge = if (inLib) "✓ In library" else t.score?.let { "★ %.1f".format(it) },
        badgeColor = C.Accent, badgeTextColor = if (inLib) Color.White else C.OnAccent,
        meta = listOfNotNull(t.year.takeIf { it.isNotBlank() }, TmdbApi.genreNames(t).firstOrNull()).joinToString(" · "),
    )
}

/** Library titles first (they can be played), then the rest. */
fun libraryFirst(list: List<Discover.Title>, index: Discover.Index?): List<Discover.Title> =
    if (index == null) list else list.sortedBy { t -> if ((if (t.isTv) index.series(t) else index.movie(t)) != null) 0 else 1 }

// ------------------------------------------------------------------------------------------------
// Title page
// ------------------------------------------------------------------------------------------------

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TitlePage(page: Page.Title) {
    val ctx = LocalContext.current
    val prefs = SidelineApp.prefs
    val index = rememberLibraryIndex()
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
    val lookedUp by produceSafe(false, tmdbId) { delay(if (tmdbId == null) 6000 else 12000); value = true }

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
    val nextEp = remember(providerEps, done, traktWatched, tmdbId) {
        providerEps?.sortedWith(compareBy({ if (it.season == 0) 999 else it.season }, { it.number }))?.let { eps ->
            val lastWatched = eps.indexOfLast { epWatched(it) }
            eps.getOrNull(lastWatched + 1) ?: eps.firstOrNull()
        }
    }
    var season by remember(seasonNums) { mutableStateOf(nextEp?.season ?: seasonNums.firstOrNull { it > 0 } ?: seasonNums.firstOrNull() ?: 1) }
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
    var actionsFocused by remember { mutableStateOf(false) }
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
    // The buttons may already be on screen while the poster is off screen.
    // Wait for default focus relocation, then align the complete header.
    SafeEffect(actionsFocused) {
        if (actionsFocused) {
            androidx.compose.runtime.withFrameNanos { }
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0)
                listState.animateScrollToItem(0, 0)
        }
    }
    fullPlot?.let { plot -> SynopsisDialog(title, plot) { fullPlot = null } }

    Box(Modifier.fillMaxSize()) {
        if (backdrop != null) {
            AsyncImage(model = backdrop, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg.copy(alpha = 0.96f), 0.47f to C.Bg.copy(alpha = 0.69f), 1f to C.Bg.copy(alpha = 0.15f))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.43f to C.Bg.copy(alpha = 0.36f), .76f to C.Bg.copy(alpha=.97f), 1f to C.Bg)))
        }
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ---- Header ----
            item(key = "brand") { Masthead() }
            item(key = "head") {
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
                            (d?.score ?: page.t?.score)?.let { "★ %.1f".format(it) },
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
                        val overview = d?.overview?.takeIf { it.isNotBlank() } ?: page.t?.overview?.takeIf { it.isNotBlank() } ?: libSeries?.plot
                        var clipped by remember(overview) { mutableStateOf(false) }
                        when {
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
                            Text("Not in your IPTV library — you can still watch the trailer and explore.", color = C.Gold, fontSize = 14.sp,
                                modifier = Modifier.padding(top = 10.dp))
                        }

                        // ---- Buttons ----
                        Spacer(Modifier.height(6.dp))
                        val trailers = d?.trailers.orEmpty()
                        val id = tmdbId
                        val firstKind = when {
                            libMovie != null || (libSeries != null && nextEp != null) -> "play"
                            trailers.isNotEmpty() -> "trailer"
                            id != null -> "watch"
                            else -> "back"
                        }
                        SafeEffect(firstKind) {
                            if (initialFocus) {
                                if (firstKind == "back") delay(200)
                                androidx.compose.runtime.withFrameNanos { }
                                if (first.tryFocus() && firstKind != "back") initialFocus = false
                            }
                        }
                        fun fm(kind: String) = if (kind == firstKind) Modifier.focusRequester(first) else Modifier
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                            // Coming back up to the buttons scrolls right to the top, so the title, year and runtime show again.
                            modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp)
                                .onFocusChanged { actionsFocused = it.hasFocus }.focusGroup(),
                        ) {
                            if (libMovie != null) {
                                val resumeAt = Play.resumePosition(ctx, Play.movieKey(libMovie))
                                if (resumeAt > 60_000) {
                                    DetailAction("▶  Resume ${fmtTime(resumeAt)}", true, onClick = { Play.movie(ctx, libMovie) }, modifier = fm("play"))
                                    if(extras) DetailAction("⟲  Start over", false, onClick = { Play.movie(ctx, libMovie, fromStart = true) })
                                } else DetailAction("▶  Play", true, onClick = { Play.movie(ctx, libMovie, fromStart = true) }, modifier = fm("play"))
                            }
                            if (libSeries != null && nextEp != null) {
                                val e = nextEp
                                val resumeAt = Play.resumePosition(ctx, Play.episodeKey(e))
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
                            if (clipped && overview != null && info==null) DetailAction("Read more", false, { fullPlot = overview })
                            if (firstKind == "back") DetailAction("Back", false, onClick = { Pages.back() }, modifier = fm("back"))
                        }
                        if (traktHint.isNotBlank()) Text(traktHint, color = C.Gold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (!isTv && poster != null) AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 150.dp, height = 225.dp).clip(RoundedCornerShape(14.dp)))
                }
            }

            if(!isTv && !info?.tags.isNullOrEmpty()) item(key="keywords") {TagRow(info?.tags.orEmpty())}
            if(isTv && seasonNums.isNotEmpty()) item(key="tabs") {
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf("Episodes","Cast & Crew","More Like This").forEach { tab ->
                        DetailAction(tab,section==tab,{section=tab},compact=true)
                    }
                }
            }
            val tabs=isTv && seasonNums.isNotEmpty()
            // ---- Seasons & episodes (TMDB names, pictures and descriptions; ▶ where your provider has it) ----
            if (tabs && section=="Episodes") {
                item(key = "seasons") {
                    GlideRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                        items(seasonNums) { n ->
                            val name = d?.seasons?.firstOrNull { it.number == n }?.name?.takeIf { it.isNotBlank() } ?: if (n == 0) "Specials" else "Season $n"
                            DetailAction(name, n == season, onClick = { season = n }, compact = true)
                        }
                    }
                }
                val provider = providerEps.orEmpty().filter { it.season == season }
                val te = tmdbEps
                val numbers = ((te?.map { it.number }.orEmpty()) + provider.map { it.number }).distinct().sorted()
                if (te == null && providerEps == null) item(key = "eps-wait") { Text("Loading episodes…", color = C.Muted) }
                if(numbers.isNotEmpty()) homeShelf("episodes-$season") {
                    GlideRow(Arrangement.spacedBy(12.dp),PaddingValues(10.dp)) {
                        items(numbers,key={it}) { n ->
                            val ep=te?.firstOrNull {it.number==n}
                            val pe=provider.firstOrNull {it.number==n}
                            EpisodeTile(n,ep,pe,libSeries,pe?.let {epWatched(it)} ?: ("$season:$n" in traktWatched[tmdbId].orEmpty())) {
                                fullPlot=listOfNotNull(ep?.name ?: pe?.title,ep?.overview ?: pe?.plot,if(pe==null) "Outside your library" else null).joinToString("\n\n")
                            }
                        }
                    }
                } else if(te!=null && providerEps!=null) item {Text("No episodes available",color=C.Muted)}
            }

            // ---- Cast ----
            val cast = if(!tabs || section=="Cast & Crew") (d?.cast.orEmpty().take(5)+d?.makers.orEmpty()+d?.cast.orEmpty().drop(5)).distinctBy {it.id} else emptyList()
            if(tabs && section=="Cast & Crew" && cast.isEmpty()) item {Text("No credits available",color=C.Muted)}
            if (cast.isNotEmpty()) item(key = "cast") {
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
                            Column(Modifier.width(129.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                FocusCard(onClick = { Pages.open(Page.Person(p.id, p.name, p.photo)) },
                                    modifier = Modifier.size(96.dp).onFocusChanged { active = it.hasFocus }
                                        .focusProperties { if (!isTv && info?.tags.isNullOrEmpty()) up = first.orDefault() },
                                    onFocus = { credit = listOf(p.name, p.role).filter { it.isNotBlank() }.joinToString("   ·   ") },
                                    shape = CircleShape, travelling = true, scaleOnFocus = 1.04f) {
                                    if (p.photo.isNullOrBlank()) Text(p.name.take(1), color = C.Gold,
                                        fontSize = 30.sp, modifier = Modifier.align(Alignment.Center))
                                    else AsyncImage(model = p.photo, contentDescription = p.name, contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize())
                                }
                                Text(p.name, color = if (active) C.Gold else C.Text, fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 2, minLines = 2, lineHeight = 17.sp,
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
            if (more.isNotEmpty()) item(key = "more") {
                Column {
                    Text("More like this", color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                    GlideRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                        // ▲ from here goes straight up to the buttons (and the page scrolls to the top).
                        items((libraryFirst(more, index)).distinctBy { it.tmdbId }, key = { it.tmdbId }) { t ->
                            TitlePoster(t, index, modifier = if (!isTv && cast.isEmpty() && d?.collection == null) Modifier.focusProperties { up = first.orDefault() } else Modifier)
                        }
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

@Composable
private fun PersonPage(p: Page.Person) {
    val index = rememberLibraryIndex()
    val credits by produceSafe<Map<String,List<Discover.Title>>?>(null,p.id) {value=TmdbApi.filmography(p.id)}
    val profile by produceSafe<TmdbApi.Profile?>(null,p.id) {value=TmdbApi.personProfile(p.id)}
    var role by remember {mutableStateOf("All")}
    var order by remember {mutableStateOf("Popular")}
    var read by remember {mutableStateOf(false)}
    var choose by remember {mutableStateOf(false)}
    var sort by remember {mutableStateOf(false)}
    val bio=profile?.biography.orEmpty()
    val first=remember {FocusRequester()}
    SafeEffect(Unit) {delay(130);first.tryFocus()}
    val roles=credits?.keys.orEmpty().toList().ifEmpty {listOf("All")}
    if(choose) PickDialog("Filmography",roles.map {it to it},role,{role=it;choose=false},{choose=false})
    if(sort) PickDialog("Sort",listOf("Popular","Newest","Rating","Library first").map {it to it},order,{order=it;sort=false},{sort=false})
    if(read) SynopsisDialog(p.name,bio) {read=false}
    val titles=remember(credits,role,order,index) {
        val items=credits?.get(role).orEmpty()
        when(order) {
            "Newest" -> items.sortedByDescending {it.year}
            "Rating" -> items.sortedByDescending {it.score}
            "Library first" -> libraryFirst(items,index)
            else -> items
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xff08090d))) {
        AsyncImage(profile?.portrait ?: p.photo,null,Modifier.align(Alignment.TopEnd).size(390.dp,330.dp),
            contentScale=ContentScale.Crop,alignment=Alignment.TopCenter)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(.52f to C.Bg,.81f to Color.Transparent))
            .background(Brush.verticalGradient(.25f to Color.Transparent,.58f to C.Bg)))
        Column(Modifier.fillMaxSize().padding(start=36.dp,end=36.dp,top=12.dp)) {
            Masthead()
            Text(p.name,Modifier.fillMaxWidth(.69f),fontSize=33.sp,color=C.Text,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(profile?.facts.orEmpty(),Modifier.fillMaxWidth(.68f),color=C.Gold,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(bio.replace('\n',' ').ifBlank {if(profile==null) "Loading biography…" else "Biography unavailable"},
                Modifier.fillMaxWidth(.64f).height(76.dp).padding(vertical=8.dp),fontSize=15.sp,lineHeight=19.sp,color=C.Text,maxLines=3,overflow=TextOverflow.Ellipsis)
            DetailAction(if(bio.isBlank()) "Back" else "Full biography   ›",false,{if(bio.isBlank()) Pages.back() else read=true},Modifier.focusRequester(first))
            Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                SectionTitle("Filmography",Modifier.weight(1f))
                DetailAction("$role  ▾",false,{choose=true},compact=true)
                DetailAction("$order  ▾",false,{sort=true},compact=true)
            }
            if(titles.isEmpty()) Text(if(credits==null) "Loading…" else "No credits available",color=C.Muted)
            else androidx.compose.runtime.CompositionLocalProvider(LocalPosterFill provides true) {
                key(role,order) {
                    LazyVerticalGrid(GridCells.Fixed(6),horizontalArrangement=Arrangement.spacedBy(12.dp),
                        contentPadding=PaddingValues(8.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(titles,key={it.tmdbId+it.isTv}) { t -> TitlePoster(t,index) }
                    }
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
