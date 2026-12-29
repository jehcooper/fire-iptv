package app.sideline.tv.data

import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// Store only metadata. Never persist a playback URL, login or Trakt token in the outbox.
@Serializable
internal data class PlaybackEvent(
    val key: String, val libraryKey: String, val name: String, val year: Int?,
    val season: Int?, val number: Int?, val fraction: Float, val finished: Boolean, val at: Long
)

internal class PlaybackOutbox(private val sp: SharedPreferences) {
    private val codec = ListSerializer(PlaybackEvent.serializer())
    private val records = runCatching {
        Json.decodeFromString(codec, sp.getString("events", null) ?: "[]")
    }.getOrDefault(emptyList()).associateBy { it.key }.toMutableMap()

    @Synchronized fun snapshot() = records.values.sortedBy { it.at }
    @Synchronized fun enqueue(event: PlaybackEvent) {
        if ((records[event.key]?.at ?: 0) > event.at) return
        records[event.key] = event
        save()
    }
    @Synchronized fun acknowledge(event: PlaybackEvent) {
        if (records[event.key] == event) {
            records.remove(event.key)
            save()
        }
    }
    @Synchronized fun clear() { records.clear(); sp.edit().clear().apply() }
    private fun save() {
        sp.edit().putString("events", Json.encodeToString(codec, records.values.toList())).apply()
    }
}

internal val ProgressEntry.groupKey get() =
    if (kind == "episode") "series:$accountId:$seriesId" else key

// A successful Trakt snapshot controls the shelf. Retain active and unsent playback
// until acknowledged, even if the account has no corresponding remote pause yet.
internal fun traktShelf(local: List<ProgressEntry>, remote: List<ProgressEntry>, protected: Set<String>) =
    (local.filter { it.groupKey in protected } + remote.filterNot { it.groupKey in protected })
        .sortedWith(compareByDescending<ProgressEntry> { it.updated }.thenBy { it.title })
        .distinctBy { it.groupKey }.take(40)

internal fun retryDelayMs(value: String?, now: Long): Long {
    val seconds = value?.trim()?.toLongOrNull()
    if (seconds != null) return seconds.coerceIn(1L, Long.MAX_VALUE / 2000) * 1000L
    val date = value?.let { runCatching {
        java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz",java.util.Locale.US).parse(it)?.time
    }.getOrNull() }
    return date?.let { (it - now).coerceAtLeast(1000L) } ?: 60_000L
}

internal fun newerPlayback(paused: Long, completed: Long, local: Long, dismissed: Long) =
    paused > maxOf(completed, local, dismissed)

internal fun nextAfterWatch(episodes: List<Episode>, season: Int, number: Int, seen: Set<String>): Episode? =
    episodes.firstOrNull { it.season > 0 && (it.season > season || it.season == season && it.number > number) &&
        "${it.season}:${it.number}" !in seen }

// Pick a single winner per series, independent of the order returned by Trakt.
internal fun reconcileProgress(
    local: List<ProgressEntry>, incoming: List<ProgressEntry>, completed: Map<String, Long>,
    dismissed: Map<String, Long>, guarded: Set<String>
): List<ProgressEntry> {
    val rows = local.associateBy { it.groupKey }.toMutableMap()
    for (item in local) {
        if (item.groupKey !in guarded && (completed[item.key] ?: -1L) >= item.updated)
            rows.remove(item.groupKey)
    }
    for (item in incoming) {
        val group = item.groupKey
        if (group in guarded) continue
        val previous = rows[group]
        if (item.queued && previous != null && !previous.queued && previous.key == item.key) continue
        if (newerPlayback(item.updated, completed[item.key] ?: 0L, previous?.updated ?: 0L,
                maxOf(dismissed[item.key] ?: 0L, dismissed[group] ?: 0L))) rows[group] = item
    }
    return rows.values.sortedByDescending { it.updated }.take(40)
}
