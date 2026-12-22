package app.sideline.tv.sports

import app.sideline.tv.data.Channel

internal object CollegeSearch {
    private val separator = Regex("[^a-z0-9]+")
    fun normalize(text: String) = " " + text.lowercase().replace("&", " and ").replace(separator, " ").trim() + " "
    private val networks = listOf("espn", "espnu", "espn2", "espn3", "sec", "secn", "acc", "accn", "btn",
        "big ten", "big 10", "big 12", "big twelve", "fs1", "fs2", "cbssn", "cbs sports", "fox sports",
        "mountain west", "mwc", "pac 12", "peacock", "big east", "sun belt", "ncaa", "college")
    fun relevant(text: String, football: Boolean): Boolean {
        val n = normalize(text)
        return networks.any { " $it " in n } || (if (football) listOf("ncaaf","cfb","fbs","ncaafb")
            else listOf("ncaab","cbb","ncaam","ncaabb","ncaamb")).any { " $it " in n }
    }

    // Match whole school names or abbreviations, without counting a shared mascot twice.
    class Schools(game: Game) {
        private val names = game.competitors.map { c ->
            val extra = when (c.abbr.uppercase()) {
                "UTSA" -> listOf("Texas San Antonio", "UT San Antonio")
                "AFA", "AF" -> listOf("Air Force", "Air Force Academy", "AFA")
                else -> emptyList()
            }
            (listOf(c.name, c.shortName, c.abbr) + extra).filter { it.trim().length >= 3 }
                .map(::normalize).distinct()
        }
        private val unique = names.mapIndexed { i, list -> list.filter { word ->
            names.indices.none { j -> j != i && names[j].any { word in it } }
        } }
        fun both(raw: String): Boolean {
            val text = normalize(raw)
            return unique.size == 2 && unique.all { words -> words.any { it in text } }
        }
    }

    fun balanced(channels: List<Channel>, limit: Int): List<Channel> {
        val groups = channels.groupBy { it.accountId to it.categoryId }.values
        val result = ArrayList<Channel>()
        var i = 0
        while (result.size < limit && result.size < channels.size) {
            for (group in groups) {
                if (result.size >= limit) break
                group.getOrNull(i)?.let { result.add(it) }
            }
            i++
        }
        return result
    }
}
