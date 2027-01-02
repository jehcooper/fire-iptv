package app.sideline.tv.player

internal enum class KeyOwner { PANEL, BAR, COUNTDOWN, SKIP, REMINDER, GAME, PLAYER }

internal fun keyOwner(back: Boolean, panel: Boolean, bar: Boolean, countdown: Boolean,
                      skip: Boolean, reminder: Boolean, game: Boolean) = when {
    panel -> KeyOwner.PANEL
    bar -> KeyOwner.BAR
    countdown -> KeyOwner.COUNTDOWN
    skip && !back -> KeyOwner.SKIP
    reminder -> KeyOwner.REMINDER
    game -> KeyOwner.GAME
    else -> KeyOwner.PLAYER
}

internal fun remaining(duration: Long, position: Long): String {
    if (duration <= 0) return ""
    val left = (duration - position).coerceAtLeast(0)
    return if (left < 60_000) "Less than 1 min left" else "${(left + 59_999) / 60_000} min left"
}
