package app.sideline.tv.sports

import app.sideline.tv.data.Net
import app.sideline.tv.data.s
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Per-stat season ranks. Conference views share the national FBS comparison pool. */
object TeamRanks {
    /** Stat name (simplified) → rank (1 = best). */
    data class Ranks(val byStat: Map<String, Int>, val teams: Int)

    private const val DAY = 12 * 3600_000L
    private class Team(val values: Map<String, Double>, val ranks: Map<String, Int>, val at: Long)
    private val teams = java.util.concurrent.ConcurrentHashMap<String, Team>()          // "path|teamId"
    private val computed = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Map<String, Map<String, Int>>>>() // path → teamId → ranks
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val gate = Semaphore(3)

    fun supported(l: League?): Boolean = l != null && l.path.isNotBlank() && l.kind == LeagueKind.TEAM

    /** "powerPlayPct" / "Power Play Percentage" → "powerplaypct". */
    fun simplify(name: String): String = name.lowercase().replace("percentage", "pct").replace("percent", "pct").replace(Regex("[^a-z0-9]"), "")

    /** Ranks for both teams of a game (away, home), or null when not available. */
    suspend fun forGame(g: Game): Pair<Ranks, Ranks>? {
        val league = Leagues.byId(g.leagueId) ?: return null
        val l = Leagues.byId(league.baseId) ?: return null
        if (!supported(l)) return null
        val a = g.away?.id?.takeIf { it.isNotBlank() } ?: return null
        val h = g.home?.id?.takeIf { it.isNotBlank() } ?: return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val national = l.id == "ncaaf"
            val all = if (l.id == "ncaab") null else leagueRanks(l)
            suspend fun ranks(id: String): Ranks {
                // The college feed can supply a conference position. Never use it as an FBS rank.
                val supplied = if (national) emptyMap() else team(l, id)?.ranks.orEmpty()
                return Ranks(all?.get(id).orEmpty() + supplied, all?.size ?: 0)
            }
            val x = ranks(a); val y = ranks(h)
            if (x.byStat.isEmpty() && y.byStat.isEmpty()) null else x to y
        }
    }

    private suspend fun team(l: League, teamId: String): Team? {
        val k = "${l.path}|$teamId"
        teams[k]?.let { if (System.currentTimeMillis() - it.at < DAY) return it }
        val root = try { Net.getJson("https://site.api.espn.com/apis/site/v2/sports/${l.path}/teams/$teamId/statistics") } catch (e: Exception) { null }
            ?: return teams[k]
        val values = HashMap<String, Double>(); val ranks = HashMap<String, Int>()
        fun visit(e: JsonElement?, opponent: Boolean = false) {
            when (e) {
                is JsonObject -> {
                    val name = e.s("name")
                    if (name != null && (e.containsKey("value") || e.containsKey("displayValue"))) {
                        val key = (if (opponent) "opponent" else "") + simplify(name)
                        val v = e.s("value")?.toDoubleOrNull() ?: e.s("displayValue")?.removeSuffix("%")?.replace(",", "")?.toDoubleOrNull()
                        if (v != null) values.putIfAbsent(key, v)
                        val r = e.s("rank")?.toDoubleOrNull()?.toInt() ?: e.s("rankDisplayValue")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
                        if (r != null && r > 0) ranks.putIfAbsent(key, r)
                    }
                    e.forEach { (field, child) -> visit(child, opponent || field.startsWith("opponent", true)) }
                }
                is JsonArray -> e.forEach { visit(it, opponent) }
                else -> {}
            }
        }
        visit(root)
        if (values.isEmpty()) return teams[k]
        return Team(values, ranks, System.currentTimeMillis()).also { teams[k] = it }
    }

    /** Lower is better for these (goals against, turnovers, penalties…). */
    internal fun lowerIsBetter(stat: String): Boolean {
        if (stat.contains("killpct") || stat.contains("takeaway") || stat.contains("turnovermargin")) return false
        if (stat.startsWith("opponent")) return !lowerIsBetter(stat.removePrefix("opponent"))
        return stat in setOf("era", "whip", "pim", "gaa") ||
            listOf("against", "allowed", "turnover", "giveaway", "penalt", "error", "lost", "loss",
                "interceptionsthrown", "fumbleslost", "sacked", "foul", "yellowcard", "redcard", "offside", "conceded").any { it in stat }
    }

    internal fun positions(values: Map<String, Double>, low: Boolean): Map<String, Int> {
        val sorted = values.values.distinct().sorted().let { if (low) it else it.reversed() }
        val counts = values.values.groupingBy { it }.eachCount()
        var place = 1
        val order = sorted.associateWith { v -> place.also { place += counts.getValue(v) } }
        return values.mapValues { order.getValue(it.value) }
    }

    private suspend fun leagueRanks(l: League): Map<String, Map<String, Int>>? =
        locks.getOrPut(l.path) { Mutex() }.withLock {
        computed[l.path]?.let { (at, m) -> if (System.currentTimeMillis() - at < DAY) return@withLock m }
        val standings = if (l.id == "ncaaf") Standings.official(l).flatMap { it.rows }.associateBy { it.teamId } else emptyMap()
        val ids = if (l.id == "ncaaf") {
            // Standings.official uses group=80, including independents and every conference.
            standings.keys.toList()
                .takeIf { it.size in 125..160 } ?: return@withLock null
        } else EspnClient.teams(l).map { it.id }.distinct().takeIf { it.size in 4..60 } ?: return@withLock null
        val all = coroutineScope { ids.map { id -> async { gate.withPermit { id to team(l, id) } } }.awaitAll() }
            .mapNotNull { (id, t) -> t?.let { id to it } }.toMap()
        // Do not report a partial field as an overall ranking.
        if (all.size != ids.size) return@withLock null
        val fields = all.mapValues { (id, team) ->
            val row = standings[id]
            if (row == null || row.gp <= 0) team.values else team.values.toMutableMap().apply {
                row.pa?.let { putIfAbsent("pointsallowedpergame", it.toDouble() / row.gp) }
                row.pf?.let { putIfAbsent("pointspergame", it.toDouble() / row.gp) }
                for (prefix in listOf("", "opponent")) {
                    for (metric in listOf("totalyards", "netpassingyards", "passingyards", "rushingyards")) {
                        team.values[prefix + metric]?.let { putIfAbsent(prefix + metric + "pergame", it / row.gp) }
                    }
                }
            }
        }
        val out = ids.associateWith { HashMap<String, Int>() }
        for (st in fields.values.first().keys) {
            val vals = fields.mapNotNull { (id, t) -> t[st]?.takeIf { it.isFinite() }?.let { id to it } }.toMap()
            if (vals.size != ids.size) continue
            positions(vals, lowerIsBetter(st)).forEach { (id, rank) -> out.getValue(id)[st] = rank }
        }
        computed[l.path] = System.currentTimeMillis() to out
        out
    }

    private val equivalents = listOf(
        listOf("shotsagainstpergame", "avgshotsagainst", "opponentShotsPerGame", "shotsonGoalAgainstPerGame"),
        listOf("shotspergame", "avgshots", "shotsOnGoalPerGame", "avgShotsOnGoal"),
        listOf("goalsforpergame", "goalsPerGame", "avgGoals", "avgGoalsFor"),
        listOf("goalsagainstaverage", "goalsAgainstPerGame", "avgGoalsAgainst", "gaa"),
        listOf("powerplaygoalsagainst", "opponentPowerPlayGoals", "powerPlayGoalsAllowed"),
        listOf("shortHandedGoalsAgainst", "opponentShortHandedGoals", "shortHandedGoalsAllowed"),
        listOf("pointsallowedpergame", "opponentPointsPerGame", "avgPointsAgainst", "opponentAvgPoints"),
        listOf("yardsallowed", "yardsAllowedPerGame", "opponentYardsPerGame", "opponentTotalYardsPerGame"),
        listOf("passyardsallowed", "passingYardsAllowedPerGame", "opponentPassingYardsPerGame", "opponentNetPassingYardsPerGame"),
        listOf("rushyardsallowed", "rushingYardsAllowedPerGame", "opponentRushingYardsPerGame"),
        listOf("yardspassing", "passingYardsPerGame", "netPassingYardsPerGame"),
        listOf("yardsrushing", "rushingYardsPerGame"),
        listOf("totalyardspergame", "yardsPerGame", "avgTotalYards")
    ).map { row -> row.map { simplify(it) } }

    /** The rank for a stat shown in the Gamecast (tries ESPN's name, then common season-stat variants). */
    fun rankOf(r: Ranks?, keys: List<String>): Int? {
        r ?: return null
        for (k in keys) {
            val s = simplify(k)
            val base = if (s in setOf("totalyards", "netpassingyards", "rushingyards", "passingyards"))
                listOf(s + "pergame", s.removePrefix("total") + "pergame")
            else listOf(s, s + "pergame", "avg$s", s.removePrefix("total"))
            val tries = base + equivalents.filter { row -> base.any { it in row } }.flatten() + s
            for (t in tries) r.byStat[t]?.let { return it }
        }
        return null
    }
}
