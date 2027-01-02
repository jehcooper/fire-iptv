package app.sideline.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Everything the user chooses, stored on the stick. Exposed as StateFlows so screens update live. */
class Prefs(context: Context) {
    /** Shared settings, with each person's own keys kept in their profile's store (see [Profiles]). */
    private val sp: android.content.SharedPreferences = RoutedPrefs(
        context.getSharedPreferences("sideline", Context.MODE_PRIVATE),
        context.getSharedPreferences(Profiles.store("sideline"), Context.MODE_PRIVATE))
    private val json = Json { ignoreUnknownKeys = true }

    private val _accounts = MutableStateFlow(loadAccounts())
    val accounts: StateFlow<List<Account>> = _accounts

    private val _favLeagues = MutableStateFlow(sp.getStringSet("favLeagues", null)?.toSet() ?: DEFAULT_LEAGUES)
    val favLeagues: StateFlow<Set<String>> = _favLeagues

    /**
     * Per-league follow options, as "leagueId|option": "standings" (table on Home), "live" (its live games
     * on Home), "popups" (score pop-ups for all its games).
     */
    private val _leagueOpts = MutableStateFlow(sp.getStringSet("leagueOpts", emptySet())!!.toSet())
    val leagueOpts: StateFlow<Set<String>> = _leagueOpts
    fun toggleLeagueOpt(leagueId: String, opt: String) = toggle(_leagueOpts, "leagueOpts", "$leagueId|$opt")
    fun leagueHas(leagueId: String, opt: String) = "$leagueId|$opt" in _leagueOpts.value

    /** FBS conference ids, e.g. "5" for the Big Ten. */
    private val _favConfs = MutableStateFlow(sp.getStringSet("favConfs", emptySet())!!.toSet())
    val favConferences: StateFlow<Set<String>> = _favConfs

    /** "leagueId|teamId" */
    private val _favTeams = MutableStateFlow(sp.getStringSet("favTeams", emptySet())!!.toSet())
    val favTeams: StateFlow<Set<String>> = _favTeams

    /** ESPN event ids the user asked to get score pop-ups for. */
    private val _followed = MutableStateFlow(sp.getStringSet("followed", emptySet())!!.toSet())
    val followedGames: StateFlow<Set<String>> = _followed

    /** Series you've starred ("acc:seriesId"). */
    private val _favSeries = MutableStateFlow(sp.getStringSet("favSeries", emptySet())!!.toSet())
    val favSeries: StateFlow<Set<String>> = _favSeries
    fun toggleFavSeries(key: String) = toggle(_favSeries, "favSeries", key)

    /** Series you've watched an episode of, most recent first ("acc:seriesId"). */
    private val _watchedSeries = MutableStateFlow(sp.getString("watchedSeries", "")!!.split(",").filter { it.isNotBlank() })
    val watchedSeries: StateFlow<List<String>> = _watchedSeries
    fun pushWatchedSeries(key: String) {
        val l = (listOf(key) + _watchedSeries.value.filter { it != key }).take(60)
        _watchedSeries.value = l
        sp.edit().putString("watchedSeries", l.joinToString(",")).apply()
    }

    // ---- Channel edits ----
    /** Called after a rename/hide so the channel list can refresh. */
    var onChannelEdit: (() -> Unit)? = null
    /** Called after you add/remove a watchlist title, so Trakt can follow. */
    var onWatchlistEdit: (() -> Unit)? = null

    private val _hiddenChannels = MutableStateFlow(sp.getStringSet("hiddenChannels", emptySet())!!.toSet())
    val hiddenChannels: StateFlow<Set<String>> = _hiddenChannels
    fun toggleHiddenChannel(key: String) { toggle(_hiddenChannels, "hiddenChannels", key); onChannelEdit?.invoke() }

    private val _channelNames = MutableStateFlow(loadMap("channelNames"))
    val channelNames: StateFlow<Map<String, String>> = _channelNames
    fun renameChannel(key: String, name: String?) {
        val m = _channelNames.value.toMutableMap()
        if (name.isNullOrBlank()) m.remove(key) else m[key] = name.trim()
        _channelNames.value = m
        sp.edit().putString("channelNames", json.encodeToString(kotlinx.serialization.builtins.MapSerializer(
            String.serializer(), String.serializer()), m)).apply()
        onChannelEdit?.invoke()
    }
    private fun loadMap(key: String): Map<String, String> = try {
        sp.getString(key, null)?.let {
            json.decodeFromString(kotlinx.serialization.builtins.MapSerializer(
                String.serializer(), String.serializer()), it)
        } ?: emptyMap()
    } catch (e: Exception) { emptyMap() }

    /** Your order for favourite channels (keys); favourites not listed go at the end. */
    private val _favOrder = MutableStateFlow(sp.getString("favOrder", "")!!.split(",").filter { it.isNotBlank() })
    val favOrder: StateFlow<List<String>> = _favOrder
    private fun saveFavOrder(l: List<String>) { _favOrder.value = l; sp.edit().putString("favOrder", l.joinToString(",")).apply() }
    /** Move a favourite up (-1), down (+1), or to the top (Int.MIN_VALUE). */
    fun moveFavourite(key: String, delta: Int) {
        val order = (_favOrder.value.filter { it in _favChannels.value } + _favChannels.value.filter { it !in _favOrder.value }).toMutableList()
        val i = order.indexOf(key)
        if (i < 0) return
        order.removeAt(i)
        val j = if (delta == Int.MIN_VALUE) 0 else (i + delta).coerceIn(0, order.size)
        order.add(j, key)
        saveFavOrder(order)
    }

    /** Hidden categories: "live:acc:cat", "vod:acc:cat", "series:acc:cat". */
    private val _hiddenCats = MutableStateFlow(sp.getStringSet("hiddenCats", emptySet())!!.toSet())
    val hiddenCats: StateFlow<Set<String>> = _hiddenCats
    fun toggleHidden(key: String) = toggle(_hiddenCats, "hiddenCats", key)
    fun showAllCats(prefix: String) {
        val s = _hiddenCats.value.filterNot { it.startsWith(prefix) }.toSet()
        _hiddenCats.value = s
        sp.edit().putStringSet("hiddenCats", s).apply()
    }

    /** Games pinned to the bottom of the screen while watching. */
    private val _pinned = MutableStateFlow(sp.getStringSet("pinned", emptySet())!!.toSet())
    val pinnedGames: StateFlow<Set<String>> = _pinned

    private val _favChannels = MutableStateFlow(sp.getStringSet("favChannels", emptySet())!!.toSet())
    val favChannels: StateFlow<Set<String>> = _favChannels

    private val _autoFollowTeams = MutableStateFlow(sp.getBoolean("autoFollowTeams", true))
    val autoFollowTeams: StateFlow<Boolean> = _autoFollowTeams

    private val _spoilerFree = MutableStateFlow(sp.getBoolean("spoilerFree", false))
    val spoilerFree: StateFlow<Boolean> = _spoilerFree

    // ---- Subtitles ----
    private fun str(key: String, def: String) = MutableStateFlow(sp.getString(key, def) ?: def)
    private val _subsOn = MutableStateFlow(sp.getBoolean("subsOn", false))
    /** Subtitles on by default for movies & series. */
    val subsOn: StateFlow<Boolean> = _subsOn
    private val _subsSize = str("subsSize", "Medium")
    val subsSize: StateFlow<String> = _subsSize
    fun setSubsSize(size: String) {
        if (size !in subtitleSizes) return
        _subsSize.value = size
        sp.edit().putString("subsSize", size).apply()
    }
    private val _subsLang = str("subsLang", "en")
    val subsLang: StateFlow<String> = _subsLang
    private val _osKey = str("osKey", "")
    val osKey: StateFlow<String> = _osKey
    private val _osUser = str("osUser", "")
    val osUser: StateFlow<String> = _osUser
    private val _osPass = str("osPass", "")
    val osPass: StateFlow<String> = _osPass

    /** TV guide: "full" (provider's xmltv.php), "basic" (provider's now & next), or "custom" (guideUrl). */
    private val _guideSource = str("guideSource", "full")
    val guideSource: StateFlow<String> = _guideSource
    private val _guideUrl = str("guideUrl", "")
    val guideUrl: StateFlow<String> = _guideUrl
    fun setGuideSource(v: String) { _guideSource.value = v; sp.edit().putString("guideSource", v).apply() }
    fun setGuideUrl(v: String) { _guideUrl.value = v.trim(); sp.edit().putString("guideUrl", v.trim()).apply() }

    /** How see-through the player's side panels are, 0–100 % in steps of 5 (0 = solid). */
    /** Your watchlist: "vod:<acc:id>" for movies, "series:<acc:seriesId>" for series (newest first). */
    private val _watchlist = MutableStateFlow((sp.getString("watchlist", "") ?: "").split(',').filter { it.isNotBlank() })
    val watchlist: StateFlow<List<String>> = _watchlist
    fun setWatchlist(l: List<String>) {
        _watchlist.value = l.distinct()
        sp.edit().putString("watchlist", _watchlist.value.joinToString(",")).apply()
    }
    @Synchronized fun toggleWatchlist(key: String) {
        val l = if (key in _watchlist.value) _watchlist.value - key else listOf(key) + _watchlist.value
        _watchlist.value = l
        sp.edit().putString("watchlist", l.joinToString(",")).apply()
        onWatchlistEdit?.invoke()
    }
    private val _sorts = MutableStateFlow(mapOf("vod" to (sp.getString("sort_vod", "provider") ?: "provider"),
        "series" to (sp.getString("sort_series", "provider") ?: "provider")))
    /** Sort order per section ("vod" / "series"). */
    val sorts: StateFlow<Map<String, String>> = _sorts
    fun setSort(kind: String, v: String) { _sorts.value = _sorts.value + (kind to v); sp.edit().putString("sort_$kind", v).apply() }
    private val _font = MutableStateFlow(sp.getString("font", "grotesk") ?: "grotesk")
    val font: StateFlow<String> = _font
    fun setFont(id: String) { _font.value = id; sp.edit().putString("font", id).apply(); app.sideline.tv.ui.Fonts.set(id) }
    private val _youtubeKey = MutableStateFlow(sp.getString("youtubeKey", "") ?: "")
    /** YouTube Data API key (for game recaps). */
    val youtubeKey: StateFlow<String> = _youtubeKey
    fun setYoutubeKey(k: String) { _youtubeKey.value = k.trim(); sp.edit().putString("youtubeKey", k.trim()).apply() }
    private val _glide = MutableStateFlow(sp.getBoolean("glideNavigation", true))
    val glide: StateFlow<Boolean> = _glide
    fun setGlide(enabled: Boolean) {
        _glide.value = enabled
        sp.edit().putBoolean("glideNavigation", enabled).apply()
    }
    private val _theme = MutableStateFlow(sp.getString("theme", "cinema") ?: "cinema")
    /** Colour scheme id (see ui.Themes). */
    val theme: StateFlow<String> = _theme
    fun setTheme(id: String) {
        _theme.value = id; sp.edit().putString("theme", id).apply()
        app.sideline.tv.ui.Themes.set(id)
    }
    private val _popupTransparency = MutableStateFlow(sp.getInt("popupTransparency", 10))
    /** How see-through score pop-ups are, 0–100 in steps of 5. */
    val popupTransparency: StateFlow<Int> = _popupTransparency
    fun setPopupTransparency(v: Int) {
        val c = (v / 5 * 5).coerceIn(0, 100)
        _popupTransparency.value = c
        sp.edit().putInt("popupTransparency", c).apply()
    }
    private val _panelTransparency = MutableStateFlow(sp.getInt("panelTransparency", 30))
    val panelTransparency: StateFlow<Int> = _panelTransparency
    fun setPanelTransparency(v: Int) {
        val c = (v / 5 * 5).coerceIn(0, 100)
        _panelTransparency.value = c
        sp.edit().putInt("panelTransparency", c).apply()
    }

    private val _omdbKey = str("omdbKey", "")
    val omdbKey: StateFlow<String> = _omdbKey
    fun setOmdbKey(v: String) { _omdbKey.value = v.trim(); sp.edit().putString("omdbKey", v.trim()).apply() }

    private val _tmdbKey = str("tmdbKey", "")
    val tmdbKey: StateFlow<String> = _tmdbKey
    fun setTmdbKey(v: String) { _tmdbKey.value = v.trim(); sp.edit().putString("tmdbKey", v.trim()).apply() }

    fun setSubsOn(v: Boolean) { _subsOn.value = v; sp.edit().putBoolean("subsOn", v).apply() }
    fun setSubsLang(v: String) { _subsLang.value = v; sp.edit().putString("subsLang", v).apply() }
    fun setOpenSubtitles(key: String, user: String, pass: String) {
        _osKey.value = key.trim(); _osUser.value = user.trim(); _osPass.value = pass
        sp.edit().putString("osKey", key.trim()).putString("osUser", user.trim()).putString("osPass", pass).apply()
    }

    /** Most recent first, channel keys. */
    private val _recent = MutableStateFlow(sp.getString("recent", "")!!.split(",").filter { it.isNotBlank() })
    val recentChannels: StateFlow<List<String>> = _recent

    private fun loadAccounts(): List<Account> = try {
        sp.getString("accounts", null)?.let { json.decodeFromString(ListSerializer(Account.serializer()), it) } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    fun saveAccount(a: Account) {
        val list = _accounts.value.filter { it.id != a.id } + a
        _accounts.value = list
        sp.edit().putString("accounts", json.encodeToString(ListSerializer(Account.serializer()), list)).apply()
    }

    fun deleteAccount(id: String) {
        val list = _accounts.value.filter { it.id != id }
        _accounts.value = list
        sp.edit().putString("accounts", json.encodeToString(ListSerializer(Account.serializer()), list)).apply()
    }

    private fun toggle(flow: MutableStateFlow<Set<String>>, key: String, value: String) {
        val s = flow.value.toMutableSet()
        if (!s.add(value)) s.remove(value)
        flow.value = s
        sp.edit().putStringSet(key, s).apply()
    }

    fun toggleLeague(id: String) = toggle(_favLeagues, "favLeagues", id)
    fun toggleConference(id: String) = toggle(_favConfs, "favConfs", id)
    fun toggleTeam(leagueId: String, teamId: String) = toggle(_favTeams, "favTeams", "$leagueId|$teamId")
    fun toggleFollow(eventId: String) = toggle(_followed, "followed", eventId)
    fun togglePin(eventId: String) = toggle(_pinned, "pinned", eventId)
    fun toggleFavChannel(key: String) {
        toggle(_favChannels, "favChannels", key)
        if (key in _favChannels.value) saveFavOrder(_favOrder.value.filter { it != key } + key)
        else saveFavOrder(_favOrder.value.filter { it != key })
    }

    /** Favourite channel keys in your chosen order. */
    fun orderedFavs(): List<String> {
        val favs = _favChannels.value
        return _favOrder.value.filter { it in favs } + favs.filter { it !in _favOrder.value }.sorted()
    }

    fun setAutoFollowTeams(v: Boolean) { _autoFollowTeams.value = v; sp.edit().putBoolean("autoFollowTeams", v).apply() }
    fun setSpoilerFree(v: Boolean) { _spoilerFree.value = v; sp.edit().putBoolean("spoilerFree", v).apply() }

    fun pushRecent(channelKey: String) {
        val l = (listOf(channelKey) + _recent.value.filter { it != channelKey }).take(20)
        _recent.value = l
        sp.edit().putString("recent", l.joinToString(",")).apply()
    }

    /** Drop followed games that have ended, so the list doesn't grow forever. */
    fun unfollowFinished(finished: Set<String>) {
        val p = _pinned.value - finished
        if (p.size != _pinned.value.size) { _pinned.value = p; sp.edit().putStringSet("pinned", p).apply() }
        val s = _followed.value - finished
        if (s.size != _followed.value.size) {
            _followed.value = s
            sp.edit().putStringSet("followed", s).apply()
        }
    }

    // ---- Trakt ----
    /** Your country (for official highlight sources that play where you are): "CA", "US", "IN", … */
    private val _country = str("country", "")
    val country: StateFlow<String> = _country
    fun setCountry(c: String) { _country.value = c; sp.edit().putString("country", c).apply() }

    private val _traktClientId = str("traktClientId", "")
    val traktClientId: StateFlow<String> = _traktClientId
    private val _traktSecret = str("traktSecret", "")
    val traktSecret: StateFlow<String> = _traktSecret
    fun setTraktApp(id: String, secret: String) {
        _traktClientId.value = id.trim(); _traktSecret.value = secret.trim()
        sp.edit().putString("traktClientId", id.trim()).putString("traktSecret", secret.trim()).apply()
    }
    private val _traktToken = str("traktToken", "")
    /** Access token ("" = not signed in). */
    val traktToken: StateFlow<String> = _traktToken
    val traktRefresh: String get() = sp.getString("traktRefresh", "") ?: ""
    val traktExpires: Long get() = sp.getLong("traktExpires", 0L)
    private val _traktUser = str("traktUser", "")
    val traktUser: StateFlow<String> = _traktUser
    fun setTraktLogin(token: String, refresh: String, expiresAt: Long, user: String) {
        _traktToken.value = token; _traktUser.value = user
        sp.edit().putString("traktToken", token).putString("traktRefresh", refresh).putLong("traktExpires", expiresAt)
            .putString("traktUser", user).apply()
    }
    /** Titles you chose to sync with Trakt: "movie:<tmdbId>" or "show:<tmdbId>". */
    private val _traktSync = MutableStateFlow(sp.getStringSet("traktSync", emptySet())!!.toSet())
    val traktSync: StateFlow<Set<String>> = _traktSync
    fun toggleTraktSync(key: String) = toggle(_traktSync, "traktSync", key)
    /** Sync every title automatically (default), except the ones in [traktExclude]. */
    private val _traktSyncAll = MutableStateFlow(sp.getBoolean("traktSyncAll", true))
    val traktSyncAll: StateFlow<Boolean> = _traktSyncAll
    fun setTraktSyncAll(v: Boolean) { _traktSyncAll.value = v; sp.edit().putBoolean("traktSyncAll", v).apply() }
    private val _traktExclude = MutableStateFlow(sp.getStringSet("traktExclude", emptySet())!!.toSet())
    val traktExclude: StateFlow<Set<String>> = _traktExclude
    fun toggleTraktExclude(key: String) = toggle(_traktExclude, "traktExclude", key)
    /** Watchlist sync bookkeeping: what both sides looked like after the last sync. */
    var wlLastTrakt: Set<String>
        get() = sp.getStringSet("wlLastTrakt", null)?.toSet() ?: emptySet()
        set(v) { sp.edit().putStringSet("wlLastTrakt", v).apply() }
    var wlLastLocal: Set<String>
        get() = sp.getStringSet("wlLastLocal", null)?.toSet() ?: emptySet()
        set(v) { sp.edit().putStringSet("wlLastLocal", v).apply() }
    var wlSyncedOnce: Boolean
        get() = sp.getBoolean("wlSyncedOnce", false)
        set(v) { sp.edit().putBoolean("wlSyncedOnce", v).apply() }
    /** Trakt sign-in host that answered last ("https://api.trakt.tv" or "https://auth.trakt.tv"). */
    var traktAuthHost: String
        get() = sp.getString("traktAuthHost", "https://api.trakt.tv") ?: "https://api.trakt.tv"
        set(v) { sp.edit().putString("traktAuthHost", v).apply() }
    /** NHL video player key, learned from NHL.com: "accountId|policyKey". */
    var bcovKey: String
        get() = sp.getString("bcovKey", "") ?: ""
        set(v) { sp.edit().putString("bcovKey", v).apply() }

    /** Per-channel guide choice: channel key → guide (XMLTV) channel id, or "-" for no guide. */
    private val _guideOverrides = MutableStateFlow(loadMap("guideOverrides"))
    val guideOverrides: StateFlow<Map<String, String>> = _guideOverrides
    fun setGuideOverride(channelKey: String, epgId: String?) {
        val m = _guideOverrides.value.toMutableMap()
        if (epgId == null) m.remove(channelKey) else m[channelKey] = epgId
        _guideOverrides.value = m
        sp.edit().putString("guideOverrides", json.encodeToString(kotlinx.serialization.builtins.MapSerializer(
            String.serializer(), String.serializer()), m)).apply()
        onChannelEdit?.invoke()
    }

    /** Your library items matched to TMDB: "movie:<acc:id>" / "series:<acc:id>" → TMDB id. */
    private val scoreCache = context.getSharedPreferences("title_scores", Context.MODE_PRIVATE)
    private val scores = androidx.compose.runtime.mutableStateMapOf<String, Double>().apply {
        scoreCache.all.forEach { (k, v) -> v.toString().toDoubleOrNull()?.let { put(k, it) } }
    }
    fun score(key: String) = scores[key]
    fun scoreSnapshot(): Map<String, Double> = scores.toMap()
    fun saveScore(key: String, score: Double) {
        if (scores[key] == score) return
        scores[key] = score
        scoreCache.edit().putString(key, score.toString()).apply()
    }

    private val _tmdbIds = MutableStateFlow(loadMap("tmdbIds"))
    val tmdbIds: StateFlow<Map<String, String>> = _tmdbIds
    fun rememberTmdbId(libraryKey: String, tmdbId: String) {
        if (_tmdbIds.value[libraryKey] == tmdbId) return
        val m = _tmdbIds.value + (libraryKey to tmdbId)
        _tmdbIds.value = m
        sp.edit().putString("tmdbIds", json.encodeToString(kotlinx.serialization.builtins.MapSerializer(
            String.serializer(), String.serializer()), m)).apply()
    }

    // ---- Bulk setters, used by the phone setup page ----
    private fun putSet(flow: MutableStateFlow<Set<String>>, key: String, v: Set<String>) {
        flow.value = v; sp.edit().putStringSet(key, v).apply()
    }
    fun setFavLeagues(v: Set<String>) = putSet(_favLeagues, "favLeagues", v)
    fun setLeagueOpts(v: Set<String>) = putSet(_leagueOpts, "leagueOpts", v)
    fun setFavConferences(v: Set<String>) = putSet(_favConfs, "favConfs", v)
    fun setFavTeams(v: Set<String>) = putSet(_favTeams, "favTeams", v)
    fun setHiddenCats(v: Set<String>) = putSet(_hiddenCats, "hiddenCats", v)
    /** Renames, hidden channels and favourites (in order) in one go; refreshes the channel list once. */
    fun setChannelEdits(names: Map<String, String>, hidden: Set<String>, favsInOrder: List<String>) {
        val m = names.filterValues { it.isNotBlank() }.mapValues { it.value.trim() }
        _channelNames.value = m
        sp.edit().putString("channelNames", json.encodeToString(kotlinx.serialization.builtins.MapSerializer(
            String.serializer(), String.serializer()), m)).apply()
        putSet(_hiddenChannels, "hiddenChannels", hidden)
        putSet(_favChannels, "favChannels", favsInOrder.toSet())
        saveFavOrder(favsInOrder.distinct())
        onChannelEdit?.invoke()
    }
    /** Replaces the whole account list. */
    fun setAccounts(list: List<Account>) {
        _accounts.value = list
        sp.edit().putString("accounts", json.encodeToString(ListSerializer(Account.serializer()), list)).apply()
    }

    companion object {
        val DEFAULT_LEAGUES = setOf("nhl", "nfl", "nba", "mlb", "epl")
    }
}

internal val subtitleSizes = linkedMapOf("Small" to 0.85f, "Medium" to 1.15f, "Large" to 1.45f, "Extra large" to 1.8f)
