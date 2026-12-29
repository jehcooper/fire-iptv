package app.sideline.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Queued episodes have no known duration until playback starts. */
@Serializable
data class ProgressEntry(
    /** "movie:acc:id" or "ep:acc:episodeId" — same key the player uses for resume positions. */
    val key: String,
    /** "movie" or "episode" */
    val kind: String,
    val accountId: String,
    /** Movie name, or series name for episodes. */
    val title: String,
    val subtitle: String = "",
    val image: String? = null,
    val position: Long,
    val duration: Long,
    val updated: Long,
    val streamId: Int = 0,
    val ext: String = "mp4",
    val seriesId: Int = 0,
    val episodeId: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val plot: String? = null,
) {
    val queued: Boolean get() = kind == "episode" && duration == 0L && position == 0L
    val fraction: Float get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    fun toMovie() = Movie(accountId, streamId, title, image, "", ext, null)
    fun toEpisode() = Episode(accountId, episodeId, subtitle.substringAfter("· ", subtitle), season, episode, ext, image, plot)
}

internal fun episodeComplete(position: Long, duration: Long) =
    duration > 0 && position > duration - minOf(300_000L, duration / 10)

internal fun queuedEpisode(series: Series, e: Episode, time: Long) = ProgressEntry(
    key = "ep:${e.accountId}:${e.id}", kind = "episode", accountId = e.accountId,
    title = series.name, subtitle = "S${e.season} E${e.number} · ${e.title}",
    image = series.cover ?: e.image, position = 0L, duration = 0L, updated = time,
    ext = e.ext, seriesId = series.seriesId, episodeId = e.id, season = e.season,
    episode = e.number, plot = e.plot
)

internal fun episodeTarget(episodes: List<Episode>, pending: ProgressEntry?, watched: (Episode) -> Boolean): Episode? {
    val regular = episodes.filter { it.season > 0 }.sortedWith(compareBy({ it.season }, { it.number }))
    val current = episodes.firstOrNull { it.id == pending?.episodeId && !watched(it) }
    if (current != null) return current
    val last = regular.indexOfLast(watched)
    return regular.getOrNull(last + 1) ?: if (regular.isEmpty()) episodes.firstOrNull { !watched(it) } else null
}

internal fun progressAfter(list: List<ProgressEntry>, e: ProgressEntry, next: ProgressEntry?, finished: Boolean): List<ProgressEntry> {
    val series = e.kind == "episode"
    val rest = list.filterNot { it.key == e.key || (series && it.kind == "episode" &&
        it.seriesId == e.seriesId && it.accountId == e.accountId) }
    val keep = when {
        finished -> next
        e.position >= 60_000 -> e
        series -> return list
        else -> null
    }
    return if (keep == null) rest else (listOf(keep) + rest).take(40)
}

/** "Continue watching": newest first; one entry per movie and one per series (its latest episode). */
class WatchProgress(context: Context) {
    private val sp = context.getSharedPreferences(Profiles.store("progress"), Context.MODE_PRIVATE)
    private val resume = context.getSharedPreferences(Profiles.store("resume"), Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(ProgressEntry.serializer())

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<ProgressEntry>> = _entries

    private val _shelf = MutableStateFlow(runCatching {
        sp.getString("cloudShelf",null)?.let { json.decodeFromString(ser,it) }
    }.getOrNull() ?: _entries.value)
    val shelf: StateFlow<List<ProgressEntry>> = _shelf
    private var mirrored = sp.contains("cloudShelf")

    @Synchronized fun useLocalShelf() {
        mirrored = false
        sp.edit().remove("cloudShelf").apply()
        _shelf.value = _entries.value
    }

    private fun load(): List<ProgressEntry> = try {
        sp.getString("list", null)?.let { json.decodeFromString(ser, it) } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    private fun save(list: List<ProgressEntry>) {
        if (mirrored) {
            val before = _entries.value.associateBy { it.groupKey }
            val after = list.associateBy { it.groupKey }
            val changed = (before.keys + after.keys).filter { before[it] != after[it] }.toSet()
            _shelf.value = traktShelf(list, _shelf.value, changed)
            sp.edit().putString("cloudShelf",json.encodeToString(ser,_shelf.value)).apply()
        } else _shelf.value = list
        _entries.value = list
        sp.edit().putString("list", json.encodeToString(ser, list)).apply()
    }

    // Re-read local state under the same lock as the player before committing a network snapshot.
    @Synchronized fun reconcile(incoming: List<ProgressEntry>, completed: Map<String, Long>, guarded: Set<String>, mirror: Boolean = false) {
        val old = _entries.value
        val blocked = dismissed().toMutableMap()
        for (entry in incoming) {
            val key = entry.key
            blocked[key] = maxOf(blocked[key] ?: 0L, sp.getLong("finished:$key",0L))
        }
        val rows = reconcileProgress(old, incoming, completed, blocked, guarded)
        val edit = resume.edit()
        val finished = old.filter { it.groupKey !in guarded && (completed[it.key] ?: -1L) >= it.updated }
        for (item in finished) edit.remove(item.key)
        for (item in rows) if (item !in old) edit.putLong(item.key, item.position)
        edit.apply()
        val done = ((_done.value + finished.map { it.key }) - rows.filterNot { it.queued }.map { it.key }).takeLastSet()
        if (done != _done.value) {
            _done.value = done
            sp.edit().putStringSet("done", done).apply()
        }
        if (old != rows) save(rows)
        if (mirror) {
            mirrored = true
            val cloud = reconcileProgress(emptyList(), incoming, completed, blocked, guarded)
            _shelf.value = traktShelf(rows, cloud, guarded)
            sp.edit().putString("cloudShelf",json.encodeToString(ser,_shelf.value)).apply()
        } else useLocalShelf()
    }

    private fun Set<String>.takeLastSet() = if (size > 3000) drop(size - 3000).toSet() else this

    @Synchronized fun update(e: ProgressEntry, next: ProgressEntry? = null) {
        val finished = episodeComplete(e.position, e.duration)
        if (finished) {
            sp.edit().putLong("finished:${e.key}",e.updated).apply()
            markDone(e.key)
        } else if (e.position >= 60_000 && e.key in _done.value) setDone(e.key, false)
        val result = progressAfter(_entries.value, e, next, finished)
        if (result != _entries.value) save(result)
    }

    // Restore an already-started series on first visit after upgrading, respecting dismissals.
    @Synchronized fun restoreNext(series: Series, episode: Episode) {
        val entry = queuedEpisode(series, episode, 0L)
        if (_entries.value.any { it.kind == "episode" && it.accountId == series.accountId && it.seriesId == series.seriesId }) return
        merge(entry)
    }

    @Synchronized fun remove(key: String) = save(_entries.value.filter { it.key != key })

    /** Titles you removed from Continue watching (key → when): a sync can't bring back an older place for them. */
    private fun dismissed(): Map<String, Long> =
        sp.getStringSet("dismissed", emptySet())!!.mapNotNull { v -> v.substringBeforeLast('|').let { k -> v.substringAfterLast('|').toLongOrNull()?.let { k to it } } }.toMap()

    /** You removed it by hand: gone here, on Trakt, and not restored by later syncs. */
    @Synchronized fun dismiss(key: String) {
        val e = _entries.value.firstOrNull { it.key == key }
        remove(key)
        val keys = listOfNotNull(key, e?.takeIf { it.kind == "episode" }?.let { "series:${it.accountId}:${it.seriesId}" })
        val now = System.currentTimeMillis()
        val set = dismissed().filterKeys { it !in keys }.map { (k, t) -> "$k|$t" }.toMutableSet()
        keys.forEach { set.add("$it|$now") }
        sp.edit().putStringSet("dismissed", set).apply()
        Trakt.forgetPlayback(key)
    }

    /** Adds a place saved on another device (via Trakt), kept in date order; replaces older ones for the same title. */
    @Synchronized fun merge(e: ProgressEntry) {
        val d = dismissed()
        val t = maxOf(d[e.key] ?: 0L, if (e.kind == "episode") d["series:${e.accountId}:${e.seriesId}"] ?: 0L else 0L)
        if (t > 0 && e.updated <= t) return
        val rest = _entries.value.filter { it.key != e.key && !(e.kind == "episode" && it.kind == "episode" && it.seriesId == e.seriesId && it.accountId == e.accountId) }
        save((rest + e).sortedByDescending { it.updated }.take(40))
    }

    private val _done = MutableStateFlow(sp.getStringSet("done", emptySet())!!.toSet())
    /** Keys of movies/episodes you watched to the end (for ✓ marks). */
    val done: StateFlow<Set<String>> = _done
    /** Mark watched (also leaves Continue watching) or unwatched, by hand. */
    @Synchronized fun setDone(key: String, done: Boolean) {
        if (done) { markDone(key); remove(key) }
        else if (key in _done.value) {
            val d = _done.value - key
            _done.value = d
            sp.edit().putStringSet("done", d).apply()
        }
    }
    private fun markDone(key: String) {
        if (key in _done.value) return
        val d = (_done.value + key).let { if (it.size > 3000) it.drop(it.size - 3000).toSet() else it }
        _done.value = d
        sp.edit().putStringSet("done", d).apply()
    }
}
