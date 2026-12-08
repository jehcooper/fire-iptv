package app.sideline.tv.sports

import app.sideline.tv.data.Net
import app.sideline.tv.data.arr
import app.sideline.tv.data.obj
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

/**
 * A team's league rank for each season stat ("power play: 1st"), for the pro leagues and soccer.
 *
 * ESPN's team statistics usually include the rank itself; when they don't, every team's numbers are fetched
 * (about 30 small downloads, once a day) and the ranks worked out here. College is left out (130–360 teams).
 */
object TeamRanks {
    /** Stat name (simplified) → rank (1 = best). */
    data class Ranks(val byStat: Map<String, Int>, val teams: Int)

    private const val DAY = 12 * 3600_000L
    private class Team(val values: Map<String, Double>, val ranks: Map<String, Int>, val at: Long)
    private val teams = java.util.concurrent.ConcurrentHashMap<String, Team>()          // "path|teamId"
    private val computed = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Map<String, Map<String, Int>>>>() // path → teamId → ranks
    private val leagueLock = Mutex()

    fun supported(l: League?): Boolean = l != null && l.path.isNotBlank() && !l.path.contains("college") && l.kind == LeagueKind.TEAM

    /** "powerPlayPct" / "Power Play Percentage" → "powerplaypct". */
    fun simplify(name: String): String = name.lowercase().replace("percentage", "pct").replace("percent", "pct").replace(Regex("[^a-z0-9]"), "")

    /** Ranks for both teams of a game (away, home), or null when not available. */
    suspend fun forGame(g: Game): Pair<Ranks, Ranks>? {
        val l = Leagues.byId(g.leagueId)
        if (l == null || !supported(l)) return null
        val a = g.away?.id?.takeIf { it.isNotBlank() } ?: return null
        val h = g.home?.id?.takeIf { it.isNotBlank() } ?: return null
        return try {
            coroutineScope {
                val ra = async { ranksFor(l, a) }; val rh = async { ranksFor(l, h) }
                val x = ra.await(); val y = rh.await()
                if (x == null || y == null) null else x to y
            }
        } catch (e: Exception) { null }
    }

    private suspend fun ranksFor(l: League, teamId: String): Ranks? {
        val t = team(l, teamId) ?: return null
        if (t.ranks.isNotEmpty()) return Ranks(t.ranks, 0)
        // ESPN didn't include ranks: work them out from every team in the league.
        val all = leagueRanks(l) ?: return null
        return all[teamId]?.let { Ranks(it, all.size) }
    }

    private suspend fun team(l: League, teamId: String): Team? {
        val k = "${l.path}|$teamId"
        teams[k]?.let { if (System.currentTimeMillis() - it.at < DAY) return it }
        val root = try { Net.getJson("https://site.api.espn.com/apis/site/v2/sports/${l.path}/teams/$teamId/statistics") } catch (e: Exception) { null }
            ?: return teams[k]
        val values = HashMap<String, Double>(); val ranks = HashMap<String, Int>()
        fun visit(e: JsonElement?) {
            when (e) {
                is JsonObject -> {
                    val name = e.s("name")
                    if (name != null && (e.containsKey("value") || e.containsKey("displayValue"))) {
                        val key = simplify(name)
                        val v = e.s("value")?.toDoubleOrNull() ?: e.s("displayValue")?.removeSuffix("%")?.replace(",", "")?.toDoubleOrNull()
                        if (v != null) values.putIfAbsent(key, v)
                        val r = e.s("rank")?.toDoubleOrNull()?.toInt() ?: e.s("rankDisplayValue")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
                        if (r != null && r > 0) ranks.putIfAbsent(key, r)
                    }
                    e.values.forEach { visit(it) }
                }
                is JsonArray -> e.forEach { visit(it) }
                else -> {}
            }
        }
        visit(root)
        if (values.isEmpty()) return teams[k]
        return Team(values, ranks, System.currentTimeMillis()).also { teams[k] = it }
    }

    /** Lower is better for these (goals against, turnovers, penalties…). */
    private fun lowerIsBetter(stat: String): Boolean =
        listOf("against", "allowed", "turnover", "giveaway", "penalt", "pim", "error", "lost", "loss", "interception", "fumble",
            "sacked", "foul", "yellow", "red", "offside", "era", "whip", "conceded").any { stat.contains(it) } &&
            !stat.contains("killpct") && !stat.contains("takeaway")

    private suspend fun leagueRanks(l: League): Map<String, Map<String, Int>>? = leagueLock.withLock {
        computed[l.path]?.let { (at, m) -> if (System.currentTimeMillis() - at < DAY) return@withLock m }
        val ids = try {
            val root = Net.getJson("https://site.api.espn.com/apis/site/v2/sports/${l.path}/teams").obj()
            root?.get("sports").arr()?.firstOrNull().obj()?.get("leagues").arr()?.firstOrNull().obj()?.get("teams").arr()
                ?.mapNotNull { it.obj()?.get("team").obj()?.s("id") }.orEmpty()
        } catch (e: Exception) { emptyList() }
        if (ids.size < 4 || ids.size > 60) return@withLock null
        val gate = Semaphore(4)
        val all = coroutineScope { ids.map { id -> async { gate.withPermit { id to team(l, id) } } }.awaitAll() }
            .mapNotNull { (id, t) -> t?.let { id to it } }.toMap()
        if (all.size < ids.size / 2) return@withLock null
        val stats = all.values.flatMap { it.values.keys }.toSet()
        val out = HashMap<String, HashMap<String, Int>>()
        for (st in stats) {
            val vals = all.mapNotNull { (id, t) -> t.values[st]?.let { id to it } }
            if (vals.size < all.size / 2) continue
            val low = lowerIsBetter(st)
            for ((id, v) in vals) {
                val better = vals.count { (_, o) -> if (low) o < v else o > v }
                out.getOrPut(id) { HashMap() }[st] = better + 1
            }
        }
        computed[l.path] = System.currentTimeMillis() to out
        out
    }

    /** The rank for a stat shown in the Gamecast (tries ESPN's name, then common season-stat variants). */
    fun rankOf(r: Ranks?, keys: List<String>): Int? {
        r ?: return null
        for (k in keys) {
            val s = simplify(k)
            val tries = listOf(s, s.removeSuffix("total"), s + "pergame", "avg$s", s.removePrefix("total"), s.replace("percentage", "pct"))
            for (t in tries) r.byStat[t]?.let { return it }
        }
        return null
    }
}
