package app.sideline.tv.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.sideline.tv.data.Net
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pause and rewind for live TV. The live stream is saved to the stick as it arrives (in 8 MB pieces) and the
 * player plays from those pieces, so you can pause, go back, and catch up to live. Still one connection to the
 * provider. Only the last 30 minutes are kept (less if the stick is short of space), and everything is deleted
 * when you change channel or leave the player — and again whenever the app starts, in case it was closed abruptly.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Timeshift(private val dir: File, private val url: String) {
    companion object {
        const val KEEP_MS = 30 * 60_000L
        private const val SEG_BYTES = 8L * 1024 * 1024
        /** Deletes any saved live TV (called when the app starts and when the player closes). */
        fun wipe(cacheDir: File) { File(cacheDir, "timeshift").deleteRecursively() }
    }

    private class Seg(val start: Long, val file: File) {
        @Volatile var length = 0L
        var raf: RandomAccessFile? = null
    }

    private val segs = CopyOnWriteArrayList<Seg>()
    /** (time, byte offset) about once a second, to turn "30 seconds ago" into a place in the saved stream. */
    private val marks = ArrayList<LongArray>()
    @Volatile var written = 0L; private set
    @Volatile var failed: IOException? = null; private set
    @Volatile private var stopped = false
    @Volatile private var call: Call? = null
    private val maxBytes: Long
    private val thread: Thread

    init {
        dir.deleteRecursively(); dir.mkdirs()
        // Leave at least 400 MB free on the stick; never more than 3 GB.
        val free = try { android.os.StatFs(dir.path).availableBytes } catch (e: Exception) { 1_000_000_000L }
        maxBytes = (free - 400L * 1024 * 1024).coerceIn(64L * 1024 * 1024, 3L * 1024 * 1024 * 1024)
        thread = Thread({ download() }, "timeshift").apply { isDaemon = true; start() }
    }

    private fun download() {
        var failures = 0
        val buf = ByteArray(64 * 1024)
        while (!stopped) {
            try {
                val c = Net.http.newCall(Request.Builder().url(url).build())
                call = c
                if (stopped) { c.cancel(); return }
                c.execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val input = r.body?.byteStream() ?: throw IOException("empty")
                    while (!stopped) {
                        val n = input.read(buf)
                        if (n < 0) throw IOException("stream ended")
                        if (n == 0) continue
                        append(buf, n)
                        failures = 0
                    }
                }
            } catch (e: IOException) {
                if (stopped) return
                failures++
                if (failures > 3) { failed = e; return }
                try { Thread.sleep(1000L * failures) } catch (_: InterruptedException) { return }
            }
        }
    }

    private fun append(b: ByteArray, n: Int) {
        var seg = segs.lastOrNull()
        if (seg == null || seg.length >= SEG_BYTES) {
            seg = Seg(written, File(dir, "seg_${written}.ts")).also { segs.add(it) }
        }
        java.io.FileOutputStream(seg.file, true).use { it.write(b, 0, n) }
        seg.length += n
        written += n
        val now = System.currentTimeMillis()
        synchronized(marks) {
            if (marks.isEmpty() || now - marks.last()[0] >= 1000) marks.add(longArrayOf(now, written - n))
            // Drop what's older than 30 minutes or over the space limit (keep at least two pieces).
            while (segs.size > 2) {
                val first = segs[0]
                val firstEndTime = timeAtLocked(first.start + first.length)
                if (now - firstEndTime < KEEP_MS && written - first.start <= maxBytes) break
                segs.removeAt(0)
                first.raf?.let { try { it.close() } catch (_: Exception) {} }
                first.file.delete()
                marks.removeAll { it[1] < segs[0].start }
            }
        }
    }

    val oldest: Long get() = segs.firstOrNull()?.start ?: 0L

    private fun timeAtLocked(offset: Long): Long {
        var t = marks.firstOrNull()?.get(0) ?: System.currentTimeMillis()
        for (m in marks) { if (m[1] <= offset) t = m[0] else break }
        return t
    }

    /** When (wall-clock) the byte at [offset] arrived. */
    fun timeAt(offset: Long): Long = synchronized(marks) { timeAtLocked(offset) }

    /** The saved-stream position for a moment in time (clamped to what's kept). */
    fun offsetAt(timeMs: Long): Long = synchronized(marks) {
        var o = oldest
        for (m in marks) { if (m[0] <= timeMs) o = m[1] else break }
        maxOf(o, oldest)
    }

    /** Oldest moment still saved. */
    val oldestTime: Long get() = timeAt(oldest)

    /** Reads saved bytes at [offset]; 0 = not arrived yet, -1 = that part was already deleted. */
    fun read(offset: Long, b: ByteArray, off: Int, len: Int): Int {
        if (offset >= written) return 0
        val seg = segs.lastOrNull { it.start <= offset } ?: return -1
        if (offset < oldest) return -1
        val within = offset - seg.start
        val avail = (seg.length - within).coerceAtMost(len.toLong()).toInt()
        if (avail <= 0) return 0
        val raf = seg.raf ?: RandomAccessFile(seg.file, "r").also { seg.raf = it }
        synchronized(raf) {
            raf.seek(within)
            return raf.read(b, off, avail).coerceAtLeast(0)
        }
    }

    fun stop() {
        stopped = true
        try { call?.cancel() } catch (_: Exception) {}
        thread.interrupt()
        segs.forEach { s -> try { s.raf?.close() } catch (_: Exception) {} }
        segs.clear()
        dir.deleteRecursively()
    }

    /** What the player reads from: "timeshift://live?o=<offset>". Waits at the live edge for new data. */
    inner class Source : BaseDataSource(true) {
        private var pos = 0L
        private var uri: Uri? = null
        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            pos = maxOf(dataSpec.uri.getQueryParameter("o")?.toLongOrNull() ?: oldest, oldest) + dataSpec.position
            transferStarted(dataSpec)
            return C.LENGTH_UNSET.toLong()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            var waited = 0L
            while (true) {
                val n = this@Timeshift.read(pos, buffer, offset, length)
                if (n > 0) { pos += n; bytesTransferred(n); return n }
                if (n < 0) pos = oldest                                   // fell behind what's kept: jump to the oldest
                else {
                    if (stopped) return C.RESULT_END_OF_INPUT
                    failed?.let { if (pos >= written) throw it }
                    if (waited > 15_000) throw IOException("no data from the provider for 15 s")
                    try { Thread.sleep(25) } catch (e: InterruptedException) { throw InterruptedIOException() }
                    waited += 25
                }
            }
        }
        override fun getUri(): Uri? = uri
        override fun close() { if (uri != null) { uri = null; transferEnded() } }
    }

    val factory: DataSource.Factory get() = DataSource.Factory { Source() }
}
