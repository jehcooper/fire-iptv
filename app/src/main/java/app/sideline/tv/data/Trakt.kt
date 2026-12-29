package app.sideline.tv.data

import app.sideline.tv.SidelineApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Trakt (trakt.tv):
 * - sign-in with Trakt's TV code (trakt.tv/activate). Needs only your app's Client ID (new Trakt apps have no
 *   Client Secret; an old app's secret is still used if you entered one);
 * - scrobbling ("watching now", watched from ~80%) and playback progress, for every title unless you leave it out
 *   (or only chosen titles, if you switch "sync everything" off);
 * - watched progress, ratings, your watchlist both ways, resume points from other devices,
 *   Up Next, and a pop-up when a new episode of a show you follow reaches your library;
 * - Trakt's public lists (trending, popular, most watched, anticipated) for Discover.
 */
object Trakt {
    private const val API = "https://api.trakt.tv"
    private val AUTH_HOSTS = listOf("https://api.trakt.tv", "https://auth.trakt.tv")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.sideline.tv.data.CrashLog.handler)
    private val JSON = "application/json".toMediaType()
    private val prefs get() = SidelineApp.prefs
    private val repo get() = SidelineApp.repo

    val hasApp get() = prefs.traktClientId.value.isNotBlank()
    val signedIn get() = prefs.traktToken.value.isNotBlank()
    private val secret get() = prefs.traktSecret.value.trim()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    private fun builder(url: String) = Request.Builder().url(url)
        .header("Content-Type", "application/json")
        .header("trakt-api-version", "2")
        .header("trakt-api-key", prefs.traktClientId.value.trim())

    private val transport = Mutex()
    private var nextRead = 0L
    private var nextWrite = 0L
    private var retryJob: Job? = null
    private fun retryMessage() = "Trakt is limiting requests. Retry after " +
        java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale.getDefault()).format(java.util.Date(retryAfter))

    private fun backoff(header: String?) {
        val now = System.currentTimeMillis()
        retryAfter = maxOf(retryAfter, now + retryDelayMs(header,now) + kotlin.random.Random.nextLong(500,3000))
        syncPrefs.edit().putLong("cooldown",retryAfter).apply()
        _status.value = retryMessage()
        report { it.copy(error = retryMessage()) }
        retryJob?.cancel()
        retryJob = scope.launch {
            delay((retryAfter - System.currentTimeMillis()).coerceAtLeast(1L))
            if (signedIn) requestProgress(true)
        }
    }

    // Serialize network dispatch, including device authentication. Never hold the
    // transport lock while refreshing a token or looking up provider metadata.
    private suspend fun execute(request: Request, session: Long?): Resp = transport.withLock {
        val write = request.method != "GET"
        delay((maxOf(nextRead, if (write) nextWrite else 0L) - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        if (session != null && session != generation) return@withLock Resp(0,"")
        if (System.currentTimeMillis() < retryAfter) {
            _status.value = retryMessage()
            return@withLock Resp(429,"")
        }
        val now = android.os.SystemClock.elapsedRealtime()
        nextRead = now + 300L
        if (write) nextWrite = now + 1200L
        Net.http.newCall(request).execute().use {
            if (it.code == 429) backoff(it.header("Retry-After"))
            Resp(it.code, it.body?.string().orEmpty())
        }
    }

    private suspend fun call(method: String, path: String, body: JsonElement? = null, auth: Boolean = true, session: Long? = null): JsonElement? = withContext(Dispatchers.IO) {
        if (!hasApp || System.currentTimeMillis() < retryAfter) return@withContext null
        if (auth) ensureFresh()
        val b = builder(API + path)
        val token = prefs.traktToken.value
        if (session != null && (session != generation || token.isBlank())) return@withContext null
        if (auth && token.isNotBlank()) b.header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> b.get()
            else -> b.method(method, (body?.toString() ?: "{}").toRequestBody(JSON))
        }
        execute(b.build(),session).let { r ->
            if (session != null && session != generation) return@withContext null
            if (r.code == 409 && path == "/scrobble/stop") return@withContext buildJsonObject { put("action","duplicate") }
            if (r.code == 429) return@withContext null
            if (r.code == 401 && auth) { _status.value = "Trakt sign-in expired. Sign in again in Settings → Trakt."; return@withContext null }
            if (r.code !in 200..299) { _status.value = "Trakt answered ${r.code}"; return@withContext null }
            val t = r.body
            if (t.isBlank()) null else Net.json.parseToJsonElement(t)
        }
    }

    // ---------------- Sign-in (device code) ----------------

    data class DeviceCode(val deviceCode: String, val userCode: String, val url: String, val interval: Int, val expiresIn: Int, val host: String)

    private class Resp(val code: Int, val body: String)

    private suspend fun post(host: String, path: String, body: JsonObject): Resp =
        execute(builder(host + path).post(body.toString().toRequestBody(JSON)).build(), generation)

    private fun hosts() = listOf(prefs.traktAuthHost) + AUTH_HOSTS.filter { it != prefs.traktAuthHost }

    suspend fun startSignIn(): DeviceCode? = withContext(Dispatchers.IO) {
        if (!hasApp) { _status.value = "Add your Trakt Client ID first."; return@withContext null }
        var problem = "Couldn't reach Trakt"
        for (h in hosts()) {
            val r = try { post(h, "/oauth/device/code", buildJsonObject { put("client_id", prefs.traktClientId.value.trim()) }) }
                catch (e: Exception) { problem = "Couldn't reach Trakt (${e.message})"; null } ?: continue
            if (r.code == 200) {
                val o = try { Net.json.parseToJsonElement(r.body).obj() } catch (e: Exception) { null } ?: continue
                val dc = o.s("device_code") ?: continue
                prefs.traktAuthHost = h
                _status.value = ""
                return@withContext DeviceCode(dc, o.s("user_code") ?: "", o.s("verification_url") ?: "https://trakt.tv/activate",
                    o.i("interval") ?: 5, o.i("expires_in") ?: 600, h)
            }
            if (r.code == 429) return@withContext null
            problem = when (r.code) {
                401, 403 -> "Trakt didn't accept the Client ID (${r.code}). Check it was copied exactly, with nothing extra."
                else -> "Trakt answered ${r.code}"
            }
        }
        _status.value = problem
        null
    }

    /** Polls until you've entered the code (true), it expired or was refused (false). */
    suspend fun waitForSignIn(dc: DeviceCode): Boolean {
        val end = System.currentTimeMillis() + dc.expiresIn * 1000L
        var interval = dc.interval.coerceAtLeast(1)
        while (System.currentTimeMillis() < end) {
            delay(maxOf(interval * 1000L, retryAfter - System.currentTimeMillis()))
            if (System.currentTimeMillis() >= end) break
            val r = withContext(Dispatchers.IO) {
                try {
                    post(dc.host, "/oauth/device/token", buildJsonObject {
                        put("code", dc.deviceCode); put("client_id", prefs.traktClientId.value.trim())
                        if (secret.isNotBlank()) put("client_secret", secret)
                    })
                } catch (e: Exception) { null }
            } ?: continue
            when (r.code) {
                200 -> {
                    val o = try { Net.json.parseToJsonElement(r.body).obj() } catch (e: Exception) { null } ?: return false
                    val token = o.s("access_token") ?: return false
                    saveToken(o, token)
                    return true
                }
                400 -> {}                      // still waiting for you
                429 -> interval += 1           // asked to slow down
                else -> {
                    _status.value = when (r.code) {
                        404 -> "Trakt didn't recognise the code. Try Connect again."
                        409 -> "That code was already used. Try Connect again."
                        410 -> "The code ran out. Try Connect again."
                        418 -> "Sign-in was declined on Trakt."
                        401, 403 -> "Trakt refused the sign-in (${r.code}). If you entered a Client Secret, clear it and try again."
                        else -> "Trakt answered ${r.code}"
                    }
                    return false
                }
            }
        }
        _status.value = "The code ran out. Try Connect again."
        return false
    }

    private suspend fun saveToken(o: JsonObject, token: String) {
        val expires = System.currentTimeMillis() + (o.s("expires_in")?.toLongOrNull() ?: 604800L) * 1000
        prefs.setTraktLogin(token, o.s("refresh_token") ?: "", expires, prefs.traktUser.value)
        val user = try { call("GET", "/users/settings").obj()?.get("user").obj()?.s("username") } catch (e: Exception) { null }
        prefs.setTraktLogin(token, o.s("refresh_token") ?: "", expires, user ?: "")
        _status.value = ""
        prefs.wlSyncedOnce = false
        syncSoon(0)
    }

    private val refreshLock = Mutex()

    /** Renews the sign-in a day before it runs out (Trakt sign-ins last 7 days; renewal keys are single-use). */
    private suspend fun ensureFresh() = refreshLock.withLock {
        if (prefs.traktToken.value.isBlank() || prefs.traktExpires - System.currentTimeMillis() > 24 * 3600_000L) return@withLock
        val session = generation
        val refresh = prefs.traktRefresh.takeIf { it.isNotBlank() } ?: return@withLock
        fun body(withRedirect: Boolean) = buildJsonObject {
            put("refresh_token", refresh); put("client_id", prefs.traktClientId.value.trim()); put("grant_type", "refresh_token")
            if (secret.isNotBlank()) put("client_secret", secret)
            if (withRedirect) put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob")
        }
        for (h in hosts()) for (withRedirect in listOf(secret.isNotBlank(), secret.isBlank())) {
            val r = try { withContext(Dispatchers.IO) { post(h, "/oauth/token", body(withRedirect)) } } catch (e: Exception) { null } ?: continue
            if (r.code == 429) return@withLock
            if (r.code == 200) {
                val o = try { Net.json.parseToJsonElement(r.body).obj() } catch (e: Exception) { null } ?: continue
                val token = o.s("access_token") ?: continue
                if (session != generation) return@withLock
                prefs.setTraktLogin(token, o.s("refresh_token") ?: refresh,
                    System.currentTimeMillis() + (o.s("expires_in")?.toLongOrNull() ?: 604800L) * 1000, prefs.traktUser.value)
                prefs.traktAuthHost = h
                return@withLock
            }
        }
    }

    fun signOut() {
        generation++
        SidelineApp.progress.useLocalShelf()
        nextCache.clear()
        hiddenShows = emptySet()
        prefs.setTraktLogin("", "", 0L, "")
        outbox.clear()
        playbackIds.clear()
        movieTimes = emptyMap()
        episodeTimes = emptyMap()
        lastActivity = null
        lastFull = 0L
        _sync.value = SyncState()
        _watchedMovies.value = emptySet(); _watchedEps.value = emptyMap(); _ratings.value = emptyMap()
        _shows.value = emptyList(); _upNext.value = emptyList()
    }

    // ---------------- Which titles sync ----------------

    fun syncKey(isTv: Boolean, tmdbId: String) = (if (isTv) "show:" else "movie:") + tmdbId

    /** Everything syncs unless you left it out; with "sync everything" off, only titles you chose. */
    fun isSynced(isTv: Boolean, tmdbId: String): Boolean {
        val k = syncKey(isTv, tmdbId)
        return if (prefs.traktSyncAll.value) k !in prefs.traktExclude.value else k in prefs.traktSync.value
    }

    fun toggleSync(isTv: Boolean, tmdbId: String) {
        val k = syncKey(isTv, tmdbId)
        if (prefs.traktSyncAll.value) prefs.toggleTraktExclude(k) else prefs.toggleTraktSync(k)
        refreshWatched(force = true)
    }

    // ---------------- Library ↔ TMDB ids ----------------

    /** TMDB id for a library item, remembered once found (TMDB search, or Trakt's search if TMDB isn't set up). */
    suspend fun tmdbFor(libKey: String, name: String, year: Int?, isTv: Boolean): String? {
        prefs.tmdbIds.value[libKey]?.let { return it }
        val (clean, y0) = MovieInfoService.cleanTitle(name)
        val y = year?.toString() ?: y0
        val id = (if (Tmdb.configured) try { TmdbApi.findId(clean, y, isTv) } catch (e: Exception) { null } else null)
            ?: searchTrakt(clean, y, isTv)
        id?.let { prefs.rememberTmdbId(libKey, it) }
        return id
    }

    private suspend fun searchTrakt(name: String, year: String?, isTv: Boolean): String? = try {
        val type = if (isTv) "show" else "movie"
        val q = java.net.URLEncoder.encode(name, "UTF-8")
        val hits = call("GET", "/search/$type?query=$q&fields=title" + (year?.let { "&years=$it" } ?: ""), auth = false).arr()
            ?.mapNotNull { it.obj()?.get(type).obj() }.orEmpty()
        val want = Discover.norm(name)
        (hits.firstOrNull { Discover.norm(it.s("title") ?: "") == want } ?: hits.firstOrNull())?.get("ids").obj()?.s("tmdb")
    } catch (e: Exception) { null }

    private data class Target(val isTv: Boolean, val tmdbId: String, val season: Int = 0, val episode: Int = 0)

    private suspend fun targetFor(event: PlaybackEvent): Target? {
        val tv = event.season != null
        val id = tmdbFor(event.libraryKey, event.name, event.year, tv) ?: return null
        return Target(tv, id, event.season ?: 0, event.number ?: 0)
    }

    private fun scrobbleBody(t: Target, progress: Float) = buildJsonObject {
        if (t.isTv) {
            putJsonObject("show") { putJsonObject("ids") { put("tmdb", t.tmdbId.toInt()) } }
            putJsonObject("episode") { put("season", t.season); put("number", t.episode) }
        } else putJsonObject("movie") { putJsonObject("ids") { put("tmdb", t.tmdbId.toInt()) } }
        put("progress", (progress * 100f).coerceIn(0f, 100f))
    }

    data class SyncState(val running: Boolean = false, val success: Long = 0L,
                         val pending: Int = 0, val error: String = "", val missing: Int = 0)
    private val _sync = MutableStateFlow(SyncState())
    val syncState: StateFlow<SyncState> = _sync
    private val syncPrefs by lazy {
        SidelineApp.ctx.getSharedPreferences(Profiles.store("trakt_outbox"), android.content.Context.MODE_PRIVATE)
    }
    private val outbox by lazy { PlaybackOutbox(syncPrefs) }
    @Volatile private var generation = 0L
    @Volatile private var retryAfter = 0L
    @Volatile private var playing: String? = null
    private val scrobbleLock = Mutex()
    private val dateMillis = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

    @Synchronized private fun report(change: (SyncState) -> SyncState) {
        _sync.value = change(_sync.value).copy(pending = outbox.snapshot().size)
    }

    fun scrobble(action: String, item: app.sideline.tv.player.Play.Item.Vod, progress: Float) {
        val ep = item.episodeObj
        val lib = if (ep != null) "series:${ep.accountId}:${item.seriesId}" else item.key
        playing = if (action == "start") lib else null
        if (!signedIn || (ep == null && item.movie == null)) return
        val session = generation
        val event = PlaybackEvent(item.key, lib, item.movie?.name ?: item.title, item.movie?.year,
            ep?.season, ep?.number, progress, action == "stop", System.currentTimeMillis())
        if (action != "start") {
            if (progress <= 0f) return
            outbox.enqueue(event)
            report { it }
        }
        scope.launch {
            scrobbleLock.withLock {
                try {
                    if (generation != session || !signedIn || System.currentTimeMillis() < retryAfter) return@withLock
                    if (action == "start") {
                        if (playing != lib) return@withLock
                        val t = targetFor(event) ?: return@withLock
                        if (isSynced(t.isTv,t.tmdbId) && playing == lib)
                            call("POST", "/scrobble/start", scrobbleBody(t, progress), session = session)
                    } else if (event in outbox.snapshot()) send(event, session)
                } catch (_: Exception) {
                    report { it.copy(error = "Trakt unavailable. Pending progress will retry automatically.") }
                }
            }
            if (action == "stop") requestProgress(force = true)
        }
    }

    private fun watchedAt(t: Target) = if (t.isTv)
        episodeTimes[t.tmdbId]?.get("${t.season}:${t.episode}") ?: 0L
        else movieTimes[t.tmdbId] ?: 0L

    private suspend fun send(event: PlaybackEvent, session: Long, remote: Map<Target, Long>? = null) {
        val t = targetFor(event)
        if (generation != session || event !in outbox.snapshot()) return
        if (t == null) {
            report { it.copy(error = "A title could not be matched. Will retry.") }
            return
        }
        if (!isSynced(t.isTv, t.tmdbId) || (remote != null &&
            maxOf(watchedAt(t), remote[t] ?: 0L) >= event.at)) {
            outbox.acknowledge(event)
        } else {
            val action = if (event.finished) "stop" else "pause"
            val result = call("POST", "/scrobble/$action", scrobbleBody(t,event.fraction), session = session)
            if (result != null) {
                outbox.acknowledge(event)
                lastActivity = null
            }
            else if (generation == session) report { it.copy(error = status.value.ifBlank { "Progress upload pending" }) }
        }
        report { it }
    }

    // ---------------- Watched progress ----------------

    data class WatchedShow(val tmdb: String, val title: String, val year: String, val lastWatched: Long, val eps: Set<String>, val traktId: Long? = null)

    private val _watchedMovies = MutableStateFlow<Set<String>>(emptySet())
    /** TMDB ids of movies watched (on Trakt). */
    val watchedMovies: StateFlow<Set<String>> = _watchedMovies
    private val _watchedEps = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /** Show TMDB id → watched episodes as "season:episode". */
    val watchedEps: StateFlow<Map<String, Set<String>>> = _watchedEps
    private val _shows = MutableStateFlow<List<WatchedShow>>(emptyList())
    /** Shows watched on Trakt, most recent first. */
    val shows: StateFlow<List<WatchedShow>> = _shows
    /** Movie TMDB id → when you last watched it (Trakt). */
    @Volatile var movieTimes: Map<String, Long> = emptyMap()
        private set
    @Volatile private var hiddenShows: Set<String> = emptySet()
    @Volatile private var watchedAt = 0L

    private val ISO = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    private fun time(s: String?): Long = try { if (s == null || s.length < 19) 0L else if (s.length >= 23 && s[19] == '.') synchronized(dateMillis) { dateMillis.parse(s.take(23))?.time ?: 0L } else synchronized(ISO) { ISO.parse(s.take(19))?.time ?: 0L } } catch (e: Exception) { 0L }

    fun refreshWatched(force: Boolean = false) {
        if (!signedIn || (!force && System.currentTimeMillis() - watchedAt < 10 * 60_000)) return
        watchedAt = System.currentTimeMillis()
        requestProgress(true)
    }

    @Volatile private var movieHistory: List<Discover.Title> = emptyList()
    @Volatile private var episodeTimes: Map<String, Map<String, Long>> = emptyMap()

    private suspend fun loadWatched(extras: Boolean = true): Boolean {
        val session = generation
        var filmsReady = false
        var showsReady = false
        call("GET", "/sync/watched/movies").arr()?.mapNotNull { it.obj() }?.let { list ->
            val times = HashMap<String, Long>()
            for (o in list) {
                val id = o["movie"].obj()?.get("ids").obj()?.s("tmdb") ?: continue
                times[id] = time(o.s("last_watched_at"))
            }
            if (session != generation) return false
            filmsReady = true
            movieHistory = list.mapNotNull { titleOf(it["movie"].obj(),false) }
            movieTimes = times
            _watchedMovies.value = times.keys
        }
        call("GET", "/sync/watched/shows").arr()?.mapNotNull { it.obj() }?.let { list ->
            val map = HashMap<String, Set<String>>()
            val shows = ArrayList<WatchedShow>()
            val times = HashMap<String, Map<String, Long>>()
            for (sh in list) {
                val show = sh["show"].obj() ?: continue
                val id = show["ids"].obj()?.s("tmdb") ?: continue
                val eps = HashSet<String>()
                val stamps = HashMap<String, Long>()
                for (se in sh["seasons"].arr() ?: JsonArray(emptyList())) {
                    val so = se.obj() ?: continue
                    val n = so.s("number") ?: continue
                    for (ep in so["episodes"].arr() ?: JsonArray(emptyList())) ep.obj()?.s("number")?.let {
                        eps.add("$n:$it")
                        stamps["$n:$it"] = time(ep.obj()?.s("last_watched_at"))
                    }
                }
                times[id] = stamps
                map[id] = eps
                shows += WatchedShow(id, show.s("title") ?: "", show.s("year") ?: "", time(sh.s("last_watched_at")), eps, show["ids"].obj()?.l("trakt"))
            }
            if (session != generation) return false
            showsReady = true
            episodeTimes = times
            _watchedEps.value = map
            _shows.value = shows.sortedByDescending { it.lastWatched }
        }
        if (!filmsReady || !showsReady) return false
        hiddenShows = try {
            call("GET", "/users/hidden/progress_watched?type=show&limit=200").arr()
                ?.mapNotNull { it.obj()?.get("show").obj()?.get("ids").obj()?.s("tmdb") }?.toSet() ?: return false
        } catch (e: Exception) { return false }
        if (extras) refreshRatings()
        return filmsReady && showsReady
    }

    // ---------------- Ratings ----------------

    private val _ratings = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** "movie:<tmdb>" / "show:<tmdb>" → your rating 1–10. */
    val ratings: StateFlow<Map<String, Int>> = _ratings

    private suspend fun refreshRatings() {
        val m = mutableMapOf<String, Int>()
        for ((type, key) in listOf("movies" to "movie", "shows" to "show")) {
            call("GET", "/sync/ratings/$type").arr()?.forEach { r ->
                val o = r.obj() ?: return@forEach
                val id = o[key].obj()?.get("ids").obj()?.s("tmdb") ?: return@forEach
                o.i("rating")?.let { m["$key:$id"] = it }
            }
        }
        _ratings.value = m
    }

    fun rate(isTv: Boolean, tmdbId: String, rating: Int) {
        _ratings.value = _ratings.value + (syncKey(isTv, tmdbId) to rating)
        scope.launch { delay(4000); ForYou.load(force = true) }
        scope.launch {
            try {
                call("POST", "/sync/ratings", buildJsonObject {
                    putJsonArray(if (isTv) "shows" else "movies") {
                        addJsonObject { put("rating", rating); putJsonObject("ids") { put("tmdb", tmdbId.toInt()) } }
                    }
                })
            } catch (_: Exception) {}
        }
    }

    /** Marks a whole movie / episode watched or unwatched by hand. */
    fun markWatched(isTv: Boolean, tmdbId: String, season: Int = 0, episode: Int = 0, watched: Boolean = true) {
        scope.launch {
            try {
                val body = buildJsonObject {
                    if (!isTv) putJsonArray("movies") { addJsonObject { putJsonObject("ids") { put("tmdb", tmdbId.toInt()) } } }
                    else putJsonArray("shows") {
                        addJsonObject {
                            putJsonObject("ids") { put("tmdb", tmdbId.toInt()) }
                            putJsonArray("seasons") { addJsonObject { put("number", season); putJsonArray("episodes") { addJsonObject { put("number", episode) } } } }
                        }
                    }
                }
                call("POST", if (watched) "/sync/history" else "/sync/history/remove", body)
                refreshWatched(force = true)
            } catch (_: Exception) {}
        }
    }

    // ---------------- Keeping everything in step ----------------

    @Volatile private var started = false
    private var soonJob: Job? = null
    @Volatile private var lastFull = 0L

    private val syncLock = Mutex()
    @Volatile private var lastActivity: String? = null
    @Volatile private var lastPoll = 0L

    fun start() {
        if (started) return
        started = true
        retryAfter = syncPrefs.getLong("cooldown",0L)
        prefs.onWatchlistEdit = { syncSoon(3_000, watchlistOnly = true) }
        _sync.value = SyncState(success = syncPrefs.getLong("success",0L), pending = outbox.snapshot().size)
        scope.launch {
            combine(repo.movies, repo.series, repo.loading) { films, shows, loading ->
                Triple(System.identityHashCode(films), System.identityHashCode(shows), loading)
            }.distinctUntilChanged().collect {
                if (repo.movies.value.isNotEmpty() || repo.series.value.isNotEmpty()) requestProgress(true)
            }
        }
        scope.launch {
            while (true) {
                delay(kotlin.random.Random.nextLong(55_000L,70_000L))
                if (SidelineApp.foreground && playing == null) requestProgress()
            }
        }
    }

    fun onAppOpen() = requestProgress()
    fun syncNow() { nextCache.clear(); requestProgress(true) }

    fun syncSoon(delayMs: Long, watchlistOnly: Boolean = false) {
        if (!watchlistOnly) {
            scope.launch { delay(delayMs); requestProgress(true) }
            return
        }
        soonJob?.cancel()
        soonJob = scope.launch { delay(delayMs); requestProgress() }
    }

    private fun requestProgress(force: Boolean = false) {
        if (!signedIn) return
        val session = generation
        val requested = System.currentTimeMillis()
        scope.launch {
            delay(kotlin.random.Random.nextLong(300L,1800L))
            syncLock.withLock {
                if (!signedIn || generation != session) return@withLock
                val now = System.currentTimeMillis()
                if (now < retryAfter) {
                    report { it.copy(error = retryMessage()) }
                    return@withLock
                }
                val dirty = !prefs.wlSyncedOnce || prefs.wlLastLocal != prefs.watchlist.value.toSet()
                if (repo.loading.value) {
                    report { it.copy(error = "Waiting for your library") }
                    return@withLock
                }
                if (requested <= lastPoll && !dirty && outbox.snapshot().isEmpty() && lastActivity != null) return@withLock
                if (now - lastPoll < 4_000 && !dirty && outbox.snapshot().isEmpty() && lastActivity != null && (!force || repo.loading.value)) return@withLock
                _status.value = ""
                if (repo.movies.value.isEmpty() && repo.series.value.isEmpty()) {
                    report { it.copy(error = "Waiting for your library") }
                    return@withLock
                }
                lastPoll = now
                val full = now - lastFull > 15 * 60_000L
                report { it.copy(running = true, error = "") }
                try {
                    val activity = call("GET","/sync/last_activities",session = session)?.toString()
                    check(activity != null)
                    val changed = activity != lastActivity
                    val syncList = !repo.loading.value && (dirty || force || full || changed)
                    val listOK = !syncList || runCatching { syncWatchlist() }.getOrDefault(false)
                    if (force || full || changed || outbox.snapshot().isNotEmpty()) {
                        check(loadWatched(full))
                        watchedAt = now
                        check(syncPlayback(session))
                        if (session != generation) return@withLock
                        lastActivity = if (repo.loading.value || !listOK) null else activity
                    }
                    if (session != generation) return@withLock
                    if (!listOK) {
                        lastActivity = null
                        report { it.copy(error = status.value.ifBlank { "My List has unconfirmed changes. Will retry automatically." }) }
                    }
                    check(listOK && outbox.snapshot().isEmpty() && !repo.loading.value)
                    val completed = System.currentTimeMillis()
                    syncPrefs.edit().putLong("success",completed).apply()
                    report { it.copy(running = false, success = completed) }
                    if (full && !repo.loading.value) {
                        lastFull = now
                        // Watchlist acknowledgement is part of a successful sync.
                        runCatching { checkNewEpisodes() }
                    }
                } catch (_: Exception) {
                    if (session == generation) report {
                        it.copy(running = false, error = it.error.ifBlank { status.value.ifBlank { "Could not sync progress. Will retry automatically." } })
                    }
                }
            }
        }
    }

    private suspend fun index(): Discover.Index? {
        val m = repo.movies.value; val s = repo.series.value
        if (m.isEmpty() && s.isEmpty()) return null
        return withContext(Dispatchers.Default) { Discover.indexFor(m, s) }
    }

    private fun titleOf(o: JsonObject?, isTv: Boolean): Discover.Title? {
        o ?: return null
        val id = o["ids"].obj()?.s("tmdb") ?: return null
        return Discover.Title(id, isTv, o.s("title") ?: return null, o.s("year") ?: "", "", null, null, null)
    }

    // ---------------- Watchlist, both ways ----------------

    private val wlLock = Mutex()

    /** Empire TV watchlist key ("vod:acc:id" / "series:acc:id") → Trakt key ("movie:tmdb" / "show:tmdb"). */
    private suspend fun traktKeyOf(localKey: String, lookUp: Boolean): String? {
        if (localKey.startsWith("vod:")) {
            val k = localKey.removePrefix("vod:")
            prefs.tmdbIds.value["movie:$k"]?.let { return "movie:$it" }
            if (!lookUp) return null
            val m = repo.movies.value.firstOrNull { it.key == k } ?: return null
            return tmdbFor("movie:$k", m.name, m.year, false)?.let { "movie:$it" }
        }
        if (localKey.startsWith("series:")) {
            prefs.tmdbIds.value[localKey]?.let { return "show:$it" }
            if (!lookUp) return null
            val parts = localKey.split(':')
            val acc = parts.getOrNull(1) ?: return null; val sid = parts.getOrNull(2)?.toIntOrNull() ?: return null
            val s = repo.series.value.firstOrNull { it.accountId == acc && it.seriesId == sid } ?: return null
            return tmdbFor(localKey, s.name, s.year, true)?.let { "show:$it" }
        }
        return null
    }

    private fun idsBody(keys: Collection<String>) = buildJsonObject {
        val movies = keys.filter { it.startsWith("movie:") }.mapNotNull { it.removePrefix("movie:").toIntOrNull() }
        val shows = keys.filter { it.startsWith("show:") }.mapNotNull { it.removePrefix("show:").toIntOrNull() }
        if (movies.isNotEmpty()) putJsonArray("movies") { movies.forEach { id -> addJsonObject { putJsonObject("ids") { put("tmdb", id) } } } }
        if (shows.isNotEmpty()) putJsonArray("shows") { shows.forEach { id -> addJsonObject { putJsonObject("ids") { put("tmdb", id) } } } }
    }

    /**
     * Two-way watchlist. Adding or removing on either side does the same on the other. Trakt titles that aren't in
     * your library stay on Trakt but aren't shown here (they appear by themselves if your provider adds them later).
     */
    suspend fun syncWatchlist(): Boolean = wlLock.withLock {
        if (!signedIn || repo.loading.value) return@withLock false
        val session = generation
        val index = index() ?: return@withLock false
        val tm = call("GET", "/sync/watchlist/movies",session=session)?.arr() ?: return@withLock false
        val ts = call("GET", "/sync/watchlist/shows",session=session)?.arr() ?: return@withLock false
        val traktNow = LinkedHashMap<String, Discover.Title>()
        tm.forEach { e -> titleOf(e.obj()?.get("movie").obj(), false)?.let { traktNow["movie:${it.tmdbId}"] = it } }
        ts.forEach { e -> titleOf(e.obj()?.get("show").obj(), true)?.let { traktNow["show:${it.tmdbId}"] = it } }

        val first = !prefs.wlSyncedOnce
        val lastTrakt = prefs.wlLastTrakt; val lastLocal = prefs.wlLastLocal
        val local = prefs.watchlist.value
        val localSet = local.toSet()
        val traktKeys = traktNow.keys
        val removedT = if (first) emptySet() else lastTrakt - traktKeys
        val addedL = if (first) localSet else localSet - lastLocal
        val removedL = if (first) emptySet() else lastLocal - localSet

        // Your changes here → Trakt.
        val unresolved = mutableSetOf<String>()
        suspend fun resolve(key: String): String? {
            val id = traktKeyOf(key, lookUp = true)
            if (id == null) unresolved.add(key)
            return id
        }
        val pushAdd = addedL.mapNotNull { resolve(it) }.filter { it !in traktKeys }.toSet()
        val pushRemove = removedL.mapNotNull { resolve(it) }.filter { it in traktKeys && it in lastTrakt }.toSet()
        suspend fun confirmed(path: String, keys: Set<String>, field: String): Boolean {
            if (keys.isEmpty()) return true
            val reply = call("POST",path,idsBody(keys),session=session).obj() ?: return false
            val counts = reply[field].obj() ?: return false
            return (counts.i("movies") ?: 0) == keys.count { it.startsWith("movie:") } &&
                (counts.i("shows") ?: 0) == keys.count { it.startsWith("show:") }
        }
        if (!confirmed("/sync/watchlist",pushAdd,"added") ||
            !confirmed("/sync/watchlist/remove",pushRemove,"deleted")) return@withLock false

        // Trakt's changes → here.
        val out = local.toMutableList()
        fun localKeyOf(t: Discover.Title): String? =
            if (t.isTv) index.series(t)?.let { "series:${it.accountId}:${it.seriesId}" } else index.movie(t)?.let { "vod:${it.key}" }
        for ((k, t) in traktNow) {
            if (k in pushRemove) continue
            val lk = localKeyOf(t) ?: continue          // not in your library: hidden
            if (t.isTv) prefs.rememberTmdbId(lk, t.tmdbId) else prefs.rememberTmdbId("movie:" + lk.removePrefix("vod:"), t.tmdbId)
            if (lk !in out && lk !in removedL) out.add(0, lk)
        }
        if (removedT.isNotEmpty()) {
            val drop = HashSet<String>()
            for (lk in out) if (lk !in addedL && traktKeyOf(lk, lookUp = false)?.let { it in removedT } == true) drop += lk
            out.removeAll(drop)
        }
        // Commit only the acknowledged delta. Preserve edits made while the requests were running.
        synchronized(prefs) {
            if (session != generation || prefs.watchlist.value != local) return@withLock false
            if (out != local) prefs.setWatchlist(out)
            prefs.wlLastTrakt = (traktKeys + pushAdd - pushRemove).toSet()
            prefs.wlLastLocal = (out.toSet() - unresolved) + (lastLocal intersect unresolved)
            prefs.wlSyncedOnce = true
        }
        unresolved.isEmpty()
    }

    // ---------------- Resume anywhere ----------------

    /** Trakt's saved place id for each Continue-watching key (so removing it here removes it there too). */
    private val playbackIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Removes the saved place on Trakt for this title (when you remove it from Continue watching). */
    fun forgetPlayback(key: String) {
        outbox.snapshot().filter { it.key == key }.forEach(outbox::acknowledge)
        report { it }
        if (!signedIn) return
        scope.launch {
            try {
                if (key !in playbackIds.keys) syncPlaybackIdsOnly()
                playbackIds.remove(key)?.let { call("DELETE", "/sync/playback/$it") }
            } catch (_: Exception) {}
        }
    }

    private suspend fun syncPlaybackIdsOnly() {
        val index = index() ?: return
        val items = call("GET", "/sync/playback?limit=40")?.arr() ?: return
        for (it in items) idOfPlayback(it.obj() ?: continue, index)
    }

    /** Remembers which library key a Trakt playback item belongs to; returns that key. */
    private suspend fun idOfPlayback(o: JsonObject, index: Discover.Index): String? {
        val pid = o.s("id") ?: return null
        val key = when (o.s("type")) {
            "movie" -> titleOf(o["movie"].obj(), false)?.let { t -> index.movie(t)?.let { "movie:${it.key}" } }
            "episode" -> {
                val t = titleOf(o["show"].obj(), true) ?: return null
                val ep = o["episode"].obj() ?: return null
                val sr = index.series(t) ?: return null
                val se = ep.i("season"); val n = ep.i("number")
                episodesOf(sr, 6 * 3600_000L).firstOrNull { it.season == se && it.number == n }?.let { "ep:${it.accountId}:${it.id}" }
            }
            else -> null
        } ?: return null
        playbackIds[key] = pid
        return key
    }

    private fun playbackTarget(o: JsonObject): Target? {
        val tv = o.s("type") == "episode"
        val id = o[if (tv) "show" else "movie"].obj()?.get("ids").obj()?.s("tmdb") ?: return null
        val ep = o["episode"].obj()
        return if (tv) Target(true,id,ep?.i("season") ?: return null,ep.i("number") ?: return null)
            else Target(false,id)
    }

    private data class Next(val watched: Long, val seen: Int, val fetched: Long, val episode: JsonObject?)
    private val nextCache = java.util.concurrent.ConcurrentHashMap<Long,Next>()

    private suspend fun nextFor(show: WatchedShow, session: Long): JsonObject? {
        val id = show.traktId ?: return null
        val now = System.currentTimeMillis()
        nextCache[id]?.let {
            if (it.watched == show.lastWatched && it.seen == show.eps.size && now - it.fetched < 15 * 60_000L)
                return it.episode
        }
        val progress = call("GET","/shows/$id/progress/watched?specials=false",session=session).obj()
        check(progress != null && "next_episode" in progress && generation == session)
        val episode = progress["next_episode"].obj()
        nextCache[id] = Next(show.lastWatched,show.eps.size,now,episode)
        return episode
    }

    private suspend fun syncPlayback(session: Long): Boolean {
        val startedAt = System.currentTimeMillis()
        val index = index() ?: return false
        val items = call("GET", "/sync/playback?extended=full&limit=100",session = session)?.arr() ?: return false
        val remote = HashMap<Target,Long>()
        val local = SidelineApp.progress.entries.value
        val byKey = local.associateBy { it.key }
        val incoming = ArrayList<ProgressEntry>()
        val completed = HashMap<String,Long>()
        val known = prefs.tmdbIds.value
        val movieIds = HashMap<String,String>()
        for (t in movieHistory) {
            val m = index.movie(t) ?: continue
            movieIds["movie:${m.key}"] = t.tmdbId
        }
        val shows = _shows.value
        val seriesIds = HashMap<String,String>()
        for (show in shows) {
            val sr = index.series(Discover.Title(show.tmdb,true,show.title,show.year,"",null,null,null)) ?: continue
            seriesIds["series:${sr.accountId}:${sr.seriesId}"] = show.tmdb
        }
        for (row in local) {
            val tv = row.kind == "episode"
            val id = known[row.groupKey] ?: (if (tv) seriesIds else movieIds)[row.groupKey] ?: continue
            if (!isSynced(tv,id)) continue
            val stamp = watchedAt(Target(tv,id,row.season,row.episode))
            if (stamp > 0) completed[row.key] = stamp
        }
        for (item in items) {
            val o = item.obj() ?: continue
            val target = playbackTarget(o) ?: continue
            val paused = time(o.s("paused_at"))
            remote[target] = maxOf(remote[target] ?: 0L,paused)
            if (target.isTv && target.tmdbId in hiddenShows) continue
            if (paused <= 0L || paused <= watchedAt(target) || !isSynced(target.isTv,target.tmdbId)) continue
            val pct = o.s("progress")?.toDoubleOrNull()?.takeIf { it >= 1 && it < 100 } ?: continue
            val data = o[if (target.isTv) "show" else "movie"].obj() ?: continue
            val title = titleOf(data,target.isTv) ?: continue
            val base = if (target.isTv) {
                val sr = index.series(title) ?: continue
                val group = "series:${sr.accountId}:${sr.seriesId}"
                if (known[group]?.let { it != target.tmdbId } == true) continue
                val latest = episodeTimes[target.tmdbId]?.values?.maxOrNull() ?: 0L
                if (paused <= latest) continue
                val e = episodesOf(sr, 6 * 3600_000L).firstOrNull {
                    it.season == target.season && it.number == target.episode
                } ?: continue
                queuedEpisode(sr,e,paused)
            } else {
                val m = index.movie(title) ?: continue
                val key = "movie:${m.key}"
                if (known[key]?.let { it != target.tmdbId } == true) continue
                ProgressEntry(key,"movie",m.accountId,m.name,image=m.poster,position=0,duration=0,
                    updated=paused,streamId=m.streamId,ext=m.ext)
            }
            o.s("id")?.let { playbackIds[base.key] = it }
            prefs.rememberTmdbId(base.groupKey,target.tmdbId)
            val runtime = o["episode"].obj()?.i("runtime") ?: data.i("runtime")
            val duration = byKey[base.key]?.duration?.takeIf { it > 0 }
                ?: runtime?.takeIf { it > 0 }?.times(60_000L) ?: continue
            incoming += base.copy(position=(duration * pct / 100).toLong(),duration=duration)
        }

        // Don't keep the network lock while resolving provider episode metadata.
        val uploading = outbox.snapshot().map { it.libraryKey }.toSet()
        scrobbleLock.withLock {
            for (event in outbox.snapshot().take(10)) {
                if (session != generation || System.currentTimeMillis() < retryAfter) break
                if (event.libraryKey != playing) send(event,session,remote)
            }
        }
        // Only publish once the account snapshot is complete. A provider gap must never
        // silently advance a series to a later episode.
        val nextRows = ArrayList<UpNext>()
        var missing = 0
        for ((show,sr) in following(index,40)) {
            if (session != generation) return false
            val group = "series:${sr.accountId}:${sr.seriesId}"
            if (known[group]?.let { it != show.tmdb } == true || show.lastWatched <= 0L) continue
            if (incoming.any { it.groupKey == group && it.updated > show.lastWatched }) continue
            val target = nextFor(show,session) ?: continue
            val season = target.i("season") ?: continue
            val number = target.i("number") ?: continue
            val next = episodesOf(sr,6 * 3600_000L).firstOrNull { it.season == season && it.number == number }
            if (next == null) { missing++; continue }
            val episode = target.s("title")?.let { next.copy(title = it) } ?: next
            nextRows += UpNext(sr,episode,show.tmdb,show.lastWatched)
            incoming += queuedEpisode(sr,episode,show.lastWatched)
            if (nextRows.size >= 30) break
        }
        if (!signedIn || session != generation || repo.loading.value) return false
        val guarded = outbox.snapshot().map { it.libraryKey }.toMutableSet()
        guarded.addAll(uploading)
        playing?.let { guarded.add(it) }
        for (row in SidelineApp.progress.entries.value) {
            val id = known[row.groupKey]
            if (row.updated >= startedAt || id != null && !isSynced(row.kind == "episode",id))
                guarded.add(row.groupKey)
        }
        SidelineApp.progress.reconcile(incoming,completed,guarded,mirror=prefs.traktSyncAll.value)
        _upNext.value = nextRows
        report { it.copy(missing = missing) }
        return true
    }

    // ---------------- Your provider's episodes (cached) ----------------

    private val epCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Episode>>>()

    suspend fun episodesOf(sr: Series, maxAgeMs: Long): List<Episode> {
        val k = "${sr.accountId}:${sr.seriesId}"
        epCache[k]?.let { (t, l) -> if (System.currentTimeMillis() - t < maxAgeMs) return l }
        val l = try { repo.client(sr.accountId)?.episodes(sr.seriesId) } catch (e: Exception) { null } ?: return epCache[k]?.second ?: emptyList()
        val sorted = l.filter { it.season > 0 }.sortedWith(compareBy({ it.season }, { it.number }))
        epCache[k] = System.currentTimeMillis() to sorted
        return sorted
    }

    /** Shows you're following: watched on Trakt in the last year, not hidden there, and in your library. */
    private suspend fun following(index: Discover.Index, max: Int): List<Pair<WatchedShow, Series>> {
        val since = 0L
        return _shows.value.asSequence()
            .filter { it.tmdb !in hiddenShows && it.lastWatched > since && isSynced(true,it.tmdb) }
            .mapNotNull { s -> index.series(Discover.Title(s.tmdb, true, s.title, s.year, "", null, null, null))?.let { s to it } }
            .take(max).toList()
    }

    // ---------------- Up Next ----------------

    data class UpNext(val series: Series, val episode: Episode, val tmdb: String, val lastWatched: Long) {
        val label get() = "S${episode.season} E${episode.number} · ${episode.title}"
    }

    private val _upNext = MutableStateFlow<List<UpNext>>(emptyList())
    /** Next unwatched episode of each show you follow (newest first), when your library has it. */
    val upNext: StateFlow<List<UpNext>> = _upNext

    // ---------------- New episodes in your library ----------------

    data class NewEpisode(val series: Series, val episode: Episode)

    private val _newEpisodes = MutableStateFlow<List<NewEpisode>>(emptyList())
    /** New episodes that just reached your library, waiting to be shown in a pop-up. */
    val newEpisodes: StateFlow<List<NewEpisode>> = _newEpisodes
    fun dismissNewEpisodes() { _newEpisodes.value = emptyList() }

    @Volatile private var newEpCheckedAt = 0L

    private suspend fun checkNewEpisodes() {
        if (System.currentTimeMillis() - newEpCheckedAt < 3 * 3600_000L) return
        val index = index() ?: return
        val list = following(index, 30)
        if (list.isEmpty()) return
        newEpCheckedAt = System.currentTimeMillis()
        val sp = SidelineApp.ctx.getSharedPreferences(Profiles.store("trakt_new_episodes"), android.content.Context.MODE_PRIVATE)
        val found = ArrayList<NewEpisode>()
        for ((show, sr) in list) {
            val eps = episodesOf(sr, 60 * 60_000L)
            if (eps.isEmpty()) continue
            val k = "${sr.accountId}:${sr.seriesId}"
            val known = sp.getStringSet(k, null)
            val ids = eps.map { it.id }.toSet()
            if (known != null) {
                val topSeason = show.eps.mapNotNull { it.substringBefore(':').toIntOrNull() }.maxOrNull() ?: 0
                eps.filter { it.id !in known && it.season >= topSeason && "${it.season}:${it.number}" !in show.eps }
                    .forEach { found += NewEpisode(sr, it) }
            }
            sp.edit().putStringSet(k, ids).apply()
        }
        if (found.isNotEmpty()) _newEpisodes.value = (_newEpisodes.value + found).distinctBy { "${it.series.accountId}:${it.episode.id}" }.take(12)
        if (found.isNotEmpty()) nextCache.clear()
    }

    /** Trakt's own picks for you (signed in): TMDB ids. */
    suspend fun recommendations(isTv: Boolean): List<Discover.Title> = try {
        if (!signedIn) emptyList() else {
            val key = if (isTv) "show" else "movie"
            call("GET", "/recommendations/${key}s?limit=60&ignore_collected=false")?.arr()
                ?.mapNotNull { e -> val o = e.obj(); titleOf(o?.get(key).obj() ?: o, isTv) }.orEmpty()
        }
    } catch (e: Exception) { emptyList() }

    /** Makes sure watched/ratings are loaded (for recommendations). */
    suspend fun ensureLoaded() { if (signedIn && _shows.value.isEmpty() && _watchedMovies.value.isEmpty()) try { loadWatched() } catch (_: Exception) {} }

    // ---------------- Public lists (for Discover) ----------------

    /** Trakt list → (TMDB id, title, year). Works with just the Client ID (no sign-in). */
    suspend fun publicList(path: String, isTv: Boolean, limit: Int = 40): List<Discover.Title> = try {
        val key = if (isTv) "show" else "movie"
        call("GET", "$path${if (path.contains('?')) "&" else "?"}limit=$limit", auth = false).arr()
            ?.mapNotNull { e -> val o = e.obj(); titleOf(o?.get(key).obj() ?: o, isTv) }.orEmpty()
    } catch (e: Exception) { emptyList() }
}
