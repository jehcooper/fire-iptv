package app.sideline.tv.sports

import app.sideline.tv.data.Net
import app.sideline.tv.data.arr
import app.sideline.tv.data.b
import app.sideline.tv.data.obj
import app.sideline.tv.data.s
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Scores from ESPN's public-but-undocumented JSON feeds. No key needed, but ESPN can change
 * these without notice; parsing is deliberately forgiving so a change degrades, not crashes.
 */
object EspnClient {
    private const val SITE = "https://site.api.espn.com/apis/site/v2/sports"

    suspend fun scoreboard(league: League, date:String?=null): List<Game>? = try {
        if (league.kind == LeagueKind.CRICKET) cricket(league) else {
            val q = listOfNotNull(league.query.takeIf { it.isNotBlank() },date?.let { "dates=$it" }).joinToString("&").let { if(it.isEmpty()) "" else "?$it" }
            val root = Net.getJson("$SITE/${league.path}/scoreboard$q").obj()
            root?.get("events").arr()?.flatMap { raw ->
                val event = requireNotNull(raw.obj())
                requireNotNull(event.s("id"))
                parseEvent(league, event)
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
      catch (e: Exception) { null }

    /**
     * Every FBS conference with its teams, from ESPN's standings feed (one request).
     * Returns null if the feed can't be read, so callers keep the fallback list.
     */
    suspend fun fbsConferences(): List<Conference>? = try {
        val root = Net.getJson("https://site.api.espn.com/apis/v2/sports/football/college-football/standings?group=80").obj()
        val out = root?.get("children").arr()?.mapNotNull { it.obj() }?.mapNotNull { ch ->
            val id = ch.s("id") ?: ch.s("uid")?.let { Regex("g:(\\d+)").find(it)?.groupValues?.get(1) } ?: return@mapNotNull null
            // Teams can sit directly under the conference or under its divisions.
            val groups = listOf(ch) + (ch["children"].arr()?.mapNotNull { it.obj() } ?: emptyList())
            val teams = groups.flatMap { g ->
                g["standings"].obj()?.get("entries").arr()?.mapNotNull { it.obj()?.get("team").obj() } ?: emptyList()
            }.mapNotNull { t ->
                Team(
                    leagueId = "ncaaf",
                    id = t.s("id") ?: return@mapNotNull null,
                    name = t.s("displayName") ?: t.s("name") ?: "",
                    abbr = t.s("abbreviation") ?: "",
                    logo = t["logos"].arr()?.firstOrNull().obj()?.s("href"),
                    color = t.s("color"),
                )
            }.distinctBy { it.id }.sortedBy { it.name }
            Conference(id, ch.s("name") ?: "Conference", ch.s("abbreviation") ?: ch.s("shortName") ?: ch.s("name") ?: id, teams)
        }
        out?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) { null }

    suspend fun teams(league: League): List<Team> = try {
        if (league.kind != LeagueKind.TEAM) emptyList() else {
            val q = if (league.id == "ncaaf") "?groups=80&limit=1000" else "?limit=1000"
            val root = Net.getJson("$SITE/${league.path}/teams$q").obj()
            root?.get("sports").arr()?.firstOrNull().obj()?.get("leagues").arr()?.firstOrNull().obj()
                ?.get("teams").arr()?.mapNotNull { it.obj()?.get("team").obj() }?.mapNotNull { t ->
                    Team(
                        leagueId = league.id,
                        id = t.s("id") ?: return@mapNotNull null,
                        name = t.s("displayName") ?: "",
                        abbr = t.s("abbreviation") ?: "",
                        logo = t["logos"].arr()?.firstOrNull().obj()?.s("href"),
                        color = t.s("color"),
                    )
                }?.sortedBy { it.name } ?: emptyList()
        }
    } catch (e: Exception) { emptyList() }

    // A schedule contains the entire season. Keep the season boundary even when the
    // scoreboard has already rolled over to an opener months away.
    internal fun fixtures(league: League, root: JsonObject, now: Long): List<Game> {
        val events = root["events"].arr().orEmpty().mapNotNull { it.obj() }
        return events.groupBy { it["season"].obj()?.s("year") ?: root["season"].obj()?.s("year") }
            .values.flatMap { season ->
                val games = season.flatMap { parseEvent(league, it) }
                val underway = games.any { it.isLive || (it.isFinal && it.startMillis in 1..now) }
                games.filter { it.state == "pre" && !it.scheduleException() && it.startMillis > now &&
                    (underway || it.startMillis - now <= 14L * 86400000L) }
            }
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long,List<Game>>>()
    internal suspend fun upcoming(key: String): List<Game> {
        val league = Leagues.byId(key.substringBefore('|')) ?: return emptyList()
        val team = key.substringAfter('|')
        if (league.kind != LeagueKind.TEAM || team.toLongOrNull() == null) return emptyList()
        val now = System.currentTimeMillis()
        val cached = cache[key]
        if (cached != null && now - cached.first in 0L until 300000L) return cached.second
        return try {
            val url = "$SITE/${league.path}/teams/$team/schedule"
            val root = Net.getJson(url).obj() ?: return cached?.second.orEmpty()
            val games = fixtures(league,root,now).ifEmpty {
                val year = root["season"].obj()?.s("year")?.toIntOrNull()
                if (year == null) emptyList() else {
                    val next = Net.getJson("$url?season=${year+1}").obj()
                    if (next == null) emptyList() else fixtures(league,next,now)
                }
            }
            cache[key] = now to games
            games
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
          catch (_: Exception) { cached?.takeIf { now-it.first < 3600000L }?.second.orEmpty() }
    }

    private fun parseEvent(league: League, ev: JsonObject): List<Game> {
        val comps = (ev["competitions"].arr()?.mapNotNull { it.obj() } ?: emptyList()) +
            (ev["groupings"].arr()?.mapNotNull { it.obj() }?.flatMap { g ->
                g["competitions"].arr()?.mapNotNull { it.obj() } ?: emptyList()
            } ?: emptyList())
        val evId = ev.s("id") ?: return emptyList()
        val evName = ev.s("shortName") ?: ev.s("name") ?: ""

        return when (league.kind) {
            LeagueKind.TEAM -> comps.take(1).map { c -> buildGame(league, evId, evName, ev, c, sortByOrder = false, keep = 2) }
            LeagueKind.TENNIS -> comps
                .map { c -> buildGame(league, c.s("id") ?: evId, "", ev, c, sortByOrder = false, keep = 2) }
                .filter { it.state == "in" || (it.state == "pre" && it.startMillis - System.currentTimeMillis() < 18 * 3600_000) }
                .take(30)
            LeagueKind.FIELD -> {
                val c = comps.firstOrNull { status(it, ev).first == "in" }
                    ?: comps.lastOrNull { (it["competitors"].arr()?.size ?: 0) > 0 }
                    ?: return emptyList()
                listOf(buildGame(league, evId, ev.s("name") ?: evName, ev, c, sortByOrder = true, keep = 3))
            }
            LeagueKind.CRICKET -> emptyList()
        }
    }

    private fun status(c: JsonObject, ev: JsonObject): Triple<String, String, Boolean> {
        val t = c["status"].obj()?.get("type").obj() ?: ev["status"].obj()?.get("type").obj()
        return Triple(t?.s("state") ?: "pre", t?.s("shortDetail") ?: t?.s("detail") ?: "", t?.s("completed") == "true")
    }

    private fun buildGame(
        league: League, id: String, title: String, ev: JsonObject, c: JsonObject, sortByOrder: Boolean, keep: Int,
    ): Game {
        var comps = c["competitors"].arr()?.mapNotNull { it.obj() } ?: emptyList()
        if (sortByOrder) comps = comps.sortedBy { it.s("order")?.toIntOrNull() ?: 999 }
        val competitors = comps.take(keep).map { cp ->
            val team = cp["team"].obj()
            val athlete = cp["athlete"].obj()
            val who = team ?: athlete
            val score = cp.s("score")
                ?: cp["linescores"].arr()?.mapNotNull { (it.obj()?.get("value") as? JsonPrimitive)?.contentOrNull?.substringBefore(".") }
                    ?.joinToString(" ")
                ?: ""
            Competitor(
                id = who?.s("id") ?: cp.s("id") ?: "",
                name = who?.s("displayName") ?: who?.s("fullName") ?: "",
                shortName = team?.s("shortDisplayName") ?: athlete?.s("shortName") ?: who?.s("displayName") ?: "",
                abbr = team?.s("abbreviation") ?: "",
                logo = team?.s("logo") ?: team?.get("logos").arr()?.firstOrNull().obj()?.s("href") ?: athlete?.get("flag").obj()?.s("href"),
                color = team?.s("color"),
                score = score,
                home = cp.s("homeAway") == "home",
                record = cp["records"].arr()?.mapNotNull { it.obj() }?.let { rs ->
                    (rs.firstOrNull { it.s("type") == "total" || it.s("name") == "overall" } ?: rs.firstOrNull())?.s("summary")
                } ?: "",
                pollRank = cp["curatedRank"].obj()?.s("current")?.toIntOrNull()?.takeIf { it in 1..25 },
            )
        }
        val (state, detail, _) = status(c, ev)
        val broadcasts = (c["broadcasts"].arr()?.flatMap { b -> b.obj()?.get("names").arr()?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList() }
            ?: emptyList()) +
            (c["geoBroadcasts"].arr()?.mapNotNull { it.obj()?.get("media").obj()?.s("shortName") } ?: emptyList())
        val name = title.ifBlank { competitors.joinToString(" vs ") { it.shortName.ifBlank { it.name } } }
        // Soccer scoreboards list goals in "details": scorer, minute, type (e.g. "Goal - Header", "Penalty").
        val lastGoal = c["details"].arr()?.mapNotNull { it.obj() }?.lastOrNull { d ->
            d.s("scoringPlay") == "true" || (d["type"].obj()?.s("text")?.contains("Goal", true) == true)
        }
        val lastScoring = lastGoal?.let { d ->
            val who = d["athletesInvolved"].arr()?.mapNotNull { it.obj()?.s("displayName") } ?: emptyList()
            val kind = d["type"].obj()?.s("text") ?: "Goal"
            val minute = d["clock"].obj()?.s("displayValue") ?: ""
            listOfNotNull(
                who.firstOrNull()?.let { "$kind: $it" } ?: kind,
                who.drop(1).takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { "assist $it" },
                minute.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
        } ?: ""
        return Game(
            id = id,
            leagueId = league.id,
            title = name,
            startMillis = parseDate(c.s("date") ?: ev.s("date")),
            state = state,
            detail = detail,
            competitors = competitors,
            broadcasts = broadcasts.distinct(),
            lastScoring = lastScoring,
            situation = if (league.path.startsWith("football")) parseSituation(c["situation"].obj()) else null,
            homeWinPct = c["situation"].obj()?.get("lastPlay").obj()?.get("probability").obj()?.s("homeWinPercentage")?.toDoubleOrNull()
                ?: c["situation"].obj()?.get("probability").obj()?.s("homeWinPercentage")?.toDoubleOrNull(),
            soccer = if (league.path.startsWith("soccer")) parseSoccer(c) else null,
            line = c["odds"].arr()?.firstOrNull().obj()?.s("details").orEmpty(),
            venue = c["venue"].obj()?.let { v ->
                listOfNotNull(v.s("fullName"), v["address"].obj()?.s("city")).joinToString(", ")
            } ?: "",
        )
    }

    /** Soccer: possession, shots, corners from competitor statistics; goals and red cards from "details". */
    private fun parseSoccer(c: JsonObject): SoccerInfo? {
        val comps = c["competitors"].arr()?.mapNotNull { it.obj() } ?: return null
        val home = comps.firstOrNull { it.s("homeAway") == "home" } ?: return null
        val away = comps.firstOrNull { it.s("homeAway") == "away" } ?: return null
        fun stat(cp: JsonObject, vararg names: String): String? = cp["statistics"].arr()?.mapNotNull { it.obj() }
            ?.firstOrNull { st -> names.any { it.equals(st.s("name"), true) || it.equals(st.s("abbreviation"), true) } }
            ?.let { it.s("displayValue") ?: it.s("value") }
        fun num(v: String?) = v?.removeSuffix("%")?.toDoubleOrNull()
        val homeId = home["team"].obj()?.s("id")
        val details = c["details"].arr()?.mapNotNull { it.obj() } ?: emptyList()
        fun isHome(d: JsonObject) = d["team"].obj()?.s("id") == homeId
        val reds = details.filter { d -> d.s("redCard") == "true" || (d["type"].obj()?.s("text")?.contains("Red Card", true) == true) }
        val goals = details.filter { d -> d.s("scoringPlay") == "true" }.map { d ->
            val who = d["athletesInvolved"].arr()?.mapNotNull { it.obj()?.s("shortName") ?: it.obj()?.s("displayName") } ?: emptyList()
            GoalEvent(
                minute = d["clock"].obj()?.s("displayValue") ?: "",
                scorer = who.firstOrNull() ?: "Goal",
                assist = who.getOrNull(1),
                home = isHome(d),
                kind = when {
                    d.s("ownGoal") == "true" -> "OG"
                    d.s("penaltyKick") == "true" -> "pen"
                    else -> ""
                },
            )
        }
        val info = SoccerInfo(
            possAway = num(stat(away, "possessionPct")), possHome = num(stat(home, "possessionPct")),
            shotsAway = num(stat(away, "totalShots", "shots"))?.toInt(), shotsHome = num(stat(home, "totalShots", "shots"))?.toInt(),
            onTargetAway = num(stat(away, "shotsOnTarget", "shotsOnGoal"))?.toInt(), onTargetHome = num(stat(home, "shotsOnTarget", "shotsOnGoal"))?.toInt(),
            cornersAway = num(stat(away, "wonCorners", "cornerKicks"))?.toInt(), cornersHome = num(stat(home, "wonCorners", "cornerKicks"))?.toInt(),
            redAway = reds.count { !isHome(it) }, redHome = reds.count { isHome(it) },
            goals = goals,
        )
        return info
    }

    /** Football "situation" block: down & distance, possession and spot (e.g. possessionText "MIZ 35"). */
    private fun parseSituation(o: JsonObject?): Situation? {
        if (o == null) return null
        val dd = o.s("downDistanceText") ?: o.s("shortDownDistanceText") ?: ""
        val spot = o.s("possessionText") ?: ""
        val m = Regex("^([A-Za-z&.' ]+?)\\s+(\\d{1,2})$").find(spot.trim())
        val lastPlay = o["lastPlay"].obj()?.s("text") ?: ""
        if (dd.isBlank() && spot.isBlank() && lastPlay.isBlank()) return null
        return Situation(
            downDistance = dd,
            possessionTeamId = o.s("possession"),
            territory = m?.groupValues?.get(1)?.trim(),
            yardLine = m?.groupValues?.get(2)?.toIntOrNull() ?: if (spot.trim().equals("50", true)) 50 else null,
            redZone = o.b("isRedZone"),
            lastPlay = lastPlay,
        )
    }

    /**
     * Who scored (and assisted) on the latest scoring play, e.g.
     * "Auston Matthews (15) Wrist Shot, assists: Mitch Marner (20) · 2nd 12:41".
     * From ESPN's game summary feed; empty if it isn't available.
     */
    suspend fun lastScoringPlay(league: League, eventId: String): String = try {
        val root = Net.getJson("$SITE/${league.path}/summary?event=$eventId").obj()
        val play = root?.get("scoringPlays").arr()?.lastOrNull().obj()
        if (play != null) {
            val text = play.s("text") ?: ""
            val period = play["period"].obj()?.s("number")?.let { n ->
                when (league.path.substringBefore("/")) {
                    "hockey" -> "P$n"
                    "football", "basketball" -> "Q$n"
                    "baseball" -> "Inning $n"
                    else -> ""
                }
            } ?: ""
            val clock = play["clock"].obj()?.s("displayValue") ?: ""
            listOf(text, listOf(period, clock).filter { it.isNotBlank() }.joinToString(" ")).filter { it.isNotBlank() }.joinToString(" · ")
        } else {
            // Soccer summaries use "keyEvents".
            root?.get("keyEvents").arr()?.mapNotNull { it.obj() }?.lastOrNull { it.s("scoringPlay") == "true" }?.let { e ->
                listOfNotNull(e.s("text") ?: e["type"].obj()?.s("text"), e["clock"].obj()?.s("displayValue")).joinToString(" · ")
            } ?: ""
        }
    } catch (e: Exception) { "" }

    /** Cricket isn't on the standard scoreboard feed; ESPN's "header" feed lists live series. Beta. */
    private suspend fun cricket(league: League): List<Game> {
        val root = Net.getJson("https://site.api.espn.com/apis/personalized/v2/scoreboard/header?sport=cricket&region=in").obj()
        val events = requireNotNull(root?.get("sports").arr())
            .flatMap { requireNotNull(it.obj()?.get("leagues").arr()) }
            .flatMap { requireNotNull(it.obj()?.get("events").arr()) }
        return events.map { raw ->
            val ev = requireNotNull(raw.obj())
            val id = requireNotNull(ev.s("id"))
            val full = ev["fullStatus"].obj()?.get("type").obj()
            val state = full?.s("state") ?: ev.s("status") ?: "pre"
            val comps = ev["competitors"].arr()?.mapNotNull { it.obj() } ?: emptyList()
            Game(
                id = "cricket-$id",
                leagueId = league.id,
                title = ev.s("shortName") ?: ev.s("name") ?: "Match",
                startMillis = parseDate(ev.s("date")),
                state = if (state in setOf("pre", "in", "post")) state else "pre",
                detail = ev.s("summary") ?: full?.s("shortDetail") ?: "",
                competitors = comps.take(2).map { cp ->
                    Competitor(
                        id = cp.s("id") ?: "",
                        name = cp.s("displayName") ?: cp.s("name") ?: "",
                        shortName = cp.s("abbreviation") ?: cp.s("displayName") ?: "",
                        abbr = cp.s("abbreviation") ?: "",
                        logo = cp.s("logo"),
                        color = cp.s("color"),
                        score = cp.s("score") ?: "",
                        home = cp.s("homeAway") == "home",
                    )
                },
                broadcasts = emptyList(),
            )
        }
    }

    private fun parseDate(s: String?): Long {
        if (s == null) return 0
        for (p in listOf("yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mmX")) {
            try {
                val f = SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                return f.parse(s)?.time ?: continue
            } catch (_: Exception) { }
        }
        return 0
    }
}

