package app.sideline.tv.player

/** Count only 100 ms ticks with playback enabled. */
internal class EpisodeTimer {
    private var ticks = 100
    fun tick(playing: Boolean): Int {
        if (playing && ticks > 0) ticks--
        return (ticks + 9) / 10
    }
}
