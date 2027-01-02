package app.sideline.tv.player

import androidx.media3.exoplayer.Renderer

internal fun changeOffset(current: Int, steps: Int) =
    if (steps == 0) 0 else (current + 500 * steps).coerceIn(-10000, 10000)

internal fun subtitlePosition(positionUs: Long, delayMs: Int) = positionUs - delayMs * 1000L

/** Only the text renderer sees the adjusted media time. ExoPlayer owns the common clock. */
internal class SubtitleClock(private val text: Renderer, private val delayMs: () -> Int) : Renderer by text {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
        text.render(subtitlePosition(positionUs, delayMs()), elapsedRealtimeUs)
}
