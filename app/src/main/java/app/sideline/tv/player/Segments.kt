package app.sideline.tv.player

import app.sideline.tv.data.Net
import app.sideline.tv.data.Tmdb
import app.sideline.tv.data.obj
import app.sideline.tv.data.s
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Intro, recap and credits times for an episode or movie, from IntroDB (introdb.app: a free, community-checked
 * database). Only used when the times are known; nothing is guessed.
 */
object Segments {
    data class Seg(val startMs: Long, val endMs: Long)
    data class Info(val intro: Seg? = null, val recap: Seg? = null, val credits: Seg? = null) {
        val isEmpty get() = intro == null && recap == null && credits == null
    }

    private const val API = "https://api.introdb.app"
    private val imdbCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private suspend fun imdbFor(tmdb: String, isTv: Boolean): String? {
        val k = (if (isTv) "tv:" else "m:") + tmdb
        imdbCache[k]?.let { return it }
        if (!Tmdb.configured) return null
        val id = try {
            if (isTv) Tmdb.get("tv/$tmdb/external_ids").obj()?.s("imdb_id") else Tmdb.get("movie/$tmdb").obj()?.s("imdb_id")
        } catch (e: Exception) { null }
        return id?.takeIf { it.startsWith("tt") }?.also { imdbCache[k] = it }
    }

    suspend fun forEpisode(seriesTmdb: String, season: Int, episode: Int): Info? {
        val imdb = imdbFor(seriesTmdb, true) ?: return null
        return fetch("imdb_id=$imdb&season=$season&episode=$episode", "imdb=$imdb&season=$season&episode=$episode")
    }

    suspend fun forMovie(tmdb: String): Info? {
        val imdb = imdbFor(tmdb, false) ?: return null
        return fetch("imdb_id=$imdb", "imdb=$imdb")
    }

    private suspend fun fetch(q: String, legacy: String): Info? {
        val info = try { parse(Net.getJson("$API/segments?$q")) } catch (e: Exception) { null }
        if (info != null && !info.isEmpty) return info
        // Older intro-only route: {"start": 2.5, "end": 58.0}.
        val intro = try {
            val o = Net.getJson("$API/intro?$legacy").obj()
            val s = o?.let { num(it, "start") }; val e = o?.let { num(it, "end") }
            if (s != null && e != null && e > s) Seg(s, e) else null
        } catch (e: Exception) { null }
        return intro?.let { Info(intro = it) } ?: info
    }

    /** Reads the times wherever they are in the reply (object per segment, or a list with a type each). */
    private fun parse(root: JsonElement?): Info {
        val found = HashMap<String, Seg>()
        fun kind(t: String?): String? {
            val x = t?.lowercase() ?: return null
            return when {
                x.contains("intro") || x.contains("opening") -> "intro"
                x.contains("recap") -> "recap"
                x.contains("outro") || x.contains("credit") || x.contains("ending") -> "credits"
                else -> null
            }
        }
        fun visit(e: JsonElement?, hint: String?) {
            when (e) {
                is JsonObject -> {
                    val k = kind(e.s("segment_type") ?: e.s("type") ?: e.s("segment") ?: hint)
                    val s = num(e, "start"); val en = num(e, "end")
                    if (k != null && s != null && en != null && en > s) found.putIfAbsent(k, Seg(s, en))
                    for ((key, v) in e) if (v is JsonObject || v is JsonArray) visit(v, key)
                }
                is JsonArray -> e.forEach { visit(it, hint) }
                else -> {}
            }
        }
        visit(root, null)
        return Info(found["intro"], found["recap"], found["credits"])
    }

    /** "start"/"end" in seconds, milliseconds ("_ms") or "hh:mm:ss". */
    private fun num(o: JsonObject, base: String): Long? {
        for ((k, v) in o) {
            val key = k.lowercase()
            if (!key.startsWith(base)) continue
            val p = v as? JsonPrimitive ?: continue
            val str = p.content
            val isMs = key.endsWith("ms")
            val secs: Double? = if (str.contains(':')) {
                str.split(':').mapNotNull { it.toDoubleOrNull() }.fold(0.0) { a, x -> a * 60 + x }
            } else str.toDoubleOrNull()?.let { if (isMs) it / 1000 else it }
            if (secs != null) return (secs * 1000).toLong()
        }
        return null
    }
}
