package app.sideline.tv.player

import app.sideline.tv.ui.fracIn

import androidx.compose.ui.input.key.onPreviewKeyEvent
import app.sideline.tv.ui.tryFocus
import app.sideline.tv.ui.SafeEffect

import app.sideline.tv.data.Diagnostics
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import app.sideline.tv.ui.setSafeContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C as MC
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.sideline.tv.data.OpenSubtitles
import app.sideline.tv.ui.FocusCard
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.Channel
import app.sideline.tv.data.EpgItem
import app.sideline.tv.data.MovieInfo
import app.sideline.tv.data.ProgressEntry
import app.sideline.tv.data.MovieInfoService
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import app.sideline.tv.data.Net
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import app.sideline.tv.sports.Leagues
import app.sideline.tv.sports.Situation
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.focus.FocusRequester
import app.sideline.tv.ui.focusRequester
import app.sideline.tv.sports.AlertKind
import app.sideline.tv.sports.Game
import app.sideline.tv.sports.GameMatcher
import app.sideline.tv.sports.ScoreAlert
import app.sideline.tv.ui.Chip
import app.sideline.tv.ui.RatingBadge
import app.sideline.tv.ui.LiveDetailsFull
import app.sideline.tv.ui.LiveStrip
import app.sideline.tv.ui.hasLiveStrip
import app.sideline.tv.ui.TvDialog
import app.sideline.tv.ui.C
import app.sideline.tv.ui.Pill
import app.sideline.tv.ui.ScorePopupHost
import app.sideline.tv.ui.SidelineTheme
import app.sideline.tv.ui.timeOf
import coil.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Live keys: ▲▼ change channel · ◀ previous channel · OK shows info · ⏪ watch from start (catch-up) · ≡ games & pinned scores.
 * Movies/episodes: OK or Play pauses · ◀▶ skip 10s/30s · rewind/fast-forward keys work too.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private val repo get() = SidelineApp.repo
    private val prefs get() = SidelineApp.prefs

    private var queue: List<Channel> = emptyList()
    private var current by mutableStateOf<Channel?>(null)
    private var previous: Channel? = null
    private var title by mutableStateOf("")
    private var subtitle by mutableStateOf("")
    private var showInfo by mutableStateOf(true)
    private var toast by mutableStateOf<String?>(null)
    private var epg by mutableStateOf<List<EpgItem>>(emptyList())
    private var live by mutableStateOf(true)
    private var catchUp by mutableStateOf(false)
    private var position by mutableLongStateOf(0L)
    private var duration by mutableLongStateOf(0L)
    private var vodKey: String? = null
    private var vodItem: Play.Item.Vod? = null
    private var vodUrl: String? = null
    private var bar by mutableStateOf(false)
    private var timeline by mutableStateOf(false)
    private var button by mutableStateOf(0)
    private var barTick by mutableStateOf(0)
    @Volatile private var offsetMs = 0
    private var timing by mutableStateOf(0)
    private var adjusting by mutableStateOf(false)
    private var playing by mutableStateOf(false)
    private var subsPanel by mutableStateOf(false)
    private var subsInitDone = false
    private var subsRecoveryTried = false
    private var externalSub: java.io.File? = null
    private var playerView: PlayerView? = null
    private var paused by mutableStateOf(false)
    private var gamesPanel by mutableStateOf(false)
    /** OK while watching live: channel list over the picture. */
    private var channelPanel by mutableStateOf(false)
    /** When live TV was paused (ms), or null if not paused. */
    private var pausedAt by mutableStateOf<Long?>(null)
    /** "Game starting" prompt: OK = watch it, Menu = pin the score. */
    private var prompt by mutableStateOf<ScoreAlert?>(null)
    private var promptJob: Job? = null
    /** TV-guide reminder that just came due: OK = switch to that channel. */
    private var reminder by mutableStateOf<app.sideline.tv.data.Reminder?>(null)
    private var details by mutableStateOf<MovieInfo?>(null)
    private val tried = mutableSetOf<String>()
    private var infoJob: Job? = null
    private var toastJob: Job? = null
    private var stallJob: Job? = null
    /** Automatic reconnects of the current live channel (reset once it has played smoothly for 30 s). */
    private var retries = 0
    private var onBackup = false
    private var reconnectJob: Job? = null
    private var steadyJob: Job? = null
    private var epgJob: Job? = null

    // ---- pause & rewind live (saved for 30 minutes) ----
    private var ts: Timeshift? = null
    private var livePicture = false
    private var tsBaseTime = 0L
    private var behindMs by mutableLongStateOf(0L)
    // ---- the game on this channel: stats panel, catch me up ----
    private var curGame by mutableStateOf<Game?>(null)
    private var statsOn by mutableStateOf(true)
    private var catchUpGame by mutableStateOf<Game?>(null)
    private val caughtUp = HashSet<String>()
    private var menuDownAt = 0L
    private var menuLong = false
    // ---- skip intro/credits, next episode, remote guide ----
    private var segs: Segments.Info? = null
    private var skipLabel by mutableStateOf<String?>(null)
    private var nextLabel by mutableStateOf<String?>(null)
    private var nextIn by mutableStateOf(10)
    private var nextEp: Pair<app.sideline.tv.data.Episode, app.sideline.tv.data.Series>? = null
    private var nextCancelled = false
    private var keysCard by mutableStateOf<String?>(null)
    private var frameMatched = false

    companion object {
        /** The player that's open now (if any). */
        @Volatile var open: java.lang.ref.WeakReference<PlayerActivity>? = null
    }

    @Volatile private var metrics: Diagnostics.Monitor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open?.get()?.takeIf { it !== this }?.stopForHandoff()
        open = java.lang.ref.WeakReference(this)
        app.sideline.tv.data.SpeedTest.playbackStarted()
        val item = Play.pending
        if (item == null) { finish(); return }

        // Subtitles: convert them while loading the file (Media3's default), and also let the text renderer
        // decode raw subtitle formats itself. Without the second part, some files/subtitle sources make the
        // player stop with ERROR_CODE_FAILED_RUNTIME_CHECK.
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildTextRenderers(
                context: android.content.Context, output: TextOutput, outputLooper: android.os.Looper,
                extensionRendererMode: Int, out: java.util.ArrayList<Renderer>,
            ) {
                val text = TextRenderer(output, outputLooper).apply { experimentalSetLegacyDecodingEnabled(true) }
                out.add(SubtitleClock(text) { offsetMs })
            }
        }
        // If the stick's first choice of video decoder won't start, try the next one instead of failing.
        renderers.setEnableDecoderFallback(true)
        // Big enough buffer to hold about 5 minutes of a paused live channel (the fallback for pausing when the
        // 30-minute saved copy isn't running): up to 160 MB, but never more than 30% of the memory Android lets
        // the app use, so a big buffer can't run the stick out of memory (that closes the app).
        val bufferBytes = minOf(160L * 1024 * 1024, (Runtime.getRuntime().maxMemory() * 0.30).toLong())
            .coerceAtLeast(32L * 1024 * 1024).toInt()
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 330_000, 2_500, 5_000)
            .setTargetBufferBytes(bufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val http = OkHttpDataSource.Factory(Net.http)
        val streams = if (item is Play.Item.Vod) androidx.media3.datasource.DataSource.Factory {
            http.createDataSource().apply {
                metrics?.transferListener()?.let { addTransferListener(it) }
            }
        } else http
        player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(
                // DefaultDataSource: streams go through OkHttp, but local files (downloaded subtitles) can be read too.
                // Using OkHttp alone made downloaded subtitles fail with ERROR_CODE_FAILED_RUNTIME_CHECK.
                DefaultMediaSourceFactory(DefaultDataSource.Factory(this, streams))
                    .experimentalParseSubtitlesDuringExtraction(true),
            )
            .build()
        metrics = Diagnostics.Monitor(player)
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (live && !catchUp && !inactive) livePicture = true
            }
            override fun onPlayerError(error: PlaybackException) {
                livePicture = false
                if (inactive || isFinishing) return
                try {
                    // Movies/episodes: if subtitles are on, assume they caused it — turn them off and carry on.
                    if (!live && !subsRecoveryTried && subtitlesActive()) {
                        subsRecoveryTried = true
                        recoverWithoutSubtitles()
                        return
                    }
                    // HLS fell too far behind the live point (e.g. after a long pause): jump back to live.
                    if (live && !catchUp && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                        player.seekToDefaultPosition(); player.prepare(); player.playWhenReady = true
                        flash("Back to live")
                        return
                    }
                    val detail = (error.cause?.message ?: error.message ?: "").take(80)
                    handleFailure(error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ') +
                        if (detail.isNotBlank()) ": $detail" else "")
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onPlayerError") }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                try {
                    paused = !playWhenReady
                    updateAwake()
                    if (!live && foreground && player.playbackState == Player.STATE_READY) {
                        if (!playWhenReady) saveResume()
                        traktScrobble(if (playWhenReady) "start" else "pause")
                    }
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onPlayWhenReadyChanged") }
            }
            override fun onTracksChanged(tracks: Tracks) {
                try {
                    // First time a movie/episode's tracks are known: apply the subtitles-on/off preference.
                    if (!live && !subsInitDone && !tracks.isEmpty) { subsInitDone = true; autoSubtitles() }
                    if (!live && !frameMatched) matchFrameRate(tracks)
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onTracksChanged") }
            }
            override fun onPlaybackStateChanged(state: Int) {
                try {
                    updateAwake()
                    stallJob?.cancel()
                    if (state == Player.STATE_BUFFERING && live && !catchUp) {
                        // A live stream stuck buffering this long is treated as dropped → reconnect.
                        stallJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(12_000); handleFailure("stalled") }
                    }
                    steadyJob?.cancel()
                    if (state == Player.STATE_READY && live) steadyJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(30_000); retries = 0 }
                    if (state == Player.STATE_READY && !live && !traktStarted && player.playWhenReady) traktScrobble("start")
                    if (state == Player.STATE_ENDED && !live && !catchUp && vodItem != null && !inactive && !isFinishing) {
                        completeVod()
                        if (nextLabel == null || countdown?.isActive != true) finish()
                    }
                    if (state == Player.STATE_ENDED && live && !catchUp) handleFailure("ended")
                } catch (e: Exception) { app.sideline.tv.data.CrashLog.skipped(e, "player event: onPlaybackStateChanged") }
            }
        })

        when (item) {
            is Play.Item.Live -> { queue = item.queue; tune(item.channel,game=item.game) }
            is Play.Item.Vod -> {
                vodItem = item
                live = false
                vodKey = item.key
                title = item.title
                subtitle = item.subtitle
                val resume = if (item.fromStart) 0L else getSharedPreferences(app.sideline.tv.data.Profiles.store("resume"), MODE_PRIVATE).getLong(item.key, 0L)
                val position = if (resume > 60_000) resume else 0L
                start(item.url, positionMs = position)
                if (position > 0) flash("Resuming where you left off")
                loadSegments(item)
                // Details for the pause screen.
                val mv = item.movie
                if (mv != null) lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { details = MovieInfoService.get(mv) }
                else if (!item.plot.isNullOrBlank()) details = MovieInfo(title = item.subtitle, plot = item.plot, poster = item.image)
                showInfoBriefly()
            }
            is Play.Item.CatchUp -> { current = item.channel; catchUp = true; title = item.title; start(item.url) }
        }

        val ui = getSharedPreferences("player_ui", MODE_PRIVATE)
        statsOn = false
        val kind = if (item is Play.Item.Vod) "vod44" else "live"
        if (!ui.getBoolean("keys_$kind", false)) {
            ui.edit().putBoolean("keys_$kind", true).apply()
            keysCard = kind
            lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(15_000); keysCard = null }
        }

        // A phone asking to connect: show its code here too.
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            app.sideline.tv.data.PhoneRemote.pairCode.collect { code ->
                if (code != null) { toast = "📱 Phone remote code: $code"; toastJob?.cancel(); toastJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(60_000); toast = null } }
            }
        }
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            SidelineApp.reminders.due.collect { r ->
                reminder = r
                promptJob?.cancel()
                promptJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(60_000); reminder = null }
            }
        }
        setSafeContent {
            SidelineTheme {
                val subtitleSize by prefs.subsSize.collectAsState()
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                playerView = this
                                // Readable TV subtitles: white text on a soft dark box, a little larger than default.
                                subtitleView?.setStyle(
                                    CaptionStyleCompat(android.graphics.Color.WHITE, 0x99000000.toInt(), android.graphics.Color.TRANSPARENT,
                                        CaptionStyleCompat.EDGE_TYPE_NONE, android.graphics.Color.WHITE, null),
                                )
                                keepScreenOn = true
                                player = this@PlayerActivity.player
                            }
                        },
                        update = { view ->
                            view.subtitleView?.apply {
                                setApplyEmbeddedFontSizes(false)
                                setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION *
                                    (app.sideline.tv.data.subtitleSizes[subtitleSize] ?: 1.15f))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    PositionTicker()
                    InfoOverlay()
                    PauseOverlay()
                    ToastOverlay()
                    PinnedTicker()
                    StartPrompt()
                    ReminderPrompt()
                    ScorePopupHost(mode=if(live && !catchUp) "live" else "vod", watching=if(live && !catchUp) curGame?.id else null)
                    if (gamesPanel) GamesPanel()
                    if (channelPanel) ChannelPanel()
                    app.sideline.tv.ui.ChannelMenuHost()
                    app.sideline.tv.ui.ConfirmHost()
                    if (subsPanel) SubtitlesPanel()
                    if (adjusting) AdjustmentPanel()
                    LiveExtras()
                }
            }
        }
    }

    // ---------- playback ----------

    private fun start(url: String, subtitle: java.io.File? = null, positionMs: Long = 0L) {
        if (inactive || isFinishing) return
        reconnectJob?.cancel()
        stopTimeshift()
        player.stop()
        val b = MediaItem.Builder().setUri(url)
        if (url.contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (subtitle != null) {
            b.setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(subtitle))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage(prefs.subsLang.value)
                    .setLabel("OpenSubtitles")
                    .setSelectionFlags(MC.SELECTION_FLAG_DEFAULT)
                    .build(),
            ))
        }
        if (!live) vodUrl = url
        metrics?.begin(if (catchUp) "Catch-up" else if (live) "Live TV" else "On demand", resumed = positionMs > 0)
        if (positionMs > 0) player.setMediaItem(b.build(), positionMs) else player.setMediaItem(b.build())
        player.prepare()
        player.playWhenReady = true
    }

    // ---------- subtitles ----------

    private data class TextTrack(val group: Tracks.Group, val index: Int, val label: String, val language: String?) {
        val selected get() = group.isTrackSelected(index)
    }

    private fun textTracks(): List<TextTrack> {
        val tracks = mutableListOf<TextTrack>()
        for (g in player.currentTracks.groups) if (g.type == MC.TRACK_TYPE_TEXT) {
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val label = trackName(f.label, f.language, tracks.size,
                    f.selectionFlags and MC.SELECTION_FLAG_FORCED != 0,
                    f.roleFlags and MC.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0)
                tracks.add(TextTrack(g, i, label, f.language))
            }
        }
        return tracks.zip(uniqueNames(tracks.map { it.label })) { t, name -> t.copy(label = name) }
    }

    private var autoDownload: Job? = null
    private val subtitleFiles by lazy {
        getSharedPreferences(app.sideline.tv.data.Profiles.store("subtitleFiles"), MODE_PRIVATE)
    }
    private fun fileKey() = "${vodKey}|${prefs.subsLang.value}"

    private fun subtitlesActive() = !player.trackSelectionParameters.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT) &&
        (externalSub != null || player.currentTracks.groups.any { it.type == MC.TRACK_TYPE_TEXT && it.isSelected } || prefs.subsOn.value)

    private fun recoverWithoutSubtitles() {
        val url = vodUrl ?: return
        val pos = player.currentPosition
        externalSub = null
        subtitlesOff()
        start(url, null, pos)
        flash("Subtitles caused a playback error on this file, so they're off. Press ▲ for now playing & subtitles.")
    }

    private fun subtitlesOff(userAction: Boolean = false) {
        autoDownload?.cancel()
        subtitleChoice(userAction, false, prefs::setSubsOn)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, true).build()
    }

    private fun selectTrack(t: TextTrack, userAction: Boolean = false) {
        if (userAction) {
            autoDownload?.cancel()
            subsRecoveryTried = false
            listOf("en", "fr", "es", "hi", "de", "pt-br", "ar")
                .firstOrNull { langMatches(t.language, it) }?.let(prefs::setSubsLang)
        }
        val format = t.group.getTrackFormat(t.index)
        val id = if (format.label == "OpenSubtitles" && externalSub != null) "file:${externalSub?.name}"
            else "track:${t.group.mediaTrackGroup.id}:${t.index}:${format.id}:${t.label}:${t.language}"
        loadTiming(id)
        subtitleChoice(userAction, true, prefs::setSubsOn)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index))
            .build()
    }

    private fun langMatches(trackLang: String?, wanted: String): Boolean {
        if (trackLang == null) return false
        val a = trackLang.lowercase().take(2)
        val b = wanted.lowercase().take(2)
        if (a == b) return true
        // Files often tag tracks with 3-letter codes ("eng", "fre"); compare those too.
        return try { java.util.Locale(wanted).isO3Language.equals(trackLang, ignoreCase = true) } catch (_: Exception) { false }
    }

    /** Subtitles on: prefer a built-in track in your language, else fetch one from OpenSubtitles. Off: hide them. */
    private fun autoSubtitles() {
        if (!prefs.subsOn.value) { subtitlesOff(); return }
        val lang = prefs.subsLang.value
        val tracks = textTracks()
        val match = tracks.firstOrNull { langMatches(it.language, lang) }
        when {
            match != null -> selectTrack(match)
            OpenSubtitles.configured && externalSub == null -> autoDownload = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
                try {
                    val saved = subtitleFiles.getInt(fileKey(), -1)
                    if (saved >= 0 && java.io.File(cacheDir, "subs/$saved.srt").length() > 0) {
                        attachOnline(saved)
                        return@launch
                    }
                    val results = searchSubs()
                    val best = results.firstOrNull { !it.hearingImpaired } ?: results.firstOrNull()
                    if (best == null) flash("No ${langName(lang)} subtitles found online") else attachOnline(best.fileId)
                } catch (e: Exception) { flash(e.message ?: "Couldn't get subtitles") }
            }
            tracks.isNotEmpty() -> { selectTrack(tracks.first()); flash("No ${langName(lang)} subtitles in this file. Showing ${tracks.first().label}") }
            else -> flash("No subtitles in this file. Add an OpenSubtitles key in Settings to fetch them online")
        }
    }

    private fun langName(code: String) = java.util.Locale(code).displayLanguage.ifBlank { code }

    private suspend fun searchSubs(): List<OpenSubtitles.Result> {
        val item = vodItem ?: return emptyList()
        val d = details
        val (clean, yearHint) = MovieInfoService.cleanTitle(item.title)
        val title = if (item.season != null) clean else (d?.title?.takeIf { it.isNotBlank() } ?: clean)
        val year = if (item.season != null) null else (d?.year?.takeIf { it.isNotBlank() } ?: yearHint)
        return OpenSubtitles.search(title, year, item.season, item.episode, prefs.subsLang.value)
    }

    private suspend fun attachOnline(fileId: Int, userAction: Boolean = false) {
        val url = vodUrl ?: return
        flash("Loading subtitles…")
        val key = fileKey()
        val file = OpenSubtitles.download(this, fileId)
        if (live || inactive || key != fileKey()) return
        subtitleFiles.edit().putInt(key, fileId).apply()
        subtitleChoice(userAction, true, prefs::setSubsOn)
        loadTiming("file:${file.name}")
        externalSub = file
        subsRecoveryTried = false
        val pos = player.currentPosition
        val wasPlaying = player.playWhenReady
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(MC.TRACK_TYPE_TEXT)
            .setPreferredTextLanguage(prefs.subsLang.value)
            .build()
        start(url, file, pos)
        player.playWhenReady = wasPlaying
        flash("Subtitles on")
    }

    private fun tune(c: Channel, failover: Boolean = false, game: Game? = null) {
        val client = repo.client(c.accountId) ?: return
        if (!failover) {
            tried.clear()
            if (current != null && current?.key != c.key) previous = current
        }
        reconnectJob?.cancel()
        retries = 0
        onBackup = failover
        catchUp = false
        live = true
        offsetMs = 0
        current = c
        title = c.name
        subtitle = repo.categoryName(c)
        tried += c.key
        if (!app.sideline.tv.data.isEventChannel(c.baseName)) prefs.pushRecent(c.key)
        startLive(client.liveUrl(c))
        detectGame(c, if (failover) curGame else game)
        showInfoBriefly()
        epgJob?.cancel()
        epg = emptyList()
        epgJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { epg = repo.epg(c, 3) }
    }

    private var inactive = false
    internal fun stopForHandoff() {
        stopCountdown()
        inactive = true
        stallJob?.cancel(); reconnectJob?.cancel(); steadyJob?.cancel()
        stopTimeshift()
        if (::player.isInitialized) player.stop()
    }

    private fun handleFailure(why: String) {
        if (inactive || isFinishing) return
        stallJob?.cancel()
        steadyJob?.cancel()
        val c = current
        if (live && !catchUp && c != null) {
            livePicture = false
            stopTimeshift()
            // 1) Reconnect the same channel, waiting a bit longer each time. The waits matter with a
            //    1-connection subscription: the provider needs a moment to let go of the dropped connection.
            val waits = if (onBackup) listOf(2, 4) else listOf(1, 2, 4, 6, 8)
            if (retries < waits.size) {
                val wait = waits[retries]
                retries++
                flash("Reconnecting… (try $retries of ${waits.size})")
                player.stop()
                reconnectJob?.cancel()
                reconnectJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
                    delay(wait * 1000L)
                    val client = repo.client(c.accountId) ?: return@launch
                    if (current?.key == c.key) startLive(client.liveUrl(c))
                }
                return
            }
            // 2) Another copy of the channel: same channel number first (e.g. the SD version), then same name.
            player.stop()
            reconnectJob?.cancel()
            reconnectJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
                val backup = repo.backupsFor(c).firstOrNull { it.key !in tried }
                if (current?.key != c.key || !live || catchUp) return@launch
                if (backup == null) {
                    flash("This channel isn't working right now ($why). Press OK on it again or try another.")
                    return@launch
                }
                flash("Stream dropped. Switching to: ${backup.name}")
                delay(1500)
                if (current?.key == c.key && live && !catchUp) tune(backup, failover = true)
            }
        } else {
            flash("Couldn't play this ($why).")
        }
    }

    private fun zap(dir: Int) {
        val c = current ?: return
        if (queue.size < 2) return
        val i = queue.indexOfFirst { it.key == c.key }.coerceAtLeast(0)
        tune(queue[(i + dir + queue.size) % queue.size])
    }

    private fun watchFromStart() {
        val c = current ?: return
        if (!c.hasArchive) { flash("This channel doesn't offer catch-up"); return }
        val now = epg.firstOrNull { it.isNow }
        if (now == null) { flash("No guide info, so can't find the start"); return }
        val minutes = ((now.end - now.start) / 60).toInt().coerceAtLeast(30)
        val url = repo.client(c.accountId)?.timeshiftUrl(c, now.startRaw, minutes)
        if (url == null) { flash("Catch-up isn't available for this programme"); return }
        catchUp = true
        title = "From the start: ${now.title}"
        start(url)
        flash("Watching from the start. Press Back to return to live.")
    }

    /** Jump to the channel showing a game: best match from "Take me to the game". */
    private fun watchGame(g: Game) {
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            val matches = GameMatcher.cached(g.id) ?: GameMatcher.quick(g, repo)
            val top = matches.firstOrNull { it.strong } ?: matches.firstOrNull()
            if (top == null) {
                flash("Couldn't find a channel for ${g.title} yet")
                GameMatcher.prefetch(listOf(g), repo)
                return@launch
            }
            if (!live) leaveVod()
            vodKey = null
            details = null
            queue = matches.map { it.channel }
            gamesPanel = false
            tune(top.channel, game = g)
            flash("Switched to ${top.channel.name}")
        }
    }

    // ---------- pause & rewind live ----------

    private fun startLive(url: String) {
        livePicture = false
        if (inactive || isFinishing) return
        stopTimeshift()
        player.stop()
        if (url.contains(".m3u8")) { start(url); return }
        ts = Timeshift(java.io.File(cacheDir, "timeshift/${System.nanoTime()}"), url)
        playTs(0L)
    }

    private fun playTs(offset: Long) {
        val t = ts ?: return
        livePicture = false
        tsBaseTime = t.timeAt(offset)
        val src = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(t.factory)
            .createMediaSource(MediaItem.fromUri("timeshift://live?o=$offset&n=${System.nanoTime()}"))
        metrics?.begin(if (offset == 0L) "Live TV" else "Time shift")
        player.setMediaSource(src)
        player.prepare()
        player.playWhenReady = true
        pausedAt = null
    }

    private fun stopTimeshift() { ts?.stop(); ts = null; behindMs = 0L }

    private fun liveNowPos() = tsBaseTime + player.currentPosition

    private fun seekLive(delta: Long) {
        val t = ts ?: run { flash("Rewind isn't available on this channel"); return }
        val now = System.currentTimeMillis()
        val target = liveNowPos() + delta
        if (target >= now - 5_000) { playTs(t.offsetAt(now - 3_000)); flash("Back to live"); showInfoBriefly(); return }
        if (delta < 0 && target < t.oldestTime) flash("That's as far back as it goes right now")
        playTs(t.offsetAt(maxOf(target, t.oldestTime)))
        showInfoBriefly()
    }

    // ---------- the game on this channel ----------

    private fun setStats(on: Boolean) {
        statsOn = on
        getSharedPreferences("player_ui", MODE_PRIVATE).edit().putBoolean("stats", on).apply()
        flash(if (on) "Game stats on · Menu to hide" else "Game stats hidden · Menu to show")
    }

    private fun underway(g: Game) = g.competitors.any { (it.score.toIntOrNull() ?: 0) > 0 } ||
        Regex("(2nd|3rd|4th|Q[234]|Half|OT|[5-9]th|Top [2-9]|Bot [1-9]|\\d{2}')").containsMatchIn(g.detail)

    /** Which game this channel is showing (from the game finder), for the stats panel and "Catch me up". */
    private fun detectGame(c: Channel, known: Game?) {
        statsOn=false
        curGame = known
        catchUpGame = null
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            val g = known ?: run {
                val soon = System.currentTimeMillis() + 3600_000L
                val games = SidelineApp.scores.board.value.values.flatten().distinctBy { it.id }
                    .filter { it.isLive || (it.state == "pre" && it.startMillis < soon) }
                games.firstOrNull { g -> GameMatcher.cached(g.id)?.any { it.channel.key == c.key && it.strong } == true }
                    ?: games.filter { g -> GameMatcher.cached(g.id)?.any { it.channel.key == c.key } == true }.singleOrNull()
                    ?: games.filter { it.isLive }.firstOrNull { game ->
                        if(current?.key!=c.key) return@launch
                        GameMatcher.quick(game,repo).any { it.channel.key==c.key && it.strong }
                    }
            }
            if (current?.key != c.key) return@launch
            curGame = g
            if (g != null && g.isLive && g.id !in caughtUp && underway(g) && !prefs.spoilerFree.value) {
                caughtUp += g.id
                catchUpGame = g
                delay(15_000)
                if (catchUpGame?.id == g.id) catchUpGame = null
            }
        }
    }

    @Composable
    private fun LiveExtras() {
        val board by SidelineApp.scores.board.collectAsState()
        val spoilerFree by prefs.spoilerFree.collectAsState()
        fun fresh(g: Game) = board.values.flatten().firstOrNull { it.id == g.id } ?: g
        val g = curGame?.let { fresh(it) }
        if (g != null && statsOn && !spoilerFree && live && !catchUp && !gamesPanel && !channelPanel && catchUpGame == null) app.sideline.tv.ui.GameCentre(g,true){setStats(false)}
        catchUpGame?.let { CatchUpCard(fresh(it)) }
        if (nextLabel == null) skipLabel?.let { SkipPrompt(it) }
        if (!paused) nextLabel?.let { NextEpisodeCard(it, nextIn) }
        keysCard?.let { k ->
            if (k == "vod44") KeysCard("Remote buttons · movies & shows", listOf(
                "OK  /  ⏯" to "Pause and play",
                "◀  ▶" to "Back 10 seconds · forward 30 seconds",
                "▲" to "Now playing & subtitles",
                "OK on a prompt" to "Skip intro, recap or credits; play the next episode",
                "≡" to "Live games & scores",
                "Back" to "Leave (your place is saved)",
            )) else KeysCard("Remote buttons · live TV", listOf(
                "OK" to "Channel list, watch from start, live games",
                "▲  ▼" to "Change channel",
                "◀" to "Back to the last channel",
                "⏯" to "Pause (live TV is saved for 30 minutes)",
                "⏪  ⏩" to "Back / forward 30 seconds; ⏩ catches up to live",
                "≡  (game on)" to "Game stats on or off",
                "Hold ≡" to "Other live games",
                "Back" to "Leave",
            ))
        }
    }

    // ---------- movies & shows: frame rate, skip, next episode ----------

    /** Switches the TV to the film's frame rate (e.g. 24 fps), when the TV supports it. */
    private fun matchFrameRate(tracks: Tracks) {
        if (android.os.Build.VERSION.SDK_INT < 23) return
        val fmt = tracks.groups.firstOrNull { it.type == MC.TRACK_TYPE_VIDEO }?.getTrackFormat(0) ?: return
        val fps = fmt.frameRate
        if (fps <= 1f) return
        frameMatched = true
        @Suppress("DEPRECATION") val d = windowManager.defaultDisplay
        val cur = d.mode
        fun miss(r: Float): Float { val ratio = r / fps; val k = Math.round(ratio); return if (k < 1) 99f else kotlin.math.abs(ratio - k) / k + (k - 1) * 0.001f }
        val best = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .minByOrNull { miss(it.refreshRate) } ?: return
        if (best.modeId == cur.modeId || miss(best.refreshRate) > 0.002f || miss(cur.refreshRate) <= miss(best.refreshRate)) return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun loadSegments(v: Play.Item.Vod) {
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            try {
                val e = v.episodeObj
                val sr = e?.let { ep -> repo.series.value.firstOrNull { it.accountId == ep.accountId && it.seriesId == v.seriesId } }
                val m = v.movie
                val tmdb = when {
                    m != null -> app.sideline.tv.data.Trakt.tmdbFor("movie:${m.key}", m.name, m.year, false)
                    e != null -> app.sideline.tv.data.Trakt.tmdbFor("series:${e.accountId}:${v.seriesId}", sr?.name ?: v.title, sr?.year, true)
                    else -> null
                } ?: return@launch
                segs = if (m != null) Segments.forMovie(tmdb) else e?.let { Segments.forEpisode(tmdb, it.season, it.number) }
            } catch (_: Exception) {}
        }
        val e = v.episodeObj ?: return
        lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            try {
                val sr = repo.series.value.firstOrNull { it.accountId == e.accountId && it.seriesId == v.seriesId } ?: return@launch
                val eps = app.sideline.tv.data.Trakt.episodesOf(sr, 6 * 3600_000L)
                val i = eps.indexOfFirst { it.id == e.id }
                if (i >= 0) {
                    val done = SidelineApp.progress.done.value
                    val remote = SidelineApp.prefs.tmdbIds.value["series:${e.accountId}:${v.seriesId}"]
                    val watched = app.sideline.tv.data.Trakt.watchedEps.value[remote.orEmpty()].orEmpty()
                    eps.drop(i + 1).firstOrNull {
                        Play.episodeKey(it) !in done && "${it.season}:${it.number}" !in watched
                    }?.let { nextEp = it to sr }
                }
            } catch (_: Exception) {}
        }
    }

    private fun checkSegments() {
        val pos = player.currentPosition; val dur = player.duration
        val s = segs
        skipLabel = when {
            s?.intro != null && pos >= s.intro.startMs && pos < s.intro.endMs - 1500 -> "Skip intro"
            s?.recap != null && pos >= s.recap.startMs && pos < s.recap.endMs - 1500 -> "Skip recap"
            s?.credits != null && nextEp == null && vodItem?.movie != null && dur > 0 && pos >= s.credits.startMs && pos < dur - 3000 -> "Skip credits"
            else -> null
        }
        // Next episode: when the credits start (if known), otherwise in the last 20 seconds.
        if (nextEp != null && !nextCancelled && nextLabel == null && dur > 60_000 && player.playWhenReady) {
            val at = s?.credits?.startMs?.takeIf { it in 1 until dur } ?: (dur - 20_000)
            if (pos in at until dur) startCountdown()
        }
    }

    private var countdown: Job? = null
    private var foreground = false

    private fun stopCountdown() {
        countdown?.cancel()
        countdown = null
        nextLabel = null
    }

    private fun startCountdown() {
        if (!foreground || inactive || isFinishing || countdown?.isActive == true) return
        val (e, _) = nextEp ?: return
        bar = false
        nextLabel = "S${e.season} E${e.number} · ${e.title}"
        nextIn = 10
        countdown = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) {
            val timer = EpisodeTimer()
            while (foreground && !inactive && !isFinishing && nextLabel != null) {
                delay(100)
                if (!foreground || inactive || isFinishing || nextLabel == null) return@launch
                nextIn = timer.tick(player.playWhenReady && !paused && !subsPanel && !adjusting)
                if (nextIn == 0) {
                    playNext()
                    return@launch
                }
            }
        }
    }

    private var finalised = false
    private fun completeVod() {
        if (finalised) return
        saveResume(completed = true)
        traktScrobble("stop")
        finalised = true
    }

    private fun playNext() {
        val (e, sr) = nextEp ?: return
        stopCountdown()
        nextCancelled = true
        completeVod()
        Play.episode(this, e, sr.name, sr.seriesId, sr.cover)
        finish()
    }

    private fun cancelNext() {
        stopCountdown()
        nextCancelled = true
        if (finalised) finish() else flash("Staying on this episode")
    }

    private fun doSkip() {
        val s = segs ?: return
        when (skipLabel) {
            "Skip intro" -> s.intro?.let { player.seekTo(it.endMs) }
            "Skip recap" -> s.recap?.let { player.seekTo(it.endMs) }
            "Skip credits" -> { completeVod(); finish() }
        }
        skipLabel = null
    }

    // ---------- remote ----------

    // A key press that goes wrong is skipped and noted in the problem log instead of closing the app.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        app.sideline.tv.ui.EventRemote.handle(this,event) || handleKey(event)
    } catch (e: RuntimeException) {
        app.sideline.tv.data.CrashLog.skipped(e, "remote key (player)"); true
    }

    private fun restartVideo() {
        stopCountdown()
        nextCancelled = false
        skipLabel = null
        vodKey?.let {
            getSharedPreferences(app.sideline.tv.data.Profiles.store("resume"), MODE_PRIVATE)
                .edit().remove(it).apply()
            SidelineApp.progress.dismiss(it)
        }
        player.seekTo(0L)
        position = 0
        player.play()
        bar = false
        showInfo = false
    }

    private fun barKey(event: KeyEvent): Boolean {
        barTick++
        val key = event.keyCode
        if (event.repeatCount > 0 && key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return true
        when (key) {
            KeyEvent.KEYCODE_BACK -> { bar = false; showInfo = false }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> timeline = duration > 0
            KeyEvent.KEYCODE_DPAD_DOWN -> timeline = false
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val left = key == KeyEvent.KEYCODE_DPAD_LEFT
                if (timeline) seekBy(if (left) -10_000L else 30_000L)
                else button = (button + if (left) -1 else 1).coerceIn(0, 2)
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> when {
                timeline -> togglePause()
                button == 0 -> subsPanel = true
                button == 1 -> restartVideo()
                else -> adjusting = true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> togglePause()
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (!::player.isInitialized) return super.dispatchKeyEvent(event)
        // Menu on a game channel: press = stats on/off, hold = other games.
        if (event.keyCode == KeyEvent.KEYCODE_MENU && live && !catchUp && curGame != null && !gamesPanel && !channelPanel &&
            reminder == null && prompt == null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) { menuDownAt = event.eventTime; menuLong = false }
                else if (!menuLong && event.eventTime - menuDownAt > 600) { menuLong = true; gamesPanel = true }
                return true
            }
            if (event.action == KeyEvent.ACTION_UP) {
                if (!menuLong) setStats(!statsOn)
                menuLong = false
                return true
            }
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val liveMode = live && !catchUp
        if (keysCard != null) { keysCard = null; return true }
        if (catchUpGame != null && event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK)) {
            catchUpGame = null; return true
        }
        val back = event.keyCode == KeyEvent.KEYCODE_BACK
        val action = back || event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        val owner = keyOwner(back, subsPanel || adjusting, bar, nextLabel != null, !live && skipLabel != null,
            reminder != null, prompt != null)
        if (owner == KeyOwner.PANEL) return true // TvDialog dispatches its own keys.
        if (owner == KeyOwner.BAR) return barKey(event)
        if (action && owner == KeyOwner.COUNTDOWN) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { playNext(); return true }
            KeyEvent.KEYCODE_BACK -> { cancelNext(); return true }
        }
        if (action && owner == KeyOwner.SKIP) {
            doSkip(); return true
        }
        if (action && owner == KeyOwner.REMINDER) reminder?.let { r ->
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    reminder = null
                    val c = repo.channel(r.channelKey)
                    if (c == null) flash("That channel isn't in your list any more") else {
                        if (!live) leaveVod()
                        vodKey = null; details = null; vodItem = null
                        queue = listOf(c)
                        tune(c)
                    }
                    return true
                }
                KeyEvent.KEYCODE_BACK -> { reminder = null; return true }
            }
        }
        if (!action || owner == KeyOwner.GAME) prompt?.let { p ->
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { prompt = null; watchGame(p.game); return true }
                KeyEvent.KEYCODE_MENU -> {
                    prompt = null
                    if (p.game.id !in prefs.pinnedGames.value) prefs.togglePin(p.game.id)
                    flash("Pinned ${p.game.title}")
                    return true
                }
                KeyEvent.KEYCODE_BACK -> { prompt = null; return true }
            }
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (liveMode) zap(-1) else if (!live && nextLabel == null && event.repeatCount == 0) {
                    button = 0; timeline = false; bar = true; barTick++
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> if (liveMode) { zap(1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (liveMode) {
                    val p = previous
                    if (p != null) tune(p) else flash("No previous channel yet")
                } else seekBy(-10_000)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (liveMode) showInfoBriefly() else seekBy(30_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (liveMode) { if (ts != null) seekLive(-30_000) else watchFromStart() } else seekBy(-10_000); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (liveMode) seekLive(30_000) else seekBy(30_000); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (liveMode) channelPanel = true else togglePause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); return true }
            KeyEvent.KEYCODE_MENU -> { gamesPanel = true; return true }
            KeyEvent.KEYCODE_BACK -> {
                if (catchUp && current != null && Play.pending is Play.Item.Live) { tune(current!!); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun togglePause() {
        val liveMode = live && !catchUp
        if (!liveMode) {
            player.playWhenReady = !player.playWhenReady
            showInfoBriefly()
            return
        }
        // ---- Live TV ----
        val buffer = ts
        if (pausedAt == null && !canPauseChannel(livePicture, player.isPlaying,
                reconnectJob?.isActive == true, buffer?.written, buffer?.failed != null)) {
            flash("This channel isn't playing yet")
            return
        }
        if (ts != null) {
            // Live TV is being saved: pause and carry on from the same moment (up to 30 minutes later).
            if (player.playWhenReady) {
                player.playWhenReady = false
                pausedAt = System.currentTimeMillis()
                showInfo = true
                flash("Paused. Live TV is being saved — carry on any time in the next 30 minutes.")
            } else {
                pausedAt = null
                player.playWhenReady = true
                showInfoBriefly()
            }
            return
        }
        if (player.playWhenReady) {
            player.playWhenReady = false
            pausedAt = System.currentTimeMillis()
            showInfo = true
            flash(if (current?.hasArchive == true) "Paused. Resume any time (this channel has catch-up)." else "Paused. Resume within about 5 minutes to carry on from here.")
            return
        }
        val c = current
        val since = pausedAt
        pausedAt = null
        val away = if (since == null) 0L else System.currentTimeMillis() - since
        when {
            // Catch-up channel paused for a while: continue from the exact moment via the provider's archive.
            c != null && since != null && c.hasArchive && away > 20_000 -> resumeFromArchive(c, since)
            away <= 5 * 60_000 -> { player.playWhenReady = true; showInfoBriefly() }
            c != null -> { tune(c); flash("Paused for over 5 minutes, so you're back to live.") }
        }
    }

    /** Plays a catch-up channel from [sinceMs] (when you paused), using the provider's archive. */
    private fun resumeFromArchive(c: Channel, sinceMs: Long) {
        val client = repo.client(c.accountId) ?: return
        // The archive wants the provider's local time; work out its offset from a guide entry.
        val sample = epg.firstOrNull { it.startRaw.length >= 16 && it.start > 0 }
        val offsetSec = sample?.let {
            try {
                val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                (f.parse(it.startRaw.substring(0, 16))!!.time / 1000) - it.start
            } catch (_: Exception) { null }
        } ?: (java.util.TimeZone.getDefault().getOffset(sinceMs) / 1000).toLong()
        val local = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(sinceMs + offsetSec * 1000))
        val url = client.timeshiftUrl(c, local, 240)
        if (url == null) { player.playWhenReady = true; return }
        catchUp = true
        val mins = ((System.currentTimeMillis() - sinceMs) / 60_000).coerceAtLeast(1)
        title = "${c.name} · $mins min behind live"
        start(url)
        flash("Carrying on from where you paused. Press Back to jump to live.")
    }

    private fun seekBy(ms: Long) {
        player.seekTo((player.currentPosition + ms).coerceAtLeast(0))
        showInfoBriefly()
    }

    private fun showInfoBriefly() {
        showInfo = true
        infoJob?.cancel()
        infoJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(5_000); if (player.playWhenReady && pausedAt == null) showInfo = false }
    }

    private fun flash(msg: String) {
        toast = msg
        toastJob?.cancel()
        toastJob = lifecycleScope.launch(app.sideline.tv.data.CrashLog.handler) { delay(4_000); toast = null }
    }

    // ---------- keep the screensaver away while playing ----------

    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /**
     * Screen stays on while something is playing or loading (including brief buffering, so the
     * screensaver can't sneak in mid-stream). Paused or stopped: the normal screensaver rules apply.
     */
    private fun updateAwake() {
        val state = player.playbackState
        val awake = player.playWhenReady && state != Player.STATE_IDLE && state != Player.STATE_ENDED
        if (awake) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
                @Suppress("DEPRECATION")
                wakeLock = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ON_AFTER_RELEASE, "sideline:playback",
                ).apply { setReferenceCounted(false); acquire(6 * 3600_000L) }
            }
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    override fun onPause() {
        foreground = false
        if (nextLabel != null) nextCancelled = true
        stopCountdown()
        if (finalised && !isFinishing) finish()
        super.onPause()
        wakeLock?.let { if (it.isHeld) it.release() }
        if (!::player.isInitialized) return
        leaveVod()
        player.pause()
    }

    // ---------- Trakt (only for titles you chose to sync) ----------
    private fun leaveVod() {
        if (live || finalised || vodItem == null) return
        val item = vodItem ?: return
        val ep = item.episodeObj
        val lib = if (ep == null) item.key else "series:${ep.accountId}:${item.seriesId}"
        val traktId = SidelineApp.prefs.tmdbIds.value[lib]
        val synced = app.sideline.tv.data.Trakt.signedIn && (traktId?.let {
            app.sideline.tv.data.Trakt.isSynced(ep != null,it)
        } ?: SidelineApp.prefs.traktSyncAll.value)
        val finished = app.sideline.tv.data.episodeComplete(player.currentPosition,player.duration) ||
            (synced && traktFraction() >= .8f)
        saveResume(completed = finished)
        traktScrobble(if (finished) "stop" else "pause")
    }

    private var checkpointAt = 0L
    private var traktStarted = false
    private fun traktFraction(): Float {
        val d = player.duration
        return if (d > 0) (player.currentPosition.toFloat() / d).fracIn(0f, 1f) else 0f
    }
    private fun traktScrobble(action: String) {
        if (finalised) return
        val v = vodItem ?: return
        if (live) return
        if (action == "start") traktStarted = true else if (!traktStarted) return
        val fraction = if (action == "stop") 1f else traktFraction()
        app.sideline.tv.data.Trakt.scrobble(action, v, fraction)
    }

    private fun saveResume(completed: Boolean = false) {
        if (finalised) return
        vodKey?.let { k ->
            val dur = player.duration
            if (dur <= 0L || !traktStarted) return
            val pos = if (completed) dur else player.currentPosition
            val nearEnd = app.sideline.tv.data.episodeComplete(pos, dur)
            getSharedPreferences(app.sideline.tv.data.Profiles.store("resume"), MODE_PRIVATE).edit().putLong(k, if (nearEnd) 0L else pos).apply()
            // "Continue watching" list.
            val v = vodItem
            if (v != null && dur > 0) {
                val m = v.movie
                val e = v.episodeObj
                val now = System.currentTimeMillis()
                when {
                    m != null -> SidelineApp.progress.update(ProgressEntry(
                        key = k, kind = "movie", accountId = m.accountId, title = details?.title?.takeIf { it.isNotBlank() } ?: m.name,
                        image = m.poster, position = pos, duration = dur, updated = now, streamId = m.streamId, ext = m.ext,
                    ))
                    e != null -> SidelineApp.progress.update(ProgressEntry(
                        key = k, kind = "episode", accountId = e.accountId, title = v.title, subtitle = v.subtitle,
                        image = v.seriesCover ?: e.image, position = pos, duration = dur, updated = now, ext = e.ext,
                        seriesId = v.seriesId, episodeId = e.id, season = e.season, episode = e.number, plot = e.plot,
                    ), if (nearEnd) nextEp?.let { (ep, sr) -> app.sideline.tv.data.queuedEpisode(sr, ep, now) } else null)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (::player.isInitialized) player.play()
    }

    /** Left the app (Home button) while on live TV: let go of the provider connection; tune again on return. */
    private var releasedLive = false

    private var resumePrepared = false
    override fun onStop() {
        super.onStop()
        if (::player.isInitialized) {
            releasedLive = live && !catchUp && current != null
            resumePrepared = !releasedLive && player.currentMediaItem != null
            stopForHandoff()
        }
        if (open?.get() === this) app.sideline.tv.data.ProviderTraffic.playing = false
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing || open?.get() !== this) return
        inactive = false
        app.sideline.tv.data.SpeedTest.playbackStarted()
        if (releasedLive) {
            releasedLive = false
            pausedAt = null
            current?.let { tune(it, game = curGame) }
        } else if (resumePrepared) {
            resumePrepared = false
            player.prepare()
        }
    }

    override fun onDestroy() {
        stopCountdown()
        metrics?.finish()
        super.onDestroy()
        stopTimeshift()
        if (open?.get() === this) { open = null; app.sideline.tv.data.ProviderTraffic.playing = false }
        if (::player.isInitialized) player.release()
    }

    // ---------- overlays ----------

    @Composable
    private fun PositionTicker() {
        SafeEffect(Unit) {
            while (true) {
                position = player.currentPosition
                duration = player.duration.coerceAtLeast(0)
                behindMs = if (ts != null) (System.currentTimeMillis() - liveNowPos()).coerceAtLeast(0) else 0L
                if (!live) {
                    checkSegments()
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (vodItem != null && player.isPlaying && position >= 60_000L && now - checkpointAt >= 30_000L) {
                        checkpointAt = now
                        saveResume()
                    }
                }
                delay(500)
            }
        }
    }

    @Composable
    private fun VodControls(interactive: Boolean) {
        if (duration > 0) {
            Column(Modifier.fillMaxWidth().background(if (timeline && bar) C.Surface2 else Color.Transparent,
                RoundedCornerShape(8.dp)).padding(6.dp)) {
                ProgressBar(position.toFloat() / duration)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmt(position), color = C.Text, fontSize = 15.sp)
                    if (timeline && bar) Text("◀ −10s    OK play / pause    +30s ▶", color = C.Accent, fontSize = 15.sp)
                    Text(remaining(duration, position), color = C.Text, fontSize = 15.sp)
                }
            }
        }
        if (interactive) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Subtitles", "Play from beginning", "Subtitle size and timing").forEachIndexed { i, name ->
                val selected = bar && !timeline && button == i
                Text(name, color = if (selected) C.OnAccent else C.Text, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.background(if (selected) C.Accent else C.Surface2,
                        RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp))
            }
        }
    }

    @Composable
    private fun InfoOverlay() {
        val pinned by prefs.pinnedGames.collectAsState()
        val panel = subsPanel || adjusting
        SafeEffect(bar, panel, playing, paused, barTick) {
            if (bar && !panel && playing && !paused) {
                delay(8000)
                bar = false
                showInfo = false
            }
        }
        val lift = if (!live && !panel && (bar || showInfo || paused))
            (if (bar || paused) 215 else 170) + 84 * ((pinned.size + 2) / 3) else 0
        androidx.compose.runtime.SideEffect {
            playerView?.subtitleView?.translationY = -lift * resources.displayMetrics.density
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            AnimatedVisibility(visible = (showInfo || bar) && !panel && !(paused && !live), enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000), Color(0xF2000000))))
                        .padding(start = 56.dp, end = 56.dp, top = 80.dp, bottom = if (prefs.pinnedGames.value.isEmpty()) 36.dp else (36 + 84 * ((prefs.pinnedGames.value.size + 2) / 3)).dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        current?.let { if (live) app.sideline.tv.ui.ChannelLogo(it.logo, Modifier.size(width = 96.dp, height = 54.dp), it.name) }
                        if (live && current != null) Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (live && !catchUp) {
                                    if (pausedAt != null || paused) Pill("PAUSED", C.Gold) else if (behindMs > 8_000) Pill("${fmt(behindMs)} BEHIND LIVE", C.Gold) else Pill("LIVE", C.Live, Color.White)
                                    Spacer(Modifier.width(10.dp))
                                }
                                if (catchUp) { Pill("CATCH-UP", C.Gold); Spacer(Modifier.width(10.dp)) }
                                Text(title, color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            }
                            if (subtitle.isNotBlank()) Text(subtitle, color = C.Muted, fontSize = 15.sp)
                        }
                        Text(timeOf(System.currentTimeMillis()), color = C.Muted, fontSize = 18.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    if (live && !catchUp) {
                        val now = epg.firstOrNull { it.isNow }
                        val next = now?.let { epg.getOrNull(epg.indexOf(it) + 1) }
                        if (now != null) {
                            Text("${timeOf(now.start * 1000)} – ${timeOf(now.end * 1000)}   ${now.title}", color = C.Text, fontSize = 17.sp, maxLines = 1)
                            val frac = ((System.currentTimeMillis() / 1000 - now.start).toFloat() / (now.end - now.start).coerceAtLeast(1)).fracIn(0f, 1f)
                            ProgressBar(frac)
                        }
                        if (next != null) Text("Next  ${timeOf(next.start * 1000)}  ${next.title}", color = C.Muted, fontSize = 15.sp, maxLines = 1)
                        Text(
                            buildString {
                                append("OK channels   ▲▼ tune   ◀ last   ⏯ ")
                                append(if (pausedAt != null || paused) "resume" else "pause")
                                if (ts != null) append("   ⏪ ⏩ 30s")
                                append(if (curGame != null) "   ≡ stats · hold for games" else "   ≡ games")
                            }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp),
                        )
                    } else {
                        if (!live) VodControls(bar) else if (duration > 0) {
                            ProgressBar(position.toFloat() / duration)
                            Text("${fmt(position)} / ${fmt(duration)}", color = C.Muted, fontSize = 15.sp)
                        }
                        if (!bar) Text(if (player.playWhenReady) "OK pause   ◀ −10s   ▶ +30s   ▲ now playing & subtitles   ≡ games" + (skipLabel?.let { "   OK on \"$it\"" } ?: "")
                            else "Paused · OK to resume",
                            color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        }
    }

    /** Pinned games along the bottom, always visible while watching. */
    @kotlin.OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun PinnedTicker() {
        val pinned by prefs.pinnedGames.collectAsState()
        val board by SidelineApp.scores.board.collectAsState()
        val spoilerFree by prefs.spoilerFree.collectAsState()
        val games = board.values.flatten().distinctBy { it.id }.filter { it.id in pinned }
        if (games.isEmpty()) return
        Box(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = 20.dp), contentAlignment = Alignment.BottomCenter) {
            // Wraps onto extra rows instead of squeezing the last scores off the edge.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                games.forEach { g -> TickerChip(g, spoilerFree) }
            }
        }
    }

    /** One pinned game: league tag, score, clock — plus down, distance and a mini field for live football. */
    @Composable
    private fun TickerChip(g: Game, spoilerFree: Boolean) {
        val league = Leagues.byId(g.leagueId)
        val sit = g.situation
        Column(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xE6131A22)).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(league?.tag ?: "", color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0x332EE59D)).padding(horizontal = 5.dp, vertical = 1.dp))
                Spacer(Modifier.width(8.dp))
                if (g.isLive) { Box(Modifier.size(8.dp).clip(CircleShape).background(C.Live)); Spacer(Modifier.width(8.dp)) }
                if (g.competitors.size == 2) {
                    g.competitors.sortedBy { it.home }.forEachIndexed { i, c ->
                        if (i == 1) Text("–", color = C.Faint, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 6.dp))
                        AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(c.abbr.ifBlank { c.shortName.take(10) }, color = C.Text, fontSize = 14.sp)
                        if (g.isLive && sit?.possessionTeamId != null && sit.possessionTeamId == c.id) Text(" 🏈", fontSize = 12.sp)
                        g.soccer?.let { sc -> val reds = if (c.home) sc.redHome else sc.redAway; if (reds > 0) Text(" " + "🟥".repeat(reds), fontSize = 12.sp) }
                        if (g.state != "pre") {
                            Spacer(Modifier.width(6.dp))
                            Text(if (spoilerFree) "•" else c.score, color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Text(g.title, color = C.Text, fontSize = 14.sp, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Text(if (g.state == "pre" && g.startMillis > 0) timeOf(g.startMillis) else g.detail, color = C.Muted, fontSize = 12.sp, maxLines = 1)
            }
            // For 2 minutes after a score: who scored and assisted.
            val recent by SidelineApp.scores.recentScoring.collectAsState()
            val goal = recent[g.id]?.takeIf { System.currentTimeMillis() - it.second < 120_000 }?.first
            if (goal != null && !spoilerFree) {
                Text("🚨 $goal", color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp).widthIn(max = 520.dp))
            }
            // Second line: football field / hockey shots & power play / soccer possession, plus win probability.
            if (hasLiveStrip(g) && !spoilerFree) {
                Box(Modifier.padding(top = 6.dp)) { LiveStrip(g) }
            }
        }
    }

    /** "Game starting" card: OK to switch to it, Menu to pin the score. */
    @Composable
    private fun StartPrompt() {
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.TopEnd) {
            AnimatedVisibility(visible = prompt != null, enter = fadeIn(), exit = fadeOut()) {
                val p = prompt ?: return@AnimatedVisibility
                Column(
                    Modifier.width(420.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0131A22))
                        .border(2.dp, C.Accent, RoundedCornerShape(16.dp)).padding(18.dp),
                ) {
                    Text(p.headline, color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        p.game.competitors.sortedBy { it.home }.forEach { c ->
                            AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(p.game.title, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    Text("OK  watch it now     ≡  pin the score     Back  dismiss", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }

    @Composable
    private fun ReminderPrompt() {
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.TopEnd) {
            AnimatedVisibility(visible = reminder != null, enter = fadeIn(), exit = fadeOut()) {
                val r = reminder ?: return@AnimatedVisibility
                Column(
                    Modifier.width(420.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0131A22))
                        .border(2.dp, C.Accent, RoundedCornerShape(16.dp)).padding(18.dp),
                ) {
                    Text("🔔 Starting now", color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(r.title, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    Text(r.channelName, color = C.Muted, fontSize = 14.sp)
                    Text("OK  switch to it     Back  dismiss", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }

    /**
     * OK while watching live (like TiviMate): groups on the left, channels with what's on now and a progress
     * bar on the right. OK switches channel; Menu (≡) on a channel = favourite / rename / move / hide.
     */
    @Composable
    private fun ChannelPanel() {
        val clock = app.sideline.tv.ui.rememberProgrammeClock()
        val guideVersion by app.sideline.tv.data.FullGuide.version.collectAsState()
        val favs by prefs.favChannels.collectAsState()
        val favOrder by prefs.favOrder.collectAsState()
        val hiddenCats by prefs.hiddenCats.collectAsState()
        val cats by repo.liveCategories.collectAsState()
        val channels by repo.channels.collectAsState()
        val recentRaw by prefs.recentChannels.collectAsState()
        val recent = remember(recentRaw) { recentRaw.filter { k -> repo.channel(k)?.let { !app.sideline.tv.data.isEventChannel(it.baseName) } ?: false } }
        val cur = current
        val curCat = cur?.let { "${it.accountId}:${it.categoryId}" }
        var group by remember { mutableStateOf(if (queue.size > 1) "__queue" else (curCat ?: "__fav")) }
        val groups = remember(cats, hiddenCats) {
            listOf("__queue" to "▶ Now playing list", "__fav" to "★ Favourites", "__recent" to "⟲ Recent") +
                cats.filter { "live:${it.accountId}:${it.id}" !in hiddenCats }.map { "${it.accountId}:${it.id}" to it.name }
        }
        val list = remember(group, channels, favs, favOrder, recent) {
            when (group) {
                "__queue" -> queue.mapNotNull { repo.channel(it.key) ?: it }
                "__fav" -> prefs.orderedFavs().mapNotNull { repo.channel(it) }
                "__recent" -> recent.mapNotNull { repo.channel(it) }
                else -> channels.filter { "${it.accountId}:${it.categoryId}" == group }
            }
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val curFocus = remember { FocusRequester() }
        SafeEffect(Unit) {
            val i = list.indexOfFirst { it.key == cur?.key }
            if (i > 0) listState.scrollToItem((i - 2).coerceAtLeast(0))
            delay(200)
            try { curFocus.requestFocus() } catch (_: Exception) {}
        }
        TvDialog({ channelPanel = false }, dim = false) {
            androidx.compose.runtime.CompositionLocalProvider(app.sideline.tv.ui.LocalPanelAlpha provides panelAlpha()) {
            Row(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxHeight().width(820.dp).background(panelColor()).padding(start = 28.dp, top = 24.dp, end = 16.dp)) {
                    LazyColumn(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                        if (cur?.hasArchive == true) item(key = "act-start") {
                            app.sideline.tv.ui.CategoryItem("⏮ Watch from start", false, selectOnFocus = false) { channelPanel = false; watchFromStart() }
                        }
                        item(key = "act-games") {
                            app.sideline.tv.ui.CategoryItem("🏟 Live games & scores", false, selectOnFocus = false) { channelPanel = false; gamesPanel = true }
                        }
                        items((groups).distinctBy { it.first }, key = { it.first }) { (k, name) ->
                            app.sideline.tv.ui.CategoryItem(name, group == k) { group = k }
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                        items((list).distinctBy { it.key }, key = { it.key }) { c ->
                            PanelChannelRow(c, c.key == cur?.key, c.key in favs, clock.value, guideVersion,
                                modifier = if (c.key == cur?.key) Modifier.focusRequester(curFocus) else Modifier,
                                onClick = {
                                    channelPanel = false
                                    queue = list
                                    if (c.key != cur?.key) tune(c)
                                },
                                onMenu = { app.sideline.tv.ui.ChannelMenu.open(c, inFavourites = group == "__fav") })
                        }
                    }
                }
            }
            }
        }
    }

    /** Panel background with your chosen see-through level (Settings → Player panels). */
    @Composable
    private fun panelColor(): Color = C.Bg.copy(alpha = panelAlpha())

    @Composable
    private fun panelAlpha(): Float {
        val t by prefs.panelTransparency.collectAsState()
        return (100 - t) / 100f
    }

    @Composable
    private fun PanelChannelRow(c: Channel, playing: Boolean, fav: Boolean, seconds: Long, guideVersion: Int, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
        val schedule by app.sideline.tv.ui.produceSafe(emptyList<EpgItem>(), c.key, c.epgId, guideVersion) {
            delay(150)
            value = repo.epgCached(c)
        }
        val now = app.sideline.tv.data.programmeAt(schedule, seconds)
        FocusCard(onClick = onClick, onMenu = onMenu, modifier = modifier.fillMaxWidth().height(62.dp), scaleOnFocus = 1.02f,
            shape = RoundedCornerShape(10.dp)) { _ ->
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                app.sideline.tv.ui.ChannelLogo(c.logo, Modifier.size(width = 56.dp, height = 32.dp), c.name)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (playing) { Text("▶ ", color = C.Accent, fontSize = 13.sp) }
                        Text(c.name, color = if (playing) C.Accent else C.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (fav) Text("  ★", color = C.Gold, fontSize = 13.sp)
                    }
                    val p = now
                    if (p != null) {
                        Text(p.title, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val frac = ((seconds - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).fracIn(0f, 1f)
                        Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(2.dp).background(C.Surface2)) {
                            Box(Modifier.fillMaxWidth(frac).height(2.dp).background(C.Accent))
                        }
                    }
                }
            }
        }
    }

    /** Menu (≡): live and upcoming games — pin scores, turn on pop-ups, or jump to the game's channel. */
    @Composable
    private fun GamesPanel() {
        val board by SidelineApp.scores.board.collectAsState()
        val pinned by prefs.pinnedGames.collectAsState()
        val first = remember { FocusRequester() }
        val soon = System.currentTimeMillis() + 3 * 3600_000L
        val games = board.values.flatten().distinctBy { it.id }
            .filter { it.isLive || (it.state == "pre" && it.startMillis in 1..soon) || it.id in pinned }
            .sortedWith(compareBy({ it.id !in pinned }, { !SidelineApp.scores.isWatched(it) }, { !it.isLive }, { it.startMillis }))
        SafeEffect(Unit) { SidelineApp.scores.refreshNow(); delay(250); try { first.requestFocus() } catch (_: Exception) {} }

        TvDialog({ gamesPanel = false }, dim = false) {
            androidx.compose.runtime.CompositionLocalProvider(app.sideline.tv.ui.LocalPanelAlpha provides panelAlpha()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                Column(Modifier.fillMaxHeight().width(620.dp).background(panelColor()).padding(28.dp)) {
                    Text("Games", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Live now and starting in the next 3 hours, in your leagues.", color = C.Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    if (games.isEmpty()) Text("No live or upcoming games right now.", color = C.Muted)
                    // Your teams & pinned games first, then everything else grouped by league.
                    val mine = games.filter { it.id in pinned || SidelineApp.scores.isWatched(it) }
                    val rest = games.filter { it !in mine }
                    val leagueOrder = (Leagues.all.map { it.id } + rest.map { it.leagueId }).distinct()
                    val sections = buildList {
                        if (mine.isNotEmpty()) add("★ Your teams & pinned" to mine)
                        rest.groupBy { it.leagueId }.entries.sortedBy { leagueOrder.indexOf(it.key) }
                            .forEach { (lid, list) -> add((Leagues.byId(lid)?.name ?: lid) to list) }
                    }
                    val firstId = sections.firstOrNull()?.second?.firstOrNull()?.id
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                        sections.forEach { (heading, list) ->
                            item(key = "h-$heading") {
                                Text("$heading  (${list.size})", color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 8.dp))
                            }
                            items((list).distinctBy { "$heading-${it.id}" }, key = { "$heading-${it.id}" }) { g ->
                                GameRow(g, pinned, if (g.id == firstId) Modifier.focusRequester(first) else Modifier)
                            }
                        }
                    }
                }
            }
            }
        }
    }

    private fun loadTiming(id: String) {
        val key = "track:$vodKey"
        if (subtitleFiles.getString(key, null) != id) {
            subtitleFiles.edit().putString(key, id).remove("delay:$vodKey").apply()
        }
        timing = subtitleFiles.getInt("delay:$vodKey", 0).coerceIn(-10000, 10000)
        offsetMs = timing
    }

    private fun shift(steps: Int) {
        timing = changeOffset(timing, steps)
        offsetMs = timing
        subtitleFiles.edit().putInt("delay:$vodKey", timing).apply()
    }

    @Composable
    private fun AdjustmentPanel() {
        val size by prefs.subsSize.collectAsState()
        val first = remember { FocusRequester() }
        val initial = remember { size }
        val track = textTracks().firstOrNull { it.selected }
        val mime = track?.group?.getTrackFormat(track.index)?.sampleMimeType.orEmpty()
        val bitmap = mime.contains("pgs") || mime.contains("dvbsubs") || mime.contains("vobsub") ||
            player.currentCues.cues.any { it.bitmap != null }
        TvDialog({ adjusting = false }, dim = false) {
            Box(Modifier.fillMaxSize().panelKeys(), contentAlignment = Alignment.CenterEnd) {
                Column(Modifier.width(350.dp).background(C.Bg).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Subtitle size and timing", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    if (bitmap) Text("This subtitle type can't be resized", color = C.Muted, fontSize = 15.sp)
                    else app.sideline.tv.data.subtitleSizes.keys.forEach { label ->
                        Chip(label, size == label, modifier = if (label == initial) Modifier.focusRequester(first) else Modifier,
                            onClick = { prefs.setSubsSize(label) })
                    }
                    if (track == null) Text("Select a subtitle track to adjust timing.", color = C.Muted, fontSize = 15.sp)
                    else {
                        val direction = if (timing < 0) "earlier" else "later"
                        Text(if (timing == 0) "In sync · 0 s" else "${kotlin.math.abs(timing) / 1000f} s $direction",
                            color = C.Accent, fontSize = 17.sp)
                        Chip("Earlier  −0.5 s", false, modifier = if (bitmap) Modifier.focusRequester(first) else Modifier, onClick = { shift(-1) })
                        Chip("Later  +0.5 s", false, onClick = { shift(1) })
                        Chip("Reset", false, onClick = { shift(0) })
                    }
                }
            }
            SafeEffect(Unit) {
                repeat(12) {
                    androidx.compose.runtime.withFrameNanos { }
                    if (first.tryFocus()) return@SafeEffect
                }
            }
        }
    }

    private fun Modifier.panelKeys() = onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        when (key.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) togglePause()
                true
            }
            else -> false
        }
    }

    @Composable
    private fun SubtitlesPanel() {
        val lang by prefs.subsLang.collectAsState()
        var tracks by remember { mutableStateOf(textTracks()) }
        var results by remember { mutableStateOf<List<OpenSubtitles.Result>?>(null) }
        var status by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val first = remember { FocusRequester() }
        val scope = app.sideline.tv.ui.rememberSafeScope()
        val textOn = !player.trackSelectionParameters.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT)
        val active = tracks.indexOfFirst { textOn && it.selected }
        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        SafeEffect(active) {
            list.scrollToItem(if (active < 0) 0 else active + 2)
            repeat(12) {
                androidx.compose.runtime.withFrameNanos { }
                if (first.tryFocus()) return@SafeEffect
            }
        }
        TvDialog({ subsPanel = false }, dim = false) {
            androidx.compose.runtime.CompositionLocalProvider(app.sideline.tv.ui.LocalPanelAlpha provides 1f) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                Column(Modifier.panelKeys().fillMaxHeight().width(560.dp).background(C.Bg).padding(28.dp)) {
                    Text("Subtitles", color = C.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 40.dp)) {
                        item {
                            Chip(if (active < 0) "✓ Off" else "Off", active < 0, modifier = if (active < 0) Modifier.focusRequester(first) else Modifier, onClick = {
                                subtitlesOff(true); subsPanel = false
                            })
                        }
                        if (tracks.isNotEmpty()) item { Text("In this file", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                        items(tracks, key = { "t:" + it.label }) { t ->
                            val on = textOn && t.selected
                            Chip(if (on) "✓ ${t.label}" else t.label, on, modifier = if (on) Modifier.focusRequester(first) else Modifier, onClick = { selectTrack(t, true); subsPanel = false })
                        }
                        item {
                            Text("Online (OpenSubtitles, ${langName(lang)})", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                        }
                        if (!OpenSubtitles.configured) item {
                            Text("Add your free OpenSubtitles key in Settings → Subtitles to search online.", color = C.Faint, fontSize = 14.sp)
                        } else if (results == null) item {
                            Chip(if (busy) "Searching…" else "🔍 Find subtitles online", false, onClick = {
                                if (busy) return@Chip
                                busy = true; status = ""
                                scope.launch {
                                    try { results = searchSubs(); if (results!!.isEmpty()) status = "Nothing found for this title." }
                                    catch (e: Exception) { status = e.message ?: "Search failed" }
                                    busy = false
                                }
                            })
                        } else {
                            items((results!!.take(15)).distinctBy { it.fileId }, key = { "s:" + it.fileId }) { r ->
                                FocusCard(onClick = {
                                    if (busy) return@FocusCard
                                    busy = true; status = "Downloading…"
                                    scope.launch {
                                        try { autoDownload?.cancel(); attachOnline(r.fileId, true); subsPanel = false }
                                        catch (e: Exception) { status = e.message ?: "Download failed" }
                                        busy = false
                                    }
                                }, modifier = Modifier.fillMaxWidth(), scaleOnFocus = 1.02f) { _ ->
                                    Column(Modifier.padding(12.dp)) {
                                        Text(r.release, color = C.Text, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("${r.downloads} downloads" + if (r.hearingImpaired) " · for hard of hearing" else "", color = C.Faint, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        if (status.isNotBlank()) item { Text(status, color = C.Gold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
            }
            }
        }
        // Tracks can change after an online subtitle is attached.
        SafeEffect(player.currentTracks) { tracks = textTracks() }
    }

    @Composable
    private fun GameRow(g: Game, pinned: Set<String>, watchModifier: Modifier) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Surface.copy(alpha = app.sideline.tv.ui.LocalPanelAlpha.current)).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (g.isLive) { Pill("LIVE", C.Live, Color.White); Spacer(Modifier.width(8.dp)) }
                Text(g.title, color = C.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
                if (g.state != "pre" && g.competitors.size == 2 && !prefs.spoilerFree.value)
                    Text(g.competitors.sortedBy { it.home }.joinToString(" – ") { it.score }, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Text(if (g.state == "pre" && g.startMillis > 0) "Starts ${timeOf(g.startMillis)}" else g.detail, color = C.Muted, fontSize = 13.sp)
            if (!prefs.spoilerFree.value) LiveDetailsFull(g)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Chip("▶ Watch", true, onClick = { watchGame(g) }, modifier = watchModifier)
                Chip(if (g.id in pinned) "📌 Unpin" else "📌 Pin", g.id in pinned, onClick = { prefs.togglePin(g.id) })
                val alerts = app.sideline.tv.ui.alertsEnabled(g)
                Chip(if (alerts) "🔔 On" else "🔕 Pop-ups", alerts, onClick = { SidelineApp.scores.toggleAlerts(g) })
            }
        }
    }

    /** Movies & episodes: pausing shows what you're watching — description, cast, where you are. */
    @Composable
    private fun PauseOverlay() {
        AnimatedVisibility(visible = paused && !live && !subsPanel && !adjusting, enter = fadeIn(), exit = fadeOut()) {
            val item = vodItem
            val ep = item?.episodeObj
            val series = remember(item) { ep?.let { e -> SidelineApp.repo.series.value.firstOrNull {
                it.accountId == e.accountId && it.seriesId == item?.seriesId
            } } }
            val score = app.sideline.tv.ui.libraryScore(item?.movie, series)
            val d = (details ?: score?.let { MovieInfo(title = title) })?.copy(
                rating = score?.let { "%.1f".format(it) }.orEmpty())
            Box(Modifier.fillMaxSize().drawWithCache {
                // The content row ends 64 dp before the right edge.
                val cover = Brush.horizontalGradient(listOf(C.Bg.copy(alpha = .95f), C.Bg.copy(alpha = .50f)),
                    startX = (size.width - 64.dp.toPx()).coerceAtLeast(0f), endX = size.width)
                onDrawBehind { drawRect(cover) }
            }) {
                Row(Modifier.fillMaxSize().padding(start = 64.dp, end = 64.dp, top = 40.dp, bottom = (40 + 84 * ((prefs.pinnedGames.value.size + 2) / 3)).dp)) {
                    if (d?.poster != null) {
                        var wide by remember(d.poster) { mutableStateOf(ep != null) }
                        AsyncImage(model = d.poster, contentDescription = null, contentScale = ContentScale.Fit,
                            onSuccess = { result ->
                                val image = result.result.drawable
                                if (image.intrinsicWidth > 0 && image.intrinsicHeight > 0)
                                    wide = image.intrinsicWidth > image.intrinsicHeight
                            },
                            modifier = (if (wide) Modifier.size(320.dp, 180.dp) else Modifier.size(200.dp, 300.dp))
                                .clip(RoundedCornerShape(12.dp)))
                        Spacer(Modifier.width(36.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("PAUSED", color = C.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        nextLabel?.let { next ->
                            Text("Next in $nextIn s  ·  $next", color = C.Accent, fontSize = 15.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("OK  Play now    Back  Stay on this episode", color = C.Muted, fontSize = 13.sp)
                        }
                        Text(if (subtitle.isNotBlank() && d?.title == subtitle) title else (d?.title ?: title),
                            color = C.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        if (subtitle.isNotBlank()) Text(subtitle, color = C.Muted, fontSize = 18.sp)
                        if (d != null && (d.metaLine.isNotBlank() || d.certification.isNotBlank())) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                                if (d.certification.isNotBlank()) { RatingBadge(d.certification); Spacer(Modifier.width(10.dp)) }
                                Text(d.metaLine, color = C.Accent, fontSize = 15.sp)
                            }
                        }
                        Text(
                            when {
                                d == null -> "Looking up details…"
                                d.plot.isBlank() -> "No description found for this title."
                                else -> d.plot
                            },
                            color = C.Text, fontSize = 17.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp),
                        )
                        if (d != null && d.director.isNotBlank()) Text("Director: ${d.director}", color = C.Muted, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(top = 12.dp))
                        if (d != null && d.cast.isNotBlank()) Text("Cast: ${d.cast}", color = C.Muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (d != null && d.plotSource.isNotBlank()) Text(d.plotSource, color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        Spacer(Modifier.weight(1f))
                        VodControls(true)
                        Text(if (nextLabel != null) "⏯ Resume" else "OK resume   ◀ −10s   ▶ +30s   ▲ now playing & subtitles   Back to exit", color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun ProgressBar(frac: Float) {
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.Surface2)) {
            Box(Modifier.fillMaxWidth(frac.fracIn(0f, 1f)).height(4.dp).background(C.Accent))
        }
    }

    @Composable
    private fun ToastOverlay() {
        val msg = toast
        Box(Modifier.fillMaxSize().padding(top = 36.dp), contentAlignment = Alignment.TopCenter) {
            AnimatedVisibility(visible = msg != null, enter = fadeIn(), exit = fadeOut()) {
                val shown = remember(msg) { msg ?: "" }
                Text(shown, color = C.Text, fontSize = 16.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xE6131A22)).padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
