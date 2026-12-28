package app.sideline.tv.data

import android.content.Context
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Keeps a record of problems so they can be fixed:
 * - a crash (the app closed) is saved before the app closes;
 * - a problem in background work (downloads, syncing) is saved and the app keeps running.
 * Shown in Settings → About and on the phone remote page. The last 12 entries are kept.
 */
object CrashLog {
    data class Entry(val time: Long, val build: Int, val kind: String, val where: String, val text: String, val count: Int = 1) {
        val label get() = if (count > 1) "$kind ×$count" else kind
    }

    private lateinit var file: File
    private var build = 0
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    private const val SEP = "\n=====\n"

    /** For background work: records the problem; the app carries on. */
    val handler = CoroutineExceptionHandler { _, e -> if (e !is CancellationException) record(e, "Background problem (app kept running)", "background task") }

    fun install(ctx: Context) {
        file = File(ctx.filesDir, "crashlog.txt")
        build = try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
        } catch (e: Exception) { 0 }
        _entries.value = load()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val onScreenThread = t === Looper.getMainLooper().thread
            try { record(e, if (onScreenThread) "Crash (the app closed)" else "Background problem (app kept running)", t.name) } catch (_: Throwable) {}
            // A problem on the screen's thread can't be recovered from safely: let the app close (it restarts cleanly).
            // Elsewhere (downloads, syncing) the app keeps running.
            if (onScreenThread || e is OutOfMemoryError) previous?.uncaughtException(t, e)
        }
    }

    /** A plain note (no crash), e.g. what the player saw when a video had sound but no picture. */
    @Synchronized
    fun note(kind: String, where: String, text: String) {
        if (!::file.isInitialized) return
        save(merge(_entries.value, Entry(System.currentTimeMillis(), build, kind, where, text)))
    }

    private fun save(list: List<Entry>) {
        _entries.value = list
        try {
            file.writeText(encode(list))
        } catch (_: Exception) {}
    }

    /** A problem that was caught and skipped (a key press, a screen's data load, a button action). */
    fun skipped(e: Throwable, where: String) = record(e, "Problem skipped (app kept running)", where)

    @Synchronized
    fun record(e: Throwable, kind: String, where: String) {
        if (!::file.isInitialized) return
        val trace = e.stackTraceToString().lines().take(28).joinToString("\n")
        save(merge(_entries.value, Entry(System.currentTimeMillis(), build, kind, where, trace)))
    }

    internal fun merge(old: List<Entry>, entry: Entry): List<Entry> {
        val signature = entry.text.lineSequence().take(5).toList()
        val (same, other) = old.partition {
            it.build == entry.build && it.kind == entry.kind && it.text.lineSequence().take(5).toList() == signature
        }
        return listOf(entry.copy(count = entry.count + same.sumOf { it.count })) + other.take(11)
    }

    internal fun encode(list: List<Entry>) = list.joinToString(SEP) {
        "${it.time}|${it.build}|${it.kind}|${it.where}|${it.count}\n${it.text}"
    }

    internal fun decode(raw: String) = raw.split(SEP).mapNotNull { block ->
        val head = block.substringBefore('\n').split('|')
        if (head.size < 4) null
        else Entry(head[0].toLongOrNull() ?: 0, head[1].toIntOrNull() ?: 0, head[2], head[3],
            block.substringAfter('\n', ""), head.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(1) ?: 1)
    }

    private fun load(): List<Entry> = try {
        if (!file.exists()) emptyList() else decode(file.readText())
    } catch (e: Exception) { emptyList() }

    fun clear() { _entries.value = emptyList(); try { file.delete() } catch (_: Exception) {} }

    /** Plain-text copy (phone page). */
    fun asText(): String = _entries.value.joinToString("\n\n") { e ->
        "${java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(e.time))} · build ${e.build} · ${e.label} · ${e.where}\n${e.text}"
    }.ifBlank { "No problems recorded." }
}
