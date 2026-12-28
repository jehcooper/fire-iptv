package app.sideline.tv.player

// HLS uses the player buffer. Local time shift also requires a working recording.
internal fun canPauseChannel(picture: Boolean, playing: Boolean, reconnecting: Boolean,
                             bytes: Long?, failed: Boolean): Boolean =
    picture && playing && !reconnecting && !failed && (bytes == null || bytes > 0L)
