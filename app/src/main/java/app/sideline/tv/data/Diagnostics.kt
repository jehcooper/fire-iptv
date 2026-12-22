package app.sideline.tv.data

import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener

/** Process-local snapshot. Never store a media item, URI, account or raw exception. */
object Diagnostics {
    private class Sample(val kind: String) {
        val meter = PlaybackMeter(SystemClock.elapsedRealtime())
        var resumed = false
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
    private var fast = 0
    private var parsed = 0
    @Synchronized fun cacheRead(compact: Boolean) {
        if (compact) fast++ else parsed++
    }
    @Synchronized fun liveReady(cached: Boolean, liveStart: Long, readEnd: Long) {
        if (ready != null || startMs == 0L) return
        val now = SystemClock.elapsedRealtime()
        val source = when {
            !cached -> "network"
            fast > 0 && parsed == 0 -> "fast cache"
            fast > 0 -> "mixed cache"
            else -> "saved JSON"
        }
        ready = "${now-startMs} ms • $source\nSetup ${liveStart-startMs} • Read ${readEnd-liveStart} • List ${now-readEnd} ms"
    }

    private fun median(values: List<Long>): String {
        val times = values.filter { it >= 0L }.sorted()
        val mid = times.size / 2
        return if (times.isEmpty()) "—" else "${(times[mid]+times[(times.size-1)/2])/2} ms"
    }

    fun performance(): String = buildString {
        val repo = app.sideline.tv.SidelineApp.repo
        appendLine("Live list ready  ${ready ?: "not loaded"}")
        appendLine("${repo.channels.value.size} channels • ${repo.movies.value.size} movies • ${repo.series.value.size} series")
        val (hits, requests, size) = repo.guideStats()
        appendLine("Basic guide  $hits hits • $requests fetches • $size cached")
        if (recent.isEmpty()) append("Play a channel or title to collect timings.")
        else recent.groupBy { it.kind }.forEach { (kind, rows) ->
            val now = SystemClock.elapsedRealtime()
            val play = rows.map { it.meter.playMs() }
            val frames = rows.map { it.meter.firstMs() }
            val active = rows.sumOf { it.meter.activeMs(now) } / 1000
            val wait = rows.sumOf { it.meter.stalledMs(now) }
            appendLine("$kind  •  ${play.count { it >= 0 }}/${rows.size} played  •  ${active}s active")
            appendLine("Median frame ${median(frames)}  •  play ${median(play)}")
            appendLine("${rows.sumOf { it.meter.stalls() }} stalls (${wait} ms)  •  ${rows.count { it.error != 0 }} with errors")
        }
        val starts = recent.filter { it.kind == "On demand" }.takeLast(4)
        if (starts.isNotEmpty()) {
            appendLine("On demand • newest first • ms from start request")
            fun ms(value: Long) = if (value < 0) "—" else value.toString()
            for (s in starts.asReversed()) {
                val m = s.meter
                appendLine("${if (s.resumed) "Resume" else "Start"} • ${s.video} • play ${ms(m.playMs())}")
                appendLine("Request ${ms(m.requestMs())} • open ${ms(m.openedMs())} • data ${ms(m.dataMs())}")
                appendLine("Decoder ${ms(m.decoderMs())} • frame ${ms(m.firstMs())}")
            }
        }
    }.trimEnd()

    class Monitor(private val player: ExoPlayer) : Player.Listener, AnalyticsListener {
        @Volatile private var sample: Sample? = null
        init {
            player.addListener(this)
            player.addAnalyticsListener(this)
        }
        // Bind to this attempt only. A previous loader may finish after a subtitle restart.
        fun transferListener(): TransferListener? {
            val meter = sample?.takeIf { it.kind == "On demand" }?.meter ?: return null
            return object : TransferListener {
                override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                    if (isNetwork) meter.request(SystemClock.elapsedRealtime())
                }
                override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                    if (isNetwork) meter.opened(SystemClock.elapsedRealtime())
                }
                override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                    if (isNetwork && bytesTransferred > 0 && meter.dataMs() < 0) meter.data(SystemClock.elapsedRealtime())
                }
                override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
            }
        }
        fun begin(kind: String, resumed: Boolean = false) {
            finish()
            sample = Sample(kind).also {
                it.resumed = resumed
                last = it
                if (recent.size == 20) recent.removeFirst()
                recent.addLast(it)
            }
        }
        fun finish() {
            sample?.meter?.state(false, false, SystemClock.elapsedRealtime())
            sample = null
        }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                sample?.meter?.seek(SystemClock.elapsedRealtime())
            }
        }
        override fun onEvents(player: Player, events: Player.Events) {
            val s = sample ?: return
            s.meter.state(player.isPlaying, player.playWhenReady && player.playbackState == Player.STATE_BUFFERING &&
                player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE, SystemClock.elapsedRealtime())
        }
        override fun onRenderedFirstFrame() {
            sample?.meter?.frame(SystemClock.elapsedRealtime())
        }
        override fun onPlayerError(error: PlaybackException) { sample?.error = error.errorCode }
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            sample?.meter?.decoder(initializedTimestampMs)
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
            val now = SystemClock.elapsedRealtime()
            val play = if (t.playMs() < 0) "not recorded" else "${t.playMs()} ms"
            appendLine("Playing after $play • ${t.activeMs(now)/1000}s active")
            appendLine("Video  ${s.video}   /   Audio  ${s.audio}")
            appendLine("Decoder  ${s.decoder}")
            appendLine("Stalls  ${t.stalls()} / ${t.stalledMs(now)} ms  •  Seeks  ${t.seeks()} / ${t.seekMs(now)} ms")
            appendLine("Dropped frames  ${s.dropped}   /   Error  ${if (s.error == 0) "none" else s.error.toString()}")
        }
        val rt = Runtime.getRuntime()
        val mb = 1024 * 1024
        appendLine("App heap  ${(rt.totalMemory()-rt.freeMemory())/mb} of ${rt.maxMemory()/mb} MB")
        val entries = CrashLog.entries.value
        append("Log  ${entries.size} entries   /   ${entries.count { it.kind.startsWith("Crash") }} crashes")
    }
}
