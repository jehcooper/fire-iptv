package app.sideline.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Discover
import app.sideline.tv.data.Movie
import app.sideline.tv.data.MovieInfoService
import app.sideline.tv.data.Tmdb
import app.sideline.tv.data.TmdbApi
import app.sideline.tv.player.Play
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

internal data class Feature(val movie: Movie, val info: Discover.Title?) {
    val title = info?.title ?: MovieInfoService.cleanTitle(movie.name).first
    val image = info?.backdrop ?: movie.poster
    @Composable fun caption() = listOfNotNull(
        info?.year?.ifBlank { null } ?: movie.year?.toString(),
        info?.let { TmdbApi.genreNames(it).take(2).joinToString(", ").ifBlank { null } },
        libraryScore(movie, known = info?.score)?.takeIf { it in 0.1..10.0 }?.let { "★ %.1f".format(it) },
        if (Regex("\\b(4K|UHD)\\b", RegexOption.IGNORE_CASE).containsMatchIn(movie.name)) "4K" else null
    ).joinToString("  ·  ")
}

internal fun featuredMovies(raw: List<Pair<String, List<Discover.Title>>>, index: Discover.Index?, local: List<Movie>): List<Feature> {
    val matched = raw.asSequence().flatMap { it.second.asSequence() }
        .filter { !it.isTv && it.backdrop != null }
        .mapNotNull { t -> index?.movie(t)?.let { Feature(it, t) } }
    return (matched + local.asSequence().map { Feature(it, null) })
        .distinctBy { it.movie.key }.distinctBy { it.title.lowercase() }.take(8).toList()
}

@Composable
internal fun CinemaFeature(local: List<Movie>, atTop: Boolean, playTarget: FocusRequester, customize: () -> Unit) {
    val raw by Discover.raw.collectAsState()
    val index = if (Tmdb.configured && raw.isNotEmpty()) rememberLibraryIndex() else null
    SafeEffect(Unit) {
        if (Tmdb.configured) { Discover.load(); TmdbApi.genres() }
    }
    val picks = remember(raw, index, local) { featuredMovies(raw, index, local) }
    if (picks.isEmpty()) return
    val ctx = LocalContext.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val current = picks.indexOfFirst { it.movie.key == selected }.coerceAtLeast(0)
    val pick = picks[current]
    val progress by SidelineApp.progress.entries.collectAsState()
    val resume = progress.firstOrNull { it.key == Play.movieKey(pick.movie) }
    var gallery by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    var interaction by remember { mutableStateOf(0) }
    val lastOpened by AppOpens.count
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    val paused = state != androidx.lifecycle.Lifecycle.State.RESUMED || !atTop || gallery || browsing || Pages.stack.isNotEmpty()
    SafeEffect(paused, picks, current, interaction, lastOpened) {
        if (!paused && picks.size > 1) {
            delay(20_000)
            if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED && !paused) selected = picks[(current + 1) % picks.size].movie.key
        }
    }
    val backdrop = LocalBackdrop.current
    DisposableEffect(backdrop, pick.image, atTop) {
        backdrop.value = if (atTop) pick.image else null
        onDispose { backdrop.value = null }
    }
    fun advance(delta: Int) {
        selected = picks[(current + delta + picks.size) % picks.size].movie.key
    }
    Column(Modifier.fillMaxWidth().height(272.dp).padding(start = 5.dp, top = 12.dp, bottom = 12.dp)
        .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) interaction++
            if (it.key == Key.Menu) {
                if (it.type == KeyEventType.KeyUp) customize()
                true
            } else false },
        verticalArrangement = Arrangement.Center) {
        Text("FEATURED FILM", color = C.Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 2.3.sp)
        Column(Modifier.arrive(pick.movie.key, 6f, 200)) {
        // Leave the title slot unchanged while the logo loads or falls back.
        key(pick.movie.key) {
            val id = pick.info?.tmdbId
            val logo by produceSafe<String?>(null,id,atTop) {
                if (id != null && atTop && value == null) {
                    delay(650)
                    value = TmdbApi.featureLogo(id)
                }
            }
            var loaded by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth(.56f).height(78.dp).padding(vertical=4.dp),contentAlignment=Alignment.CenterStart) {
                if (!loaded) Text(pick.title, fontWeight=FontWeight.Bold,
                    fontSize=if(pick.title.length>21) 27.sp else 32.sp, lineHeight=34.sp,
                    color=C.Text,maxLines=2,overflow=TextOverflow.Ellipsis)
                if (logo!=null) AsyncImage(model=logo,contentDescription=pick.title,modifier=Modifier.fillMaxSize(),
                    alignment=Alignment.CenterStart,contentScale=ContentScale.Fit,onSuccess={loaded=true},onError={loaded=false})
            }
        }
        Text(pick.caption(), color = C.Text, fontSize = 14.sp, maxLines = 1)
        val plot = pick.info?.overview.orEmpty()
        if (plot.isNotBlank()) Text(plot, color = C.Text, fontSize = 14.sp, lineHeight = 19.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp).fillMaxWidth(.54f))
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CinemaButton(if (resume == null) "▶   Play" else "▶   Resume", Modifier.focusRequester(playTarget), true) {
                if (resume == null) Play.movie(ctx, pick.movie) else Play.resume(ctx, resume)
            }
            CinemaButton("ⓘ   Details") { Pages.open(Page.Title(pick.info, pick.movie)) }
            if (picks.size > 1) CinemaButton("‹    ${current+1} of ${picks.size}    ›",
                Modifier.onFocusChanged { browsing = it.hasFocus }.onPreviewKeyEvent { e ->
                    when (e.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (e.type == KeyEventType.KeyDown) advance(if (e.key == Key.DirectionRight) 1 else -1)
                            true
                        }
                        Key.Back -> { if (e.type == KeyEventType.KeyUp) playTarget.tryFocus(); true }
                        else -> false
                    }
                }) { gallery = true }
            if (browsing) Text("OK  Gallery   ·   Back  Play", color = C.Text, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
        }
    }
    androidx.activity.compose.BackHandler(browsing && !gallery) { playTarget.tryFocus() }
    if (gallery) FeatureGallery(picks, current, { gallery = false }) {
        selected = it.movie.key
        gallery = false
        playTarget.tryFocus()
    }
}

@Composable
private fun CinemaButton(label: String, modifier: Modifier = Modifier, primary: Boolean = false, action: () -> Unit) {
    FocusCard(action, modifier, shape = RoundedCornerShape(6.dp), scaleOnFocus = 1.04f) { focused ->
        val bg = if (primary && Themes.current.value.id == "cinema")
            Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(C.Gold, C.Text, .48f), C.Gold))
            else if (primary) Brush.verticalGradient(listOf(C.Accent, C.Accent))
            else Brush.verticalGradient(listOf(C.Surface2, C.Surface))
        Box(Modifier.size(118.dp, 43.dp).padding(if (focused) 4.dp else 0.dp).background(bg, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
            Text(label, color = if (primary) C.OnAccent else C.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun FeatureGallery(picks: List<Feature>, current: Int, close: () -> Unit, choose: (Feature) -> Unit) {
    val target = remember { FocusRequester() }
    var position by remember { mutableStateOf(current) }
    TvDialog(close) {
        Column(Modifier.fillMaxSize().background(C.Bg.copy(alpha = .95f)).padding(horizontal = 30.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Featured Movies", color = C.Text, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${position+1} of ${picks.size}", color = C.Gold, fontSize = 16.sp)
            }
            picks.chunked(4).forEachIndexed { row, entries ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    entries.forEachIndexed { col, item ->
                        val i = row * 4 + col
                        Column(Modifier.weight(1f)) {
                            FocusCard({ choose(item) }, onFocus = { position = i }, shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f/9f)
                                    .then(if (i == current) Modifier.focusRequester(target) else Modifier)) { focused ->
                                AsyncImage(item.image, item.title, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().padding(if (focused) 3.dp else 0.dp))
                            }
                            Text(item.title, color = if (i == position) C.Gold else C.Text, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.caption(), color = C.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat(4 - entries.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text("OK   Select movie       Back   Return", color = C.Muted, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        SafeEffect(Unit) { withFrameNanos { }; target.tryFocus() }
    }
}

// Keep the provider order for ties, with bounded scratch space on Fire TV.
internal fun latestReleases(movies: List<Movie>): List<Movie> {
    val order = compareByDescending<Movie> { it.year }.thenByDescending { it.added }
    val best = ArrayList<Movie>(31)
    for (movie in movies) {
        if (movie.year == null || (best.size == 30 && order.compare(movie, best.last()) >= 0)) continue
        val i = best.indexOfFirst { order.compare(movie, it) < 0 }
        best.add(if (i < 0) best.size else i, movie)
        if (best.size > 30) best.removeAt(30)
    }
    return best.ifEmpty { movies.takeLast(30).reversed() }
}
