package app.sideline.tv.player

import app.sideline.tv.data.Diagnostics
import android.app.Activity
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import app.sideline.tv.R
import app.sideline.tv.data.CrashLog
import app.sideline.tv.data.Net

/**
 * Plays one short video file (a goal clip, a recap) full screen in our own player: no web page, no ads.
 * OK pauses/plays, ◀ ▶ skip 5 seconds, Back closes. Closes by itself at the end.
 *
 * Picture watchdog: if the sound is playing but no picture has appeared after a few seconds, it first
 * switches to a different way of drawing the picture, then asks for a smaller (720p) version, and notes
 * what it saw in the problem log so the cause can be found.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ClipPlayerActivity : Activity() {
    companion object {
        fun start(ctx: Context, url: String, title: String, hls: Boolean, keys:List<String> = emptyList(), alternatives:List<String> = emptyList()) {
            ctx.startActivity(Intent(ctx, ClipPlayerActivity::class.java)
                .putStringArrayListExtra("alternatives",ArrayList(alternatives)).putStringArrayListExtra("reels",ArrayList(keys)).putExtra("url", url).putExtra("title", title).putExtra("hls", hls))
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var root: FrameLayout
    private lateinit var view: PlayerView
    private lateinit var label: TextView

    private var gotPicture = false
    private var fixStep = 0
    private var decoder = ""
    private val pictureCheck = Runnable { checkPicture() }

    private var metrics: Diagnostics.Monitor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val url = intent.getStringExtra("url") ?: run { finish(); return }
        val title = intent.getStringExtra("title") ?: ""

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        label = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE); textSize = 20f
            setPadding(56, 36, 56, 12)
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        view = newPlayerView(texture = false)
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        setContentView(root)

        // Decoder fallback: if the stick's first choice of video decoder won't start, try the next one.
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(Net.http)))
            .build()
        val item = MediaItem.Builder().setUri(url).apply {
            if (intent.getBooleanExtra("hls", false)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        metrics = Diagnostics.Monitor(p).also { it.begin("Clip") }
        p.setMediaItem(item)
        val remaining=intent.getStringArrayListExtra("alternatives").orEmpty().iterator()
        fun advance() {
            if(isFinishing || isDestroyed) return
            if (!remaining.hasNext()) {
                Toast.makeText(this,"Clip unavailable. Select it again to retry.",Toast.LENGTH_LONG).show()
                finish()
                return
            }
            val next=remaining.next()
            val position=p.currentPosition.coerceAtLeast(0)
            gotPicture=false
            p.setMediaItem(MediaItem.Builder().setUri(next).apply {
                if(next.substringBefore("?").endsWith(".m3u8",true)) setMimeType(MimeTypes.APPLICATION_M3U8)
            }.build(), position)
            p.prepare()
        }
        stalled=Runnable { if(p.playbackState==Player.STATE_BUFFERING && p.playWhenReady) advance() }
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                root.removeCallbacks(stalled)
                if(state==Player.STATE_BUFFERING) root.postDelayed(stalled,12000L)
                if (state == Player.STATE_ENDED) {
                val next=intent.getStringArrayListExtra("reels").orEmpty().drop(1)
                if(next.isEmpty()) finish() else {
                    val byKey=app.sideline.tv.sports.SportsDesk.clips.value.associateBy { it.key }
                    val a=this@ClipPlayerActivity
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                        if(!a.isFinishing && !a.isDestroyed) app.sideline.tv.ui.playReels(a,next.mapNotNull { byKey[it] })
                        a.finish()
                    }
                }
            } }
            override fun onRenderedFirstFrame() {
                gotPicture = true
                intent.getStringArrayListExtra("reels")?.firstOrNull()?.let { app.sideline.tv.sports.SportsDesk.mark(it) }
                view.removeCallbacks(pictureCheck)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                view.removeCallbacks(pictureCheck)
                if (isPlaying) schedulePictureCheck()
            }
            override fun onPlayerError(error: PlaybackException) {
                root.removeCallbacks(stalled)
                root.post { if(player===p && p.playWhenReady) advance() }
            }
        })
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                decoder = decoderName
            }
        })
        player = p
        p.prepare()
        p.playWhenReady = true
        view.player = p
        label.postDelayed({ if (!view.isControllerFullyVisible) label.visibility = View.GONE }, 4000)
    }

    private fun newPlayerView(texture: Boolean): PlayerView {
        val v = if (texture) layoutInflater.inflate(R.layout.clip_player_texture, root, false) as PlayerView else PlayerView(this)
        return v.apply {
            useController = true
            controllerShowTimeoutMs = 2500
            setShowNextButton(false); setShowPreviousButton(false)
            setBackgroundColor(Color.BLACK)
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis -> label.visibility = vis })
        }
    }

    /** Sound but no picture after a few seconds: try the next fix. */
    private fun checkPicture() {
        val p = player ?: return
        if (gotPicture || isFinishing || !p.isPlaying) return
        val videoGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        if (videoGroups.isEmpty()) return   // a sound-only clip: nothing to fix
        noteProblem(p, videoGroups)
        when (fixStep++) {
            0 -> {
                // Draw the picture a different way (TextureView instead of the default SurfaceView).
                gotPicture = false
                val old = view
                val fresh = newPlayerView(texture = true)
                root.addView(fresh, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                old.player = null
                root.removeView(old)
                view = fresh
                fresh.player = p
            }
            1 -> {
                // Ask for a smaller version of the clip (some big versions won't show on some sticks).
                gotPicture = false
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 720).build()
            }
            else -> {
                Toast.makeText(this, "This clip's picture won't show on this Fire TV (details are in the problem log).", Toast.LENGTH_LONG).show()
                return
            }
        }
        schedulePictureCheck()
    }

    private fun schedulePictureCheck() {
        view.removeCallbacks(pictureCheck)
        if (!gotPicture && !isFinishing && fixStep <= 2 && player?.isPlaying == true) {
            view.postDelayed(pictureCheck, 4_000)
        }
    }

    /** Writes what the player saw to the problem log, so the cause can be fixed. */
    private fun noteProblem(p: ExoPlayer, groups: List<androidx.media3.common.Tracks.Group>) {
        try {
            val f = p.videoFormat
            val tracks = groups.flatMap { g ->
                (0 until g.length).map { i ->
                    val t = g.getTrackFormat(i)
                    "${t.sampleMimeType ?: "?"} ${t.codecs ?: ""} ${t.width}x${t.height}" +
                        (if (t.frameRate > 0) " ${"%.0f".format(t.frameRate)}fps" else "") +
                        (if (g.isTrackSelected(i)) " [chosen]" else "") + (if (!g.isTrackSupported(i)) " [not supported]" else "")
                }
            }
            CrashLog.note("Video problem (sound but no picture)", "clip player, fix step ${fixStep + 1}",
                "Playing: ${f?.sampleMimeType ?: "no video chosen"} ${f?.codecs ?: ""} ${f?.width ?: 0}x${f?.height ?: 0}\n" +
                "Decoder: ${decoder.ifBlank { "none started" }}\nVersions offered:\n" + tracks.take(12).joinToString("\n"))
        } catch (_: Exception) {}
    }

    // A key press that goes wrong is skipped and noted in the problem log instead of closing the app.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        handleKey(event)
    } catch (e: RuntimeException) {
        CrashLog.skipped(e, "remote key (clip)"); true
    }

    private fun handleKey(event: KeyEvent): Boolean {
        val p = player
        if (p != null && event.action == KeyEvent.ACTION_DOWN && !view.isControllerFullyVisible) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (p.isPlaying) p.pause() else p.play(); view.showController(); return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> { p.seekTo((p.currentPosition - 5000).coerceAtLeast(0)); view.showController(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { p.seekTo(p.currentPosition + 5000); view.showController(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private var stalled=Runnable {}
    override fun onStop() {
        super.onStop()
        if(::root.isInitialized) root.removeCallbacks(stalled)
        if (::view.isInitialized) view.removeCallbacks(pictureCheck)
        player?.pause()
    }

    override fun onDestroy() {
        metrics?.finish()
        if (::view.isInitialized) view.removeCallbacks(pictureCheck)
        player?.release()
        player = null
        super.onDestroy()
    }
}
