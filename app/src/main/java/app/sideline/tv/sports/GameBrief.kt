package app.sideline.tv.sports

internal fun Game.scheduleException() = listOf("postpon", "cancel", "delay", "TBD", "suspend")
    .any { detail.contains(it, ignoreCase = true) }

/** Short, feed-backed context for the selected game. Never infer a result from an absent score. */
internal fun Game.brief(now: Long, hidden: Boolean): List<String> {
    if (state == "pre") {
        if (scheduleException() || startMillis <= now) return emptyList()
        val minutes = (startMillis - now + 59999L) / 60000L
        return if (minutes in 1..60) listOf("Starts in $minutes min") else emptyList()
    }
    if (hidden) return emptyList()
    fun side(id: String?) = when (id) {
        "away" -> away
        "home" -> home
        else -> null
    }?.let { it.abbr.ifBlank { it.shortName } }
    return buildList {
        hockey?.let { h ->
            if (isLive) {
                side(h.ppSide)?.let { add(listOfNotNull("$it power play", h.strength, h.ppTime).joinToString("  ·  ")) }
                side(h.emptyNetSide)?.let { add("$it empty net") }
            }
            if (h.sogAway != null && h.sogHome != null)
                add("Shots on goal  ·  ${side("away").orEmpty()} ${h.sogAway}   ${side("home").orEmpty()} ${h.sogHome}")
        }
        if (isLive) situation?.let { s ->
            val team = competitors.firstOrNull { it.id == s.possessionTeamId }?.abbr
            val line = listOfNotNull(team, s.downDistance, if (s.redZone) "Red zone" else null)
                .filter { it.isNotBlank() }.joinToString("  ·  ")
            if (line.isNotEmpty()) add(line)
        }
        soccer?.let { s ->
            if (s.onTargetAway != null && s.onTargetHome != null)
                add("Shots on target  ·  ${side("away").orEmpty()} ${s.onTargetAway}   ${side("home").orEmpty()} ${s.onTargetHome}")
        }
        if (isLive && isEmpty() && lastScoring.isNotBlank()) add("Last score  ·  $lastScoring")
    }
}
