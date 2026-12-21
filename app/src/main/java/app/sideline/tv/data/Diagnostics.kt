package app.sideline.tv.data

import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener

/** Process-local snapshot. Never store a media item, URI, account or raw exception. */
object Diagnostics {
    private class Sample(val kind: String) {
        val meter = PlaybackMeter(SystemClock.elapsedRealtime())
        var video = "—"
        var audio = "—"
        var decoder = "—"
        var error = 0
        var dropped = 0
    }
    private var last: Sample? = null
    private val recent = ArrayDeque<Sample>()
    private var startMs = 0L
    @Volatile private var ready: String? = null
    fun launchStarted() { startMs = SystemClock.elapsedRealtime() }
    @Synchronized fun liveReady(cached: Boolean) {
        if (ready == null && startMs != 0L) {
            ready = "${SystemClock.elapsedRealtime() - startMs} ms • " + if (cached) "saved" else "network"
        }
    }

    fun performance(): String = buildString {
        val repo = app.sideline.tv.SidelineApp.repo
        appendLine("Live list ready  ${ready ?: "not loaded"}")
        appendLine("${repo.channels.value.size} channels • ${repo.movies.value.size} movies • ${repo.series.value.size} series")
        val (hits, requests, size) = repo.guideStats()
        appendLine("Basic guide  $hits hits • $requests fetches • $size cached")
        if (recent.isEmpty()) append("Play a channel or title to collect timings.")
        else recent.groupBy { it.kind }.forEach { (kind, rows) ->
            val times = rows.map { it.meter.firstMs() }.filter { it >= 0L }.sorted()
            val mid = times.size / 2
            val median = if (times.isEmpty()) "—" else "${(times[mid]+times[(times.size-1)/2])/2} ms"
            appendLine("$kind  •  ${times.size}/${rows.size} first frames  •  median $median")
            appendLine("   ${rows.sumOf { it.meter.stalls() }} rebuffers  •  ${rows.count { it.error != 0 }} with errors")
        }
    }.trimEnd()

    class Monitor(private val player: ExoPlayer) : Player.Listener, AnalyticsListener {
        private var sample: Sample? = null
        private var seeking = false
        init {
            player.addListener(this)
            player.addAnalyticsListener(this)
        }
        fun begin(kind: String) {
            finish()
            seeking = false
            sample = Sample(kind).also {
                last = it
                if (recent.size == 20) recent.removeFirst()
                recent.addLast(it)
            }
        }
        fun finish() {
            sample?.meter?.state(false, SystemClock.elapsedRealtime())
            sample = null
        }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) seeking = player.playbackState == Player.STATE_BUFFERING
        }
        override fun onEvents(player: Player, events: Player.Events) {
            val s = sample ?: return
            if (player.playbackState != Player.STATE_BUFFERING) seeking = false
            s.meter.state(!seeking && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING, SystemClock.elapsedRealtime())
        }
        override fun onRenderedFirstFrame() {
            sample?.meter?.frame(SystemClock.elapsedRealtime())
        }
        override fun onPlayerError(error: PlaybackException) { sample?.error = error.errorCode }
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            sample?.decoder = decoderName.filter { it.isLetterOrDigit() || it in "._-" }.take(48)
        }
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            sample?.let { it.dropped += droppedFrames }
        }
        override fun onEvents(player: Player, events: AnalyticsListener.Events) {
            val s = sample ?: return
            fun codec(mime: String?) = mime?.substringAfter('/')?.filter { it.isLetterOrDigit() || it in ".-" }?.take(16) ?: "?"
            this.player.videoFormat?.let { f ->
                s.video = codec(f.sampleMimeType) + if (f.width > 0 && f.height > 0) "  ${f.width} × ${f.height}" else ""
            }
            this.player.audioFormat?.let { s.audio = codec(it.sampleMimeType) }
        }
    }

    fun report(build: Int): String = buildString {
        appendLine("Empire TV • $build   /   Android API ${android.os.Build.VERSION.SDK_INT}")
        val s = last
        if (s == null) appendLine("Play a channel, replay, movie or native clip first.")
        else {
            val t = s.meter
            val first = if (t.firstMs() < 0) "not recorded" else "${t.firstMs()} ms"
            appendLine("${s.kind}   /   First frame $first")
            appendLine("Video  ${s.video}   /   Audio  ${s.audio}")
            appendLine("Decoder  ${s.decoder}")
            appendLine("Rebuffers  ${t.stalls()}   /   ${t.stalledMs(SystemClock.elapsedRealtime())} ms")
            appendLine("Dropped frames  ${s.dropped}   /   Error  ${if (s.error == 0) "none" else s.error.toString()}")
        }
        val rt = Runtime.getRuntime()
        val mb = 1024 * 1024
        appendLine("App heap  ${(rt.totalMemory()-rt.freeMemory())/mb} of ${rt.maxMemory()/mb} MB")
        val entries = CrashLog.entries.value
        append("Log  ${entries.size} entries   /   ${entries.count { it.kind.startsWith("Crash") }} crashes")
    }
}
