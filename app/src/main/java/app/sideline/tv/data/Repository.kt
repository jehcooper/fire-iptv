package app.sideline.tv.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit

/**
 * Merges every account into one library. Live channels come from accounts marked "live",
 * movies and series from accounts marked "on-demand". Same screen, either subscription.
 */
class Repository(private val prefs: Prefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.sideline.tv.data.CrashLog.handler)

    private val clients = mutableMapOf<String, XtreamClient>()
    @Synchronized fun client(accountId: String): XtreamClient? {
        val acc = prefs.accounts.value.firstOrNull { it.id == accountId } ?: return null
        val existing = clients[accountId]
        if (existing != null && existing.account == acc) return existing
        return XtreamClient(acc).also { clients[accountId] = it }
    }

    private val revision = MutableStateFlow(0L)
    val liveRevision: StateFlow<Long> = revision
    private val livePending = MutableStateFlow(false)
    val loadingLive: StateFlow<Boolean> = livePending
    private val refreshing = MutableStateFlow(false)
    val refreshingLive: StateFlow<Boolean> = refreshing
    private val liveMessage = MutableStateFlow("")
    val refreshMessage: StateFlow<String> = liveMessage
    private var nextRetry = 0L
    private var fullRequest = 0L
    val liveCategories = MutableStateFlow<List<Category>>(emptyList())
    val channels = MutableStateFlow<List<Channel>>(emptyList())
    val vodCategories = MutableStateFlow<List<Category>>(emptyList())
    val movies = MutableStateFlow<List<Movie>>(emptyList())
    val seriesCategories = MutableStateFlow<List<Category>>(emptyList())
    val series = MutableStateFlow<List<Series>>(emptyList())

    // Only retain titles referenced by Continue Watching, including queued episodes.
    internal val progressTitles by lazy {
        val keys = app.sideline.tv.SidelineApp.progress.entries.map { entries ->
            entries.mapTo(mutableSetOf()) { it.libraryKey() }
        }.distinctUntilChanged()
        combine(movies, series, keys) { films, shows, wanted ->
            progressIndex(films, shows, wanted)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5000), ProgressIndex())
    }

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val _errors = MutableStateFlow<List<String>>(emptyList())
    val errors: StateFlow<List<String>> = _errors
    private val issues = mutableMapOf<String, String>()
    private val retries = mutableMapOf<String, kotlinx.coroutines.Job>()
    private val syncTimes by lazy { app.sideline.tv.SidelineApp.ctx.getSharedPreferences("provider_sync", 0) }

    @Synchronized fun health(account: Account): List<String> {
        val feeds = listOfNotNull(if (account.useLive) "Live TV" else null,
            if (account.useVod) "Movies" else null, if (account.useVod) "Series" else null)
        val fmt = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
        val base = client(account.id)?.base ?: return emptyList()
        return listOf(ProviderTraffic.summary(base)) + feeds.map { feed ->
            val key = "${account.id}|$feed"
            val at = syncTimes.getLong(key, 0L)
            val time = if (at > 0) fmt.format(java.util.Date(at)) else "no recorded sync"
            "$feed  ·  $time" + (issues[key]?.let { "  ·  $it" } ?: "")
        }
    }

    @Synchronized private fun outcome(a: Account, feed: String, error: Exception?, attempt: Int = 0) {
        if (a !in prefs.accounts.value) return
        val key = "${a.id}|$feed"
        retries.remove(key)?.cancel()
        if (error == null) {
            issues.remove(key)
            syncTimes.edit().putLong(key, System.currentTimeMillis()).apply()
        } else if (error is RateLimited && attempt < 3) {
            issues[key] = "$feed update paused · automatic retry ${attempt + 1} of 3"
            retries[key] = scope.launch {
                val job = currentCoroutineContext()[kotlinx.coroutines.Job]
                val c = client(a.id) ?: return@launch
                while (true) {
                    val wait = maxOf(error.retryAt, ProviderTraffic.until(c.base)) - System.currentTimeMillis()
                    if (wait <= 0 && !_loading.value && !refreshing.value) break
                    kotlinx.coroutines.delay(wait.coerceIn(500L, 60_000L))
                }
                if (synchronized(this@Repository) { retries[key] !== job || a !in prefs.accounts.value }) return@launch
                try {
                    val publish: () -> Unit = when (feed) {
                        "Live TV" -> {
                            val rows = c.liveCategories() to c.liveStreams()
                            check(rows.first.isNotEmpty() && rows.second.isNotEmpty())
                            val applyRows: () -> Unit = {
                                val ids = prefs.accounts.value.filter { it.useLive }.map { it.id }
                                val lists = ids.map { if (it == a.id) rows else emptyList<Category>() to emptyList<Channel>() }
                                publishLive(lists, false, android.os.SystemClock.elapsedRealtime(), ids)
                                if (ids.none { issues.containsKey("$it|Live TV") && it != a.id }) liveAt = System.currentTimeMillis()
                            }
                            applyRows
                        }
                        "Movies" -> {
                            val cats = c.vodCategories()
                            val rows = c.vodStreams()
                            check(cats.isNotEmpty() && rows.isNotEmpty())
                            val applyRows: () -> Unit = {
                                vodCategories.value = vodCategories.value.filterNot { it.accountId == a.id } + cats
                                movies.value = movies.value.filterNot { it.accountId == a.id } + rows
                            }
                            applyRows
                        }
                        else -> {
                            val cats = c.seriesCategories()
                            val rows = c.series()
                            check(cats.isNotEmpty() && rows.isNotEmpty())
                            val applyRows: () -> Unit = {
                                seriesCategories.value = seriesCategories.value.filterNot { it.accountId == a.id } + cats
                                series.value = series.value.filterNot { it.accountId == a.id } + rows
                            }
                            applyRows
                        }
                    }
                    synchronized(this@Repository) {
                        if (retries[key] === job && a in prefs.accounts.value) {
                            publish()
                            retries.remove(key)
                            outcome(a, feed, null)
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    synchronized(this@Repository) {
                        if (retries[key] === job) {
                            retries.remove(key)
                            outcome(a, feed, e, attempt + 1)
                        }
                    }
                }
            }
        } else {
            issues[key] = "$feed update unavailable" + if (error is RateLimited) " · provider limit" else ""
        }
        _errors.value = issues.values.distinct()
    }

    internal class MatchIndex(
        val lower: Map<String, String>, val norm: Map<String, String>,
        val twins: Map<String, List<Channel>>, val slots: Map<String, List<Channel>>,
    )
    @Volatile private var index: kotlinx.coroutines.Deferred<MatchIndex>? = null

    /** Sports and recovery can await the matching index. Browsing never has to. */
    internal suspend fun matchIndex(): MatchIndex {
        while (true) {
            val current = index ?: return MatchIndex(emptyMap(), emptyMap(), emptyMap(), emptyMap())
            try {
                val result = current.await()
                if (index === current) return result
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (index === current) throw e
            }
        }
    }

    @Volatile private var byKey: Map<String, Channel> = emptyMap()
    @Volatile private var byEpg: Map<String, List<Channel>> = emptyMap()

    /** Channels that carry a guide id (for programme search results). */
    fun channelsForEpg(epgId: String): List<Channel> = byEpg[epgId.lowercase()].orEmpty()

    /** At most 6 guide requests at once, so a fast scroll through the TV guide doesn't flood the server. */
    private val epgGate = kotlinx.coroutines.sync.Semaphore(6)

    /** TV guide cache: one fetch per channel serves every game we check for 10 minutes. */
    private val epgCache = GuideCache<EpgItem>(android.os.SystemClock::elapsedRealtime)
    fun guideStats() = epgCache.stats()
    private var previousAccounts: List<Account> = emptyList()

    val catchupAvailable: Boolean get() = channels.value.any { it.hasArchive }

    /** Everything the provider sends, before your renames and hidden channels. */
    @Volatile var rawChannels: List<Channel> = emptyList(); private set

    /** Applies your renamed and hidden channels, then rebuilds the lookup tables. */
    @Synchronized fun applyEdits() {
        val names = prefs.channelNames.value
        val hidden = prefs.hiddenChannels.value
        val guides = prefs.guideOverrides.value
        val visible = rawChannels.filter { it.key !in hidden }.map { c ->
            val renamed = names[c.key]?.let { c.copy(name = it, origName = c.name) } ?: c
            // Your guide choice for this channel ("-" = no guide).
            guides[c.key]?.let { g -> renamed.copy(epgId = if (g == "-") NO_GUIDE else g) } ?: renamed
        }
        byKey = visible.associateBy { it.key }
        byEpg = visible.filter { !it.epgId.isNullOrBlank() && it.epgId != NO_GUIDE }.groupBy { it.epgId!!.lowercase() }
        val previous = index
        val next = scope.async(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val lower = LinkedHashMap<String, String>(visible.size)
            val norm = LinkedHashMap<String, String>(visible.size)
            val twins = HashMap<String, MutableList<Channel>>()
            val slots = HashMap<String, MutableList<Channel>>()
            for ((i, c) in visible.withIndex()) {
                if (i % 128 == 0) kotlinx.coroutines.yield()
                val key = c.key
                lower[key] = c.baseName.lowercase()
                val normalized = normalizeChannelName(c.baseName)
                norm[key] = normalized
                twins.getOrPut(normalized) { mutableListOf() }.add(c)
                channelSlot(c.baseName)?.let { slot ->
                    slots.getOrPut("${c.accountId}|$slot") { mutableListOf() }.add(c)
                }
            }
            MatchIndex(lower, norm, twins, slots)
        }
        index = next
        previous?.cancel()
        channels.value = visible
        revision.value++
        next.start()
    }

    /** Hidden channels (for the "show again" list in Settings). */
    fun hiddenChannelList(): List<Channel> {
        val hidden = prefs.hiddenChannels.value
        return rawChannels.filter { it.key in hidden }
    }

    /** One line of the loading checklist shown while the app downloads your lists. */
    data class LoadStep(val id: String, val label: String, val state: String = "waiting", val detail: String = "") {
        val done get() = state == "done" || state == "failed"
    }

    private val _steps = MutableStateFlow<List<LoadStep>>(emptyList())
    /** What the app is doing right now, step by step (empty when idle). */
    val steps: StateFlow<List<LoadStep>> = _steps

    @Synchronized private fun step(id: String, state: String, detail: String = "") {
        _steps.value = _steps.value.map { if (it.id == id) it.copy(state = state, detail = detail) else it }
    }

    /** True when there's nothing to browse yet (first start, or no saved copy). */
    val nothingLoaded: Boolean get() = channels.value.isEmpty() && movies.value.isEmpty() && series.value.isEmpty()

    private val _status = MutableStateFlow<Map<String, AccountStatus>>(emptyMap())
    /** Login check per account (expiry date, connections), refreshed each time the app starts or reloads. */
    val accountStatus: StateFlow<Map<String, AccountStatus>> = _status
    @Volatile private var statusAt = 0L
    fun checkAccounts(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - statusAt < 30 * 60_000) return
        statusAt = System.currentTimeMillis()
        scope.launch {
            prefs.accounts.value.forEach { a ->
                val st = try { XtreamClient(a).login() } catch (e: Exception) { null } ?: return@forEach
                _status.value = _status.value + (a.id to st)
            }
        }
    }

    /** Live channel list only, re-downloaded when older than [maxAgeMs] (event channels are renamed daily). */
    @Volatile private var liveAt = 0L
    @Synchronized fun refreshLiveIfOlder(maxAgeMs: Long) {
        if (System.currentTimeMillis() - liveAt >= maxAgeMs) refreshSports()
    }

    /** Retry a sparse search once per cooldown. A manual refresh also skips movie and series feeds. */
    @Synchronized fun refreshSports(manual: Boolean = false) {
        if (livePending.value || refreshing.value) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!manual && (now < nextRetry || retries.keys.any { it.endsWith("|Live TV") } || ProviderTraffic.playing)) return
        val accounts = prefs.accounts.value.filter { it.useLive }
        if (accounts.isEmpty()) { liveMessage.value = "No live provider enabled"; return }
        val request = fullRequest
        nextRetry = now + 300_000
        refreshing.value = true
        liveMessage.value = ""
        scope.launch {
            try {
                val failures = mutableMapOf<String, Exception>()
                val rows = accounts.map { a ->
                    try {
                        val c = client(a.id) ?: error("Account removed")
                        c.liveCategories(false) to c.liveStreams(false)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failures[a.id] = e; emptyList<Category>() to emptyList<Channel>() }
                }
                synchronized(this@Repository) {
                    if (request == fullRequest && accounts == prefs.accounts.value.filter { it.useLive }) {
                        publishLive(rows, false, now, accounts.map { it.id })
                        accounts.forEachIndexed { i, a ->
                            val incomplete = rows[i].first.isEmpty() || rows[i].second.isEmpty()
                            val failure = failures[a.id] ?: if (incomplete) java.io.IOException() else null
                            if (failure !is RateLimited || retries["${a.id}|Live TV"] == null) outcome(a, "Live TV", failure)
                        }
                        liveMessage.value = if (rows.any { it.first.isEmpty() || it.second.isEmpty() })
                            "Incomplete refresh · kept available channels" else "Refreshed · ${channels.value.size} live channels"
                    }
                }
            } finally { refreshing.value = false }
        }
    }

    @Synchronized fun refresh() {
        if (_loading.value) return
        if (prefs.accounts.value != previousAccounts) {
            retries.values.forEach { it.cancel() }
            retries.clear()
            issues.clear()
            _errors.value = emptyList()
            epgCache.clear()
            clients.clear()
            previousAccounts = prefs.accounts.value
        }
        fullRequest++
        livePending.value = true
        liveMessage.value = ""
        checkAccounts(force = true)
        _loading.value = true
        scope.launch {
            try {
                if (nothingLoaded) {
                    _steps.value = listOf(LoadStep("cache", "Opening saved lists", "working"))
                    load(fromCache = true)
                }
                load(fromCache = false)
                FullGuide.load()
            } finally {
                livePending.value = false
                _steps.value = emptyList()
                _loading.value = false
            }
        }
    }

    private suspend fun load(fromCache: Boolean) {
        _loading.value = true

        val accounts = prefs.accounts.value
        fun count(size: Int) = java.text.NumberFormat.getIntegerInstance().format(size)
        if (!fromCache) {
            _steps.value = accounts.flatMap { a ->
                listOfNotNull(
                    if (a.useLive) LoadStep("live:${a.id}", "Live channels · ${a.name}") else null,
                    if (a.useVod) LoadStep("vod:${a.id}", "Movies · ${a.name}") else null,
                    if (a.useVod) LoadStep("series:${a.id}", "Series · ${a.name}") else null,
                )
            }
        }
        coroutineScope {
            val liveStart = android.os.SystemClock.elapsedRealtime()
            val live = accounts.filter { it.useLive }.map { a ->
                async {
                    if (!fromCache) step("live:${a.id}", "working", "downloading…")
                    try {
                        val c = client(a.id)!!
                        val r = c.liveCategories(fromCache) to c.liveStreams(fromCache)
                        if (!fromCache) {
                            check(r.first.isNotEmpty() && r.second.isNotEmpty())
                            outcome(a, "Live TV", null)
                        }
                        if (!fromCache) step("live:${a.id}", "done", "${count(r.second.size)} channels")
                        r
                    } catch (e: Exception) {
                        if (!fromCache) { outcome(a, "Live TV", e); step("live:${a.id}", "failed", "Update delayed") }
                        emptyList<Category>() to emptyList<Channel>()
                    }
                }
            }
            // Cached live rows get the single large-file parser first. Keep network downloads parallel.
            if (fromCache) {
                publishLive(live.awaitAll(), true, liveStart, accounts.filter { it.useLive }.map { it.id })
                if (channels.value.isNotEmpty()) FullGuide.load(cacheOnly = true)
            }
            val vod = accounts.filter { it.useVod }.map { a ->
                async {
                    if (!fromCache) step("vod:${a.id}", "working", "downloading…")
                    try {
                        val c = client(a.id)!!
                        val r = c.vodCategories(fromCache) to c.vodStreams(fromCache)
                        if (!fromCache) {
                            check(r.first.isNotEmpty() && r.second.isNotEmpty())
                            outcome(a, "Movies", null)
                        }
                        if (!fromCache) step("vod:${a.id}", "done", "${count(r.second.size)} movies")
                        r
                    } catch (e: Exception) {
                        if (!fromCache) { outcome(a, "Movies", e); step("vod:${a.id}", "failed", "Update delayed") }
                        emptyList<Category>() to emptyList<Movie>()
                    }
                }
            }
            val ser = accounts.filter { it.useVod }.map { a ->
                async {
                    if (!fromCache) step("series:${a.id}", "working", "downloading…")
                    try {
                        val c = client(a.id)!!
                        val r = c.seriesCategories(fromCache) to c.series(fromCache)
                        if (!fromCache) {
                            check(r.first.isNotEmpty() && r.second.isNotEmpty())
                            outcome(a, "Series", null)
                        }
                        if (!fromCache) step("series:${a.id}", "done", "${count(r.second.size)} series")
                        r
                    } catch (e: Exception) {
                        if (!fromCache) { outcome(a, "Series", e); step("series:${a.id}", "failed", "Update delayed") }
                        emptyList<Category>() to emptyList<Series>()
                    }
                }
            }
            if (!fromCache) {
                publishLive(live.awaitAll(), false, liveStart, accounts.filter { it.useLive }.map { it.id })
                livePending.value = false
            }
            val ids = accounts.filter { it.useVod }.map { it.id }
            val vodRes = vod.awaitAll()
            val serRes = ser.awaitAll()
            if (prefs.accounts.value == accounts) {
                val films = retainFeeds(ids, vodRes, vodCategories.value, movies.value) { it.accountId }
                vodCategories.value = films.first
                movies.value = films.second
                val shows = retainFeeds(ids, serRes, seriesCategories.value, series.value) { it.accountId }
                seriesCategories.value = shows.first
                series.value = shows.second
            }
        }
    }

    @Synchronized private fun publishLive(rows: List<Pair<List<Category>, List<Channel>>>, cached: Boolean,
        liveStart: Long, ids: List<String>) {
        val readEnd = android.os.SystemClock.elapsedRealtime()
        if (ids != prefs.accounts.value.filter { it.useLive }.map { it.id }) return
        val (categories, updated) = mergeLive(ids, rows, liveCategories.value, rawChannels)
        if (cached && updated.isEmpty()) return
        if (!cached) {
            liveAt = if (rows.all { it.first.isNotEmpty() && it.second.isNotEmpty() }) System.currentTimeMillis() else 0L
            epgCache.clear()
        }
        liveCategories.value = categories
        if (updated != rawChannels) {
            rawChannels = updated
            applyEdits()
        } else {
            // StateFlow suppresses equal channel lists. The categories and guide may still be different.
            revision.value++
        }
        if (channels.value.isNotEmpty()) Diagnostics.liveReady(cached, liveStart, readEnd)
    }

    fun channel(key: String): Channel? = byKey[key] ?: channels.value.firstOrNull { it.key == key }

    fun channelsIn(cat: Category): List<Channel> =
        channels.value.filter { it.accountId == cat.accountId && it.categoryId == cat.id }

    /** Other copies of the same channel (e.g. HD / FHD versions) to fall back to if one dies. */
    suspend fun backupsFor(c: Channel): List<Channel> {
        val idx = matchIndex()
        // Same channel number first (e.g. the SD copy of "NHL 05 FHD: Leafs vs Bruins"), then same name.
        val slot = channelSlot(c.baseName)?.let { idx.slots["${c.accountId}|$it"] }.orEmpty()
        return (slot + idx.twins[normalizeChannelName(c.baseName)].orEmpty()).distinctBy { it.key }.filter { it.key != c.key }
    }

    fun categoryName(c: Channel): String =
        liveCategories.value.firstOrNull { it.accountId == c.accountId && it.id == c.categoryId }?.name ?: ""

    suspend fun epg(c: Channel, limit: Int = 4): List<EpgItem> {
        if (c.epgId == NO_GUIDE || prefs.guideOverrides.value.containsKey(c.key)) return epgCached(c).take(limit)
        return client(c.accountId)?.shortEpg(c.streamId, limit) ?: emptyList()
    }

    suspend fun epgCached(c: Channel): List<EpgItem> {
        if (c.epgId == NO_GUIDE) return emptyList()
        // Full guide (several days) when it's loaded and covers this channel.
        FullGuide.forChannel(c.epgId)?.let { full ->
            val nowS = System.currentTimeMillis() / 1000
            return full.filter { it.end > nowS - 12 * 3600 }
        }
        // You picked a different guide for this channel: the provider's own now & next would be the wrong one.
        if (prefs.guideOverrides.value.containsKey(c.key)) return emptyList()
        return epgCache.get(c.key) {
            epgGate.withPermit { client(c.accountId)?.shortEpg(c.streamId, 12) ?: emptyList() }
        }
    }
}
