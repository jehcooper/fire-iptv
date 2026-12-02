package app.sideline.tv.sports

import app.sideline.tv.data.Net
import app.sideline.tv.data.arr
import app.sideline.tv.data.obj
import app.sideline.tv.data.s
import kotlinx.serialization.json.JsonObject

/**
 * A team at a glance: last 5 results, next 3 games (ESPN's team schedule), and key numbers with their
 * league rank, worked out from the standings tables the app already downloads.
 */
object TeamInfo {
    data class Stat(val label: String, val value: String, val rank: Int?, val of: Int)
    data class Info(val last: List<Game>, val next: List<Game>, val stats: List<Stat>, val error: String? = null)

    private val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    private fun time(s: String?) = try { if (s == null) 0L else synchronized(iso) { iso.parse(s.take(16))?.time ?: 0L } } catch (e: Exception) { 0L }

    suspend fun load(l: League, row: StandRow): Info {
        val stats = statsFor(l, row)
        val events = try {
            val base = "https://site.api.espn.com/apis/site/v2/sports/${l.path}/teams/${row.teamId}/schedule"
            val main = Net.getJson(base).obj()?.get("events").arr()?.mapNotNull { it.obj() }.orEmpty()
            // Soccer lists upcoming fixtures separately.
            val fixtures = if (l.path.startsWith("soccer")) try {
                Net.getJson("$base?fixture=true").obj()?.get("events").arr()?.mapNotNull { it.obj() }.orEmpty()
            } catch (e: Exception) { emptyList() } else emptyList()
            (main + fixtures).mapNotNull { game(l, it) }.distinctBy { it.id }.sortedBy { it.startMillis }
        } catch (e: Exception) { return Info(emptyList(), emptyList(), stats, "Couldn't get the schedule from ESPN.") }
        val last = events.filter { it.isFinal }.takeLast(5).reversed()
        val next = events.filter { !it.isFinal && it.state != "postponed" }.take(3)
        return Info(last, next, stats)
    }

    private fun game(l: League, ev: JsonObject): Game? {
        val comp = ev["competitions"].arr()?.firstOrNull().obj() ?: return null
        val type = comp["status"].obj()?.get("type").obj() ?: ev["status"].obj()?.get("type").obj()
        val state = type?.s("state") ?: if (type?.s("completed") == "true") "post" else "pre"
        val cps = comp["competitors"].arr()?.mapNotNull { it.obj() }.orEmpty().mapNotNull { c ->
            val t = c["team"].obj() ?: return@mapNotNull null
            val score = c["score"].obj()?.let { it.s("displayValue") ?: it.s("value")?.substringBefore(".0") } ?: c.s("score") ?: ""
            Competitor(
                id = t.s("id") ?: c.s("id") ?: "", name = t.s("displayName") ?: t.s("name") ?: "",
                shortName = t.s("shortDisplayName") ?: t.s("name") ?: "", abbr = t.s("abbreviation") ?: "",
                logo = t["logos"].arr()?.firstOrNull().obj()?.s("href") ?: t.s("logo"),
                color = t.s("color"), score = score, home = c.s("homeAway") == "home",
            )
        }
        if (cps.size != 2) return null
        return Game(
            id = ev.s("id") ?: return null, leagueId = l.id, title = ev.s("shortName") ?: ev.s("name") ?: "",
            startMillis = time(ev.s("date")), state = state,
            detail = type?.let { it.s("shortDetail") ?: it.s("detail") } ?: "", competitors = cps, broadcasts = emptyList(),
        )
    }

    /** Key numbers ranked across every team in the league's tables (1 = best). */
    private fun statsFor(l: League, row: StandRow): List<Stat> {
        val all = Standings.cached(l.id).flatMap { it.rows }.distinctBy { it.teamId }
        if (all.isEmpty()) return emptyList()
        val n = all.size
        fun rank(sel: (StandRow) -> Double?, higherBetter: Boolean): Int? {
            val mine = sel(row) ?: return null
            val vals = all.mapNotNull(sel)
            return 1 + vals.count { if (higherBetter) it > mine else it < mine }
        }
        val sport = l.path.substringBefore('/')
        val word = when (sport) { "hockey", "soccer" -> "Goals"; "baseball" -> "Runs"; else -> "Points" }
        fun perGame(v: Int?, r: StandRow) = if (v == null || r.gp <= 0) null else v.toDouble() / r.gp
        val out = ArrayList<Stat>()
        out += Stat("Record", row.record, rank({ if (it.points != null) it.points.toDouble() else it.pct }, true), n)
        row.points?.let { out += Stat("Points", "$it", rank({ it.points?.toDouble() }, true), n) }
        perGame(row.pf, row)?.let { v -> out += Stat("$word scored / game", "%.1f".format(v), rank({ perGame(it.pf, it) }, true), n) }
        perGame(row.pa, row)?.let { v -> out += Stat("$word allowed / game", "%.1f".format(v), rank({ perGame(it.pa, it) }, false), n) }
        if (row.pf != null && row.pa != null) {
            val d = row.pf - row.pa
            out += Stat("Difference", (if (d > 0) "+" else "") + d, rank({ r -> if (r.pf != null && r.pa != null) (r.pf - r.pa).toDouble() else null }, true), n)
        }
        if (row.confRecord.isNotBlank()) out += Stat("Conference", row.confRecord, null, n)
        if (row.homeRec.isNotBlank()) out += Stat("Home", row.homeRec, null, n)
        if (row.awayRec.isNotBlank()) out += Stat("Away", row.awayRec, null, n)
        if (row.last10.isNotBlank()) out += Stat("Last 10", row.last10, null, n)
        if (row.streak.isNotBlank()) out += Stat("Streak", row.streak, null, n)
        return out
    }
}
