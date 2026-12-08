package app.sideline.tv.data

import app.sideline.tv.SidelineApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.max

/**
 * Personal recommendations for the current profile, only from titles in your library.
 *
 * 1. Taste: what this person watched and rated (Trakt, plus Continue watching / finished titles in Empire TV).
 *    High ratings count most, recent watches more than old ones, low ratings (≤4) count against similar titles.
 * 2. Candidates: TMDB's "recommended" and "similar" lists for those titles, plus Trakt's own picks for you.
 * 3. Score: how many of your titles point to it (weighted as above), how well its genres fit your taste,
 *    and its overall rating. Anything you've already watched is left out.
 * Rows: "Top picks for <name>", "Because you watched …", "Because you rated … 9/10".
 */
object ForYou {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.sideline.tv.data.CrashLog.handler)
    private val _rows = MutableStateFlow<List<Pair<String, List<Discover.Title>>>>(emptyList())
    /** Rows (movies and series mixed; each title says which it is), best first. */
    val rows: StateFlow<List<Pair<String, List<Discover.Title>>>> = _rows
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status
    @Volatile private var builtAt = 0L
    @Volatile private var building = false

    private class Seed(val id: String, val isTv: Boolean, val weight: Double, val rating: Int?, val watchedAt: Long)

    fun load(force: Boolean = false) {
        if (!Tmdb.configured || building) return
        if (!force && _rows.value.isNotEmpty() && System.currentTimeMillis() - builtAt < 6 * 3600_000L) return
        building = true
        scope.launch {
            try { build() } catch (_: Exception) {} finally { building = false }
        }
    }

    private suspend fun seeds(): List<Seed> {
        Trakt.ensureLoaded()
        val now = System.currentTimeMillis()
        fun recency(t: Long) = if (t <= 0) 0.5 else exp(-(now - t) / (120.0 * 24 * 3600_000))   // fades over ~4 months
        val out = HashMap<String, Seed>()
        fun put(s: Seed) {
            val k = (if (s.isTv) "tv:" else "m:") + s.id
            val cur = out[k]
            if (cur == null || kotlin.math.abs(s.weight) > kotlin.math.abs(cur.weight)) out[k] = s
        }
        val ratings = Trakt.ratings.value
        // Trakt ratings: 10 → +2.25, 8 → +1.25, 6 → +0.25, 5 → −0.25, 3 → −1.25.
        for ((k, r) in ratings) {
            val tv = k.startsWith("show:")
            put(Seed(k.substringAfter(':'), tv, (r - 5.5) / 2.0, r, 0))
        }
        for ((id, t) in Trakt.movieTimes) if (ratings["movie:$id"] == null) put(Seed(id, false, 0.4 + 0.8 * recency(t), null, t))
        for (s in Trakt.shows.value) if (ratings["show:${s.tmdb}"] == null) {
            val depth = minOf(1.0, s.eps.size / 8.0)          // a show you stuck with counts more
            put(Seed(s.tmdb, true, 0.3 + 0.6 * depth + 0.6 * recency(s.lastWatched), null, s.lastWatched))
        }
        // Watched in Empire TV (works without Trakt too).
        val prefs = SidelineApp.prefs
        for (e in SidelineApp.progress.entries.value.take(30)) {
            val lib = if (e.kind == "episode") "series:${e.accountId}:${e.seriesId}" else e.key
            val id = prefs.tmdbIds.value[lib] ?: continue
            put(Seed(id, e.kind == "episode", 0.5 + 0.7 * recency(e.updated), null, e.updated))
        }
        for (k in prefs.watchedSeries.value.take(20)) {
            val id = prefs.tmdbIds.value["series:$k"] ?: continue
            put(Seed(id, true, 0.6, null, 0))
        }
        return out.values.toList()
    }

    private suspend fun build() {
        val movies = SidelineApp.repo.movies.value; val series = SidelineApp.repo.series.value
        if (movies.isEmpty() && series.isEmpty()) return
        _status.value = "Working out what you'd like…"
        val all = seeds()
        if (all.isEmpty()) { _rows.value = emptyList(); _status.value = "Watch or rate a few titles to get personal picks."; builtAt = System.currentTimeMillis(); return }
        val index = withContext(Dispatchers.Default) { Discover.indexFor(movies, series) }
        val watched = HashSet<String>().apply {
            Trakt.watchedMovies.value.forEach { add("m:$it") }
            Trakt.watchedEps.value.forEach { (id, eps) -> if (eps.size >= 3) add("tv:$id") }
            all.forEach { add((if (it.isTv) "tv:" else "m:") + it.id) }
        }
        fun key(t: Discover.Title) = (if (t.isTv) "tv:" else "m:") + t.tmdbId

        // Genre taste from the seeds themselves.
        val gate = Semaphore(6)
        val positive = all.filter { it.weight > 0 }.sortedByDescending { it.weight }.take(24)
        val negative = all.filter { it.weight < 0 }.sortedBy { it.weight }.take(6)
        val seedTitles = coroutineScope {
            (positive + negative).map { s -> async { s to Discover.titleById(s.id, s.isTv) } }.awaitAll()
        }.toMap()
        val genre = HashMap<String, Double>()
        seedTitles.forEach { (s, t) -> t?.genreIds?.forEach { g -> genre[g] = (genre[g] ?: 0.0) + s.weight } }
        val gMax = genre.values.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0 } ?: 1.0

        // Candidates: recommended + similar for each seed.
        class Cand(val t: Discover.Title) { var score = 0.0; val because = HashMap<Seed, Double>() }
        val cands = HashMap<String, Cand>()
        val lists = coroutineScope {
            (positive + negative).flatMap { s ->
                listOf("recommendations" to 1.0, "similar" to 0.6).map { (kind, w) ->
                    async {
                        gate.withPermit {
                            val path = (if (s.isTv) "tv/" else "movie/") + s.id + "/" + kind
                            val l = try { Discover.parseResults(Tmdb.get(path).obj(), s.isTv) } catch (e: Exception) { emptyList() }
                            Triple(s, w, l)
                        }
                    }
                }
            }.awaitAll()
        }
        for ((s, w, l) in lists) l.forEachIndexed { i, t ->
            val c = cands.getOrPut(key(t)) { Cand(t) }
            val v = s.weight * w * (1.0 - i * 0.02)               // earlier in TMDB's list = closer match
            c.score += v
            if (v > 0) c.because[s] = (c.because[s] ?: 0.0) + v
        }
        // Trakt's own picks (they also learn from other Trakt users).
        for (tv in listOf(false, true)) {
            Trakt.recommendations(tv).forEachIndexed { i, t ->
                val c = cands.getOrPut(key(t)) { Cand(Discover.titleById(t.tmdbId, t.isTv) ?: t) }
                c.score += 0.9 * (1.0 - i * 0.01)
            }
        }
        // Genre fit + overall quality; drop watched and anything not in your library.
        val playable = cands.values.filter { key(it.t) !in watched }.mapNotNull { c ->
            val inLib = if (c.t.isTv) index.series(c.t) != null else index.movie(c.t) != null
            if (!inLib) return@mapNotNull null
            val fit = c.t.genreIds.sumOf { (genre[it] ?: 0.0) / gMax } / max(1, c.t.genreIds.size)
            val quality = ((c.t.score ?: 6.5) - 6.5) / 4.0
            c.score += 0.8 * fit + 0.35 * quality
            c
        }.filter { it.score > 0.25 }

        val out = ArrayList<Pair<String, List<Discover.Title>>>()
        val name = Profiles.current.name
        for (tv in listOf(false, true)) {
            val pool = playable.filter { it.t.isTv == tv }.sortedByDescending { it.score }
            if (pool.size >= 3) out += "Top ${if (tv) "series" else "movie"} picks for $name" to pool.take(24).map { it.t }
            // "Because you watched / rated …" for the strongest recent and best-rated titles.
            val recent = positive.filter { it.isTv == tv && it.watchedAt > 0 }.sortedByDescending { it.watchedAt }.take(2)
            val rated = positive.filter { it.isTv == tv && (it.rating ?: 0) >= 8 }.sortedByDescending { it.rating }.take(2)
            for (s in (recent + rated).distinctBy { it.id }) {
                val t = seedTitles[s]?.title?.takeIf { it.isNotBlank() } ?: continue
                val items = pool.filter { s in it.because }.sortedByDescending { it.because[s] }.map { it.t }.take(20)
                if (items.size >= 3) {
                    val label = if (s.rating != null && s.watchedAt == 0L) "Because you rated $t ${s.rating}/10" else "Because you watched $t"
                    out += label to items
                }
            }
        }
        _rows.value = out.distinctBy { it.first }
        _status.value = if (out.isEmpty()) "Not enough matches in your library yet — rate a few more titles." else ""
        builtAt = System.currentTimeMillis()
    }
}
