package app.sideline.tv.data

import app.sideline.tv.SidelineApp
import app.sideline.tv.sports.Game
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Highlight / recap videos for finished games, found with the YouTube Data API (your own free key).
 * Prefers official league and broadcaster channels, and only videos that are allowed to play inside apps.
 */
object Recaps {
    /**
     * [tier]: 0 = the league's own channel, 1 = the official broadcaster in your country, 2 = not official.
     * Ids starting "nhl:" are the NHL's own videos (played directly, not via YouTube).
     */
    data class Video(val id: String, val title: String, val channel: String, val seconds: Int? = null, val tier: Int = 2) {
        val source: String get() = when (tier) { 0 -> "Official · $channel"; 1 -> "Official broadcaster · $channel"; else -> "Not official · $channel" }
        val length: String get() = seconds?.let { if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%d:%02d".format(it / 60, it % 60) } ?: ""
    }
    class Result(val videos: List<Video>, val error: String?)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, List<Video>>()

    /** The league's own YouTube channel names (lower case, "contains"), by ESPN path. Best effort. */
    private val LEAGUE_CH = mapOf(
        "hockey/nhl" to listOf("nhl"), "football/nfl" to listOf("nfl"), "basketball/nba" to listOf("nba"),
        "basketball/wnba" to listOf("wnba"), "baseball/mlb" to listOf("mlb"), "soccer/usa.1" to listOf("major league soccer", "mls"),
        "soccer/eng.1" to listOf("premier league"), "soccer/esp.1" to listOf("laliga"), "soccer/ger.1" to listOf("bundesliga"),
        "soccer/ita.1" to listOf("serie a"), "soccer/fra.1" to listOf("ligue 1"), "soccer/uefa.champions" to listOf("uefa", "champions league"),
        "soccer/uefa.europa" to listOf("uefa"), "football/college-football" to listOf("ncaa"), "basketball/mens-college-basketball" to listOf("ncaa", "march madness"),
        "football/cfl" to listOf("cfl"),
    )

    /** Official broadcasters by country (lower case, "contains"). Best effort; set your country in Settings. */
    val BROADCASTERS = mapOf(
        "CA" to listOf("sportsnet", "tsn", "cbc sports", "dazn canada", "onesoccer", "rds"),
        "US" to listOf("espn", "nbc sports", "cbs sports", "fox sports", "tnt sports", "peacock", "golazo", "nfl network", "nba on tnt", "big ten network", "sec network", "acc network"),
        "GB" to listOf("sky sports", "tnt sports", "bbc sport", "prime video sport", "itv sport"),
        "IN" to listOf("jiohotstar", "star sports", "sony sports", "fancode", "sports18", "jiocinema"),
        "AE" to listOf("bein sports", "abu dhabi sports", "starzplay"),
        "AU" to listOf("kayo", "optus sport", "fox sports australia", "stan sport", "espn australia"),
    )

    /** Country names for Settings. */
    val COUNTRIES = listOf("CA" to "Canada", "US" to "United States", "IN" to "India", "GB" to "United Kingdom", "AE" to "UAE", "AU" to "Australia")

    fun country(): String = SidelineApp.prefs.country.value.ifBlank { "CA" }

    private fun tierOf(channel: String, leaguePath: String?): Int {
        val c = channel.lowercase().trim()
        val league = leaguePath?.let { LEAGUE_CH[it] }.orEmpty()
        // Exact-ish match for short league names ("NHL", "NFL"), so "NHL fan cam" doesn't count.
        if (league.any { n -> c == n || (n.length > 4 && c.contains(n)) || c.startsWith("$n ") && c.split(' ').size <= 2 }) return 0
        if (BROADCASTERS[country()].orEmpty().any { c.contains(it) }) return 1
        return 2
    }

    /** Older general list, used only as a tie-breaker. */
    private val official = listOf(
        "nhl", "nfl", "nba", "mlb", "wnba", "mls", "espn", "sportsnet", "tsn", "tnt", "fox sports", "cbs sports", "nbc sports",
        "big ten network", "sec network", "acc digital", "house of highlights", "premier league", "sky sports", "bein", "dazn",
        "uefa", "laliga", "bundesliga", "ligue 1", "serie a", "cricket", "icc", "atp", "wta", "pga tour", "formula 1", "f1",
    )

    private val RX_DUR = Regex("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?")

    /** Adds each video's length (one cheap request for all of them). */
    private suspend fun withLengths(vids: List<Video>, key: String): List<Video> {
        if (vids.isEmpty()) return vids
        return try {
            val o = Net.getJson("https://www.googleapis.com/youtube/v3/videos?part=contentDetails&id=" + vids.joinToString(",") { it.id } + "&key=" + key).obj()
            val len = o?.get("items").arr()?.mapNotNull { it.obj() }?.associate { v ->
                val m = RX_DUR.find(v["contentDetails"].obj()?.s("duration") ?: "")
                (v.s("id") ?: "") to m?.let { (it.groupValues[1].toIntOrNull() ?: 0) * 3600 + (it.groupValues[2].toIntOrNull() ?: 0) * 60 + (it.groupValues[3].toIntOrNull() ?: 0) }
            } ?: emptyMap()
            vids.map { it.copy(seconds = len[it.id]) }
        } catch (e: Exception) { vids }
    }

    /** Free-text YouTube search (used for individual goals and touchdowns). */
    suspend fun search(query: String, afterMs: Long, mustHave: List<String>, leaguePath: String? = null): Result {
        cache["q:$query"]?.let { return Result(it, null) }
        val key = SidelineApp.prefs.youtubeKey.value
        if (key.isBlank()) return Result(emptyList(), "Add a free YouTube key in Settings → YouTube (game recaps) for goal videos.")
        return try {
            val url = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoEmbeddable=true&maxResults=15&order=relevance" +
                "&regionCode=" + country() +
                "&q=" + URLEncoder.encode(query, "UTF-8") + "&publishedAfter=" + iso(afterMs - 2 * 3600_000L) + "&key=" + key
            val items = Net.getJson(url).obj()?.get("items").arr()?.mapNotNull { it.obj() } ?: emptyList()
            val words = mustHave.map { it.lowercase() }.filter { it.length >= 3 }
            val vids = items.mapNotNull { o ->
                val id = o["id"].obj()?.s("videoId") ?: return@mapNotNull null
                val sn = o["snippet"].obj() ?: return@mapNotNull null
                val ch = sn.s("channelTitle") ?: ""
                Video(id, unescape(sn.s("title") ?: ""), ch, tier = tierOf(ch, leaguePath))
            }.sortedWith(compareBy<Video> { it.tier }.thenByDescending { v ->
                val t = v.title.lowercase(); val c = v.channel.lowercase()
                words.count { t.contains(it) } * 2 + (if (official.any { c.contains(it) }) 1 else 0)
            })
            val withLen = withLengths(vids, key)
            if (withLen.isNotEmpty()) cache["q:$query"] = withLen
            Result(withLen, if (withLen.isEmpty()) "No video of this one on YouTube yet." else null)
        } catch (e: Exception) {
            Result(emptyList(), if ((e.message ?: "").contains("403")) "YouTube refused the key (or today's free search limit is used up)." else "Couldn't reach YouTube.")
        }
    }

    private fun unescape(t: String) = t.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")

    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** The NHL's own recap and condensed game (from the NHL's game feed), played directly. */
    suspend fun nhlOfficial(g: Game): List<Video> = try {
        val id = app.sideline.tv.sports.NhlLive.gameIdFor(g)
        if (id == null) emptyList() else {
            val found = LinkedHashMap<String, String>()
            fun walk(e: kotlinx.serialization.json.JsonElement?) {
                when (e) {
                    is kotlinx.serialization.json.JsonObject -> for ((k, v) in e) {
                        if ((k == "threeMinRecap" || k == "condensedGame") && v is kotlinx.serialization.json.JsonPrimitive && v.content.isNotBlank() && v.content != "null")
                            found.putIfAbsent(k, v.content)
                        else walk(v)
                    }
                    is kotlinx.serialization.json.JsonArray -> e.forEach { walk(it) }
                    else -> {}
                }
            }
            for (part in listOf("landing", "right-rail")) {
                try { walk(Net.getJson("https://api-web.nhle.com/v1/gamecenter/$id/$part")) } catch (_: Exception) {}
                if (found.isNotEmpty()) break
            }
            found.map { (k, v) -> Video("nhl:$v", if (k == "threeMinRecap") "Game recap (about 3 minutes)" else "Condensed game", "NHL", tier = 0) }
        }
    } catch (e: Exception) { emptyList() }

    suspend fun find(g: Game): Result {
        cache[g.id]?.let { return Result(it, null) }
        val key = SidelineApp.prefs.youtubeKey.value
        if (key.isBlank()) return Result(emptyList(), "Add a free YouTube key in Settings → YouTube (game recaps) to watch recaps.")
        val teams = g.competitors.map { it.name }
        val league = app.sideline.tv.sports.Leagues.byId(g.leagueId)
        val path = league?.path
        val tag = path?.let { LEAGUE_CH[it]?.firstOrNull()?.uppercase() } ?: ""
        val q = (if (teams.size == 2) "${g.away?.name ?: teams[0]} vs ${g.home?.name ?: teams[1]} highlights" else "${g.title} highlights") +
            (if (tag.isNotBlank()) " $tag" else "")
        val start = if (g.startMillis > 0) g.startMillis else System.currentTimeMillis() - 86_400_000L
        val url = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoEmbeddable=true&maxResults=20&order=relevance" +
            "&regionCode=" + country() +
            "&q=" + URLEncoder.encode(q, "UTF-8") +
            "&publishedAfter=" + iso(start - 2 * 3600_000L) + "&publishedBefore=" + iso(start + 4 * 86_400_000L) + "&key=" + key
        return try {
            val items = Net.getJson(url).obj()?.get("items").arr()?.mapNotNull { it.obj() } ?: emptyList()
            val nicks = g.competitors.map { it.shortName.lowercase() }.filter { it.length >= 3 }
            val vids = items.mapNotNull { o ->
                val id = o["id"].obj()?.s("videoId") ?: return@mapNotNull null
                val sn = o["snippet"].obj() ?: return@mapNotNull null
                val ch = sn.s("channelTitle") ?: ""
                Video(id, unescape(sn.s("title") ?: ""), ch, tier = tierOf(ch, path))
            }.filter { v -> nicks.isEmpty() || nicks.any { v.title.lowercase().contains(it) } }
             .sortedWith(compareBy<Video> { it.tier }.thenByDescending { v ->
                val t = v.title.lowercase()
                (if (nicks.all { t.contains(it) }) 4 else nicks.count { t.contains(it) }) +
                    (if (t.contains("highlight") || t.contains("recap")) 2 else 0)
            })
            val withLen = withLengths(vids, key)
            if (withLen.isNotEmpty()) cache[g.id] = withLen
            Result(withLen, if (vids.isEmpty()) "No recap found on YouTube yet. They usually appear within a few hours of the final whistle." else null)
        } catch (e: Exception) {
            val m = e.message ?: ""
            Result(emptyList(), when {
                m.contains("403") -> "YouTube refused the key (or today's free search limit is used up). Check the key in Settings."
                m.contains("400") -> "YouTube didn't accept the key. Check it in Settings → YouTube."
                else -> "Couldn't reach YouTube: $m"
            })
        }
    }
}
