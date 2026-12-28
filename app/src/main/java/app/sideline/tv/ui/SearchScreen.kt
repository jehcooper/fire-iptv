package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.data.Discover
import app.sideline.tv.data.Tmdb
import app.sideline.tv.data.TmdbApi
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

private suspend fun <T> timedSearch(stage: String, block: suspend () -> T): T {
    val start = System.nanoTime()
    try { return block() } finally {
        if (app.sideline.tv.BuildConfig.EMPIRE_BETA)
            android.util.Log.d("EmpireSearch", stage + " ms=" + (System.nanoTime() - start) / 1_000_000)
    }
}

/**
 * Search everything: your library and all of TMDB — titles, actors and crew, keywords and genres.
 * Titles you can play come first and carry a red ▶.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen() {
    var query by rememberSaveable { mutableStateOf("") }
    var typing by rememberSaveable { mutableStateOf(false) }
    val index = rememberLibraryIndex()
    val genres by produceSafe<List<TmdbApi.Genre>>(emptyList()) { if (Tmdb.configured) value = TmdbApi.genres() }
    val session = remember(query) { SearchSession(query.trim()) }
    val q = session.query
    val r = session.results
    val navigation = remember(session) { SearchFocus() }
    val first = r.order.firstOrNull()
    var credits by remember(session) { mutableStateOf(emptyList<Discover.Title>()) }
    val latestIndex by androidx.compose.runtime.rememberUpdatedState(index)
    val updating by app.sideline.tv.SidelineApp.repo.loading.collectAsState()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    SafeEffect(session, first) {
        if (first == "lib" && !navigation.inResults) list.scrollToItem(0)
    }
    SafeEffect(session, index, updating) {
        if (q.length < 2 || index == null) return@SafeEffect
        session.library(timedSearch("library") {
            withContext(Dispatchers.Default) { index.matches(Discover.norm(q)) }
        }, done = !updating)
    }
    SafeEffect(session, genres) {
        if (q.length >= 2) session.update { it.copy(genres = genres.filter { g -> g.name.contains(q, true) }) }
    }
    SafeEffect(session) {
        if (q.length < 2) return@SafeEffect
        if (Tmdb.configured) coroutineScope {
            launch {
                val tags = timedSearch("keywords") { TmdbApi.keywords(q) }
                session.update { it.copy(keywords = tags) }
            }
            launch {
                try {
                    val (titles, people) = timedSearch("titles and people") { TmdbApi.search(q) }
                    val sorted = libraryFirst(titles, latestIndex)
                    session.update { it.copy(titles = sorted, people = people) }
                    val n = Discover.norm(q)
                    val person = people.firstOrNull { Discover.norm(it.name) == n }
                        ?: people.firstOrNull()?.takeIf { titles.none { t -> Discover.norm(t.title) == n } }
                    if (person != null) credits = timedSearch("credits") { TmdbApi.personCredits(person.id) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                  catch (e: Exception) { session.failure(Tmdb.lastError.value ?: e.message ?: "Couldn’t load TMDB results.") }
            }
        }
        session.update { it.copy(remoteDone = true) }
    }
    SafeEffect(session, index, r.localDone, r.titles, credits) {
        if (!r.localDone || index == null || (r.titles.isEmpty() && credits.isEmpty())) return@SafeEffect
        val extra = withContext(Dispatchers.Default) {
            (r.titles + credits).mapNotNull { t -> if (t.isTv) index.series(t) else index.movie(t) }
        }
        session.library(extra)
    }

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 40.dp)) {
        Text("Search", color = C.Text, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text("Titles, actors, directors, genres or keywords (e.g. \"heist\", \"Pedro Pascal\", \"Comedy\")", color = C.Muted, fontSize = 14.sp,
            modifier = Modifier.padding(bottom = 10.dp))
        SearchButton(query, "OK to type…", onClick = { typing = true },
            modifier = Modifier.focusProperties { down = navigation.down() })
        Spacer(Modifier.size(12.dp))

        androidx.compose.runtime.key(session) {
        if (q.length >= 2 && !r.localDone) Text("Checking your library…", color = C.Muted, fontSize = 14.sp)
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 80.dp)) {
            if (query.trim().length < 2) {
                if (!Tmdb.configured) item { Text("Add a TMDB key in Settings to search actors, genres and everything that isn't in your library.", color = C.Muted) }
                else if (genres.isEmpty()) item { Text(Tmdb.lastError.value ?: "Loading genres…", color = C.Muted) }
                else {
                    listOf(false to "Movie genres", true to "Series genres").forEach { (tv, label) ->
                        item(key = label) {
                            Column {
                                Text(label, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    genres.filter { it.isTv == tv }.forEachIndexed { i, g ->
                                        GenreChip(g, navigation.card(i == 0 && (!tv || genres.none { !it.isTv })))
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (r.order.isEmpty() && r.error == null && (!r.localDone || !r.remoteDone)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp)); Text("Searching…", color = C.Muted)
                    }
                }
            } else {
                for (part in r.order) {
                if (part == "lib") homeShelf(key = "lib") {
                    Section("In your library (${r.lib.size})") {
                        GlideRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                            items((r.lib).distinctBy { x ->
                                when (x) { is app.sideline.tv.data.Movie -> "m" + x.key; is app.sideline.tv.data.Series -> "s${x.accountId}:${x.seriesId}"; else -> x.hashCode() }
                            }, key = { x ->
                                when (x) { is app.sideline.tv.data.Movie -> "m" + x.key; is app.sideline.tv.data.Series -> "s${x.accountId}:${x.seriesId}"; else -> x.hashCode() }
                            }) { x ->
                                val nav = navigation.card(first == "lib" && x == r.lib.first())
                                when (x) {
                                    is app.sideline.tv.data.Movie -> PosterCard(x.name, x.poster, modifier = nav, onClick = { Pages.movie(x) }, kind = "movie", onMenu = { TitleOptions.show(OptTarget(movie = x)) },
                                        playable = true, score = libraryScore(x))
                                    is app.sideline.tv.data.Series -> PosterCard(x.name, x.cover, modifier = nav, onClick = { Pages.series(x) }, kind = "series", onMenu = { TitleOptions.show(OptTarget(series = x)) },
                                        badge = "▶ Series", badgeColor = C.Live, badgeTextColor = androidx.compose.ui.graphics.Color.White)
                                }
                            }
                        }
                    }
                }
                if (part == "tags") item(key = "tags") {
                    Section("Genres & keywords") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!r.keywordsFirst) r.genres.forEach { g -> GenreChip(g, navigation.card(first == "tags" && !r.keywordsFirst && g == r.genres.first())) }
                            r.keywords.forEach { k ->
                                Chip("# ${k.name}", false, modifier = navigation.card(first == "tags" && (r.keywordsFirst || r.genres.isEmpty()) && k == r.keywords.first()), compact = true, onClick = {
                                    Pages.open(Page.Tags(listOf(k)))
                                })
                            }
                            if (r.keywordsFirst) r.genres.forEach { g -> GenreChip(g, navigation.card(first == "tags" && !r.keywordsFirst && g == r.genres.first())) }
                        }
                    }
                }
                if (part == "titles") homeShelf(key = "titles") {
                    Section("Movies & series") {
                        GlideRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                            items(r.titles.distinctBy { (if (it.isTv) "t" else "m") + it.tmdbId }, key = { (if (it.isTv) "t" else "m") + it.tmdbId }) { t -> TitlePoster(t, index, navigation.card(first == "titles" && t == r.titles.first())) }
                        }
                    }
                }
                if (part == "people") item(key = "people") {
                    Section("People") {
                        TvRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 12.dp)) {
                            items((r.people).distinctBy { it.id }, key = { it.id }) { p ->
                                FocusCard(onClick = { Pages.open(Page.Person(p.id, p.name, p.photo)) }, modifier = navigation.card(first == "people" && p == r.people.first()).width(150.dp)) { _ ->
                                    Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        AsyncImage(model = p.photo, contentDescription = null, contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(96.dp).clip(CircleShape).background(C.Surface2))
                                        Text(p.name, color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                        Text(listOf(p.dept, p.knownFor).filter { it.isNotBlank() }.joinToString(" · "), color = C.Muted, fontSize = 12.sp,
                                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                }
                if (r.error != null) item(key = "error") { Text(r.error, color = C.Gold, fontSize = 14.sp) }
                if (r.localDone && r.remoteDone && r.lib.isEmpty() && r.titles.isEmpty() && r.people.isEmpty() && r.keywords.isEmpty() && r.genres.isEmpty() && r.error == null)
                    item { Text("Nothing found for “$query”.", color = C.Muted) }
            }
        }
        }
    }

    if (typing) SearchDialog(query, "Search titles, people, genres", onSearch = { query = it; typing = false }, onDismiss = { typing = false })
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        content()
    }
}

@Composable
private fun GenreChip(g: TmdbApi.Genre, modifier: Modifier) {
    Chip(g.name, false, modifier = modifier, compact = true, onClick = {
        Pages.open(Page.Browse("${g.name} ${if (g.isTv) "series" else "movies"}") { TmdbApi.discover(g.isTv, genreId = g.id, pages = 3) })
    })
}

internal class SearchFocus {
    private var active: FocusRequester? = null
    val inResults get() = active != null
    private var first: FocusRequester? = null
    private var previous: FocusRequester? = null

    fun down(): FocusRequester {
        val last = previous?.orDefault()
        return if (last != null && last !== FocusRequester.Default) last else first?.orDefault() ?: FocusRequester.Default
    }

    @Composable
    fun card(leading: Boolean): Modifier {
        val request = remember(this) { FocusRequester() }
        androidx.compose.runtime.DisposableEffect(request, leading) {
            if (leading) first = request
            onDispose { if (first === request) first = null }
        }
        return Modifier.focusRequester(request).onFocusChanged { if (it.hasFocus) { previous = request; active = request } else if (active === request) active = null }
    }
}
