package app.sideline.tv.sports

import app.sideline.tv.data.Net
import app.sideline.tv.data.arr
import app.sideline.tv.data.obj
import app.sideline.tv.data.s
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Everything for the Gamecast-style stats screen, from ESPN's game summary (the same live source as the scores).
 * Each sport fills what applies: football the field and drive, baseball the bases and count, soccer possession
 * and cards, hockey shots and penalties. Values are ESPN's own; nothing is estimated.
 */
data class Gamecast(
    val status: String = "",
    val headers: List<String> = emptyList(),
    /** Line score rows: away then home. */
    val lines: List<Line> = emptyList(),
    val stats: List<StatRow> = emptyList(),
    val leaders: List<Leader> = emptyList(),
    /** Most recent first. */
    val timeline: List<Event> = emptyList(),
    /** Home team's chance of winning, 0–100. */
    val homeWinPct: Double? = null,
    val drive: String? = null,
    val lastPlay: String? = null,
    val baseball: Diamond? = null,
    val lineups:List<Pair<String,List<String>>> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    data class Line(val abbr: String, val periods: List<String>, val total: String, val extra: List<String> = emptyList())
    /** [away]/[home] as shown; [a]/[b] as numbers for the comparison bar. */
    /** [keys]: ESPN's stat names behind this line (used to find the team's league rank). */
    data class StatRow(val label: String, val away: String, val home: String, val a: Double?, val b: Double?, val keys: List<String> = emptyList())
    data class Leader(val category: String, val away: String, val home: String)
    data class Event(val period: String, val clock: String, val team: String, val text: String, val kind: Kind)
    enum class Kind { SCORE, PENALTY, CARD_YELLOW, CARD_RED, SUB, OTHER }
    data class Diamond(val balls: Int, val strikes: Int, val outs: Int, val first: Boolean, val second: Boolean, val third: Boolean,
                       val batter: String?, val pitcher: String?)
}

object GamecastService {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Gamecast>()
    fun cached(g: Game) = cache[g.id]

    /** Preferred team stats per sport (ESPN names), in order; anything else ESPN sends is added after. */
    private val PREFERRED = mapOf(
        "football" to listOf("totalYards", "netPassingYards", "rushingYards", "firstDowns", "thirdDownEff", "fourthDownEff",
            "turnovers", "totalPenaltiesYards", "possessionTime", "sacksYardsLost"),
        "basketball" to listOf("fieldGoalPct", "threePointFieldGoalPct", "freeThrowPct", "totalRebounds", "offensiveRebounds",
            "assists", "steals", "blocks", "turnovers", "fouls", "pointsInPaint", "fastBreakPoints", "largestLead"),
        "soccer" to listOf("possessionPct", "totalShots", "shotsOnTarget", "wonCorners", "foulsCommitted", "offsides",
            "yellowCards", "redCards", "saves", "accuratePasses", "passPct"),
        "hockey" to listOf("shotsTotal", "shots", "powerPlayGoals", "powerPlayOpportunities", "powerPlayPct", "faceoffsWon",
            "faceoffPercent", "hits", "blockedShots", "takeaways", "giveaways", "penaltyMinutes"),
        "baseball" to listOf("hits", "runs", "errors", "homeRuns", "strikeouts", "walks", "leftOnBase", "avg"),
    )
    /** Stats shown together on one line: (label, count stats, percentage stat). */
    private val PAIRS: List<Triple<String, List<String>, String?>> = listOf(
        Triple("Power play", listOf("powerPlayGoals", "powerPlayOpportunities"), "powerPlayPct"),
        Triple("Faceoffs won", listOf("faceoffsWon"), "faceoffPercent"),
        Triple("Field goals", listOf("fieldGoalsMade-fieldGoalsAttempted"), "fieldGoalPct"),
        Triple("3-pointers", listOf("threePointFieldGoalsMade-threePointFieldGoalsAttempted"), "threePointFieldGoalPct"),
        Triple("Free throws", listOf("freeThrowsMade-freeThrowsAttempted"), "freeThrowPct"),
        Triple("Passes completed", listOf("accuratePasses", "totalPasses"), "passPct"),
        Triple("Shots on target", listOf("shotsOnTarget", "totalShots"), null),
        Triple("Crosses completed", listOf("accurateCrosses", "totalCrosses"), "crossPct"),
        Triple("Long balls completed", listOf("accurateLongBalls", "totalLongBalls"), "longballPct"),
        Triple("Tackles won", listOf("effectiveTackles", "totalTackles"), "tacklePct"),
    )

    /** "56.1" / "0.561" / "56.1%" → ("56.1%", 56.1). */
    private fun pctText(v: String): Pair<String, Double>? {
        var d = v.trim().removeSuffix("%").toDoubleOrNull() ?: return null
        if (d > 0 && d <= 1.0 && v.contains('.') && v.trim().length >= 4 && v.startsWith("0.")) d *= 100
        val t = if (d == Math.floor(d)) "%.0f%%".format(d) else "%.1f%%".format(d)
        return t to d
    }

    private val SKIP = setOf("streak", "record", "teamTurnovers", "totalTurnovers")

    private fun sportOf(path: String) = path.substringBefore('/')

    private fun num(s: String?): Double? {
        if (s.isNullOrBlank()) return null
        val t = s.trim().removeSuffix("%")
        Regex("^(\\d+):(\\d{2})$").find(t)?.let { return it.groupValues[1].toDouble() * 60 + it.groupValues[2].toDouble() }
        Regex("^(\\d+)\\s*[-/]\\s*(\\d+)").find(t)?.let { return it.groupValues[1].toDouble() }
        return t.toDoubleOrNull()
    }

    suspend fun load(g: Game): Gamecast? {
        val l = Leagues.byId(g.leagueId) ?: return null
        if (!g.isTeamGame) return Gamecast(status = g.detail)
        return try {
            val root = Net.getJson("https://site.api.espn.com/apis/site/v2/sports/${l.path}/summary?event=${g.id}").obj()
                ?: return cache[g.id] ?: Gamecast(status = g.detail)
            parse(root, g, sportOf(l.path)).also { cache[g.id] = it }
        } catch (e: Exception) { cache[g.id] ?: Gamecast(status = g.detail) }
    }

    private fun parse(root: JsonObject, g: Game, sport: String): Gamecast {
        val comp = root["header"].obj()?.get("competitions").arr()?.firstOrNull().obj()
        val comps = comp?.get("competitors").arr()?.mapNotNull { it.obj() }.orEmpty().sortedBy { it.s("homeAway") == "home" }
        val status = comp?.get("status").obj()?.get("type").obj()?.let { it.s("shortDetail") ?: it.s("detail") } ?: g.detail
        val idToAbbr = comps.associate { (it["team"].obj()?.s("id") ?: "") to (it["team"].obj()?.s("abbreviation") ?: "") }

        // Line score.
        val lines = comps.map { c ->
            val per = c["linescores"].arr()?.mapNotNull { it.obj()?.let { o -> o.s("displayValue") ?: o.s("value")?.substringBefore(".") } }.orEmpty()
            val extra = if (sport == "baseball") listOfNotNull(c.s("hits") ?: "", c.s("errors") ?: "").filter { it.isNotBlank() } else emptyList()
            Gamecast.Line(c["team"].obj()?.s("abbreviation") ?: "", per, c.s("score") ?: "", extra)
        }
        val n = lines.maxOfOrNull { it.periods.size } ?: 0
        val headers = (1..n).map { i ->
            when (sport) {
                "basketball" -> if (i <= 4) "Q$i" else "OT${if (n > 5) i - 4 else ""}"
                "football" -> if (i <= 4) "Q$i" else "OT"
                "hockey" -> if (i <= 3) "$i" else if (i == 4) "OT" else "SO"
                "soccer" -> if (i == 1) "1H" else if (i == 2) "2H" else "ET"
                else -> "$i"
            }
        }

        // Team stats (flattened: baseball nests them in batting/pitching groups).
        val teams = root["boxscore"].obj()?.get("teams").arr()?.mapNotNull { it.obj() }.orEmpty().sortedBy { it.s("homeAway") == "home" }
        fun statsOf(t: JsonObject): LinkedHashMap<String, Pair<String, String>> {
            val m = LinkedHashMap<String, Pair<String, String>>()
            for (e in t["statistics"].arr().orEmpty()) {
                val o = e.obj() ?: continue
                val nested = o["stats"].arr()
                if (nested != null) for (x in nested) {
                    val so = x.obj() ?: continue
                    val name = so.s("name") ?: continue
                    m.putIfAbsent(name, (so.s("label") ?: so.s("shortDisplayName") ?: so.s("displayName") ?: name) to (so.s("displayValue") ?: continue))
                } else {
                    val name = o.s("name") ?: continue
                    m.putIfAbsent(name, (o.s("label") ?: o.s("displayName") ?: name) to (o.s("displayValue") ?: continue))
                }
            }
            return m
        }
        val stats = if (teams.size == 2) {
            val a = statsOf(teams[0]); val b = statsOf(teams[1])
            val order = (PREFERRED[sport].orEmpty() + a.keys).distinct().filter { it in a && it in b && it !in SKIP }
            // Related numbers share one line: "0 of 3 · 0%" (power play), "32 · 56%" (faceoffs), "38-85 · 45%" (field goals)…
            val used = HashSet<String>()
            val rows = ArrayList<Gamecast.StatRow>()
            for (k in order) {
                if (k in used) continue
                val pair = PAIRS.firstOrNull { (_, counts, pct) -> k == pct || k in counts }
                if (pair != null) {
                    val (label, counts, pct) = pair
                    val have = counts.filter { it in a && it in b }
                    if (have.isNotEmpty() || (pct != null && pct in a && pct in b)) {
                        used += have; pct?.let { used += it }
                        fun side(m: Map<String, Pair<String, String>>): Pair<String, Double?> {
                            val cs = have.map { m.getValue(it).second }
                            val countText = if (cs.size == 2) "${cs[0]} of ${cs[1]}" else cs.firstOrNull() ?: ""
                            val p = pct?.let { m[it]?.second }?.let { pctText(it) }
                            val text = listOf(countText, p?.first ?: "").filter { it.isNotBlank() }.joinToString(" · ")
                            return text to (p?.second ?: num(cs.firstOrNull()))
                        }
                        val (at, an) = side(a); val (bt, bn) = side(b)
                        rows += Gamecast.StatRow(label, at, bt, an, bn, listOfNotNull(pct) + have)
                        continue
                    }
                }
                used += k
                val (label, av) = a.getValue(k); val bv = b.getValue(k).second
                rows += Gamecast.StatRow(prettyLabel(label), av, bv, num(av), num(bv), listOf(k))
            }
            rows.take(14)
        } else emptyList()

        // Leaders: top player per category, first three categories.
        val leaderTeams = root["leaders"].arr()?.mapNotNull { it.obj() }.orEmpty().sortedBy { t ->
            val id = t["team"].obj()?.s("id"); comps.firstOrNull { it["team"].obj()?.s("id") == id }?.s("homeAway") == "home"
        }
        val leaders = if (leaderTeams.size == 2) {
            fun cats(t: JsonObject) = t["leaders"].arr()?.mapNotNull { it.obj() }.orEmpty()
            fun top(c: JsonObject?): String? {
                val l0 = c?.get("leaders").arr()?.firstOrNull().obj() ?: return null
                val who = l0["athlete"].obj()?.let { it.s("shortName") ?: it.s("displayName") } ?: return null
                return "$who · ${l0.s("displayValue")?.substringBefore(",")?.trim() ?: ""}".trim().removeSuffix("·").trim()
            }
            cats(leaderTeams[0]).take(3).mapNotNull { c ->
                val name = c.s("name")
                val other = cats(leaderTeams[1]).firstOrNull { it.s("name") == name }
                val label = c.s("displayName") ?: c.s("shortDisplayName") ?: name ?: return@mapNotNull null
                Gamecast.Leader(label, top(c) ?: "–", top(other) ?: "–")
            }
        } else emptyList()

        // Timeline.
        val events = ArrayList<Gamecast.Event>()
        fun periodLabel(n: Int): String = when (sport) {
            "soccer" -> ""
            "hockey" -> when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; 4 -> "OT"; else -> "SO" }
            "baseball" -> "Inn $n"
            else -> if (n <= 4) "Q$n" else "OT"
        }
        fun teamAbbr(o: JsonObject): String = o["team"].obj()?.let { it.s("abbreviation") ?: idToAbbr[it.s("id")] } ?: ""
        when (sport) {
            "soccer" -> root["keyEvents"].arr()?.mapNotNull { it.obj() }?.forEach { e ->
                val type = (e["type"].obj()?.let { it.s("text") ?: it.s("type") } ?: "").lowercase()
                val kind = when {
                    e.s("scoringPlay") == "true" || type.contains("goal") -> Gamecast.Kind.SCORE
                    type.contains("red") -> Gamecast.Kind.CARD_RED
                    type.contains("yellow") -> Gamecast.Kind.CARD_YELLOW
                    type.contains("substitution") -> Gamecast.Kind.SUB
                    else -> return@forEach
                }
                if (kind == Gamecast.Kind.SUB) return@forEach
                events += Gamecast.Event("", e["clock"].obj()?.s("displayValue") ?: "", teamAbbr(e),
                    (e.s("shortText") ?: e.s("text") ?: "").trim(), kind)
            }
            "hockey" -> root["plays"].arr()?.mapNotNull { it.obj() }?.forEach { p ->
                val type = (p["type"].obj()?.s("text") ?: "").lowercase()
                val kind = when {
                    p.s("scoringPlay") == "true" || type == "goal" -> Gamecast.Kind.SCORE
                    type.contains("penalty") -> Gamecast.Kind.PENALTY
                    else -> return@forEach
                }
                val per = p["period"].obj()?.s("number")?.toIntOrNull() ?: 0
                events += Gamecast.Event(periodLabel(per), p["clock"].obj()?.s("displayValue") ?: "", teamAbbr(p), (p.s("text") ?: "").trim(), kind)
            }
            else -> root["scoringPlays"].arr()?.mapNotNull { it.obj() }?.forEach { p ->
                val per = p["period"].obj()?.s("number")?.toIntOrNull() ?: 0
                val type = p["scoringType"].obj()?.s("abbreviation") ?: p["type"].obj()?.s("abbreviation") ?: ""
                val text = (p.s("text") ?: "").trim()
                events += Gamecast.Event(periodLabel(per), p["clock"].obj()?.s("displayValue") ?: "", teamAbbr(p),
                    if (type.isNotBlank() && sport == "football") "$type · $text" else text, Gamecast.Kind.SCORE)
            }
        }

        // Win probability (latest), football drive, last play, baseball diamond.
        val wp = root["winprobability"].arr()?.lastOrNull().obj()?.s("homeWinPercentage")?.toDoubleOrNull()?.let { it * 100 }
            ?: g.homeWinPct?.let { it * 100 }
        val drive = root["drives"].obj()?.get("current").obj()?.let { d ->
            val team = d["team"].obj()?.s("abbreviation") ?: ""
            listOfNotNull(team.takeIf { it.isNotBlank() }, d.s("description")).joinToString(" · ").takeIf { it.isNotBlank() }
        }
        val lastPlay = root["plays"].arr()?.lastOrNull().obj()?.s("text")?.takeIf { sport == "basketball" || sport == "baseball" }
            ?: g.situation?.lastPlay?.takeIf { it.isNotBlank() }
        val diamond = if (sport == "baseball") root["situation"].obj()?.let { s ->
            fun on(k: String): Boolean = s[k]?.let { v -> (v as? JsonPrimitive)?.booleanOrNull ?: (v.obj() != null) } ?: false
            fun who(k: String) = s[k].obj()?.get("athlete").obj()?.let { it.s("shortName") ?: it.s("displayName") }
            Gamecast.Diamond(s.s("balls")?.toIntOrNull() ?: 0, s.s("strikes")?.toIntOrNull() ?: 0, s.s("outs")?.toIntOrNull() ?: 0,
                on("onFirst"), on("onSecond"), on("onThird"), who("batter"), who("pitcher"))
        } else null

        val squads = root["rosters"].arr()?.mapNotNull { r ->
            val group=r.obj() ?: return@mapNotNull null
            val players=group["roster"].arr()?.mapNotNull { it.obj() }.orEmpty().sortedByDescending { it.s("starter")=="true" }
            val names=players.mapNotNull { p -> p["athlete"].obj()?.s("displayName")?.let {
                (if(p.s("starter")=="true") "XI  " else "") + it + "   " + p["position"].obj()?.s("abbreviation").orEmpty()
            } }
            group["team"].obj()?.s("displayName").orEmpty() to names
        }.orEmpty()
        return Gamecast(status, headers, lines, stats, leaders, events.reversed(), wp, drive, lastPlay, diamond,lineups=squads)
    }

    private fun prettyLabel(s: String): String = when {
        s.contains(Regex("[a-z][A-Z]")) -> s.replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }
        else -> s
    }
}
